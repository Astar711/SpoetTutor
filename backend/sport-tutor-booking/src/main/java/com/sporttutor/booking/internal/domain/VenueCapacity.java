package com.sporttutor.booking.internal.domain;

import java.time.LocalDateTime;
import java.util.TreeMap;

/** Peak simultaneous capacity for half-open intervals. Merge coincident edges before counting. */
public final class VenueCapacity {
  private final TreeMap<LocalDateTime, Long> changes = new TreeMap<>();

  public void reserve(LocalDateTime start, LocalDateTime end, int seats) {
    if (seats < 1 || !start.isBefore(end)) throw new IllegalArgumentException("Invalid reservation");
    changes.merge(start, (long) seats, Long::sum);
    changes.merge(end, -(long) seats, Long::sum);
  }

  public long peak() {
    long current = 0, peak = 0;
    for (long delta : changes.values()) {
      current += delta;
      peak = Math.max(current, peak);
    }
    return peak;
  }
}
