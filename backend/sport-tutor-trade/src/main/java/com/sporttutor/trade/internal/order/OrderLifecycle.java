package com.sporttutor.trade.internal.order;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.trade.Benefits;
import com.sporttutor.core.*;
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
  private final PassLedger passes;
  private final BookingInventory schedule;
  private final OrderRepository orders;

  public OrderLifecycle(Store db, BookingInventory schedule, OrderRepository orders, PassLedger passes) {
    this.db = db;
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

  public void joinGroup(long id) {
    var s =
        db.one(
            "select s.* from booking_slot s join booking_entry b on b.slot=s.id where"
                + " b.order_id=? for update",
            id);
    check(!s.s("status").equals("VOID"), "拼课已取消");
    db.run("update booking_entry set state='WAIT' where order_id=?", id);
    if (s.s("status").equals("FORMED")
        || db.count("select count(*) from booking_entry where slot=? and state='WAIT'", s.id())
            >= s.i("minimum")) {
      db.run("update booking_slot set status='FORMED' where id=?", s.id());
      db.run("update booking_entry set state='BOOKED' where slot=? and state='WAIT'", s.id());
    }
  }

  public void cancel(Actor a, long id) {
    a.require("ADMIN", "STUDENT");
    var o = lock(id);
    allow(a.is("ADMIN") || o.id("buyer") == a.uid());
    check(o.s("state").equals("PENDING"), "仅待支付订单可关闭");
    release(o, false);
  }

  public void release(Fields o, boolean refund) {
    for (var row : db.rows("select * from booking_entry where order_id=? for update", o.id())) {
      var b = new Fields(row);
      check(Set.of("HOLD", "BOOKED", "WAIT", "PAUSED").contains(b.s("state")), "已开始履约");
      if (b.ref("pass_id") != null) {
        passes.release(b.id("pass_id"), o.id());
      }
    }
    db.run("update booking_entry set state='CANCEL' where order_id=?", o.id());
    for (var row : db.rows("select distinct slot from booking_entry where order_id=?", o.id()))
      schedule.promote(new Fields(row).id("slot"));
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
