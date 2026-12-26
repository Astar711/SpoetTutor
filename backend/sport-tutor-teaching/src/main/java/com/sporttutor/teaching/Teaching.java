package com.sporttutor.teaching;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.trade.Trade;
import java.time.*;
import org.springframework.stereotype.Service;

@Service
public class Teaching {
  private final Store db;
  private final Trade trade;

  public Teaching(Store db, Trade trade) {
    this.db = db;
    this.trade = trade;
  }

  public void attend(Actor a, Fields f, String op) {
    a.require("COACH", "ADMIN");
    var b =
        db.one(
            "select b.*,s.coach,s.starts,s.rate_coach,s.campus,s.pay_mode,c.parent,o.total,o.state"
                + " paid from booking_entry b join (select t.*,coalesce(t.pay_rate,r.rate)"
                + " rate_coach from booking_slot t join resource_coach r on r.id=t.coach) s on"
                + " s.id=b.slot join member_child c on c.id=b.child join trade_order o on"
                + " o.id=b.order_id where b.id=? for update",
            f.id());
    allow(a.is("ADMIN") || a.uid() == b.id("coach"));
    check(
        b.s("paid").equals("PAID")
            && !b.time("starts").isAfter(LocalDateTime.now().plusMinutes(15)),
        "未付款、退款中或距离开课超过 15 分钟");
    if (op.equals("checkin")) {
      check(b.s("state").equals("BOOKED"), "未预约或已签到");
      db.run("update booking_entry set state='PRESENT' where id=?", b.id());
      return;
    }
    boolean absent = op.equals("absent");
    check(
        b.s("state").equals(absent ? "BOOKED" : "PRESENT")
            && !b.time("starts").isAfter(LocalDateTime.now()),
        "未到上课时间或出勤状态已变化");
    db.run(
        "update booking_entry set state=?,feedback=? where id=?",
        absent ? "ABSENT" : "DONE",
        f.text("feedback", 460),
        b.id());
    long order = b.id("order_id");
    var orderInfo =
        db.one(
            "select p.units from trade_order o join course_product p on p.id=o.product where"
                + " o.id=?",
            order);
    int fulfilled =
        db.count(
            "select count(*) from booking_entry where order_id=? and state in ('ABSENT','DONE')",
            order);
    var value =
        com.sporttutor.trade.Pricing.refund(b.dec("total"), fulfilled - 1, 1, orderInfo.i("units"));
    if (b.ref("pass_id") != null) {
      long pass = b.id("pass_id");
      var card =
          db.one(
              "select p.*,o.total from trade_pass p join trade_order o on o.id=p.origin where"
                  + " p.id=? for update",
              pass);
      // Redemptions consume from the back, refunds from the front of the cent allocation.
      value =
          value.add(
              com.sporttutor.trade.Pricing.refund(
                  card.dec("total"), card.i("units") - card.i("used") - 1, 1, card.i("units")));
      db.run("update trade_pass set frozen=frozen-1,used=used+1 where id=?", pass);
      trade.log(pass, order, "USE", 1);
      if (!absent) promote(db.one("select origin from trade_pass where id=?", pass).id("origin"));
    }
    db.run("update booking_entry set fulfilled_at=now(),value_served=? where id=?", value, b.id());
    if (!absent) {
      boolean perLesson = !java.util.Set.of("PERCENT", "PERSON").contains(b.s("pay_mode"));
      String source = perLesson ? "LESSON-" + b.id("slot") : "ENTRY-" + b.id();
      var rate = b.dec("rate_coach");
      var earning =
          b.s("pay_mode").equals("PERCENT")
              ? value.multiply(rate).movePointLeft(2).setScale(2, java.math.RoundingMode.HALF_UP)
              : rate;
      line(b.id("coach"), source, earning, "授课 · 课次 " + b.id("slot"));
      db.run("update finance_line set campus=? where source=?", b.id("campus"), source);
      promote(order);
    }
    db.notifyUser(b.id("parent"), absent ? "缺勤已登记" : "课程已完成，请查看教练反馈");
  }

  private void promote(long order) {
    var o = trade.lock(order);
    if (o.ref("promoter") != null
        && o.dec("promo_pct").signum() > 0
        && o.dec("total").compareTo(o.dec("refunded")) > 0) {
      var value =
          o.dec("total")
              .subtract(o.dec("refunded"))
              .multiply(o.dec("promo_pct"))
              .movePointLeft(2)
              .setScale(2, java.math.RoundingMode.HALF_UP);
      line(o.id("promoter"), "PROMO-" + order, value, "招生 · 订单 " + order);
    }
  }

  private void line(long coach, String source, Object amount, String memo) {
    db.run(
        "insert into finance_line(coach,source,amount,memo,period) values(?,?,?,?,?) on duplicate"
            + " key update source=source",
        coach,
        source,
        amount,
        memo,
        YearMonth.now().toString());
  }

  public void access(Actor a, long child) {
    if (a.is("COACH")) {
      db.requireActiveFamily(
          db.one("select parent from member_child where id=?", child).id("parent"));
      allow(
          db.count(
                  "select count(*) from booking_entry b join booking_slot s on s.id=b.slot where"
                      + " child=? and coach=? and b.state in ('BOOKED','PRESENT','DONE') and"
                      + " s.ends>now()-interval 30 day",
                  child,
                  a.uid())
              > 0);
    } else db.child(a, child);
  }

  public long task(Actor a, Fields f, String op) {
    if (op.equals("standard")) {
      a.require("ADMIN");
      var scale = f.text("scale", 480);
      String direction = f.choice("direction", "LOW", "HIGH");
      Grading.points(scale, direction.equals("LOW"), f.money("target"));
      return db.add(
          "insert into teaching_standard(region,season,title,unit,direction,target,scale)"
              + " values(?,?,?,?,?,?,?)",
          f.text("region", 40),
          f.range("season", 2000, 2100),
          f.text("title", 70),
          f.text("unit", 10),
          direction,
          f.money("target"),
          scale);
    }
    if (op.equals("submitTask") || op.equals("commentTask")) {
      var t =
          db.one(
              "select t.*,c.parent from teaching_assignment t join member_child c on c.id=t.child"
                  + " where t.id=? for update",
              f.id());
      if (op.equals("submitTask")) {
        a.require("STUDENT");
        db.child(a, t.id("child"));
        check(t.s("state").equals("OPEN"), "已提交");
        long id =
            db.add(
                "insert into teaching_record(child,author,kind,title,body) values(?,?,'TRAIN',?,?)",
                t.id("child"),
                a.uid(),
                t.s("title"),
                f.text("body", 480));
        db.run(
            "update teaching_assignment set state='SUBMITTED',submission=? where id=?", id, t.id());
        db.notifyUser(t.id("teacher"), "课后任务已提交，请点评");
        return id;
      }
      a.require("ADMIN", "COACH");
      allow(a.is("ADMIN") || a.uid() == t.id("teacher"));
      access(a, t.id("child"));
      check(
          db.run(
                  "update teaching_assignment set feedback=?,state='REVIEWED' where id=? and"
                      + " state='SUBMITTED'",
                  f.text("feedback", 440),
                  t.id())
              == 1,
          "任务状态已变化");
      db.notifyUser(t.id("parent"), "教练已点评课后任务");
      return t.id();
    }
    a.require("ADMIN", "COACH");
    if (op.equals("assign") && f.ref("slot") == null) {
      access(a, f.id("child"));
      return assign(f, a.uid(), f.id("child"));
    }
    var slot = db.one("select * from booking_slot where id=? for update", f.id("slot"));
    allow(a.is("ADMIN") || a.uid() == slot.id("coach"));
    int n = 0;
    for (var row :
        db.rows(
            "select * from booking_entry where slot=? and state in ('BOOKED','PRESENT','DONE')"
                + " order by id for update",
            slot.id())) {
      var entry = new Fields(row);
      if (op.equals("assign")) {
        access(a, entry.id("child"));
        assign(f, slot.id("coach"), entry.id("child"));
      } else if (op.equals("checkinAll") && entry.s("state").equals("BOOKED"))
        attend(a, entry, "checkin");
      else if (op.equals("finishAll") && entry.s("state").equals("PRESENT"))
        attend(
            a,
            new Fields(java.util.Map.of("id", entry.id(), "feedback", f.text("feedback", 460))),
            "finish");
      else continue;
      n++;
    }
    check(n > 0, "没有符合条件的学员");
    return db.add(
        "insert into teaching_batch(slot,author,action,affected) values(?,?,?,?)",
        slot.id(),
        a.uid(),
        op,
        n);
  }

  private long assign(Fields f, long teacher, long child) {
    valid(f.time("due").isAfter(LocalDateTime.now()), "截止时间应在未来");
    db.notifyUser(
        db.one("select parent from member_child where id=?", child).id("parent"), "收到课后任务，请在任务页查看");
    return db.add(
        "insert into teaching_assignment(child,teacher,slot,title,details,due) values(?,?,?,?,?,?)",
        child,
        teacher,
        f.ref("slot"),
        f.text("title", 80),
        f.text("details", 480),
        f.time("due"));
  }

  public long record(Actor a, Fields f) {
    access(a, f.id("child"));
    String kind = f.choice("kind", "PLAN", "TEST", "TRAIN", "REPORT");
    allow(!a.is("STUDENT") || kind.equals("TRAIN"));
    if (kind.equals("TEST") && f.ref("standard_id") != null) {
      var standard = db.one("select * from teaching_standard where id=?", f.id("standard_id"));
      var result = f.money("result");
      var score =
          Grading.points(standard.s("scale"), standard.s("direction").equals("LOW"), result);
      return db.add(
          "insert into teaching_record(child,author,kind,title,body,result,unit,standard_id,points)"
              + " values(?,?,?,?,?,?,?,?,?)",
          f.id("child"),
          a.uid(),
          kind,
          standard.s("title"),
          f.text("body", 480),
          result,
          standard.s("unit"),
          standard.id(),
          score);
    }
    return db.add(
        "insert into teaching_record(child,author,kind,title,body,result,unit)"
            + " values(?,?,?,?,?,?,?)",
        f.id("child"),
        a.uid(),
        kind,
        f.text("title", 80),
        f.text("body", 480),
        kind.equals("TEST") ? f.money("result") : null,
        kind.equals("TEST") ? f.text("unit", 10) : null);
  }
}
