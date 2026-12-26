package com.sporttutor.accounting;

import com.sporttutor.core.Actor;
import com.sporttutor.finance.api.FinanceQueries;
import com.sporttutor.finance.api.FinanceQueries.*;
import java.util.Locale;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/finance")
public class FinanceQueryController {
  private final FinanceQueries finance;

  public FinanceQueryController(FinanceQueries finance) {
    this.finance = finance;
  }

  @GetMapping("/overview")
  public Overview overview(@AuthenticationPrincipal Actor actor) {
    return finance.overview(actor);
  }

  @GetMapping("/summary")
  public Summary summary(@AuthenticationPrincipal Actor actor) {
    return finance.summary(actor);
  }

  @GetMapping("/{collection}")
  public Page list(@AuthenticationPrincipal Actor actor, @PathVariable String collection,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
      @RequestParam(required = false) String period, @RequestParam(required = false) Long coach,
      @RequestParam(required = false) Status state, @RequestParam(required = false) String q) {
    return finance.list(actor, View.valueOf(collection.toUpperCase(Locale.ROOT)),
        new Filter(cursor, limit, period, coach, state, q));
  }

  @GetMapping("/bills/{id}")
  public Statement statement(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit) {
    return finance.statement(actor, id, cursor, limit);
  }

  @GetMapping("/bills/{id}/lines")
  public Page lines(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestParam(required = false) Integer revision, @RequestParam(required = false) String cursor,
      @RequestParam(defaultValue = "20") int limit) {
    return finance.lines(actor, id, revision, cursor, limit);
  }
}
