package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import com.sporttutor.ops.OperationsReader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/operations")
public class OperationsController {
  private final CommandInput writes;
  private final OperationsReader reader;

  OperationsController(CommandInput writes, OperationsReader reader) {
    this.writes = writes;
    this.reader = reader;
  }

  public record Retry(@NotNull @PositiveOrZero Integer revision, @NotBlank @Size(max=160) String reason) {}
  public record Decision(@NotBlank @Size(max=170) String reason) {}
  public record Threshold(@NotBlank String metric, @NotNull @PositiveOrZero Integer revision,
      @NotNull @Positive Integer threshold, @NotBlank @Size(max=170) String reason) {}

  @GetMapping("/{view:audit|alerts|incidents|outbox}")
  public DirectoryFilter.Page read(@AuthenticationPrincipal Actor actor, @PathVariable String view,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.page(actor, view, new DirectoryFilter(cursor, limit, q));
  }

  @PostMapping("/incidents/{id}/retry")
  public Result resume(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Retry body) {
    return writes.send(actor, key, "retryJob", body, id, null);
  }

  @PostMapping("/outbox/{id}/retry")
  public Result retry(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Retry body) {
    return writes.send(actor, key, "retryEvent", body, id, null);
  }

  @PostMapping("/alerts/{id}/acknowledge")
  public Result acknowledge(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Decision body) {
    return writes.send(actor, key, "acknowledge", body, id, null);
  }

  @PostMapping("/signals/threshold")
  public Result threshold(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Threshold body) {
    return writes.send(actor, key, "threshold", body, null, null);
  }
}
