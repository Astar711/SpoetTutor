package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/families")
public class FamilyController {
  private final CommandInput writes;

  public FamilyController(CommandInput writes) {
    this.writes = writes;
  }

  public record Child(@Positive Long parent, @NotBlank String name, @NotNull Integer age,
      @NotBlank String goal, String contact, String caution, @Pattern(regexp="0|1") String share_caution) {}
  public record Edit(@NotBlank String name, @NotNull Integer age, @NotBlank String goal,
      String grade, String foundation, String contact, String caution,
      @Pattern(regexp="0|1") String share_caution, @NotNull @PositiveOrZero Integer revision) {}
  public record Invite(@NotBlank String login, @NotBlank String scope,
      @Pattern(regexp="0|1") String media, String expires) {}
  public record Version(@NotNull @PositiveOrZero Integer revision) {}
  public record Media(@NotNull @Min(0) @Max(1) Integer blocked, String confirm,
      @NotNull @PositiveOrZero Integer revision) {}

  @PostMapping("/children")
  public Result create(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Child body) {
    return writes.send(actor, key, "child", body, null, null);
  }

  @PostMapping("/children/{id}")
  public Result edit(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Edit body) {
    return writes.send(actor, key, "editChild", body, id, null);
  }

  @PostMapping("/children/{id}/invitations")
  public Result invite(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Invite body) {
    return writes.send(actor, key, "invite", body, id, null);
  }

  @PostMapping("/children/{id}/media")
  public Result media(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Media body) {
    return writes.send(actor, key, "mediaConsent", body, id, null);
  }

  @PostMapping("/grants/{id}/accept")
  public Result accept(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Version body) {
    return writes.send(actor, key, "acceptInvite", body, id, null);
  }

  @PostMapping("/grants/{id}/revoke")
  public Result revoke(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Version body) {
    return writes.send(actor, key, "unbind", body, id, null);
  }
}
