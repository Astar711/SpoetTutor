package com.sporttutor.booking.api;

import com.sporttutor.core.Fields;
import java.util.List;

/** Checkout-facing reservation operations. Write calls participate in the caller transaction. */
public interface BookingInventory {
  /** With reserve=true, lock the series and consume eligible offers before hold(). */
  List<Fields> series(long product, long series, long child, boolean reserve);

  /** Requires a successful reserving series check in this transaction. */
  void hold(long slot, long child, long order, Long pass);

  /** Reconsider the head of the queue after a seat release or offer timeout. */
  void promote(long slot);
}
