package com.sporttutor.booking.internal.domain;

import java.time.LocalDateTime;
import java.util.NavigableMap;
import java.util.TreeMap;

/** Prefix maxima preserve nested intervals, even if historical records overlap. */
public final class BusyCalendar {
  private final NavigableMap<LocalDateTime, LocalDateTime> byStart = new TreeMap<>();

  public void addInOrder(LocalDateTime start, LocalDateTime end) {
    if (!start.isBefore(end) || (!byStart.isEmpty() && start.isBefore(byStart.lastKey()))) {
      throw new IllegalArgumentException("Invalid or unordered interval");
    }
    var previous = byStart.lastEntry();
    byStart.put(start, previous != null && previous.getValue().isAfter(end) ? previous.getValue() : end);
  }

  public boolean overlaps(LocalDateTime start, LocalDateTime end) {
    var previous = byStart.lowerEntry(end);
    return previous != null && previous.getValue().isAfter(start);
  }
}
