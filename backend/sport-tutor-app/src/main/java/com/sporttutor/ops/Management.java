package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.Schedule;
import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class Management {
  private final Store db;
  private final Accounts accounts;
  private final Schedule schedule;

  public Management(Store db, Accounts accounts, Schedule schedule) {
    this.db = db;
    this.accounts = accounts;
    this.schedule = schedule;
  }

  public long create(Actor a, String op, Fields f) {
    a.require("ADMIN", "CAMPUS");
    if (a.is("CAMPUS")) {
      allow(op.equals("venue") || op.equals("substitute"));
      if (op.equals("venue")) a.scope(f.id("campus"));
    }
    switch (op) {
      case "campus":
        return db.add(
            "insert into resource_campus(name,address) values(?,?)",
            f.text("name", 60),
            f.text("address", 160));
      case "venue":
        {
          db.one("select id from resource_campus where active=1 and id=?", f.id("campus"));
          int opens = f.range("opens", 0, 23);
          return db.add(
              "insert into resource_venue(campus,name,fee,capacity,opens,closes,shared,address)"
                  + " values(?,?,?,?,?,?,?,?)",
              f.id("campus"),
              f.text("name", 70),
              f.money("fee"),
              f.range("capacity", 1, 500),
              opens,
              f.range("closes", opens + 1, 24),
              f.yes("shared"),
              f.opt("address", 140));
        }
      case "account":
        {
          String role = f.choice("role", "STUDENT", "COACH", "CAMPUS", "FINANCE", "ADMIN");
          Long campus = Set.of("COACH", "CAMPUS").contains(role) ? f.id("campus") : null;
          if (campus != null) db.one("select id from resource_campus where id=?", campus);
          long uid;
          if (f.ref("uid") == null) uid = accounts.create(f, role, campus);
          else {
            uid = f.id("uid");
            db.one(
                "select id from member_account where id=? and lifecycle=\'ACTIVE\' for update",
                uid);
            db.run("insert into member_role(uid,kind,campus) values(?,?,?)", uid, role, campus);
          }
          if (!role.equals("STUDENT")
              && (role.equals("ADMIN")
                  || f.ref("policy") != null
                  || !f.s("until").isBlank()
                  || !f.s("from").isBlank())) new Policies(db).assign(a, uid, role, f, true);
          if (role.equals("COACH")) {
            valid(f.money("commission").compareTo(new BigDecimal("100")) <= 0, "提成不超过 100%");
            db.run(
                "insert into resource_coach(id,campus,grade,specialty,base,rate,premium,commission)"
                    + " values(?,?,?,?,?,?,?,?)",
                uid,
                campus,
                f.text("grade", 30),
                f.text("specialty", 100),
                f.money("base"),
                f.money("rate"),
                f.money("premium"),
                f.money("commission"));
            String mode = payMode(f);
            db.run(
                "update resource_coach set buffer_minutes=?,credentials=?,pay_mode=? where id=?",
                f.s("buffer_minutes").isEmpty() ? 0 : f.range("buffer_minutes", 0, 180),
                f.opt("credentials", 150),
                mode,
                uid);
            db.run(
                "insert into finance_rate(coach,base,rate,pay_mode,commission,operator_id,reason)"
                    + " select id,base,rate,pay_mode,commission,?,'入职' from resource_coach where"
                    + " id=?",
                a.uid(),
                uid);
          }
          return uid;
        }
      case "qualification":
        {
          allow(a.root());
          String reason = f.text("reason", 170);
          db.one("select id from resource_coach where id=? for update", f.id());
          var deadline = f.s("qualified_until").isEmpty() ? null : f.time("qualified_until");
          boolean strict = f.yes("strict_shift");
          check(
              db.count(
                      "select count(*) from booking_slot s where s.coach=? and s.status<>'VOID' and"
                          + " s.ends>now() and ((? is not null and s.ends>?) or (? and not"
                          + " exists(select 1 from resource_shift w where w.coach=s.coach and"
                          + " w.starts<=s.starts and w.ends>=s.ends)))",
                      f.id(),
                      deadline,
                      deadline,
                      strict)
                  == 0,
              "请先处理不符合资质有效期或排班的课次");
          check(
              db.run(
                      "update resource_coach set"
                          + " strict_shift=?,qualified_until=?,revision=revision+1 where id=? and"
                          + " revision=?",
                      strict,
                      deadline,
                      f.id(),
                      f.i("revision"))
                  == 1,
              "教练资料已变化");
          db.run(
              "insert into"
                  + " resource_qualification(coach,operator_id,strict_shift,qualified_until,reason)"
                  + " values(?,?,?,?,?)",
              f.id(),
              a.uid(),
              strict,
              deadline,
              reason);
          return f.id();
        }
      case "rates":
        {
          var c = db.one("select * from resource_coach where id=? for update", f.id());
          valid(f.money("commission").compareTo(new BigDecimal("100")) <= 0, "提成超限");
          String reason = f.text("reason", 160);
          if (db.count("select count(*) from finance_rate where coach=?", f.id()) == 0)
            db.run(
                "insert into"
                    + " finance_rate(coach,base,rate,pay_mode,commission,operator_id,starts,reason)"
                    + " select id,base,rate,pay_mode,commission,0,'2000-01-01','期初基准' from"
                    + " resource_coach where id=?",
                f.id());
          check(
              db.run(
                      "update resource_coach set"
                          + " base=?,rate=?,pay_mode=?,commission=?,premium=?,buffer_minutes=?,credentials=?,revision=revision+1"
                          + " where id=? and revision=?",
                      f.money("base"),
                      f.money("rate"),
                      payMode(f),
                      f.money("commission"),
                      f.money("premium"),
                      f.range("buffer_minutes", 0, 180),
                      f.opt("credentials", 150),
                      c.id(),
                      f.i("revision"))
                  == 1,
              "已有其他人更新，请刷新");
          return db.add(
              "insert into finance_rate(coach,base,rate,pay_mode,commission,operator_id,reason)"
                  + " select id,base,rate,pay_mode,commission,?,? from resource_coach where id=?",
              a.uid(),
              reason,
              c.id());
        }
      case "toggle":
        {
          String target = f.choice("target", "product", "venue", "coach");
          long id = f.id();
          if (target.equals("product"))
            db.run("update course_product set active=1-active where id=?", id);
          else {
            var table = target.equals("venue") ? "resource_venue" : "resource_coach";
            var row = db.one("select * from " + table + " where id=? for update", id);
            if (row.yes("active"))
              check(
                  db.count(
                          "select count(*) from booking_slot where "
                              + target
                              + "=? and ends>now() and status<>'VOID'",
                          id)
                      == 0,
                  "请先处理已有课次");
            db.run("update " + table + " set active=1-active where id=?", id);
            if (target.equals("coach")) {
              check(
                  db.run(
                          "update member_role set granted=1-granted,revision=revision+1 where uid=?"
                              + " and kind='COACH'",
                          id)
                      == 1,
                  "教练任职缺失");
            }
          }
          return id;
        }
      case "product":
        {
          String kind = f.choice("kind", "SINGLE", "PACK", "CLASS", "GROUP");
          int units = List.of("PACK", "CLASS").contains(kind) ? f.range("units", 1, 100) : 1;
          Long coach = kind.equals("PACK") ? f.ref("coach") : null;
          if (coach != null) db.one("select id from resource_coach where active=1 and id=?", coach);
          long product =
              db.add(
                  "insert into"
                      + " course_product(name,sport,kind,price,duration,units,valid_days,coach,free_venue,cancel_hours,hold_minutes,allow_partial,return_coupon)"
                      + " values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                  f.text("name", 80),
                  f.text("sport", 48),
                  kind,
                  f.money("price"),
                  f.range("duration", 15, 240),
                  units,
                  kind.equals("PACK") ? f.range("valid_days", 1, 1800) : null,
                  coach,
                  f.yes("free_venue"),
                  f.range("cancel_hours", 0, 240),
                  f.range("hold_minutes", 1, 120),
                  f.get("allow_partial") == null || f.yes("allow_partial"),
                  f.get("return_coupon") == null || f.yes("return_coupon"));
          if (kind.equals("PACK")) {
            String venues = f.opt("eligible_venues", 500), grades = f.opt("eligible_grades", 500);
            var credit = f.s("venue_credit").isBlank() ? BigDecimal.ZERO : f.money("venue_credit");
            valid(!f.yes("free_venue") || credit.signum() == 0, "全免与部分抵扣不可同时选择");
            if (!venues.isEmpty())
              for (String v : venues.split(",", -1)) {
                valid(v.matches("[1-9][0-9]{0,17}"), "场地编号无效");
                db.one("select id from resource_venue where id=? and active=1", Long.parseLong(v));
              }
            if (!grades.isEmpty())
              for (String g : grades.split(",", -1)) {
                valid(!g.isBlank() && g.length() <= 30, "等级无效");
                db.one(
                    "select id from resource_coach where binary grade=? and active=1 "
                        + (coach == null ? "" : " and id=" + coach)
                        + " limit 1",
                    g);
              }
            db.run(
                "update course_product set eligible_venues=?,eligible_grades=?,venue_credit=? where"
                    + " id=?",
                venues,
                grades,
                credit,
                product);
          }
          if (!kind.equals("PACK") && !f.s("eligible_grades").isEmpty()) {
            String grades = f.text("eligible_grades", 500);
            for (String grade : grades.split(",", -1)) {
              valid(!grade.isBlank() && grade.length() <= 30, "等级无效");
              db.one(
                  "select id from resource_coach where binary grade=? and active=1 limit 1", grade);
            }
            db.run("update course_product set eligible_grades=? where id=?", grades, product);
          }
          return product;
        }
      case "substitute":
        {
          a.scope(
              db.one("select campus from resource_coach where id=?", f.id("coach")).id("campus"));
          var s = db.one("select * from booking_slot where id=? for update", f.id());
          a.scope(s.id("campus"));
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
          schedule.available(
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
      case "campaign":
        {
          valid(f.time("expires").isAfter(LocalDateTime.now()), "有效期已过");
          if (f.ref("target") != null)
            db.one(
                "select r.uid from member_role r join member_account a on a.id=r.uid where r.uid=?"
                    + " and r.kind='STUDENT' and r.granted=1 and a.enabled=1 and"
                    + " a.lifecycle='ACTIVE' for share",
                f.id("target"));
          if (f.ref("product") != null)
            db.one("select id from course_product where id=?", f.id("product"));
          if (f.ref("campus") != null)
            db.one("select id from resource_campus where id=?", f.id("campus"));
          valid(
              f.s("begins").isEmpty() || f.time("begins").isBefore(f.time("expires")), "发放起止时间错误");
          if (f.yes("percent")) f.range("discount", 1, 100);
          valid(f.money("discount").signum() > 0, "优惠需大于零");
          return db.add(
              "insert into"
                  + " marketing_campaign(name,discount,threshold,remaining,expires,target,product,percent,mode,begins,campus)"
                  + " values(?,?,?,?,?,?,?,?,?,?,?)",
              f.text("name", 56),
              f.money("discount"),
              f.money("threshold"),
              f.range("remaining", 1, 100000),
              f.time("expires"),
              f.ref("target"),
              f.ref("product"),
              f.yes("percent"),
              f.s("mode").isBlank() ? "MANUAL" : f.choice("mode", "MANUAL", "NEW"),
              f.s("begins").isEmpty() ? null : f.time("begins"),
              f.ref("campus"));
        }
      case "pauseCampaign":
        check(
            db.run(
                    "update marketing_campaign set active=? where id=? and active<>?",
                    f.range("active", 0, 1),
                    f.id(),
                    f.i("active"))
                == 1,
            "发放状态已变");
        return f.id();
      case "reply":
      case "assignTicket":
      case "closeTicket":
        {
          var ticket =
              db.one("select * from ops_ticket where id=? and state<>'CLOSED' for update", f.id());
          if (op.equals("assignTicket")) {
            db.one(
                "select r.uid from member_role r join member_account a on r.uid=a.id where r.uid=?"
                    + " and r.kind='ADMIN' and r.granted=1 and a.enabled=1",
                f.id("assignee"));
            db.run(
                "update ops_ticket set assignee=?,state='ASSIGNED' where id=?",
                f.id("assignee"),
                f.id());
            db.notifyUser(f.id("assignee"), "有工单待处理 #" + f.id());
            return f.id();
          }
          if (op.equals("closeTicket")) {
            check(ticket.s("state").equals("REPLIED"), "请先答复用户");
            db.run("update ops_ticket set state='CLOSED',closed_at=now() where id=?", f.id());
          } else {
            db.run(
                "update ops_ticket set state='REPLIED',reply=? where id=?",
                f.text("reply", 480),
                f.id());
            db.run(
                "insert into ops_followup(ticket,author,note) values(?,?,?)",
                f.id(),
                a.uid(),
                f.s("reply"));
          }
          db.notifyUser(ticket.id("owner"), "客服工单已更新 #" + f.id());
          return f.id();
        }
      case "hide":
        check(
            db.run(
                    "update booking_entry set published=0,moderation=? where id=? and score is not"
                        + " null",
                    f.text("reason", 160),
                    f.id())
                == 1,
            "评价不存在");
        return f.id();
      case "publish":
        check(
            db.run(
                    "update booking_entry set published=1,moderation=null where id=? and score is"
                        + " not null",
                    f.id())
                == 1,
            "评价不存在");
        return f.id();
      case "announce":
        db.notifyUser(0, f.text("body", 350));
        return 0;
      default:
        throw new Fault(400, "操作不存在");
    }
  }

  private String payMode(Fields f) {
    String mode =
        f.s("pay_mode").isBlank() ? "LESSON" : f.choice("pay_mode", "LESSON", "PERSON", "PERCENT");
    valid(
        !mode.equals("PERCENT") || f.money("rate").compareTo(BigDecimal.valueOf(100)) <= 0, "比例超限");
    return mode;
  }

  public long finance(Actor a, String op, Fields f) {
    if (op.equals("confirmBill")) {
      a.require("COACH");
      check(
          db.run(
                  "update finance_bill set state=?,note=? where id=? and coach=? and state='OPEN'",
                  f.s("note").isEmpty() ? "CONFIRMED" : "DISPUTED",
                  f.opt("note", 150),
                  f.id(),
                  a.uid())
              == 1,
          "账单已处理");
      return f.id();
    }
    a.require("ADMIN", "FINANCE");
    if (op.equals("payBill")) {
      check(
          db.run(
                  "update finance_bill set state='PAID',note=? where id=? and state='CONFIRMED'",
                  f.text("note", 150),
                  f.id())
              == 1,
          "请先核对账单");
      return f.id();
    }
    if (op.equals("reverseExpense")) {
      var e = db.one("select * from finance_line where id=? and coach is null for update", f.id());
      check(e.s("source").startsWith("COST-") && e.ref("reversed_by") == null, "支出已冲销或非原始记录");
      long reversal =
          db.add(
              "insert into"
                  + " finance_line(source,amount,memo,period,campus,operator_id,category,expense_day)"
                  + " values(?,?,?,?,?,?,?,curdate())",
              "VOID-" + e.id(),
              e.dec("amount").negate(),
              f.text("reason", 160),
              YearMonth.now().toString(),
              e.ref("campus"),
              a.uid(),
              e.s("category"));
      db.run("update finance_line set reversed_by=? where id=?", reversal, e.id());
      return reversal;
    }
    String period = YearMonth.parse(f.s("period")).toString();
    if (op.equals("expense")) {
      if (f.ref("campus") != null)
        db.one("select id from resource_campus where id=?", f.id("campus"));
      var day =
          f.s("expense_day").isBlank() ? LocalDate.now() : LocalDate.parse(f.s("expense_day"));
      valid(
          YearMonth.from(day).toString().equals(period)
              && !day.isAfter(LocalDate.now())
              && f.money("amount").signum() > 0,
          "请选择当月实际支出日期和正数金额");
      return db.add(
          "insert into"
              + " finance_line(source,amount,memo,period,campus,operator_id,category,expense_day,proof)"
              + " values(?,?,?,?,?,?,?,?,?)",
          "COST-" + UUID.randomUUID(),
          f.money("amount"),
          f.text("memo", 180),
          period,
          f.ref("campus"),
          a.uid(),
          f.opt("category", 30),
          day,
          f.opt("proof", 140));
    }
    var c = db.one("select * from resource_coach where id=? for update", f.id("coach"));
    if (op.equals("adjust")) {
      check(
          db.count(
                  "select count(*) from finance_bill where coach=? and period=? and"
                      + " state<>'DISPUTED'",
                  c.id(),
                  period)
              == 0,
          "已出账，请在下期调整");
      return db.add(
          "insert into finance_line(coach,source,amount,memo,period) values(?,?,?,?,?)",
          c.id(),
          "ADJ-" + UUID.randomUUID(),
          f.money("amount").multiply(BigDecimal.valueOf(f.yes("negative") ? -1 : 1)),
          f.text("memo", 180),
          period);
    }
    valid(YearMonth.parse(period).isBefore(YearMonth.now()), "仅可结算已结束月份");
    var base =
        db.one(
                """
select coalesce((select base from finance_bill where coach=? and period=?),
(select base from finance_rate where coach=? and starts<? order by starts desc,id desc limit 1),
(select base from finance_rate where coach=? order by starts,id limit 1),?) salary
""",
                c.id(),
                period,
                c.id(),
                YearMonth.parse(period).plusMonths(1).atDay(1),
                c.id(),
                c.dec("base"))
            .dec("salary");
    var total =
        db.one(
                "select coalesce(sum(amount),0) extra from finance_line where coach=? and period=?",
                c.id(),
                period)
            .dec("extra")
            .add(base);
    if (db.run(
            "update finance_bill set state='OPEN',total=?,base=?,note=null where coach=? and"
                + " period=? and state='DISPUTED'",
            total,
            base,
            c.id(),
            period)
        == 1) return c.id();
    return db.add(
        "insert into finance_bill(coach,period,base,total,state) values(?,?,?,?,'OPEN')",
        c.id(),
        period,
        base,
        total);
  }
}
