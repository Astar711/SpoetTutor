package com.sporttutor.calendar;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.CommandExecutor;
import com.sporttutor.booking.api.BookingCommands;
import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.TreeMap;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/booking")
public class BookingCommandController {
  private final BookingCommands booking;
  private final CommandExecutor executor;

  public BookingCommandController(BookingCommands booking, CommandExecutor executor) {
    this.booking = booking;
    this.executor = executor;
  }

  public record Result(String id) {}
  public record Plan(@NotNull @Positive Long product, @NotNull @Positive Long coach,
      @Positive Long venue, @Positive Long request_id, @NotBlank @Size(max=19) String starts,
      @Size(max=19) String deadline, @Size(max=140) String place,
      @Min(1) @Max(100) Integer capacity, @Min(2) @Max(100) Integer minimum,
      @Min(1) @Max(30) Integer step) {}
  public record Shift(@NotNull @Positive Long coach, @NotBlank @Size(max=19) String starts,
      @NotBlank @Size(max=19) String ends, @NotNull @Min(1) @Max(26) Integer weeks) {}
  public record Block(@NotBlank @Pattern(regexp="COACH|VENUE") String kind,
      @NotNull @Positive Long resource_id, @NotBlank @Size(max=19) String starts,
      @NotBlank @Size(max=19) String ends, @NotBlank @Size(max=140) String reason) {}
  public record ChangeTime(@NotBlank @Size(max=19) String starts,
      @NotBlank @Size(max=120) String reason) {}
  public record Teacher(@NotNull @Positive Long coach) {}
  public record Learner(@NotNull @Positive Long child) {}
  public record Destination(@NotNull @Positive Long slot, @Positive Long source,
                            @Size(min=16, max=19) String expectedStarts) {}

  // Only explicitly mapped fields enter the shared idempotency signature and audit.
  private Result execute(Actor actor, String key, String op, Long id, Object... pairs) {
    var values = new TreeMap<String,Object>();
    if (id != null) {
      valid(id > 0, "编号无效");
      values.put("id", id.toString());
    }
    for (int i = 0; i < pairs.length; i += 2) {
      if (pairs[i+1] != null) values.put((String) pairs[i], pairs[i+1].toString());
    }
    var input = new Fields(values);
    return new Result(executor.execute(actor, op, input, key, () -> booking.apply(actor,op,input)));
  }

  @PostMapping("/slots")
  public Result schedule(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Plan body) {
    return execute(actor, key, "schedule", null,
        "product", body.product(), "coach", body.coach(),
        "venue", body.venue(), "request_id", body.request_id(),
        "starts", body.starts(), "deadline", body.deadline(),
        "place", body.place(), "capacity", body.capacity(),
        "minimum", body.minimum(), "step", body.step());
  }

  @PostMapping("/shifts")
  public Result shift(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Shift body) {
    return execute(actor, key, "shift", null,
        "coach", body.coach(), "starts", body.starts(),
        "ends", body.ends(), "weeks", body.weeks());
  }

  @PostMapping("/blocks")
  public Result block(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Block body) {
    return execute(actor, key, "block", null,
        "kind", body.kind(), "resource_id", body.resource_id(),
        "starts", body.starts(), "ends", body.ends(),
        "reason", body.reason());
  }

  @PostMapping("/blocks/{id}/cancel")
  public Result unblock(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    return execute(actor, key, "unblock", id);
  }

  @PostMapping("/slots/{id}/stop")
  public Result stop(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody ChangeTime body) {
    return execute(actor, key, "stopSlot", id, "starts", body.starts(), "reason", body.reason());
  }

  @PostMapping("/slots/{id}/reschedule")
  public Result reschedule(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody ChangeTime body) {
    return execute(actor, key, "reschedule", id,
        "starts", body.starts(), "reason", body.reason());
  }

  @PostMapping("/slots/{id}/substitute")
  public Result substitute(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Teacher body) {
    return execute(actor, key, "substitute", id,
        "coach", body.coach());
  }

  @PostMapping("/slots/{id}/watches")
  public Result watch(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Learner body) {
    return execute(actor, key, "watch", id,
        "child", body.child());
  }

  @PostMapping("/watches/{id}/cancel")
  public Result unwatch(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    return execute(actor, key, "unwatch", id);
  }

  @PostMapping("/entries/{id}/move")
  public Result move(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Destination body) {
    return execute(actor, key, "move", id,
        "slot", body.slot(), "source", body.source(), "expectedStarts", body.expectedStarts());
  }

  @PostMapping("/entries/{id}/leave")
  public Result leave(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    return execute(actor, key, "leave", id);
  }

  @PostMapping("/entries/{id}/makeup")
  public Result makeup(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id,
      @Valid @RequestBody Destination body) {
    return execute(actor, key, "makeup", id,
        "slot", body.slot(), "source", body.source(), "expectedStarts", body.expectedStarts());
  }

  @PostMapping("/entries/{id}/cancel-makeup")
  public Result cancelMakeup(@AuthenticationPrincipal Actor actor,
      @RequestHeader("Idempotency-Key") String key, @PathVariable long id) {
    return execute(actor, key, "cancelMakeup", id);
  }
}
