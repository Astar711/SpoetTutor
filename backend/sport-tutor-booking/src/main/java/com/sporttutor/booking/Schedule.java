package com.sporttutor.booking;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class Schedule {
  private final Store db;

  private final FieldProtector privacy;

  public Schedule(Store db, FieldProtector privacy) {
    this.privacy = privacy;
    this.db = db;
  }

  public void available(
      long coach,
      Long venue,
      LocalDateTime start,
      LocalDateTime end,
      long ignore,
      int capacity,
      long product) {
    var teacher =
        db.one(
            "select c.* from resource_coach c join member_account a on a.id=c.id where a.enabled=1"
                + " and c.active=1 and c.id=? for update",
            coach);
    check(
        teacher.s("qualified_until").isEmpty() || !teacher.time("qualified_until").isBefore(end),
        "教练资质不能覆盖该课次");
    check(
        db.count(
                "select count(*) from member_role where uid=? and kind='COACH' and granted=1 and"
                    + " (valid_from is null or valid_from<=?) and (valid_until is null or"
                    + " valid_until>=?)",
                coach,
                start,
                end)
            == 1,
        "任职不能覆盖该课次");
    var course = db.one("select eligible_grades from course_product where id=?", product);
    check(
        course.s("eligible_grades").isEmpty()
            || Arrays.asList(course.s("eligible_grades").split(",")).contains(teacher.s("grade")),
        "教练等级不符合课程要求");
    check(
        db.count(
                "select count(*) from resource_block where active=1 and starts<? and ends>? and"
                    + " ((kind='COACH' and resource_id=?) or (kind='VENUE' and resource_id=?))",
                end,
                start,
                coach,
                venue)
            == 0,
        "教练休假或场地维护中");
    int buffer = teacher.i("buffer_minutes");
    if (buffer > 0)
      check(
          db.count(
                  "select count(*) from booking_slot where coach=? and id<>? and status<>'VOID' and"
                      + " (venue is null or ? is null or venue<>?) and starts<? and ends>?",
                  coach,
                  ignore,
                  venue,
                  venue,
                  end.plusMinutes(buffer),
                  start.minusMinutes(buffer))
              == 0,
          "跨场地通勤时间不足");
    if (teacher.yes("strict_shift")
        || db.count(
                "select count(*) from resource_shift where coach=? and starts>=? and starts<?",
                coach,
                start.toLocalDate(),
                start.toLocalDate().plusDays(1))
            > 0)
      check(
          db.count(
                  "select count(*) from resource_shift where coach=? and starts<=? and ends>=?",
                  coach,
                  start,
                  end)
              > 0,
          "超出教练当日排班");
    check(
        db.count(
                "select count(*) from booking_slot where coach=? and id<>? and status<>'VOID' and"
                    + " starts<? and ends>?",
                coach,
                ignore,
                end,
                start)
            == 0,
        "教练时间冲突");
    if (venue != null) {
      var v = db.one("select * from resource_venue where active=1 and id=? for update", venue);
      check(
          start.getHour() >= v.i("opens")
              && !end.isAfter(start.toLocalDate().atStartOfDay().plusHours(v.i("closes"))),
          "超出场地开放时间");
      // Sum reservations only where their time ranges actually overlap each other.
      var deltas = new TreeMap<LocalDateTime, Integer>();
      for (var row :
          db.rows(
              "select starts,ends,capacity from booking_slot where venue=? and id<>? and"
                  + " status<>'VOID' and starts<? and ends>?",
              venue,
              ignore,
              end,
              start)) {
        check(v.yes("shared"), "场地已占用");
        var other = new Fields(row);
        deltas.merge(other.time("starts"), other.i("capacity"), Integer::sum);
        deltas.merge(other.time("ends"), -other.i("capacity"), Integer::sum);
      }
      int load = capacity;
      check(load <= v.i("capacity"), "超过场地容量");
      for (int delta : deltas.values()) {
        load += delta;
        check(load <= v.i("capacity"), "共享时段超过场地容量");
      }
    }
  }

  public long schedule(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    var p = db.one("select * from course_product where id=? and active=1", f.id("product"));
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
      available(coach, venue, time, end, 0, cap, p.id());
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
    check(
        start.isAfter(LocalDateTime.now())
            && s.time("starts").isAfter(LocalDateTime.now())
            && !s.s("status").equals("VOID")
            && (s.get("deadline") == null || s.time("deadline").isBefore(start)),
        "需选择有效未来课次，且不能早于成团截止时间");
    available(s.id("coach"), s.ref("venue"), start, end, s.id(), s.i("capacity"), s.id("product"));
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
      db.notifyUser(e.id("buyer"), "课次调整至 " + start + "，原因 " + f.text("reason", 120));
    }
    db.run("update booking_slot set starts=?,ends=? where id=?", start, end, s.id());
    db.notifyUser(s.id("coach"), "课次调整至 " + start + "，原因 " + f.text("reason", 120));
    return s.id();
  }

  // FIFO for public one-to-one lessons. Never debit a pass or create an order on promotion.
  public long watch(Actor a, Fields f, boolean remove) {
    a.require("STUDENT");
    if (remove) {
      var row = db.one("select slot from booking_watch where id=? and owner=?", f.id(), a.uid());
      db.one("select id from booking_slot where id=? for update", row.id("slot"));
      check(
          db.run(
                  "update booking_watch set state='CANCEL' where id=? and state in"
                      + " ('WAIT','OFFER')",
                  f.id())
              == 1,
          "候补已结束");
      promote(row.id("slot"));
      return f.id();
    }
    db.child(a, f.id("child"));
    var s =
        db.one(
            "select s.*,p.kind from booking_slot s join course_product p on p.id=s.product where"
                + " s.id=? and p.active=1 and s.status='OPEN' and starts>now() for update",
            f.id());
    check(s.ref("request_id") == null && s.s("kind").equals("SINGLE"), "限公开私教");
    check(
        db.count(
                "select count(*) from booking_entry where slot=? and child=? and state<>'CANCEL'",
                f.id(),
                f.id("child"))
            == 0,
        "已预订");
    check(
        db.count("select count(*) from booking_entry where slot=? and state<>'CANCEL'", f.id()) > 0
            || db.count(
                    "select count(*) from booking_watch where slot=? and state in ('WAIT','OFFER')",
                    f.id())
                > 0,
        "有空位，请直接下单");
    var old =
        db.rows("select id from booking_watch where slot=? and child=?", f.id(), f.id("child"));
    if (old.isEmpty())
      return db.add(
          "insert into booking_watch(slot,child,owner,state) values(?,?,?,'WAIT')",
          f.id(),
          f.id("child"),
          a.uid());
    long id = new Fields(old.getFirst()).id();
    check(
        db.run(
                "update booking_watch set state='WAIT',created_at=now(3),expires=null where id=?"
                    + " and state not in ('OFFER','WAIT')",
                id)
            == 1,
        "已候补");
    return id;
  }

  public void promote(long slot) {
    var s = db.one("select * from booking_slot where id=? for update", slot);
    db.run(
        "update booking_watch set state='EXPIRED' where slot=? and state='OFFER' and"
            + " expires<=now()",
        slot);
    if (!s.time("starts").isAfter(LocalDateTime.now()) || s.s("status").equals("VOID")) {
      db.run(
          "update booking_watch set state='EXPIRED' where slot=? and state in ('WAIT','OFFER')",
          slot);
      return;
    }
    if (db.count("select count(*) from booking_entry where slot=? and state<>'CANCEL'", slot) > 0
        || db.count("select count(*) from booking_watch where slot=? and state='OFFER'", slot) > 0)
      return;
    var next =
        db.rows(
            "select id,owner from booking_watch where slot=? and state='WAIT' order by"
                + " created_at,id limit 1 for update",
            slot);
    if (next.isEmpty()) return;
    var w = new Fields(next.getFirst());
    db.run(
        "update booking_watch set state='OFFER',expires=least(?,now()+interval 10 minute) where"
            + " id=?",
        s.time("starts"),
        w.id());
    db.notifyUser(w.id("owner"), "候补已轮到你，请在十分钟内且开课前重新核价下单");
  }

  public void room(long slot, long child, long ignore) {
    var s = db.one("select * from booking_slot where id=? for update", slot);
    check(
        Set.of("OPEN", "FORMED").contains(s.s("status"))
            && s.time("starts").isAfter(LocalDateTime.now()),
        "课次已停止预约");
    check(
        db.count(
                "select count(*) from booking_entry where slot=? and state not in"
                    + " ('CANCEL','LEAVE','MOVED')",
                slot)
            < s.i("capacity"),
        "本节已满");
    if (db.count(
            "select count(*) from booking_watch where slot=? and state in ('WAIT','OFFER')", slot)
        > 0) {
      promote(slot);
      check(
          db.count(
                  "select count(*) from booking_watch where slot=? and child<>? and state='OFFER'",
                  slot,
                  child)
              == 0,
          "候补确认中");
      db.run(
          "update booking_watch set state='BOOKED' where slot=? and child=? and state='OFFER'",
          slot,
          child);
    }
    check(
        db.count(
                "select count(*) from booking_entry b join booking_slot s on b.slot=s.id where"
                    + " b.child=? and b.id<>? and b.state not in ('CANCEL','LEAVE','MOVED') and"
                    + " s.starts<? and s.ends>?",
                child,
                ignore,
                s.get("ends"),
                s.get("starts"))
            == 0,
        "学员时间冲突");
  }

  public long change(Actor a, Fields f, String op) {
    var e =
        db.one(
            "select b.*,s.starts,s.product,s.coach,s.venue,o.state payment_state,o.cancel_hours"
                + " from booking_entry b join booking_slot s on b.slot=s.id join trade_order o on"
                + " b.order_id=o.id where b.id=? for update",
            f.id());
    db.child(a, e.id("child"));
    check(e.s("payment_state").equals("PAID"), "退款中或支付状态已变更");
    boolean makeup = op.equals("makeup");
    if (!makeup)
      check(
          e.s("state").equals("BOOKED")
              && e.time("starts").minusHours(e.i("cancel_hours")).isAfter(LocalDateTime.now()),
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
      room(target, e.id("child"), 0);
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
      check(
          db.one("select expires from trade_pass where id=?", e.id("pass_id"))
              .time("expires")
              .isAfter(s.time("starts")),
          "已超有效期");
    room(target, e.id("child"), e.id());
    db.run("update booking_entry set slot=? where id=?", target, e.id());
    promote(e.id("slot"));
    return e.id();
  }
}
