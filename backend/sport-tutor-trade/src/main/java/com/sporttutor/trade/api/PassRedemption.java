package com.sporttutor.trade.api;

import java.math.BigDecimal;

/** Fulfilment joins the transaction that has locked and validated the booking. */
public interface PassRedemption {
  record Receipt(long origin, BigDecimal value) {}

  Receipt redeem(long passId, long lessonOrder);
}
