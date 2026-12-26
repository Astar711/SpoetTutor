package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import com.sporttutor.member.api.StaffAdministration;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/staff")
public class StaffController {
  private final CommandInput writes;
  private final StaffAdministration reader;

  public StaffController(CommandInput writes, StaffAdministration reader) {
    this.writes = writes;
    this.reader = reader;
  }

  public record Appointment(@NotBlank String role, @Positive Long uid, String login, String password,
      String name, @Positive Long campus, @Positive Long policy, String from, String until, String reason,
      String grade, String specialty, String base, String rate, String pay_mode, String premium,
      String commission, Integer buffer_minutes, String credentials) {}
  public record Status(@NotNull @Min(0) @Max(1) Integer enabled, @NotNull @PositiveOrZero Long revision,
      @NotBlank String reason) {}
  public record Revoke(@NotNull @PositiveOrZero Long revision, @NotBlank String reason) {}
  public record Policy(@NotBlank String kind, @NotBlank String name, @NotBlank String rights,
      @NotBlank String reason, @PositiveOrZero Integer revision) {}
  public record Grant(@NotBlank String kind, @Positive Long policy, String from, String until,
      @NotBlank String reason, @NotNull @PositiveOrZero Long revision) {}

  @GetMapping("/accounts")
  public DirectoryFilter.Page accounts(@AuthenticationPrincipal Actor actor,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.accounts(actor, new DirectoryFilter(cursor, limit, q));
  }

  @PostMapping("/appointments")
  public Result appoint(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Appointment body) {
    return writes.send(actor, key, "account", body, null, null);
  }

  @PostMapping("/accounts/{id}/status")
  public Result status(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Status body) {
    return writes.send(actor, key, "accountState", body, id, null);
  }

  @PostMapping("/accounts/{id}/revoke")
  public Result revoke(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Revoke body) {
    return writes.send(actor, key, "revoke", body, id, null);
  }

  @PostMapping("/policies")
  public Result create(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Policy body) {
    return writes.send(actor, key, "policy", body, null, null);
  }

  @PostMapping("/policies/{id}")
  public Result update(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Policy body) {
    return writes.send(actor, key, "policy", body, id, null);
  }

  @PostMapping("/accounts/{id}/grant")
  public Result grant(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Grant body) {
    return writes.send(actor, key, "authorize", body, id, null);
  }
}
