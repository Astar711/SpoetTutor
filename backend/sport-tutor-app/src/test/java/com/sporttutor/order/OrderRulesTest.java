package com.sporttutor.order;

import static com.sporttutor.trade.internal.order.domain.OrderState.*;
import static org.junit.jupiter.api.Assertions.*;
import com.sporttutor.core.Fault;
import com.sporttutor.trade.internal.order.domain.PricingPolicy;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class OrderRulesTest {
  private static BigDecimal money(String value) { return new BigDecimal(value); }

  @Test
  void earlyPriceBeforeThreshold() {
    var coupon = new PricingPolicy.Coupon(money("160"), money("10"), false);
    var quote = PricingPolicy.price(money("150"), money("30"), money("20"), coupon);
    assertEquals(0, quote.total().compareTo(money("150")));
    assertThrows(Fault.class, () -> PricingPolicy.price(money("150"), money("30"), money("21"), coupon));
  }

  @Test
  void couponCapAndRounding() {
    var fixed = new PricingPolicy.Coupon(money("0"), money("150"), false);
    var percent = new PricingPolicy.Coupon(money("0"), money("50"), true);
    assertEquals(0, PricingPolicy.price(money("1.01"), money("0"), money("0"), fixed).total().signum());
    assertEquals(money("0.50"), PricingPolicy.price(money("1.01"), money("0"), money("0"), percent).total());
  }

  @Test
  void terminalOrdersCannotBeReopened() {
    for (var terminal : java.util.List.of(CLOSED, REFUNDED, PARTIAL)) {
      for (var target : values()) assertThrows(Fault.class, () -> terminal.requireTransition(target));
    }
    assertThrows(Fault.class, () -> PENDING.requireTransition(REFUNDED));
    assertThrows(Fault.class, () -> PAID.requireTransition(CLOSED));
    REFUNDING.requireTransition(PAID);
    REVIEW.requireTransition(PENDING);
  }
}
