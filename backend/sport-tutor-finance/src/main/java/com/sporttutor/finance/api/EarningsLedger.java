package com.sporttutor.finance.api;

import java.math.BigDecimal;
import java.time.YearMonth;

/** The caller holds the originating order lock. All postings join that transaction. */
public interface EarningsLedger {
  record Lesson(long coach, long campus, long slot, long entry, String mode, BigDecimal rate,
      BigDecimal served, YearMonth period) {}

  void lesson(Lesson lesson);
  void commission(long coach, long order, BigDecimal net, BigDecimal rate, YearMonth period);
  void refund(long coach, long order, long refund, BigDecimal netAfterRefund, BigDecimal rate);
}
