package com.sporttutor.trade.api;

import com.sporttutor.core.Fields;

/** Teaching must join the existing transaction when fulfilling a paid order. */
public interface OrderLedger {
  Fields lock(long order);
}
