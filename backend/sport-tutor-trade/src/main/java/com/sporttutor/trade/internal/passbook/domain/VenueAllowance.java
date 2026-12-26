package com.sporttutor.trade.internal.passbook.domain;

import static com.sporttutor.core.Fault.check;

import java.math.BigDecimal;
import java.util.Arrays;

/** Apply the limits recorded at issue time, with no cash value for unused venue credit. */
public record VenueAllowance(String venues, String grades, boolean free, BigDecimal credit) {
  public BigDecimal fee(String venue, String grade, BigDecimal amount) {
    check(venues.isEmpty() || Arrays.asList(venues.split(",")).contains(venue), "该场地不在课时包范围");
    check(grades.isEmpty() || Arrays.asList(grades.split(",")).contains(grade), "该教练等级不适用此卡");
    return free ? BigDecimal.ZERO : amount.subtract(credit).max(BigDecimal.ZERO);
  }
}
