package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.api.ReservationLifecycle;
import com.sporttutor.core.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Reservations implements ReservationLifecycle {
  private final Store db;

  Reservations(Store db) {
    this.db = db;
  }

  public void confirm(long order) {
    int held = db.count("select count(*) from booking_entry where order_id=?", order);
    check(held > 0 && db.run("update booking_entry set state='BOOKED' where order_id=? and state='HOLD'",
        order) == held, "占位状态已变化");
  }

  public void joinGroup(long order) {
    join(order, "HOLD");
  }

  public void resumeGroup(long order) {
    if (db.count("select count(*) from booking_entry where order_id=? and state='PAUSED'", order) > 0)
      join(order, "PAUSED");
  }

  private void join(long order, String expected) {
    var slot = db.one("select s.id,s.status,s.minimum from booking_slot s join booking_entry b"
        + " on b.slot=s.id where b.order_id=? for update", order);
    check(!slot.s("status").equals("VOID"), "拼课已取消");
    check(db.run("update booking_entry set state='WAIT' where order_id=? and slot=? and state=?",
        order, slot.id(), expected) == 1, "拼课状态已变化");
    if (slot.s("status").equals("FORMED")
        || db.count("select count(*) from booking_entry where slot=? and state='WAIT'", slot.id())
            >= slot.i("minimum")) {
      db.run("update booking_slot set status='FORMED' where id=? and status='OPEN'", slot.id());
      db.run("update booking_entry set state='BOOKED' where slot=? and state='WAIT'", slot.id());
    }
  }

  public void pauseGroup(long order) {
    db.run("update booking_entry set state='PAUSED' where order_id=? and state='WAIT'", order);
  }

  public List<Released> release(long order) {
    var rows = db.rows("select slot,pass_id,state from booking_entry where order_id=? order by id for update",
        order);
    var released = new ArrayList<Released>();
    for (var row : rows) {
      var entry = new Fields(row);
      check(Set.of("HOLD", "BOOKED", "WAIT", "PAUSED").contains(entry.s("state")), "已开始履约");
      released.add(new Released(entry.id("slot"), entry.ref("pass_id")));
    }
    check(db.run("update booking_entry set state='CANCEL' where order_id=?"
        + " and state in ('HOLD','BOOKED','WAIT','PAUSED')", order) == rows.size(), "占位已变化");
    return List.copyOf(released);
  }

  public void cancelRemaining(long order) {
    db.run("update booking_entry set state='CANCEL' where order_id=? and state in ('BOOKED','LEAVE')",
        order);
  }

  public List<Long> groupOrders(long slot) {
    return db.rows("select distinct order_id from booking_entry where slot=?"
        + " and state in ('HOLD','WAIT','PAUSED') order by order_id", slot)
        .stream().map(row -> new Fields(row).id("order_id")).toList();
  }

  public boolean voidExpiredGroup(long slot, List<Long> lockedOrders) {
    var row = db.one("select status,deadline<=now() expired from booking_slot where id=? for update", slot);
    if (!row.s("status").equals("OPEN") || !row.yes("expired")) return false;
    // A new holder between the initial read and the slot lock requires a fresh ordered lock set.
    check(lockedOrders.equals(groupOrders(slot)), "拼课成员已变化，请重试");
    return db.run("update booking_slot set status='VOID' where id=? and status='OPEN'", slot) == 1;
  }

  @Override
  public void correctAttendance(long entry, int revision, boolean undo, String feedback) {
    check(db.run("""
        update booking_entry set state=?,feedback=?,attendance_revision=attendance_revision+1
        where id=? and attendance_revision=? and state=?
        """, undo ? "BOOKED" : "DONE", feedback, entry, revision, undo ? "PRESENT" : "ABSENT") == 1,
        "出勤状态已变化，请刷新");
  }

  public void checkIn(long entry) {
    check(db.run("update booking_entry set state='PRESENT',attendance_revision=attendance_revision+1 where id=? and state='BOOKED'", entry) == 1,
        "签到状态已变化");
  }

  public void complete(long entry, Outcome outcome, String feedback, BigDecimal amount) {
    String expected = outcome == Outcome.DONE ? "PRESENT" : "BOOKED";
    check(db.run("""
        update booking_entry set state=?,feedback=?,fulfilled_at=now(),value_served=?,attendance_revision=attendance_revision+1
        where id=? and state=?
        """, outcome.name(), feedback, amount, entry, expected) == 1, "出勤状态已变化");
  }
}
