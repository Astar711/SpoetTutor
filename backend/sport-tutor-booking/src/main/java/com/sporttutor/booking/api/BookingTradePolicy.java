package com.sporttutor.booking.api;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Map;

/** Transactional checks for changing an existing reservation. Never reserves a new pass unit. */
public interface BookingTradePolicy {
  record PaidOrder(long child, long product, long buyer, int cancelHours) {}
  record PassUse(long pass, long child) {}

  /** Call after locking learners and before locking slots. Locks last until command completion. */
  Map<Long, PaidOrder> lockPaid(Collection<Long> orderIds);

  /** Call with the affected learners locked. An expiry equal to the new start is insufficient. */
  void requireCoverage(Collection<PassUse> uses, LocalDateTime starts);

  /** Check the terms captured at issuance against a replacement coach's current grade. */
  void requireSubstitute(Collection<Long> passIds, String grade);
}
