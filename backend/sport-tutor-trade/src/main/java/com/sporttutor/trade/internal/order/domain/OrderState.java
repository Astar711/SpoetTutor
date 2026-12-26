package com.sporttutor.trade.internal.order.domain;

import static com.sporttutor.core.Fault.check;

/** Transitions are checked against the locked row. Partial card refunds keep the order usable. */
public enum OrderState {
  PENDING, REVIEW, PAID, REFUNDING, PARTIAL, REFUNDED, CLOSED;

  public void requireTransition(OrderState target) {
    boolean allowed = switch (this) {
      case PENDING -> target == REVIEW || target == PAID || target == CLOSED;
      case REVIEW -> target == PENDING || target == PAID || target == CLOSED;
      case PAID -> target == REFUNDING;
      case REFUNDING -> target == PAID || target == PARTIAL || target == REFUNDED;
      default -> false;
    };
    check(allowed, "订单状态已变化");
  }
}
