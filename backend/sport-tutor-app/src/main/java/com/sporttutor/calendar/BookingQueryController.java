package com.sporttutor.calendar;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.booking.api.BookingQueries;
import com.sporttutor.booking.api.BookingQueries.*;
import com.sporttutor.core.Actor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/booking")
public class BookingQueryController {
  private final BookingQueries queries;

  public BookingQueryController(BookingQueries queries) {
    this.queries = queries;
  }

  public record Search(@Size(max=52) String cursor, @Min(1) @Max(100) Integer limit,
      @Size(max=10) String from, @Size(max=10) String to, @Size(max=60) String q,
      @Size(max=12) String kind, @Size(max=12) String state, @Positive Long coach,
      @Positive Long campus, @Positive Long child, Window window) {
    private static LocalDate date(String text) {
      if (text == null) return null;
      var value = LocalDate.parse(text);
      valid(value.getYear() >= 1000 && value.getYear() < 9999, "超出日期范围");
      return value;
    }

    Filter filter() {
      return new Filter(cursor, limit == null ? 20 : limit, date(from), date(to), q, kind,
          state, coach, campus, child, window == null ? Window.ALL : window);
    }
  }

  @GetMapping("/slots")
  public Page<Slot> slots(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search,
      @RequestParam(defaultValue="false") boolean classesOnly) {
    return queries.slots(actor, search.filter(), classesOnly);
  }

  @GetMapping("/entries/{id}/alternatives")
  public Page<Slot> alternatives(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @Valid @ModelAttribute Search search) {
    return queries.alternatives(actor, id, search.filter());
  }

  @GetMapping("/entries")
  public Page<Entry> entries(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search) {
    return queries.entries(actor, search.filter());
  }

  @GetMapping("/watches/{id}/slot")
  public Slot offered(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
    return queries.offered(actor,id);
  }

  @GetMapping("/watches")
  public Page<Watch> watches(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search) {
    return queries.watches(actor, search.filter());
  }

  @GetMapping("/shifts")
  public Page<Shift> shifts(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search) {
    return queries.shifts(actor, search.filter());
  }

  @GetMapping("/blocks")
  public Page<Block> blocks(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search) {
    return queries.blocks(actor, search.filter());
  }
}
