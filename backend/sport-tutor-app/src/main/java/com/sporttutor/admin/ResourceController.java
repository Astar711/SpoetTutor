package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import com.sporttutor.resource.api.ResourceDirectory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/resources")
public class ResourceController {
  private final CommandInput writes;
  private final ResourceDirectory reader;

  public ResourceController(CommandInput writes, ResourceDirectory reader) {
    this.writes = writes;
    this.reader = reader;
  }

  public record Campus(@NotBlank @Size(max=60) String name, @NotBlank @Size(max=160) String address) {}
  public record Venue(@NotNull @Positive Long campus, @NotBlank String name, @NotBlank String fee,
      @NotNull Integer capacity, @NotNull Integer opens, @NotNull Integer closes,
      @Pattern(regexp="0|1") String shared, @Size(max=140) String address) {}
  public record Status(@NotNull @Min(0) @Max(1) Integer active, @NotNull @PositiveOrZero Integer revision) {}
  public record Qualification(@NotNull @PositiveOrZero Integer revision,
      @NotNull @Pattern(regexp="0|1") String strict_shift, String qualified_until, @NotBlank String reason) {}
  public record Rates(@NotNull @PositiveOrZero Integer revision, @NotBlank String base, @NotBlank String rate,
      @NotBlank String pay_mode, @NotBlank String commission, @NotBlank String premium,
      @NotNull Integer buffer_minutes, @Size(max=150) String credentials, @NotBlank String reason) {}

  @GetMapping("/{collection}")
  public DirectoryFilter.Page list(@AuthenticationPrincipal Actor actor, @PathVariable String collection,
      @RequestParam(required=false) Long campus, @RequestParam(required=false) Long cursor,
      @RequestParam(defaultValue="20") int limit, @RequestParam(required=false) String q) {
    var view = ResourceDirectory.View.valueOf(collection.toUpperCase(java.util.Locale.ROOT));
    return reader.list(actor, view, campus, new DirectoryFilter(cursor, limit, q));
  }

  @PostMapping("/campuses")
  public Result campus(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Campus body) {
    return writes.send(actor, key, "campus", body, null, null);
  }

  @PostMapping("/venues")
  public Result venue(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Venue body) {
    return writes.send(actor, key, "venue", body, null, null);
  }

  @PostMapping("/venues/{id}/status")
  public Result venueStatus(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Status body) {
    return writes.send(actor, key, "toggle", body, id, "venue");
  }

  @PostMapping("/coaches/{id}/status")
  public Result coachStatus(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Status body) {
    return writes.send(actor, key, "toggle", body, id, "coach");
  }

  @PostMapping("/coaches/{id}/rates")
  public Result rates(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Rates body) {
    return writes.send(actor, key, "rates", body, id, null);
  }

  @PostMapping("/coaches/{id}/qualification")
  public Result qualification(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Qualification body) {
    return writes.send(actor, key, "qualification", body, id, null);
  }
}
