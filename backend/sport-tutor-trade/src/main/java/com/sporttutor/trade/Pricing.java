package com.sporttutor.trade;

import static com.sporttutor.core.Fault.*;

import java.math.*;

public final class Pricing {
  private Pricing() {}

  public static BigDecimal portion(BigDecimal paid, int count, int units) {
    check(units > 0 && count >= 0 && count <= units, "退次无效");
    return paid.multiply(BigDecimal.valueOf(count))
        .divide(BigDecimal.valueOf(units), 2, RoundingMode.HALF_UP);
  }

  public static BigDecimal refund(BigDecimal paid, int returned, int count, int units) {
    // Difference of cumulative allocations keeps the last cent on the original receipt.
    return portion(paid, returned + count, units).subtract(portion(paid, returned, units));
  }
}
