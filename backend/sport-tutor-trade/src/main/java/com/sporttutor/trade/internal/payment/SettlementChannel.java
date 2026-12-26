package com.sporttutor.trade.internal.payment;

import java.math.BigDecimal;

/** Local settlement journal only. Remote network calls cannot run under an order row lock. */
public interface SettlementChannel {
  long capture(long order, BigDecimal total, String scenario);
  void post(long order, String reference, BigDecimal amount, String scenario);
}
