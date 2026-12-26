package com.sporttutor.order;

import static com.sporttutor.core.Fault.valid;
import com.sporttutor.CommandExecutor;
import com.sporttutor.trade.api.TradeFacade;
import com.sporttutor.core.*;
import com.sporttutor.trade.api.Checkout;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OrderCommandController {
  private final Checkout checkout;
  private final CommandExecutor executor;
  private final TradeFacade trade;

  public OrderCommandController(Checkout checkout, CommandExecutor executor, TradeFacade trade) {
    this.checkout = checkout;
    this.executor = executor;
    this.trade = trade;
  }

  public record Result(String id) {}

  public record OrderInput(@NotNull @Positive Long child, @NotNull @Positive Long product,
      @Positive Long slot, @Positive Long pass_id, @Positive Long coupon, @Positive Long offer_id,
      @Size(max = 12) String expected) {
    Checkout.Selection selection() {
      return new Checkout.Selection(child, product, slot, pass_id, coupon, offer_id);
    }

    Fields command() {
      valid(expected != null, "请先核对报价");
      var values = new TreeMap<String, Object>();
      values.put("child", child.toString());
      values.put("product", product.toString());
      values.put("expected", expected);
      if (slot != null) values.put("slot", slot.toString());
      if (pass_id != null) values.put("pass_id", pass_id.toString());
      if (coupon != null) values.put("coupon", coupon.toString());
      if (offer_id != null) values.put("offer_id", offer_id.toString());
      return new Fields(values);
    }
  }

  @PostMapping("/orders/quotes")
  public Checkout.Quote quote(@AuthenticationPrincipal Actor actor, @Valid @RequestBody OrderInput request) {
    return checkout.quote(actor, request.selection());
  }

  @PostMapping("/orders")
  public Result create(@AuthenticationPrincipal Actor actor, @RequestHeader("Idempotency-Key") String key,
                       @Valid @RequestBody OrderInput request) {
    return execute(actor, key, "order", request.command());
  }

  private Result execute(Actor actor, String key, String op, Fields fields) {
    return new Result(executor.execute(actor, op, fields, key, () -> trade.apply(actor, op, fields)));
  }

  public record Receipt(@NotBlank @Size(max = 12) String amount,
                        @NotBlank @Size(max = 150) String proof,
                        @NotBlank @Pattern(regexp = "CASH|QR|TRANSFER") String method) {}
  public record Reason(@NotBlank @Size(max = 170) String reason) {}
  public record Scenario(@NotBlank @Pattern(regexp = "DELAY|LOST|FAIL|CANCEL|MISMATCH") String scenario) {}
  public record Review(@NotNull Boolean approve, @Size(max = 170) String reason) {}
  public record ReturnUnits(@Positive Integer units) {}
  public record Refund(@Positive Integer units, @NotBlank @Size(max = 180) String reason,
                       @NotBlank @Size(max = 12) String expected) {}

  // Only the path supplies an ID. Never merge arbitrary request properties into the command.
  private Fields fields(long id, Object... values) {
    valid(id > 0, "编号无效");
    var map = new TreeMap<String, Object>();
    map.put("id", Long.toString(id));
    for (int i = 0; i < values.length; i += 2) {
      if (values[i + 1] != null) map.put((String) values[i], values[i + 1].toString());
    }
    return new Fields(map);
  }

  @PostMapping("/orders/{id}/refund-preview")
  public TradeFacade.RefundQuote preview(@AuthenticationPrincipal Actor actor, @PathVariable long id,
                                         @Valid @RequestBody ReturnUnits body) {
    return trade.preview(actor, fields(id, "units", body.units()));
  }

  @PostMapping("/orders/{id}/payments")
  public Result pay(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key) {
    return execute(actor, key, "pay", fields(id));
  }

  @PostMapping("/orders/{id}/cancel")
  public Result cancel(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key) {
    return execute(actor, key, "cancel", fields(id));
  }

  @PostMapping("/orders/{id}/simulations")
  public Result simulate(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Scenario body) {
    return execute(actor, key, "simulate", fields(id, "scenario", body.scenario()));
  }

  @PostMapping("/orders/{id}/receipts")
  public Result offline(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Receipt body) {
    return execute(actor, key, "offline", fields(id, "amount", body.amount(), "proof", body.proof(), "method", body.method()));
  }

  @PostMapping("/orders/{id}/receipts/approve")
  public Result approveOffline(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key) {
    return execute(actor, key, "approveOffline", fields(id));
  }

  @PostMapping("/orders/{id}/receipts/reject")
  public Result rejectOffline(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Reason body) {
    return execute(actor, key, "rejectOffline", fields(id, "reason", body.reason()));
  }

  @PostMapping("/orders/{id}/receipts/resolve")
  public Result clearReceipt(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Reason body) {
    return execute(actor, key, "clearReceipt", fields(id, "reason", body.reason()));
  }

  @PostMapping("/orders/{id}/refunds")
  public Result refund(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Refund body) {
    return execute(actor, key, "refund", fields(id, "units", body.units(), "expected", body.expected(), "reason", body.reason()));
  }

  @PostMapping("/refunds/{id}/decision")
  public Result decide(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Review body) {
    return execute(actor, key, "decide", fields(id, "approve", body.approve(), "reason", body.reason()));
  }

  @PostMapping("/refunds/{id}/payout")
  public Result payout(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Receipt body) {
    return execute(actor, key, "payout", fields(id, "amount", body.amount(), "proof", body.proof(), "method", body.method()));
  }

  @PostMapping("/refunds/{id}/verify")
  public Result verifyRefund(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key) {
    return execute(actor, key, "verifyRefund", fields(id));
  }

  @PostMapping("/refunds/{id}/withdraw")
  public Result withdrawRefund(@AuthenticationPrincipal Actor actor, @PathVariable long id,
      @RequestHeader("Idempotency-Key") String key) {
    return execute(actor, key, "withdrawRefund", fields(id));
  }
}
