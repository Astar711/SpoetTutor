package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import com.sporttutor.ops.SupportReader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/support")
public class SupportController {
  private final CommandInput writes;
  private final SupportReader reader;

  public SupportController(CommandInput writes, SupportReader reader) {
    this.writes = writes;
    this.reader = reader;
  }

  public record Ticket(@NotBlank String body, String category) {}
  public record Assignment(@NotNull @Positive Long assignee, @NotNull @PositiveOrZero Integer revision) {}
  public record Reply(@NotBlank String reply, @NotNull @PositiveOrZero Integer revision) {}
  public record Close(@NotNull @PositiveOrZero Integer revision) {}
  public record Announcement(@NotBlank String body) {}
  public record Empty() {}

  @GetMapping("/tickets")
  public DirectoryFilter.Page tickets(@AuthenticationPrincipal Actor actor,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.tickets(actor, new DirectoryFilter(cursor, limit, q));
  }

  @GetMapping("/tickets/{id}/replies")
  public DirectoryFilter.Page replies(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.history(actor, id, new DirectoryFilter(cursor, limit, q));
  }

  @GetMapping("/notices")
  public DirectoryFilter.Page notices(@AuthenticationPrincipal Actor actor,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.notices(actor, new DirectoryFilter(cursor, limit, q));
  }

  @PostMapping("/tickets")
  public Result ticket(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Ticket body) {
    return writes.send(actor, key, "ticket", body, null, null);
  }

  @PostMapping("/tickets/{id}/assignment")
  public Result assign(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Assignment body) {
    return writes.send(actor, key, "assignTicket", body, id, null);
  }

  @PostMapping("/tickets/{id}/replies")
  public Result reply(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Reply body) {
    return writes.send(actor, key, "reply", body, id, null);
  }

  @PostMapping("/tickets/{id}/close")
  public Result close(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Close body) {
    return writes.send(actor, key, "closeTicket", body, id, null);
  }

  @PostMapping("/notices")
  public Result announce(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Announcement body) {
    return writes.send(actor, key, "announce", body, null, null);
  }

  @PostMapping("/notices/{id}/seen")
  public Result seen(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Empty body) {
    return writes.send(actor, key, "seen", body, id, null);
  }
}
