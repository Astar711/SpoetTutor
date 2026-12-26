package com.sporttutor.booking.api;

import java.math.BigDecimal;
import java.util.List;

/** Mutations join the application transaction. The caller locks the order before the lesson. */
public interface ReservationLifecycle {
  record Released(long slot, Long passId) {}
  enum Outcome { DONE, ABSENT }

  void confirm(long order);
  void joinGroup(long order);
  void pauseGroup(long order);
  void resumeGroup(long order);
  List<Released> release(long order);
  void cancelRemaining(long order);
  List<Long> groupOrders(long slot);
  boolean voidExpiredGroup(long slot, List<Long> lockedOrders);
  void correctAttendance(long entry, int revision, boolean undo, String feedback);
  void checkIn(long entry);
  void complete(long entry, Outcome outcome, String feedback, BigDecimal amount);
}
