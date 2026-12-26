package com.sporttutor.instruction;

import com.sporttutor.CommandExecutor;
import com.sporttutor.core.*;
import com.sporttutor.teaching.api.TeachingCommands;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.TreeMap;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/teaching")
public class TeachingCommandController {
  private final TeachingCommands teaching;
  private final CommandExecutor executor;

  public TeachingCommandController(TeachingCommands teaching, CommandExecutor executor) {
    this.teaching = teaching;
    this.executor = executor;
  }

  public record Result(String id) {}
  public record Feedback(@NotBlank @Size(max = 460) String feedback) {}
  public record Submission(@NotBlank @Size(max = 480) String body) {}
  public record Task(@NotBlank @Size(max = 80) String title,
      @NotBlank @Size(max = 480) String details, @NotBlank @Size(max = 19) String due) {}
  public record Growth(@NotNull @Positive Long child,
      @NotBlank @Pattern(regexp = "TEST|TRAIN|PLAN|REPORT") String kind,
      @Size(max = 80) String title, @NotBlank @Size(max = 480) String body,
      @Positive Long standard_id, @Size(max = 11) String result, @Size(max = 10) String unit) {}
  public record Standard(@NotBlank @Size(max = 40) String region,
      @NotNull @Min(2000) @Max(2100) Integer season, @NotBlank @Size(max = 70) String title,
      @NotBlank @Size(max = 10) String unit, @NotBlank @Pattern(regexp = "LOW|HIGH") String direction,
      @NotBlank @Size(max = 11) String target, @NotBlank @Size(max = 480) String scale) {}

  private Result execute(Actor actor, String key, String operation, Object... pairs) {
    var values = new TreeMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) {
      if (pairs[i + 1] != null) values.put((String) pairs[i], pairs[i + 1].toString());
    }
    var input = new Fields(values);
    return new Result(executor.execute(actor, operation, input, key,
        () -> teaching.apply(actor, operation, input)));
  }

  public record Correction(@NotBlank @Pattern(regexp="PRESENT|ABSENT") String expected,
      @NotNull @PositiveOrZero Integer revision, @NotBlank @Size(max=160) String reason,
      @Size(max=460) String feedback) {}

  @PostMapping("/entries/{id}/correction")
  public Result correct(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Correction body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "correctAttendance", "id", id, "revision", body.revision(),
        "expected", body.expected(), "reason", body.reason(), "feedback", body.feedback());
  }

  @PostMapping("/entries/{id}/checkin")
  public Result checkin(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "checkin",
        "id", id);
  }

  @PostMapping("/entries/{id}/finish")
  public Result finish(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Feedback body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "finish",
        "id", id, "feedback", body.feedback());
  }

  @PostMapping("/entries/{id}/absent")
  public Result absent(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Feedback body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "absent",
        "id", id, "feedback", body.feedback());
  }

  @PostMapping("/slots/{id}/checkin")
  public Result checkinAll(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "checkinAll",
        "slot", id);
  }

  @PostMapping("/slots/{id}/finish")
  public Result finishAll(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Feedback body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "finishAll",
        "slot", id, "feedback", body.feedback());
  }

  @PostMapping("/slots/{id}/assignments")
  public Result assignClass(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Task body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "assign",
        "slot", id, "title", body.title(),
        "details", body.details(), "due", body.due());
  }

  @PostMapping("/learners/{id}/assignments")
  public Result assign(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Task body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "assign",
        "child", id, "title", body.title(),
        "details", body.details(), "due", body.due());
  }

  @PostMapping("/assignments/{id}/submit")
  public Result submitTask(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Submission body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "submitTask",
        "id", id, "body", body.body());
  }

  @PostMapping("/assignments/{id}/comment")
  public Result commentTask(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Feedback body) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "commentTask",
        "id", id, "feedback", body.feedback());
  }

  @PostMapping("/records")
  public Result record(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Growth body) {
    return execute(actor, key, "record",
        "child", body.child(), "kind", body.kind(),
        "title", body.title(), "body", body.body(),
        "standard_id", body.standard_id(), "result", body.result(),
        "unit", body.unit());
  }

  @PostMapping("/records/{id}/delete-photo")
  public Result deletePhoto(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    Fault.valid(id > 0, "编号无效");
    return execute(actor, key, "deletePhoto",
        "id", id);
  }

  @PostMapping("/standards")
  public Result standard(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Standard body) {
    return execute(actor, key, "standard",
        "region", body.region(), "season", body.season(),
        "title", body.title(), "unit", body.unit(),
        "direction", body.direction(), "target", body.target(),
        "scale", body.scale());
  }
}
