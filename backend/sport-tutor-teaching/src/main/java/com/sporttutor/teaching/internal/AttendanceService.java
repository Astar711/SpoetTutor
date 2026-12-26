package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.*;
import static com.sporttutor.teaching.internal.domain.Attendance.*;

import com.sporttutor.core.*;
import com.sporttutor.booking.api.ReservationLifecycle;
import com.sporttutor.teaching.internal.domain.Attendance;
import com.sporttutor.trade.Pricing;
import com.sporttutor.trade.api.OrderLedger;
import com.sporttutor.trade.api.PassRedemption;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class AttendanceService {
  private final Store db;
  private final ReservationLifecycle reservations;
  private final OrderLedger orders;
  private final PassRedemption passes;
  private final LessonEarnings earnings;

  public AttendanceService(Store db, ReservationLifecycle reservations, OrderLedger orders, PassRedemption passes, LessonEarnings earnings) {
    this.db = db;
    this.reservations = reservations;
    this.orders = orders;
    this.passes = passes;
    this.earnings = earnings;
  }

  public long apply(Actor actor, String operation, Fields input) {
    actor.require("COACH", "ADMIN");
    var action = switch (operation) {
      case "checkin", "checkinAll" -> CHECK_IN;
      case "finish", "finishAll" -> FINISH;
      case "absent" -> ABSENT;
      default -> throw new Fault(400, "未知出勤操作");
    };
    boolean batch = operation.endsWith("All");
    long slotId = batch ? input.id("slot") :
        db.one("select slot from booking_entry where id=?", input.id()).id("slot");
    var candidates = candidates(slotId, batch ? null : input.id(), action);

    // Match booking moves: lock distinct paid orders in ID order before the slot and entries.
    // A move, substitution or new participant while waiting must invalidate a stale selection.
    var locked = new HashMap<Long, Fields>();
    candidates.stream().map(e -> e.id("order_id")).distinct().sorted()
        .forEach(id -> locked.put(id, orders.lock(id)));
    var slot = db.one("select id,coach,campus,starts,pay_rate,pay_mode from booking_slot where id=? for update",
        slotId);
    allow(actor.is("ADMIN") || actor.uid() == slot.id("coach"));
    check(!candidates.isEmpty(), "没有符合条件的学员");
    if (batch) {
      var current = candidates(slotId, null, action);
      check(current.equals(candidates), "班级名单已变化，请刷新");
    }
    if (action == FINISH) {
      slot = db.one("""
          select s.id,s.coach,s.campus,s.starts,coalesce(s.pay_mode,'LESSON') mode,
                 coalesce(s.pay_rate,r.rate) rate_coach
          from booking_slot s join resource_coach r on r.id=s.coach where s.id=?
          """, slotId);
    }
    var now = LocalDateTime.now();
    for (var candidate : candidates) {
      var entry = db.one("""
          select id,slot,child,order_id,state,pass_id from booking_entry where id=? for update
          """, candidate.id());
      check(entry.id("slot") == slotId && entry.id("order_id") == candidate.id("order_id"),
          "预约已变更，请刷新");
      var order = locked.get(entry.id("order_id"));
      action.validate(order.s("state"), entry.s("state"), slot.time("starts"), now);
      if (action == CHECK_IN) {
        reservations.checkIn(entry.id());
      } else {
        fulfill(entry, slot, order, action, input.text("feedback", 460), YearMonth.from(now));
      }
    }
    if (!batch) return input.id();
    return db.add("insert into teaching_batch(slot,author,action,affected) values(?,?,?,?)",
        slotId, actor.uid(), operation, candidates.size());
  }

  // Never redeem a pass twice. An absence already consumed the unit and fixed the service value.
  public long correct(Actor actor, Fields input) {
    allow(actor.root());
    long entry = input.id();
    boolean undo = input.choice("expected", "PRESENT", "ABSENT").equals("PRESENT");
    String reason = input.text("reason", 160);
    int revision = input.range("revision", 0, Integer.MAX_VALUE - 1);
    var source = db.one("select order_id,slot from booking_entry where id=?", entry);
    var order = orders.lock(source.id("order_id"));
    check(order.s("state").equals("PAID"), "退款中或已退款，无法直接纠错");
    var slot = db.one("""
        select id,coach,campus,pay_mode mode,pay_rate rate_coach from booking_slot where id=? for update
        """, source.id("slot"));
    var current = db.one("""
        select slot,order_id,child,pass_id,fulfilled_at,value_served from booking_entry where id=? for update
        """, entry);
    check(current.id("slot") == slot.id() && current.id("order_id") == order.id(), "预约已变化");
    reservations.correctAttendance(entry, revision, undo, undo ? null : input.text("feedback", 460));
    if (!undo) {
      check(current.get("fulfilled_at") != null && current.get("value_served") != null
          && slot.get("mode") != null && slot.get("rate_coach") != null, "缺少历史课酬或消课数据，需人工核查");
      var period = YearMonth.from(current.time("fulfilled_at"));
      db.one("select id from resource_coach where id=? for share", slot.id("coach"));
      check(db.count("select count(*) from finance_bill where coach=? and period=?",
          slot.id("coach"), period.toString()) == 0, "原月份已出账，请走人工核账");
      Long origin = current.ref("pass_id") == null ? null :
          db.one("select origin from trade_pass where id=?", current.id("pass_id")).id("origin");
      earnings.post(slot, entry, current.dec("value_served"), order, origin, period);
    }
    db.run("""
        insert into teaching_correction(entry_id,revision,operator_id,previous_state,new_state,reason)
        values(?,?,?,?,?,?)
        """, entry, revision, actor.uid(), input.s("expected"), undo ? "BOOKED" : "DONE", reason);
    db.notifyUser(order.id("buyer"), undo ? "误签到已撤销，预约已恢复" : "缺勤已更正为完课，课时未重复扣减");
    return entry;
  }

  private List<Fields> candidates(long slot, Long entry, Attendance action) {
    var rows = entry == null
        ? db.rows("select id,order_id from booking_entry where slot=? and state=? order by id",
            slot, action.from)
        : db.rows("select id,order_id from booking_entry where slot=? and id=?", slot, entry);
    return rows.stream().map(Fields::new).toList();
  }

  private void fulfill(Fields entry, Fields slot, Fields order, Attendance action, String feedback,
      YearMonth period) {
    int units = db.one("select units from course_product where id=?", order.id("product")).i("units");
    int served = db.count("select count(*) from booking_entry where order_id=? and state in ('ABSENT','DONE')",
        order.id());
    check(served < units, "已履约数量超出订单课时");
    var value = Pricing.refund(order.dec("total"), served, 1, units);
    Long origin = null;
    if (entry.ref("pass_id") != null) {
      var receipt = passes.redeem(entry.id("pass_id"), order.id());
      value = value.add(receipt.value());
      origin = receipt.origin();
    }
    reservations.complete(entry.id(), action == FINISH
        ? ReservationLifecycle.Outcome.DONE : ReservationLifecycle.Outcome.ABSENT, feedback, value);
    if (action == FINISH) earnings.post(slot, entry.id(), value, order, origin, period);
    var child = db.one("select parent from member_child where id=?", entry.id("child"));
    db.notifyUser(child.id("parent"), action == ABSENT ? "缺勤已登记" : "课程已完成，请查看教练反馈");
  }
}
