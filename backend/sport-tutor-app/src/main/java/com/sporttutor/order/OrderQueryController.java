package com.sporttutor.order;

import com.sporttutor.core.Actor;
import com.sporttutor.trade.api.OrderQueries;
import com.sporttutor.trade.api.OrderQueries.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OrderQueryController {
  private final OrderQueries queries;

  public OrderQueryController(OrderQueries queries) {
    this.queries = queries;
  }

  public record Search(@Positive Long before, @Min(1) @Max(100) Integer limit,
      @Size(max = 40) String code, @Size(max = 40) String student, @Size(max = 20) String state,
      @Size(max = 10) String from, @Size(max = 10) String to, @Positive Long orderId) {
    // Strict ISO parsing rejects impossible dates instead of normalising to month-end.
    private static LocalDate date(String text) {
      return text == null ? null : LocalDate.parse(text);
    }

    Filter filter() {
      return new Filter(before, limit == null ? 20 : limit, code, student, state, date(from), date(to), orderId);
    }
  }

  @GetMapping("/orders")
  public Page<OrderRow> orders(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search) {
    return queries.orders(actor, search.filter());
  }

  @GetMapping("/refunds")
  public Page<RefundRow> refunds(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search search) {
    return queries.refunds(actor, search.filter());
  }

  @GetMapping("/orders/{id}")
  public Detail detail(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
    return queries.detail(actor, id);
  }
}
