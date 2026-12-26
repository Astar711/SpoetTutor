package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.*;
import static com.sporttutor.teaching.internal.domain.Attendance.*;

import com.sporttutor.core.*;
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
  private final OrderLedger orders;
  private final PassRedemption passes;
  private final LessonEarnings earnings;

  public AttendanceService(Store db, OrderLedger orders, PassRedemption passes, LessonEarnings earnings) {
    this.db = db;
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
        check(db.run("update booking_entry set state='PRESENT' where id=? and state='BOOKED'",
            entry.id()) == 1, "签到状态已变化");
      } else {
        fulfill(entry, slot, order, action, input.text("feedback", 460), YearMonth.from(now));
      }
    }
    if (!batch) return input.id();
    return db.add("insert into teaching_batch(slot,author,action,affected) values(?,?,?,?)",
        slotId, actor.uid(), operation, candidates.size());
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
    check(db.run("""
        update booking_entry set state=?,feedback=?,fulfilled_at=now(),value_served=?
        where id=? and state=?
        """, action.to, feedback, value, entry.id(), action.from) == 1, "出勤状态已变化");
    if (action == FINISH) earnings.post(slot, entry.id(), value, order, origin, period);
    var child = db.one("select parent from member_child where id=?", entry.id("child"));
    db.notifyUser(child.id("parent"), action == ABSENT ? "缺勤已登记" : "课程已完成，请查看教练反馈");
  }
}
