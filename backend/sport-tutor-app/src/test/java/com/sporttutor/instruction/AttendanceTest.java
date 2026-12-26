package com.sporttutor.instruction;

import static com.sporttutor.teaching.internal.domain.Attendance.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.Fault;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class AttendanceTest {
  private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 10, 0);

  @Test
  void paidAndExactlyOnTime() {
    CHECK_IN.validate("PAID", "BOOKED", START, START.minusMinutes(15));
    FINISH.validate("PAID", "PRESENT", START, START);
    ABSENT.validate("PAID", "BOOKED", START, START);
    for (var action : values()) {
      var earliest = action == CHECK_IN ? START.minusMinutes(15) : START;
      assertThrows(Fault.class, () -> action.validate("PAID", action.from, START, earliest.minusNanos(1)));
      assertThrows(Fault.class, () -> action.validate("REFUND", action.from, START, START));
      assertThrows(Fault.class, () -> action.validate("PAID", action.to, START, START));
    }
    assertThrows(Fault.class, () -> FINISH.validate("PAID", "BOOKED", START, START));
    assertThrows(Fault.class, () -> ABSENT.validate("PAID", "PRESENT", START, START));
  }
}
