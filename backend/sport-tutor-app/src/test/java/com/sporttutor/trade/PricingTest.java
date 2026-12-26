package com.sporttutor.trade;

import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.*;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PricingTest {
  @Test
  void onlyUnfrozenUnitsRefundable() {
    int available = 10 - 3 - 2;
    assertEquals(
        new BigDecimal("650.00"), Pricing.refund(new BigDecimal("1300.00"), 0, available, 10));
  }

  @Test
  void everyCentHasOneOwner() {
    for (int count = 1; count <= 100; count++) {
      var paid = new BigDecimal("100.01");
      var sum = BigDecimal.ZERO;
      for (int i = 0; i < count; i++) sum = sum.add(Pricing.refund(paid, i, 1, count));
      assertEquals(paid, sum);
    }
  }

  @Test
  void overRefundRejected() {
    assertThrows(Fault.class, () -> Pricing.refund(BigDecimal.TEN, 8, 3, 10));
  }

  @Test
  void moneySyntaxRejectsNegativeAndExcessPrecision() {
    for (String raw : new String[] {"-1", "1e5", "3.456", "NaN", "123456789"})
      assertThrows(Fault.class, () -> new Fields(Map.of("price", raw)).money("price"));
  }

  @Test
  void missingCampusFailsClosed() {
    assertThrows(Fault.class, () -> new Actor(1, "CAMPUS", null).scope(3));
  }

  @Test
  void bandsCompareDecimalsInTheCorrectDirection() {
    String lower = "230=100,260=80,300=60";
    assertEquals(
        new BigDecimal("80"),
        com.sporttutor.teaching.Grading.points(lower, true, new BigDecimal("260.00")));
    assertNull(com.sporttutor.teaching.Grading.points(lower, true, new BigDecimal("310")));
    assertEquals(
        new BigDecimal("75"),
        com.sporttutor.teaching.Grading.points(
            "180=60,210=75,240=90", false, new BigDecimal("212")));
    assertThrows(
        Fault.class,
        () -> com.sporttutor.teaching.Grading.points("1=30,1.00=50", false, BigDecimal.ONE));
  }

  @Test
  void consumedFromBackAndRefundedFromFront() {
    for (int n = 1; n <= 100; n++) {
      for (int used = 0; used <= n; used++) {
        var amount = new BigDecimal("219.99");
        var consumed = Pricing.refund(amount, n - used, used, n);
        var refunded = Pricing.refund(amount, 0, n - used, n);
        assertEquals(amount, consumed.add(refunded));
      }
    }
  }

  @Test
  void campusManagerCannotCrossBoundary() {
    var manager = new Actor(1, "CAMPUS", 2L);
    assertDoesNotThrow(() -> manager.scope(2));
    assertThrows(Fault.class, () -> manager.scope(1));
    assertThrows(Fault.class, () -> manager.require("ADMIN"));
  }
}
