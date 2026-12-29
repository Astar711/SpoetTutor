package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.api.BookingTradePolicy;
import com.sporttutor.booking.api.BookingTradePolicy.PassUse;
import com.sporttutor.core.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Moves a single learner or changes makeup eligibility without changing the paid order. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class EntryChanges {
  private final Store db;
  private final SeatInventory inventory;
  private final BookingTradePolicy trade;

  public EntryChanges(Store db, SeatInventory inventory, BookingTradePolicy trade) {
    this.trade = trade;
    this.db = db;
    this.inventory = inventory;
  }

  public long change(Actor a, Fields f, String op) {
    a.require("ADMIN", "STUDENT");
    // Revalidate the source after taking locks. A competing move can change it while we wait.
    var source = db.one("select child,slot,order_id from booking_entry where id=?", f.id());
    db.child(a, source.id("child"));
    check(f.ref("source") == null || f.id("source") == source.id("slot"), "原课次已变更，请刷新");
    long orderId = source.id("order_id");
    var order = trade.lockPaid(List.of(orderId)).get(orderId);
    var ids = new TreeSet<Long>();
    ids.add(source.id("slot"));
    if (op.equals("move") || op.equals("makeup")) ids.add(f.id("slot"));
    for (long slot : ids) db.one("select id from booking_slot where id=? for update", slot);
    var e = db.one(
        "select b.*,s.starts,s.product,s.coach,s.venue from booking_entry b"
            + " join booking_slot s on b.slot=s.id where b.id=? for update", f.id());
    check(e.id("slot") == source.id("slot") && e.id("child") == source.id("child")
        && e.id("order_id") == orderId && order.child() == e.id("child")
        && order.product() == e.id("product"), "预约已变化，请刷新");
    if (f.get("expectedStarts") != null)
      check(e.time("starts").equals(f.time("expectedStarts")), "原课次时间已调整，请刷新后重新选择");
    boolean makeup = op.equals("makeup");
    if (!makeup)
      check(
          e.s("state").equals("BOOKED")
              && e.time("starts").minusHours(order.cancelHours()).isAfter(LocalDateTime.now()),
          "超出退改期限");
    var p = db.one("select * from course_product where id=?", e.id("product"));
    if (op.equals("leave")) {
      check(p.s("kind").equals("CLASS") && e.ref("makeup") == null, "仅固定班原课次可请假");
      db.run("update booking_entry set state='LEAVE' where id=?", e.id());
      return e.id();
    }
    if (op.equals("cancelMakeup")) {
      check(e.ref("makeup") != null, "仅限补课");
      check(
          db.run(
                  "update booking_entry set state='LEAVE' where id=? and state='MOVED'",
                  e.id("makeup"))
              == 1,
          "补课状态已变");
      db.run("update booking_entry set state='CANCEL' where id=?", e.id());
      return e.id();
    }
    long target = f.id("slot");
    var s = db.one("select * from booking_slot where id=? for update", target);
    check(
        s.id("product") == p.id() && target != e.id("slot") && s.ref("request_id") == null,
        "请选择同一产品的其他公开课次");
    if (makeup) {
      check(e.s("state").equals("LEAVE") && p.s("kind").equals("CLASS"), "补课资格不可用");
      db.run("update booking_entry set state='MOVED' where id=?", e.id());
      inventory.room(target, e.id("child"), 0);
      return db.add(
          "insert into booking_entry(slot,child,order_id,makeup,state) values(?,?,?,?,'BOOKED')",
          target,
          e.id("child"),
          e.id("order_id"),
          e.id());
    }
    check(
        p.s("kind").equals("SINGLE")
            && e.id("coach") == s.id("coach")
            && Objects.equals(e.ref("venue"), s.ref("venue")),
        "改期需同教练同场地私教课");
    if (e.ref("pass_id") != null)
      trade.requireCoverage(List.of(new PassUse(e.id("pass_id"), e.id("child"))), s.time("starts"));
    inventory.room(target, e.id("child"), e.id());
    db.run("update booking_entry set slot=? where id=?", target, e.id());
    inventory.promote(e.id("slot"));
    return e.id();
  }
}
