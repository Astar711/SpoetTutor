package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.api.BookingTradePolicy;
import com.sporttutor.core.*;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Plans lessons and staff availability. Whole-lesson changes recheck resource constraints. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class PlanningService {
  private final Store db;
  private final FieldProtector privacy;
  private final ResourceCalendar calendar;
  private final BookingTradePolicy trade;

  public PlanningService(Store db, FieldProtector privacy, ResourceCalendar calendar, BookingTradePolicy trade) {
    this.trade = trade;
    this.db = db;
    this.privacy = privacy;
    this.calendar = calendar;
  }

  public long schedule(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    var p = db.one("select * from course_product where id=? and active=1 for share", f.id("product"));
    check(!p.s("kind").equals("PACK"), "课时包不可排课");
    long coach = f.id("coach");
    var teacher = db.one("select * from resource_coach where id=?", coach);
    long campus = teacher.id("campus");
    a.scope(campus);
    Long venue = f.ref("venue"), request = f.ref("request_id");
    int cap = p.s("kind").equals("SINGLE") ? 1 : f.range("capacity", 1, 100);
    if (venue == null) {
      valid(request != null && cap == 1, "自备场地需关联个人需求");
      f.text("place", 140);
    } else {
      var v = db.one("select * from resource_venue where id=?", venue);
      campus = v.id("campus");
      check(v.i("capacity") >= cap, "超过场地容量");
    }
    a.scope(campus);
    if (request != null) {
      a.require("ADMIN");
      var r =
          db.one(
              "select r.*,c.parent from booking_request r join member_child c on r.child=c.id where"
                  + " r.id=? and state='OPEN' for update",
              request);
      db.requireActiveFamily(r.id("parent"));
      valid(r.s("kind").equals("GROUP") == p.s("kind").equals("GROUP"), "拼课需求请选择拼课产品");
      db.run("update booking_request set state='OFFER' where id=?", request);
      db.notifyUser(r.id("parent"), "需求已匹配，请查阅可约课程并确认报价");
    }
    boolean group = p.s("kind").equals("GROUP");
    int min = group ? f.range("minimum", 2, cap) : 1;
    var start = f.time("starts");
    valid(start.isAfter(LocalDateTime.now()), "选择未来时间");
    var deadline = group ? f.time("deadline") : null;
    valid(
        !group || (deadline.isBefore(start) && deadline.isAfter(LocalDateTime.now())),
        "成团时间须在当前和开课之间");
    long series = 0;
    int step = p.i("units") > 1 ? f.range("step", 1, 30) : 1;
    for (int n = 0; n < p.i("units"); n++) {
      var time = start.plusDays((long) step * n);
      var end = time.plusMinutes(p.i("duration"));
      calendar.available(coach, venue, time, end, 0, cap, p.id());
      long id =
          db.add(
              "insert into"
                  + " booking_slot(product,coach,venue,campus,starts,ends,capacity,minimum,deadline,request_id,place)"
                  + " values(?,?,?,?,?,?,?,?,?,?,?)",
              p.id(),
              coach,
              venue,
              campus,
              time,
              end,
              cap,
              min,
              deadline,
              request,
              null);
      if (venue == null)
        db.run(
            "update booking_slot set place=?,protected_place=? where id=?",
            privacy.seal("place", id, f.text("place", 140)),
            privacy.version(),
            id);
      if (n == 0) series = id;
      db.run(
          "update booking_slot s join resource_coach c on c.id=s.coach set"
              + " s.series_id=?,s.pay_mode=c.pay_mode,s.pay_rate=c.rate where s.id=?",
          series,
          id);
    }
    return series;
  }

  public long shifts(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    long coach = f.id("coach");
    a.scope(db.one("select campus from resource_coach where id=? for update", coach).id("campus"));
    var first = f.time("starts");
    var last = f.time("ends");
    valid(last.isAfter(first) && last.toLocalDate().equals(first.toLocalDate()), "请选择同日工作时段");
    int n = f.range("weeks", 1, 26);
    for (int i = 0; i < n; i++) {
      var start = first.plusWeeks(i);
      var end = last.plusWeeks(i);
      check(
          db.count(
                  "select count(*) from resource_shift where coach=? and starts<? and ends>?",
                  coach,
                  end,
                  start)
              == 0,
          "与已有排班重复");
      db.run("insert into resource_shift(coach,starts,ends) values(?,?,?)", coach, start, end);
      check(
          db.count(
                  "select count(*) from booking_slot s where coach=? and starts>=? and starts<? and"
                      + " status<>'VOID' and not exists(select 1 from resource_shift w where"
                      + " w.coach=s.coach and w.starts<=s.starts and w.ends>=s.ends)",
                  coach,
                  start.toLocalDate(),
                  start.toLocalDate().plusDays(1))
              == 0,
          "新排班未覆盖已有课次，请先处理冲突");
    }
    return coach;
  }

  public long block(Actor a, Fields f, boolean remove) {
    a.require("ADMIN", "CAMPUS");
    if (remove) {
      var b = db.one("select * from resource_block where id=? and active=1 for update", f.id());
      a.scope(b.id("campus"));
      db.run("update resource_block set active=0 where id=?", b.id());
      return b.id();
    }
    String kind = f.choice("kind", "COACH", "VENUE");
    String column = kind.equals("COACH") ? "coach" : "venue";
    long id = f.id("resource_id");
    long campus =
        db.one("select campus from resource_" + column + " where id=? for update", id).id("campus");
    a.scope(campus);
    var start = f.time("starts");
    var end = f.time("ends");
    valid(end.isAfter(start) && end.isAfter(LocalDateTime.now()), "无效时段");
    check(
        db.count(
                "select count(*) from booking_slot where "
                    + column
                    + "=? and status<>'VOID' and starts<? and ends>?",
                id,
                end,
                start)
            == 0,
        "请先调整冲突课次");
    return db.add(
        "insert into resource_block(kind,resource_id,campus,starts,ends,reason)"
            + " values(?,?,?,?,?,?)",
        kind,
        id,
        campus,
        start,
        end,
        f.text("reason", 140));
  }

  /** Cancelling a slot cannot implicitly authorize a refund or discard a pending seat. */
  public long stop(Actor actor, Fields input) {
    allow(actor.root());
    long id = input.id();
    var slot = db.one("""
        select s.starts,s.status,s.request_id,p.kind from booking_slot s join course_product p on p.id=s.product
        where s.id=? for update
        """, id);
    check(slot.s("kind").equals("SINGLE") && slot.get("request_id") == null
        && slot.s("status").equals("OPEN") && slot.time("starts").equals(input.time("starts"))
        && slot.time("starts").isAfter(LocalDateTime.now()), "仅可停开未变更的未来公开私教课");
    check(db.count("select count(*) from booking_entry where slot=? and state<>'CANCEL'", id) == 0,
        "请先完成改期、取消占位或退款复核");
    String reason = input.text("reason", 120);
    db.run("""
        insert into ops_event(recipient,body) select distinct owner,? from booking_watch
        where slot=? and state in ('WAIT','OFFER')
        """, "课次 " + id + " 已停开，候补已取消 · " + reason, id);
    db.run("update booking_watch set state='CANCEL' where slot=? and state in ('WAIT','OFFER')", id);
    check(db.run("update booking_slot set status='VOID' where id=? and status='OPEN'", id) == 1,
        "课程状态已变化");
    return id;
  }

  public long substitute(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    a.scope(
        db.one("select campus from resource_coach where id=?", f.id("coach")).id("campus"));
    var s = db.one("select * from booking_slot where id=? for update", f.id());
    a.scope(s.id("campus"));
    check(!s.s("status").equals("VOID"), "课次已取消");
    check(s.time("starts").isAfter(LocalDateTime.now()), "已开课");
    check(
        db.count(
                "select count(*) from booking_entry where slot=? and state in"
                    + " ('HOLD','PRESENT')",
                s.id())
            == 0,
        "存在待付或已签到预约");
    calendar.available(
        f.id("coach"),
        s.ref("venue"),
        s.time("starts"),
        s.time("ends"),
        s.id(),
        s.i("capacity"),
        s.id("product"));
    var cards = db.rows("""
        select distinct pass_id from booking_entry where slot=? and state<>'CANCEL' and pass_id is not null
        """, s.id()).stream().map(row -> new Fields(row).id("pass_id")).toList();
    if (!cards.isEmpty()) {
      var teacher = db.one("select grade from resource_coach where id=?", f.id("coach"));
      trade.requireSubstitute(cards, teacher.s("grade"));
    }
    db.run(
        "update booking_slot s join resource_coach c on c.id=? set"
            + " s.coach=c.id,s.pay_rate=c.rate,s.pay_mode=c.pay_mode where s.id=?",
        f.id("coach"),
        s.id());
    db.run(
        "insert into ops_event(recipient,body) select c.parent,'课次教练变更，请查看课表' from"
            + " booking_entry b join member_child c on c.id=b.child where slot=? and"
            + " b.state='BOOKED'",
        s.id());
    return s.id();
  }
}
