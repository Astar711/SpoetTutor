package com.sporttutor.calendar;

import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.booking.internal.domain.VenueCapacity;
import com.sporttutor.booking.internal.domain.BusyCalendar;
import java.time.LocalDateTime;
import java.util.Random;
import org.junit.jupiter.api.Test;

class VenueCapacityTest {
  private final LocalDateTime start = LocalDateTime.of(2030,1,1,9,0);

  @Test
  void prefixMaximumRetainsLongOverlapsAndAllowsAdjacentSlots() {
    var c = new BusyCalendar();
    c.addInOrder(start,start.plusHours(2));
    c.addInOrder(start.plusMinutes(30),start.plusMinutes(45));
    assertTrue(c.overlaps(start.plusHours(1),start.plusHours(3)));
    assertFalse(c.overlaps(start.plusHours(2),start.plusHours(3)));
    assertFalse(c.overlaps(start.minusHours(1),start));
    assertThrows(IllegalArgumentException.class, () -> c.addInOrder(start,start.plusHours(1)));
  }

  @Test
  void touchingIntervalsCanShareTheSameSeats() {
    var v = new VenueCapacity();
    v.reserve(start.plusHours(1),start.plusHours(2),8);
    v.reserve(start,start.plusHours(1),6);
    v.reserve(start,start.plusHours(2),2);
    assertEquals(10, v.peak());
  }

  @Test
  void invalidInputAndOverflow() {
    var v = new VenueCapacity();
    assertThrows(IllegalArgumentException.class, () -> v.reserve(start,start,1));
    assertThrows(IllegalArgumentException.class, () -> v.reserve(start,start.plusHours(1),0));
    v.reserve(start,start.plusHours(1),Integer.MAX_VALUE);
    v.reserve(start,start.plusMinutes(1),1);
    assertEquals(2147483648L, v.peak());
  }

  @Test
  void sweepMatchesDiscreteOracleAcrossOverlappingSchedules() {
    var random = new Random(180018);
    for (int run = 0; run < 500; run++) {
      var v = new VenueCapacity();
      int[] byMinute = new int[180];
      for (int i=0; i<45; i++) {
        int from = random.nextInt(150);
        int to = from + 1 + random.nextInt(30);
        int seats = 1 + random.nextInt(20);
        v.reserve(start.plusMinutes(from),start.plusMinutes(to),seats);
        for (int m=from; m<to; m++) byMinute[m] += seats;
      }
      assertEquals(java.util.Arrays.stream(byMinute).max().orElseThrow(), v.peak());
    }
  }
}
