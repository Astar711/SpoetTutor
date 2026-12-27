package com.sporttutor.order;

import com.sportpay.wire.ChannelWire;
import com.sporttutor.CommandExecutor;
import com.sporttutor.core.*;
import com.sporttutor.trade.api.RemoteSettlement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("local & !prod & !smoke")
@ConditionalOnProperty(name="sport.remote.enabled",havingValue="true")
class ChannelController {
  private final ChannelPump pump;
  private final RemoteSettlement journal;
  private final CommandExecutor commands;

  ChannelController(ChannelPump pump, RemoteSettlement journal, CommandExecutor commands) {
    this.pump = pump;
    this.journal = journal;
    this.commands = commands;
  }

  @PostMapping(path="/callbacks/settlement",consumes="text/plain")
  ResponseEntity<String> callback(HttpServletRequest request,
                                 @RequestHeader(ChannelWire.HEADER) String header) throws IOException {
    var bytes = request.getInputStream().readNBytes(129);
    if (bytes.length > 128) return ResponseEntity.status(413).build();
    try {
      var sign = pump.callback(new String(bytes,StandardCharsets.UTF_8),header);
      return ResponseEntity.ok().header(ChannelWire.HEADER,sign).body("OK");
    } catch (SecurityException e) {
      return ResponseEntity.status(403).build();
    } catch (IllegalArgumentException e) {
      return ResponseEntity.badRequest().build();
    }
  }

  @GetMapping("/api/v1/channel/review")
  List<Map<String,Object>> review(@AuthenticationPrincipal Actor actor) {
    return journal.review(actor);
  }

  record Reason(@NotBlank @Size(max=160) String reason) {}

  @PostMapping("/api/v1/channel/review/{reference}/retry")
  Map<String,String> retry(@AuthenticationPrincipal Actor actor, @PathVariable String reference,
                           @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Reason request) {
    Fault.allow(actor.root());
    var fields = new Fields(Map.of("reference",reference,"reason",request.reason()));
    return Map.of("accepted",commands.execute(actor,"retryChannel",fields,key,() -> {
      journal.retry(actor,reference,request.reason());
      return 1L;
    }));
  }

  @GetMapping("/api/v1/channel/comparison")
  Map<String,Object> compare(@AuthenticationPrincipal Actor actor) {
    Fault.allow(actor.root());
    var entries = pump.statement();
    return Map.of("entries",entries.size(),"differences",journal.compare(actor,entries));
  }
}
