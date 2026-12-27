package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;

@Component
public class Monitor {
  private static final Map<String, String> QUERIES =
      Map.of(
          "event_pending",
          "select count(*) n from ops_event where sent=0",
          "event_exhausted",
          "select count(*) n from ops_event where sent=0 and attempts>=6",
          "event_age",
          "select coalesce(timestampdiff(second,min(created_at),now()),0) n from ops_event"
              + " where sent=0",
          "job_errors",
          "select count(*) n from ops_incident",
          "payment_exception",
          "select (select count(*) from trade_mock_channel where state='EXCEPTION')+(select"
              + " count(*) from trade_order where needs_check=1)"
              + "+(select count(*) from trade_channel_task where state='REVIEW') n",
          "refund_age",
          "select coalesce(timestampdiff(second,min(created_at),now()),0) n from trade_refund"
              + " where state in ('REQUEST','PAYOUT','VERIFY','SENDING')");
  private final Store db;
  private final AtomicLong sample;
  private final Map<String, AtomicLong> values = new HashMap<>(), limits = new HashMap<>();

  public Monitor(Store db, MeterRegistry registry) {
    this.db = db;
    sample = registry.gauge("sport.last.sample.seconds", new AtomicLong());
    QUERIES
        .keySet()
        .forEach(
            k -> {
              var tag = io.micrometer.core.instrument.Tags.of("metric", k);
              values.put(k, registry.gauge("sport.signal.value", tag, new AtomicLong()));
              limits.put(
                  k,
                  registry.gauge("sport.signal.threshold", tag, new AtomicLong(Integer.MAX_VALUE)));
            });
  }

  @Scheduled(fixedDelay = 10000, initialDelay = 1500)
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void scan() {
    // Serialize active alert transitions across JVMs with a stable lock order.
    var metrics = db.rows("select * from ops_signal order by metric for update");
    Map<String, Long> results = new HashMap<>();
    for (var row : metrics) {
      var signal = new Fields(row);
      String k = signal.s("metric");
      long n = Long.parseLong(db.one(QUERIES.get(k)).s("n"));
      int limit = signal.i("threshold_value");
      Long id = signal.ref("active_alert");
      if (n >= limit && id == null) {
        id =
            db.add(
                "insert into ops_alert(metric,observed,threshold_value) values(?,?,?)",
                k,
                n,
                limit);
      } else if (n < limit && id != null) {
        db.run("update ops_alert set state='RESOLVED',resolved_at=now() where id=?", id);
        id = null;
      }
      db.run(
          "update ops_signal set observed=?,active_alert=?,sampled_at=now() where metric=?",
          n,
          id,
          k);
      results.put(k, n);
    }
    org.springframework.transaction.support.TransactionSynchronizationManager
        .registerSynchronization(
            new org.springframework.transaction.support.TransactionSynchronization() {
              public void afterCommit() {
                for (var row : metrics) {
                  var f = new Fields(row);
                  String key = f.s("metric");
                  limits.get(key).set(f.i("threshold_value"));
                  values.get(key).set(results.get(key));
                }
                sample.set(System.currentTimeMillis() / 1000);
              }
            });
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public long update(Actor a, Fields f, boolean threshold) {
    a.demand(threshold ? "threshold" : "acknowledge");
    a.require("ADMIN");
    String reason = f.text("reason", 170);
    if (threshold) {
      allow(a.root());
      String metric = f.s("metric");
      valid(QUERIES.containsKey(metric), "指标不可配置");
      check(
          db.run(
                  "update ops_signal set threshold_value=?,revision=revision+1 where metric=? and"
                      + " revision=?",
                  f.range("threshold", 1, 10000000),
                  metric,
                  f.i("revision"))
              == 1,
          "阈值版本已更新");
      db.run(
          "insert into ops_audit(uid,kind,action,trace,reason) values(?,?,'signalChange',?,?)",
          a.uid(),
          a.role(),
          org.slf4j.MDC.get("trace"),
          metric + "=" + f.i("threshold"));
      return 0;
    }
    check(
        db.run(
                "update ops_alert set state='ACK',acknowledged_by=?,acknowledged_at=now(),note=?"
                    + " where id=? and state='OPEN'",
                a.uid(),
                reason,
                f.id())
            == 1,
        "告警已确认或恢复");
    return f.id();
  }
}
