package com.sporttutor.passes;

import static com.sporttutor.trade.internal.passbook.domain.PassBalance.Action.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.Fault;
import com.sporttutor.trade.internal.passbook.domain.PassBalance;
import com.sporttutor.trade.internal.passbook.domain.PassBalance.Action;
import org.junit.jupiter.api.Test;

class PassBalanceTest {
  @Test
  void aFrozenUnitCannotAlsoBeRefunded() {
    var initial = new PassBalance(1, 0, 0, 0, 0);
    var frozen = initial.apply(FREEZE, 1);
    assertThrows(Fault.class, () -> frozen.apply(RESERVE, 1));
    assertEquals(initial, frozen.apply(UNFREEZE, 1));
    assertEquals(new PassBalance(1, 0, 1, 0, 0), frozen.apply(USE, 1));
    assertThrows(Fault.class, () -> initial.apply(USE, 1));
    assertThrows(Fault.class, () -> initial.apply(UNFREEZE, 1));
  }

  @Test
  void refundMustMatchTheExactReservation() {
    var card = new PassBalance(10, 2, 3, 1, 0);
    var pending = card.apply(RESERVE, 3);
    assertEquals(1, pending.available());
    assertThrows(Fault.class, () -> pending.apply(RESERVE, 1));
    assertThrows(Fault.class, () -> pending.apply(RETURN, 2));
    assertThrows(Fault.class, () -> pending.apply(RESTORE, 4));
    assertEquals(card, pending.apply(RESTORE, 3));
    assertEquals(new PassBalance(10, 1, 4, 4, 0), pending.apply(USE, 1).apply(RETURN, 3));
  }

  @Test
  void rejectNonpositiveChangesAndArithmeticOverflow() {
    var full = new PassBalance(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 0, 0);
    for (var action : Action.values()) assertThrows(Fault.class, () -> full.apply(action, 0));
    assertThrows(Fault.class, () -> full.apply(FREEZE, 1));
    assertThrows(Fault.class, () -> new PassBalance(Integer.MAX_VALUE, Integer.MAX_VALUE, 1, 0, 0));
  }

  @Test
  void everyValidSmallBalanceConservesUnitsAndSupportsReversal() {
    for (int frozen = 0; frozen <= 8; frozen++)
      for (int used = 0; used <= 8 - frozen; used++)
        for (int returned = 0; returned <= 8 - frozen - used; returned++) {
          var b = new PassBalance(8, frozen, used, returned, 0);
          if (frozen > 0) assertEquals(b.available(), b.apply(USE, 1).available());
          if (b.available() > 0) assertEquals(b, b.apply(FREEZE, 1).apply(UNFREEZE, 1));
          for (int n = 1; n <= b.available(); n++) {
            var pending = b.apply(RESERVE, n);
            assertEquals(b, pending.apply(RESTORE, n));
            assertEquals(b.available() - n, pending.apply(RETURN, n).available());
          }
        }
  }
}
