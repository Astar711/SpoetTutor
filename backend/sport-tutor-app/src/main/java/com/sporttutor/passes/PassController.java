package com.sporttutor.passes;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.CommandExecutor;
import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;
import com.sporttutor.trade.api.PassExtensions;
import com.sporttutor.trade.api.PassQueries;
import com.sporttutor.trade.api.PassQueries.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/passes")
public class PassController {
  private final PassQueries queries;
  private final PassExtensions extensions;
  private final CommandExecutor executor;

  public PassController(PassQueries queries, PassExtensions extensions, CommandExecutor executor) {
    this.queries = queries;
    this.extensions = extensions;
    this.executor = executor;
  }

  public record Search(@Positive Long cursor, @Min(1) @Max(100) Integer limit,
      @Size(max=80) String q, @Positive Long child, @Positive Long slot, Status state) {}
  public record Apply(@NotNull @Min(1) @Max(90) Integer days, @NotBlank @Size(max=170) String reason) {}
  public record Review(@NotBlank @Pattern(regexp="APPROVED|REJECTED") String decision,
      @NotBlank @Size(max=170) String reason) {}
  public record Result(String id) {}

  @GetMapping
  public Page<Card> list(@AuthenticationPrincipal Actor actor, @Valid @ModelAttribute Search s) {
    return queries.cards(actor, new Filter(s.cursor(), s.limit() == null ? 20 : s.limit(),
        s.q(), s.child(), s.slot(), s.state()));
  }

  @GetMapping("/{id}")
  public Card detail(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
    return queries.detail(actor, id);
  }

  @GetMapping("/{id}/journal")
  public Page<Entry> journal(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit) {
    return queries.journal(actor, id, cursor, limit);
  }

  @GetMapping("/extensions")
  public Page<Extension> applications(@AuthenticationPrincipal Actor actor,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) Decision state, @RequestParam(required=false) Long passId) {
    valid(passId == null || passId > 0, "卡号无效");
    return queries.extensions(actor, cursor, limit, state, passId);
  }

  @PostMapping("/{id}/extensions")
  public Result apply(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Apply input) {
    valid(id > 0, "卡号无效");
    var fields = new Fields(Map.of("id", Long.toString(id), "days", input.days().toString(),
        "reason", input.reason()));
    return new Result(executor.execute(actor, "extend", fields, key,
        () -> extensions.apply(actor, fields, false)));
  }

  @PostMapping("/extensions/{id}/decision")
  public Result decide(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Review input) {
    valid(id > 0, "申请编号无效");
    var fields = new Fields(Map.of("id", Long.toString(id), "decision", input.decision(),
        "reason", input.reason()));
    return new Result(executor.execute(actor, "extendDecision", fields, key,
        () -> extensions.apply(actor, fields, true)));
  }
}
