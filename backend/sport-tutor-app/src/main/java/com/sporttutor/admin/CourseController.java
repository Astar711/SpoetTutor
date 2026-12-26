package com.sporttutor.admin;

import com.sporttutor.admin.CommandInput.Result;
import com.sporttutor.core.*;
import com.sporttutor.trade.api.CourseCatalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/courses")
public class CourseController {
  private final CommandInput writes;
  private final CourseCatalog reader;

  public CourseController(CommandInput writes, CourseCatalog reader) {
    this.writes = writes;
    this.reader = reader;
  }

  public record Product(@NotBlank String name, @NotBlank String sport, @NotBlank String kind,
      @NotBlank String price, @NotNull Integer duration, Integer units, Integer valid_days,
      @Positive Long coach, @Pattern(regexp="0|1") String free_venue, @NotNull Integer cancel_hours,
      @NotNull Integer hold_minutes, @Pattern(regexp="0|1") String allow_partial,
      @Pattern(regexp="0|1") String return_coupon, String eligible_venues, String eligible_grades,
      String venue_credit) {}
  public record Price(@NotBlank String before, @NotBlank String price, @NotBlank String reason,
      @NotNull @PositiveOrZero Integer revision) {}
  public record Status(@NotNull @Min(0) @Max(1) Integer active, @NotNull @PositiveOrZero Integer revision) {}

  @GetMapping("/packs")
  public DirectoryFilter.Page packs(@AuthenticationPrincipal Actor actor,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.packs(actor, new DirectoryFilter(cursor, limit, q));
  }

  @GetMapping
  public DirectoryFilter.Page list(@AuthenticationPrincipal Actor actor,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    return reader.list(actor, new DirectoryFilter(cursor, limit, q));
  }

  @PostMapping("")
  public Result create(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Product body) {
    return writes.send(actor, key, "product", body, null, null);
  }

  @PostMapping("/{id}/price")
  public Result price(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Price body) {
    return writes.send(actor, key, "price", body, id, null);
  }

  @PostMapping("/{id}/status")
  public Result changeStatus(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Status body) {
    return writes.send(actor, key, "toggle", body, id, "product");
  }
}
