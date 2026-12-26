package com.sporttutor.trade.api;

import com.sporttutor.core.*;
import java.math.BigDecimal;

/** The same request drives preview and transactional checkout. */
public interface Checkout {
  record Selection(long child, long product, Long slot, Long pass, Long coupon, Long offer) {
    public static Selection from(Fields f) {
      return new Selection(f.id("child"), f.id("product"), f.ref("slot"), f.ref("pass_id"),
          f.ref("coupon"), f.ref("offer_id"));
    }
  }

  record Quote(BigDecimal lesson, BigDecimal fee, BigDecimal earlyDiscount,
               BigDecimal discount, BigDecimal total) {}

  Quote quote(Actor actor, Selection selection);
  long create(Actor actor, Selection selection, BigDecimal expected);
}
