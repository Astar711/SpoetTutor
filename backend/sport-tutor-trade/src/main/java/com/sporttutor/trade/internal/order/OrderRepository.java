package com.sporttutor.trade.internal.order;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.Checkout.*;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Persistence of the order and the terms accepted at checkout. */
@Repository
public class OrderRepository {
  private final Store db;

  public OrderRepository(Store db) {
    this.db = db;
  }

  public Fields lock(long id) {
    return db.one("select * from trade_order where id=? for update", id);
  }

  public long create(Selection selection, long buyer, Fields child, Fields p,
                     LocalDateTime expires, Quote price, Fields owner) {
    long id =
        db.add(
            "insert into"
                + " trade_order(code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,coupon,promoter,promo_pct)"
                + " values(?,?,?,?,?,?,?,?,?,'PENDING',?,?,?,?)",
            UUID.randomUUID().toString(),
            buyer,
            child.id(),
            p.id(),
            p.s("name"),
            price.total(),
            price.discount(),
            price.fee(),
            p.i("cancel_hours"),
            expires,
            selection.coupon(),
            owner.ref("inviter"),
            owner.dec("pct"));
    db.run(
        "update trade_order set offer_id=?,early_discount=?,allow_partial=?,return_coupon=? where"
            + " id=?",
        selection.offer(),
        price.earlyDiscount(),
        p.i("allow_partial"),
        p.i("return_coupon"),
        id);
    return id;
  }
}
