package com.sporttutor.finance.internal.domain;

import static java.math.RoundingMode.HALF_UP;

import com.sporttutor.core.Fault;
import java.math.BigDecimal;

public record Earning(String source, BigDecimal amount) {
  public static Earning lesson(long slot, long entry, String mode, BigDecimal rate, BigDecimal value) {
    return switch (mode) {
      case "LESSON" -> new Earning("LESSON-" + slot, rate);
      case "PERSON" -> new Earning("ENTRY-" + entry, rate);
      case "PERCENT" -> new Earning("ENTRY-" + entry, percentage(value, rate));
      default -> throw new Fault(409, "请核对课次计薪方式");
    };
  }

  public static BigDecimal percentage(BigDecimal base, BigDecimal rate) {
    return base.multiply(rate).movePointLeft(2).setScale(2, HALF_UP);
  }
}
