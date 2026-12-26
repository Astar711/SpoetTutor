package com.sporttutor.trade.api;

import com.sporttutor.core.*;
import java.math.BigDecimal;

/** The command and recovery surface exposed to the application module. */
public interface TradeFacade {
  record RefundQuote(BigDecimal amount, int units, int attended) {}
  RefundQuote preview(Actor actor, Fields input);
  long apply(Actor actor, String operation, Fields input);
  void recoverPayment(long receipt);
  void expire(long order);
  void disband(long slot);
}
