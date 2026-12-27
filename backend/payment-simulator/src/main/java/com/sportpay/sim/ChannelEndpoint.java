package com.sportpay.sim;

import com.sportpay.wire.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

@RestController
public class ChannelEndpoint {
  enum Mode { NORMAL, LOST, TIMEOUT, DUPLICATE }

  private static final Logger log = LoggerFactory.getLogger(ChannelEndpoint.class);
  private static final String CALLBACK = "/callbacks/settlement";
  private final ChannelWire wire;
  private final ChannelLedger ledger;
  private final Mode mode;

  public ChannelEndpoint(ChannelWire wire, ChannelLedger ledger, @Value("${paylab.mode}") Mode mode) {
    this.wire = wire;
    this.ledger = ledger;
    this.mode = mode;
  }

  @PostMapping(path={"/channel/submit","/channel/find","/channel/statement"}, consumes="text/plain")
  ResponseEntity<String> exchange(HttpServletRequest request,
      @RequestHeader(ChannelWire.HEADER) String header) throws IOException, InterruptedException {
    var bytes = request.getInputStream().readNBytes(129);
    if (bytes.length > 128) return ResponseEntity.status(413).build();
    var body = new String(bytes, StandardCharsets.UTF_8);
    var path = request.getRequestURI();
    try {
      var response = ledger.execute(wire.verify(path, body, header), path, body);
      // Explicit fault modes affect transport only, after the independent ledger commits.
      if (mode == Mode.TIMEOUT && path.equals("/channel/submit")) Thread.sleep(3000);
      return ResponseEntity.ok().header(ChannelWire.HEADER, wire.sign("reply/" + header, response)).body(response);
    } catch (SecurityException e) {
      return ResponseEntity.status(403).build();
    } catch (IllegalArgumentException e) {
      return ResponseEntity.badRequest().build();
    }
  }

  @Scheduled(fixedDelay=500)
  void deliver() {
    if (mode == Mode.LOST || mode == Mode.TIMEOUT) return;
    for (var t : ledger.claim()) {
      try {
        if (!"OK".equals(wire.post(CALLBACK,t.line()))) continue;
        if (mode == Mode.DUPLICATE) wire.post(CALLBACK,t.line());
        ledger.delivered(t);
      } catch (RuntimeException e) {
        log.warn("Callback deferred for {} ({})", t.reference(), e.getClass().getSimpleName());
      }
    }
  }

  @Scheduled(fixedDelay=60000)
  void clean() { ledger.clean(); }
}
