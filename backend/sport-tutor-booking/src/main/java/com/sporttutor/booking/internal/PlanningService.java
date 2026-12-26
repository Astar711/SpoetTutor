package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.time.LocalDateTime;
import java.util.Set;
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

  public PlanningService(Store db, FieldProtector privacy, ResourceCalendar calendar) {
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

  public long reschedule(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    var s =
        db.one(
            "select s.*,p.duration from booking_slot s join course_product p on p.id=s.product"
                + " where s.id=? for update",
            f.id());
    a.scope(s.id("campus"));
    var start = f.time("starts");
    var end = start.plusMinutes(s.i("duration"));
    String reason = f.text("reason", 120);
    check(
        start.isAfter(LocalDateTime.now())
            && s.time("starts").isAfter(LocalDateTime.now())
            && !s.s("status").equals("VOID")
            && (s.get("deadline") == null || s.time("deadline").isBefore(start)),
        "需选择有效未来课次，且不能早于成团截止时间");
    calendar.available(s.id("coach"), s.ref("venue"), start, end, s.id(), s.i("capacity"), s.id("product"));
    for (var row :
        db.rows(
            "select b.*,o.state payment,o.buyer,p.expires from booking_entry b join trade_order o"
                + " on o.id=b.order_id left join trade_pass p on p.id=b.pass_id where slot=? and"
                + " b.state not in ('CANCEL','MOVED','LEAVE') order by b.child for update",
            s.id())) {
      var e = new Fields(row);
      check(
          e.s("payment").equals("PAID") && Set.of("BOOKED", "WAIT").contains(e.s("state")),
          "请先处理未收款、退款或签到记录");
      check(e.ref("pass_id") == null || e.time("expires").isAfter(start), "课时卡将过期");
      db.one("select id from member_child where id=? for update", e.id("child"));
      check(
          db.count(
                  "select count(*) from booking_entry b join booking_slot s on b.slot=s.id where"
                      + " b.child=? and b.id<>? and b.state not in ('CANCEL','MOVED','LEAVE') and"
                      + " s.starts<? and s.ends>?",
                  e.id("child"),
                  e.id(),
                  end,
                  start)
              == 0,
          "存在学员时间冲突");
      db.notifyUser(e.id("buyer"), "课次调整至 " + start + "，原因 " + reason);
    }
    db.run("update booking_slot set starts=?,ends=? where id=?", start, end, s.id());
    db.run("update booking_watch set expires=least(expires,?) where slot=? and state='OFFER'",
        start, s.id());
    db.run("insert into ops_event(recipient,body) select distinct owner,? from booking_watch"
        + " where slot=? and state in ('WAIT','OFFER')", "候补课次已调整至 " + start, s.id());
    db.notifyUser(s.id("coach"), "课次调整至 " + start + "，原因 " + reason);
    return s.id();
  }

  public long substitute(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    a.scope(
        db.one("select campus from resource_coach where id=?", f.id("coach")).id("campus"));
    var s = db.one("select * from booking_slot where id=? for update", f.id());
    a.scope(s.id("campus"));
    check(!s.s("status").equals("VOID"), "课次已取消");
    check(
        s.time("starts").isAfter(LocalDateTime.now())
            && db.count(
                    "select count(*) from booking_entry b join trade_pass p on b.pass_id=p.id"
                        + " where b.slot=? and b.state<>'CANCEL' and p.coach is not null",
                    s.id())
                == 0,
        "已开课或存在指定教练权益");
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
    check(
        db.count(
                "select count(*) from booking_entry b join trade_pass p on b.pass_id=p.id"
                    + " join resource_coach c on c.id=? where b.slot=? and b.state<>'CANCEL'"
                    + " and coalesce(p.eligible_grades,'')<>'' and find_in_set(binary"
                    + " c.grade,p.eligible_grades)=0",
                f.id("coach"),
                s.id())
            == 0,
        "代课等级不符合已购卡权益");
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
