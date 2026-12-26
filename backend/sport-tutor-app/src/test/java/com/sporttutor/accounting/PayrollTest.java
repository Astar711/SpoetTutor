package com.sporttutor.accounting;

import static com.sporttutor.finance.internal.domain.BillState.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.Fault;
import com.sporttutor.finance.internal.domain.BillState;
import com.sporttutor.finance.internal.domain.Earning;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PayrollTest {
  @Test
  void allTransitionsAreGuarded() {
    assertEquals(DISPUTED, OPEN.review(true));
    assertEquals(CONFIRMED, OPEN.review(false));
    assertEquals(OPEN, DISPUTED.reissue());
    assertEquals(PAID, CONFIRMED.pay());
    for (var state : BillState.values()) {
      if (state != DISPUTED) assertThrows(Fault.class, state::reissue);
      if (state != OPEN) assertThrows(Fault.class, () -> state.review(false));
      if (state != CONFIRMED) assertThrows(Fault.class, state::pay);
    }
  }

  @Test
  void strictMonthAndSignedAdjustments() {
    for (var value : new String[]{"2026-13", "2026-1", "2026-00", "0000-01", "2026-01x"})
      assertThrows(Fault.class, () -> period(value));
    assertEquals("2026-01", period("2026-01").toString());
    assertEquals(new BigDecimal("3999.99"), total(new BigDecimal("4000"), new BigDecimal("-0.01")));
    assertThrows(Fault.class, () -> total(new BigDecimal("999999999999.99"), BigDecimal.ONE));
  }

  @Test
  void lineIdentityAndRounding() {
    var rate = new BigDecimal("50.00");
    var served = new BigDecimal("0.01");
    assertEquals(new Earning("LESSON-7", rate), Earning.lesson(7, 8, "LESSON", rate, served));
    assertEquals(new Earning("ENTRY-8", rate), Earning.lesson(7, 8, "PERSON", rate, served));
    assertEquals(new Earning("ENTRY-8", served), Earning.lesson(7, 8, "PERCENT", rate, served));
    assertThrows(Fault.class, () -> Earning.lesson(7, 8, "UNKNOWN", rate, served));
  }
}
