package com.sporttutor.order;

import com.sportpay.wire.*;
import com.sporttutor.core.Fault;
import com.sporttutor.ops.BoundedWorkPool;
import com.sporttutor.trade.api.RemoteSettlement;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("local & !prod & !smoke")
@ConditionalOnProperty(name="sport.remote.enabled",havingValue="true")
final class ChannelPump implements AutoCloseable {
  private static final Logger log = LoggerFactory.getLogger(ChannelPump.class);
  private final RemoteSettlement journal;
  private final MeterRegistry metrics;
  private final ChannelWire wire;
  private final ChannelBreaker breaker = new ChannelBreaker(System::nanoTime);
  private final BoundedWorkPool pool = new BoundedWorkPool("channel", 4, 4);
  private final Set<String> pending = ConcurrentHashMap.newKeySet();

  ChannelPump(RemoteSettlement journal, MeterRegistry metrics, @Value("${sport.remote.url}") String url,
              @Value("${sport.remote.key}") String key) {
    this.journal = journal;
    this.metrics = metrics;
    this.wire = new ChannelWire(url,key);
  }

  @Scheduled(fixedDelay=500)
  void dispatch() {
    for (var ref : journal.due()) {
      if (!pending.add(ref)) continue;
      try {
        pool.submit(() -> process(ref)).whenComplete((result,error) -> {
          pending.remove(ref);
          count(error == null ? result : "local_error");
          if (error != null) log.warn("Channel processing deferred for {}",ref);
        });
      } catch (RejectedExecutionException full) {
        pending.remove(ref);
        count("busy");
        return; // No claim was made, so the next poll can safely pick this up.
      }
    }
  }

  private void count(String result) {
    metrics.counter("sport.channel.work","outcome",result).increment();
  }

  private String process(String ref) {
    long ticket = breaker.acquire();
    if (ticket < 0) return "open";
    boolean attempted = false;
    boolean healthy = true;
    try {
      var claim = journal.claim(ref);
      if (claim.isEmpty()) return "skipped";
      var c = claim.get();
      var line = c.transfer().line();
      String result;
      try {
        attempted = true;
        result = wire.post("/channel/find",line);
        if (result.equals("MISSING") && c.canSend()) {
          String ack = wire.post("/channel/submit",line);
          result = ack.equals("ACCEPTED") ? "AWAIT_CALLBACK" : "CONFLICT";
        }
      } catch (RuntimeException failure) {
        healthy = false;
        journal.defer(c,false);
        return "unavailable";
      }
      if (result.equals(line)) {
        journal.received(c.transfer(),null);
        return "recovered";
      }
      boolean mismatch = !result.equals("MISSING") && !result.equals("AWAIT_CALLBACK");
      journal.defer(c,mismatch);
      return mismatch ? "mismatch" : "deferred";
    } finally {
      if (attempted) breaker.finish(ticket,healthy);
      else breaker.releaseUnused(ticket);
    }
  }

  @Scheduled(fixedDelay=60000)
  void expireNonces() { journal.clean(); }

  String callback(String body,String header) {
    var nonce = wire.verify("/callbacks/settlement",body,header);
    journal.received(Transfer.parse(body),nonce);
    count("callback");
    return wire.sign("reply/"+header,"OK");
  }

  List<Transfer> statement() {
    final String result;
    try {
      result = wire.post("/channel/statement","all");
    } catch (RuntimeException e) {
      throw new Fault(503,"独立渠道暂不可用");
    }
    if (result.equals("TOO_LARGE")) throw new Fault(409,"渠道账单超出模拟窗口");
    return result.lines().map(Transfer::parse).toList();
  }

  @Override
  public void close() {
    pool.close();
    wire.close();
  }
}
