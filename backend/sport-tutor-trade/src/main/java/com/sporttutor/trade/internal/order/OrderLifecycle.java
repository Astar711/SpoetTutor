package com.sporttutor.trade.internal.order;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.trade.Benefits;
import com.sporttutor.core.*;
import com.sporttutor.booking.api.ReservationLifecycle;
import com.sporttutor.trade.internal.passbook.PassLedger;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import com.sporttutor.booking.api.BookingInventory;
import com.sporttutor.trade.api.OrderLedger;
import com.sporttutor.trade.internal.order.domain.OrderState;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class OrderLifecycle implements OrderLedger {
  private final Store db;
  private final ReservationLifecycle reservations;
  private final PassLedger passes;
  private final BookingInventory schedule;
  private final OrderRepository orders;

  public OrderLifecycle(Store db, ReservationLifecycle reservations, BookingInventory schedule, OrderRepository orders, PassLedger passes) {
    this.db = db;
    this.reservations = reservations;
    this.passes = passes;
    this.schedule = schedule;
    this.orders = orders;
  }

  public Fields lock(long order) {
    return orders.lock(order);
  }

  public void transition(Fields order, OrderState target) {
    var source = OrderState.valueOf(order.s("state"));
    source.requireTransition(target);
    check(db.run("update trade_order set state=? where id=? and state=?",
        target.name(), order.id(), source.name()) == 1, "订单状态已变化");
  }

  public void cancel(Actor a, long id) {
    a.require("ADMIN", "STUDENT");
    var o = lock(id);
    allow(a.is("ADMIN") || o.id("buyer") == a.uid());
    check(o.s("state").equals("PENDING"), "仅待支付订单可关闭");
    release(o, false);
  }

  public void release(Fields o, boolean refund) {
    var released = reservations.release(o.id());
    for (var entry : released)
      if (entry.passId() != null) passes.release(entry.passId(), o.id());
    released.stream().map(ReservationLifecycle.Released::slot).distinct().sorted().forEach(schedule::promote);
    if (o.s("state").equals("REVIEW"))
      db.run("update trade_order set needs_check=1 where id=?", o.id());
    new Benefits(db).release(o);
    if (!refund || o.yes("return_coupon"))
      db.run("update marketing_coupon set state='READY' where id=?", o.ref("coupon"));
    transition(o, refund ? OrderState.REFUNDED : OrderState.CLOSED);
    db.notifyUser(o.id("buyer"), o.s("title") + (refund ? " · 已退订" : " · 已关闭，名额已释放"));
  }

  public void expire(long id) {
    var o = lock(id);
    if (List.of("PENDING", "REVIEW").contains(o.s("state"))
        && !o.time("expires").isAfter(LocalDateTime.now())) release(o, false);
  }

}
