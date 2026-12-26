package com.sporttutor.accounting;

import com.sporttutor.CommandExecutor;
import com.sporttutor.core.*;
import com.sporttutor.finance.api.FinanceCommands;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.TreeMap;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/finance")
public class FinanceCommandController {
  private final FinanceCommands finance;
  private final CommandExecutor executor;

  public FinanceCommandController(FinanceCommands finance, CommandExecutor executor) {
    this.finance = finance;
    this.executor = executor;
  }

  public record Result(String id) {}
  public record Issue(@NotNull @Positive Long coach, @NotBlank @Size(max = 7) String period,
      @PositiveOrZero Integer revision) {}
  public record Review(@NotNull @PositiveOrZero Integer revision, @Size(max = 150) String note) {}
  public record Payment(@NotNull @PositiveOrZero Integer revision, @NotBlank @Size(max = 150) String note) {}
  public record Adjustment(@NotNull @Positive Long coach, @NotBlank @Size(max = 7) String period,
      @NotBlank @Size(max = 11) String amount, @NotBlank @Size(max = 180) String memo,
      @Pattern(regexp = "0|1") String negative) {}
  public record Expense(@Positive Long campus, @NotBlank @Size(max = 7) String period,
      @NotBlank @Size(max = 11) String amount, @NotBlank @Size(max = 180) String memo,
      @Size(max = 10) String expense_day, @Size(max = 30) String category,
      @Size(max = 140) String proof) {}
  public record Reversal(@NotBlank @Size(max = 160) String reason) {}

  private Result execute(Actor actor, String key, String operation, Object... fields) {
    var values = new TreeMap<String, Object>();
    for (int i = 0; i < fields.length; i += 2) {
      if (fields[i + 1] != null) values.put((String) fields[i], fields[i + 1].toString());
    }
    var input = new Fields(values);
    return new Result(executor.execute(actor, operation, input, key,
        () -> finance.apply(actor, operation, input)));
  }

  @PostMapping("/bills")
  public Result issue(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Issue body) {
    return execute(actor, key, "bill", "coach", body.coach(), "period", body.period(),
        "revision", body.revision());
  }

  @PostMapping("/bills/{id}/review")
  public Result review(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Review body) {
    Fault.valid(id > 0, "账单编号无效");
    return execute(actor, key, "confirmBill", "id", id, "revision", body.revision(), "note", body.note());
  }

  @PostMapping("/bills/{id}/payment")
  public Result pay(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Payment body) {
    Fault.valid(id > 0, "账单编号无效");
    return execute(actor, key, "payBill", "id", id, "revision", body.revision(), "note", body.note());
  }

  @PostMapping("/adjustments")
  public Result adjust(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Adjustment body) {
    return execute(actor, key, "adjust", "coach", body.coach(), "period", body.period(),
        "amount", body.amount(), "memo", body.memo(), "negative", body.negative());
  }

  @PostMapping("/expenses")
  public Result expense(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Expense body) {
    return execute(actor, key, "expense", "campus", body.campus(), "period", body.period(),
        "amount", body.amount(), "memo", body.memo(), "expense_day", body.expense_day(),
        "category", body.category(), "proof", body.proof());
  }

  @PostMapping("/expenses/{id}/reversal")
  public Result reverse(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
      @PathVariable long id, @Valid @RequestBody Reversal body) {
    Fault.valid(id > 0, "支出编号无效");
    return execute(actor, key, "reverseExpense", "id", id, "reason", body.reason());
  }
}
