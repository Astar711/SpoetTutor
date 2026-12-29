package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.check;

import com.sporttutor.booking.api.BookingTradePolicy;
import com.sporttutor.booking.api.BookingTradePolicy.PaidOrder;
import com.sporttutor.booking.api.BookingTradePolicy.PassUse;
import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Whole-lesson edits share the learner -> order -> slot sequence of personal changes. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class SlotRescheduler {
  private static final String ROSTER_CHANGED = "课次名单已变化，请刷新后重新确认";
  private static final String PARTICIPANTS = """
      select id,child,order_id,pass_id,state from booking_entry
      where slot=? and state not in ('CANCEL','MOVED','LEAVE') order by id
      """;

  private final Store db;
  private final ResourceCalendar calendar;
  private final BookingTradePolicy trade;

  public SlotRescheduler(Store db, ResourceCalendar calendar, BookingTradePolicy trade) {
    this.db = db;
    this.calendar = calendar;
    this.trade = trade;
  }

  private record Participant(long entry, long child, long order, Long pass, String state) {
    Participant(Fields row) {
      this(row.id(), row.id("child"), row.id("order_id"), row.ref("pass_id"), row.s("state"));
    }
  }

  public long reschedule(Actor actor, Fields input) {
    actor.require("ADMIN", "CAMPUS");
    long id = input.id();
    var start = input.time("starts");
    var reason = input.text("reason", 120);
    var previous = slot(id, false);
    actor.scope(previous.id("campus"));
    var roster = participants(id);
    var learners = roster.stream().map(Participant::child).distinct().sorted().toList();
    lockLearners(learners);
    var orders = trade.lockPaid(roster.stream().map(Participant::order).toList());
    var product = db.one("select duration from course_product where id=? for share", previous.id("product"));
    var current = slot(id, true);
    actor.scope(current.id("campus"));
    check(current.equals(previous), "课次已变化，请刷新后重新确认");

    // READ COMMITTED sees arrivals while we waited. Never extend the lock set backwards.
    check(participants(id).equals(roster), ROSTER_CHANGED);
    lockParticipants(id, roster);
    var end = start.plusMinutes(product.i("duration"));
    var now = LocalDateTime.now();
    check(start.isAfter(now) && current.time("starts").isAfter(now) && !current.s("status").equals("VOID")
        && (current.get("deadline") == null || current.time("deadline").isBefore(start)),
        "需选择有效未来课次，且不能早于成团截止时间");
    checkTerms(current.id("product"), roster, orders, start);
    calendar.available(current.id("coach"), current.ref("venue"), start, end, id,
        current.i("capacity"), current.id("product"));
    checkConflicts(id, learners, start, end);

    db.run("update booking_slot set starts=?,ends=? where id=?", start, end, id);
    db.run("update booking_watch set expires=least(expires,?) where slot=? and state='OFFER'", start, id);
    db.run("insert into ops_event(recipient,body) select distinct owner,? from booking_watch"
        + " where slot=? and state in ('WAIT','OFFER')", "候补课次已调整至 " + start, id);
    String notice = "课次调整至 " + start + "，原因 " + reason;
    notifyBuyers(roster, orders, notice);
    db.notifyUser(current.id("coach"), notice);
    return id;
  }

  private Fields slot(long id, boolean lock) {
    return db.one("select id,campus,coach,venue,product,starts,ends,capacity,deadline,status"
        + " from booking_slot where id=?" + (lock ? " for update" : ""), id);
  }

  private List<Participant> participants(long slot) {
    return db.rows(PARTICIPANTS, slot).stream().map(Fields::new).map(Participant::new).toList();
  }

  private void lockLearners(List<Long> ids) {
    if (ids.isEmpty()) return;
    var rows = db.rows("select id from member_child force index (primary) where id in ("
        + params(ids.size()) + ") order by id for update", ids.toArray());
    check(rows.size() == ids.size(), ROSTER_CHANGED);
  }

  private void lockParticipants(long slot, List<Participant> roster) {
    if (roster.isEmpty()) return;
    var args = new ArrayList<Object>();
    args.add(slot);
    roster.forEach(p -> args.add(p.entry()));
    var locked = db.rows("""
        select id,child,order_id,pass_id,state from booking_entry force index (primary)
        where slot=? and id in (%s) order by id for update
        """.formatted(params(roster.size())), args.toArray());
    check(locked.stream().map(Fields::new).map(Participant::new).toList().equals(roster), ROSTER_CHANGED);
  }

  private void checkTerms(long product, List<Participant> roster, Map<Long, PaidOrder> orders,
      LocalDateTime start) {
    var uses = new ArrayList<PassUse>();
    for (var p : roster) {
      var order = orders.get(p.order());
      check(order.child() == p.child() && order.product() == product, ROSTER_CHANGED);
      check(p.state().equals("BOOKED") || p.state().equals("WAIT"), "请先处理未收款、退款或签到记录");
      if (p.pass() != null) uses.add(new PassUse(p.pass(), p.child()));
    }
    trade.requireCoverage(uses, start);
  }

  private void checkConflicts(long slot, List<Long> learners, LocalDateTime start, LocalDateTime end) {
    if (learners.isEmpty()) return;
    var args = new ArrayList<Object>(learners);
    Collections.addAll(args, slot, end, start);
    check(db.rows("""
        select 1 from booking_entry b join booking_slot s on b.slot=s.id
        where b.child in (%s) and b.slot<>? and b.state not in ('CANCEL','MOVED','LEAVE')
          and s.starts<? and s.ends>? limit 1
        """.formatted(params(learners.size())), args.toArray()).isEmpty(), "存在学员时间冲突");
  }

  private void notifyBuyers(List<Participant> roster, Map<Long, PaidOrder> orders, String notice) {
    if (roster.isEmpty()) return;
    var args = new ArrayList<Object>(roster.size() * 2);
    for (var p : roster) {
      args.add(orders.get(p.order()).buyer());
      args.add(notice);
    }
    db.run("insert into ops_event(recipient,body) values "
        + String.join(",", Collections.nCopies(roster.size(), "(?,?)")), args.toArray());
  }

  private static String params(int count) {
    return String.join(",", Collections.nCopies(count, "?"));
  }
}
