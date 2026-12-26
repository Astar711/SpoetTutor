package com.sporttutor.trade.internal.order.domain;

import static com.sporttutor.core.Fault.check;
import com.sporttutor.trade.Pricing;
import com.sporttutor.trade.api.Checkout.Quote;
import java.math.BigDecimal;

/** Apply the early price before the coupon threshold. Preserve two-decimal settlement. */
public final class PricingPolicy {
  private PricingPolicy() {}

  public record Coupon(BigDecimal threshold, BigDecimal value, boolean percentage) {}

  public static Quote price(BigDecimal teaching, BigDecimal venue, BigDecimal early, Coupon coupon) {
    var lesson = teaching.subtract(early);
    var subtotal = lesson.add(venue);
    check(lesson.signum() >= 0 && venue.signum() >= 0, "报价异常");
    var discount = BigDecimal.ZERO;
    if (coupon != null) {
      check(subtotal.compareTo(coupon.threshold()) >= 0, "优惠券条件不符");
      discount = coupon.percentage()
          ? Pricing.portion(subtotal, coupon.value().intValueExact(), 100)
          : coupon.value().min(subtotal);
    }
    return new Quote(lesson, venue, early, discount, subtotal.subtract(discount));
  }
}
