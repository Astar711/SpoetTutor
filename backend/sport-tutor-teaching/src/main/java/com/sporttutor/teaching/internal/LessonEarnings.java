package com.sporttutor.teaching.internal;

import com.sporttutor.core.*;
import com.sporttutor.finance.api.EarningsLedger;
import com.sporttutor.trade.api.OrderLedger;
import java.math.BigDecimal;
import java.time.YearMonth;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class LessonEarnings {
  private final EarningsLedger ledger;
  private final OrderLedger orders;

  public LessonEarnings(EarningsLedger ledger, OrderLedger orders) {
    this.ledger = ledger;
    this.orders = orders;
  }

  public void post(Fields slot, long entry, BigDecimal served, Fields order, Long origin, YearMonth period) {
    ledger.lesson(new EarningsLedger.Lesson(slot.id("coach"), slot.id("campus"), slot.id(), entry,
        slot.s("mode"), slot.dec("rate_coach"), served, period));
    if (origin != null) promote(orders.lock(origin), period);
    promote(order, period);
  }

  private void promote(Fields order, YearMonth period) {
    if (order.ref("promoter") != null)
      ledger.commission(order.id("promoter"), order.id(), order.dec("total").subtract(order.dec("refunded")),
          order.dec("promo_pct"), period);
  }
}
