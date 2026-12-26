package com.sporttutor.trade;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.Schedule;
import com.sporttutor.core.*;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class Trade {
  private final Store db;
  private final Schedule schedule;

  public Trade(Store db, Schedule schedule) {
    this.db = db;
    this.schedule = schedule;
  }

  public void log(long pass, long order, String action, int count) {
    db.run(
        "insert into trade_pass_log(pass_id,order_id,action,units) values(?,?,?,?)",
        pass,
        order,
        action,
        count);
  }

  public long order(Actor a, Fields f) {
    a.require("STUDENT", "ADMIN");
    var child = db.child(a, f.id("child"));
    long buyer = child.id("parent");
    var p =
        db.one("select * from course_product where id=? and active=1 for share", f.id("product"));
    boolean pack = p.s("kind").equals("PACK");
    if (pack && p.ref("coach") != null)
      db.one(
          "select c.id from resource_coach c join member_account a on c.id=a.id where c.id=? and"
              + " c.active=1 and a.enabled=1 for share",
          p.id("coach"));
    Long pass = f.ref("pass_id"), coupon = f.ref("coupon");
    valid(pass == null || p.s("kind").equals("SINGLE"), "课时包仅用于单次私教");
    BigDecimal fee = BigDecimal.ZERO, amount = p.dec("price"), discount = BigDecimal.ZERO;
    Long campus = null;
    List<Long> slots = new ArrayList<>();
    var expires = LocalDateTime.now().plusMinutes(p.i("hold_minutes"));
    if (!pack) {
      for (var row :
          db.rows(
              "select * from booking_slot where product=? and series_id=? order by id for update",
              p.id(),
              f.id("slot"))) {
        var s = new Fields(row);
        schedule.room(s.id(), child.id(), 0);
        campus = s.id("campus");
        if (s.ref("request_id") != null && !p.s("kind").equals("GROUP")) {
          var r = db.one("select * from booking_request where id=?", s.id("request_id"));
          allow(r.id("child") == child.id() && r.s("state").equals("OFFER"));
        }
        if (s.time("starts").isBefore(expires)) expires = s.time("starts");
        if (s.get("deadline") != null && !s.s("status").equals("FORMED")) {
          check(s.time("deadline").isAfter(LocalDateTime.now()), "成团已截止");
          if (s.time("deadline").isBefore(expires)) expires = s.time("deadline");
        }
        var coach =
            db.one(
                "select c.premium,c.grade from resource_coach c join member_account m on m.id=c.id"
                    + " where c.id=? and c.active=1 and m.enabled=1 for share",
                s.id("coach"));
        check(
            db.count(
                    "select count(*) from member_role where uid=? and kind='COACH' and granted=1"
                        + " and (valid_from is null or valid_from<=?) and (valid_until is null or"
                        + " valid_until>=?)",
                    s.id("coach"),
                    s.time("starts"),
                    s.time("ends"))
                == 1,
            "教练任职有变，请联系平台");
        BigDecimal venue =
            s.ref("venue") == null
                ? BigDecimal.ZERO
                : db.one("select fee from resource_venue where id=? and active=1", s.id("venue"))
                    .dec("fee");
        if (pass != null) {
          var card =
              db.one(
                  "select * from trade_pass where id=? and child=? for update", pass, child.id());
          check(
              card.s("sport").equals(p.s("sport"))
                  && card.i("duration") == p.i("duration")
                  && card.time("expires").isAfter(s.time("starts")),
              "卡种、时长或有效期不匹配");
          check(card.ref("coach") == null || card.id("coach") == s.id("coach"), "不适用此教练");
          venue = Benefits.venue(card, s, coach, venue);
          amount = card.ref("coach") == null ? coach.dec("premium") : BigDecimal.ZERO;
          check(
              db.run(
                      "update trade_pass set frozen=frozen+1 where id=? and"
                          + " frozen+used+returned+reserved<units",
                      pass)
                  == 1,
              "可用次数不足");
        } else if (p.s("kind").equals("SINGLE")) amount = amount.add(coach.dec("premium"));
        fee = fee.add(venue);
        slots.add(s.id());
      }
      check(slots.size() == p.i("units"), "课表已变化");
    }
    var early = new Benefits(db).hold(buyer, p, f);
    amount = amount.add(fee).subtract(early);
    if (coupon != null) {
      var c =
          db.one(
              "select g.* from marketing_coupon c join marketing_campaign g on g.id=c.campaign"
                  + " where c.id=? and owner=? and state='READY' and expires>now() for update",
              coupon,
              buyer);
      check(
          (c.ref("product") == null || c.id("product") == p.id())
              && (c.ref("campus") == null || Objects.equals(campus, c.ref("campus")))
              && amount.compareTo(c.dec("threshold")) >= 0,
          "优惠券条件不符");
      discount =
          c.yes("percent")
              ? Pricing.portion(amount, c.dec("discount").intValueExact(), 100)
              : c.dec("discount").min(amount);
      db.run("update marketing_coupon set state='HELD' where id=?", coupon);
    }
    amount = amount.subtract(discount);
    check(amount.compareTo(f.money("expected")) == 0, "价格发生变化，请刷新核对");
    var owner =
        db.one(
            "select a.inviter,coalesce(c.commission,0) pct from member_account a left join"
                + " resource_coach c on c.id=a.inviter where a.id=?",
            buyer);
    long id =
        db.add(
            "insert into"
                + " trade_order(code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,coupon,promoter,promo_pct)"
                + " values(?,?,?,?,?,?,?,?,?,'PENDING',?,?,?,?)",
            UUID.randomUUID().toString(),
            buyer,
            child.id(),
            p.id(),
            p.s("name"),
            amount,
            discount,
            fee,
            p.i("cancel_hours"),
            expires,
            coupon,
            owner.ref("inviter"),
            owner.dec("pct"));
    db.run(
        "update trade_order set offer_id=?,early_discount=?,allow_partial=?,return_coupon=? where"
            + " id=?",
        f.ref("offer_id"),
        early,
        p.i("allow_partial"),
        p.i("return_coupon"),
        id);
    for (long slot : slots)
      db.run(
          "insert into booking_entry(slot,child,order_id,pass_id,state) values(?,?,?,?,'HOLD')",
          slot,
          child.id(),
          id,
          pass);
    if (pass != null) log(pass, id, "FREEZE", 1);
    if (amount.signum() == 0) paid(lock(id), "FREE");
    return id;
  }

  public Fields lock(long id) {
    return db.one("select * from trade_order where id=? for update", id);
  }

  public void pay(Actor a, Fields f, String op, boolean local) {
    var o = lock(f.id());
    if (op.equals("clearReceipt")) {
      a.require("ADMIN", "FINANCE");
      allow(a.uid() != o.id("offline_by"));
      check(o.yes("needs_check"), "无需核查");
      db.run(
          "update trade_order set needs_check=0,checked_at=now(),reviewed_by=?,check_note=? where"
              + " id=?",
          a.uid(),
          f.text("reason", 170),
          o.id());
      return;
    }
    if (op.equals("pay") || op.equals("offline"))
      check(
          db.count(
                  "select count(*) from trade_mock_channel where order_id=? and state in"
                      + " ('CAPTURED','EXCEPTION')",
                  o.id())
              == 0,
          "支付结果核查中，请勿重复付款");
    if (op.equals("offline")) {
      check(o.time("expires").isAfter(LocalDateTime.now()), "订单已过期");
      a.require("ADMIN");
      check(
          o.s("state").equals("PENDING") && o.dec("total").compareTo(f.money("amount")) == 0,
          "收款状态或金额不匹配");
      db.run(
          "update trade_order set"
              + " state='REVIEW',submitted_at=now(),review_reason=null,offline_method=?,offline_by=?,proof=?"
              + " where id=?",
          f.s("method").isBlank() ? "CASH" : f.choice("method", "CASH", "TRANSFER", "QR"),
          a.uid(),
          f.text("proof", 150),
          o.id());
      db.run(
          "insert into trade_review_log(order_id,operator_id,action,proof) values(?,?,'SUBMIT',?)",
          o.id(),
          a.uid(),
          f.s("proof"));
      return;
    }
    boolean mock = op.equals("pay");
    if (mock) {
      allow(local && a.is("STUDENT") && o.id("buyer") == a.uid());
    } else {
      a.require("FINANCE", "ADMIN");
      check(o.s("state").equals("REVIEW"), "收款状态已变化");
      allow(o.id("offline_by") != a.uid());
      db.run(
          "insert into trade_review_log(order_id,operator_id,action,proof,note) values(?,?,?,?,?)",
          o.id(),
          a.uid(),
          op,
          o.s("proof"),
          f.opt("reason", 170));
      db.run("update trade_order set reviewed_by=?,checked_at=now() where id=?", a.uid(), o.id());
      if (op.equals("rejectOffline")) {
        db.run(
            "update trade_order set state='PENDING',review_reason=? where id=?",
            f.text("reason", 170),
            o.id());
        db.notifyUser(o.id("buyer"), "线下收款复核未通过，请联系平台核实");
        return;
      }
    }
    if (o.s("state").equals("PAID")) return;
    check(
        o.s("state").equals(mock ? "PENDING" : "REVIEW")
            && o.time("expires").isAfter(LocalDateTime.now()),
        "订单已超时或状态已变更");
    paid(o, mock ? "MOCK" : "OFFLINE");
  }

  // A simulated debit commits before its notification. A later scan can recover a lost callback.
  public long channel(Actor a, Fields f, boolean local) {
    a.require("STUDENT");
    allow(local);
    var o = lock(f.id());
    allow(o.id("buyer") == a.uid());
    check(
        o.s("state").equals("PENDING") && o.time("expires").isAfter(LocalDateTime.now()), "订单不可付款");
    String scenario = f.choice("scenario", "DELAY", "LOST", "FAIL", "CANCEL", "MISMATCH");
    boolean charged = !Set.of("FAIL", "CANCEL").contains(scenario);
    String ref = charged ? "PAY-" + o.id() : "ATTEMPT-" + UUID.randomUUID();
    return db.add(
        "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)"
            + " values(?,?,?,?,?,timestampadd(second,?,now()))",
        o.id(),
        ref,
        !charged
            ? BigDecimal.ZERO
            : scenario.equals("MISMATCH") ? o.dec("total").add(BigDecimal.ONE) : o.dec("total"),
        scenario,
        charged ? "CAPTURED" : scenario,
        scenario.equals("LOST") ? 15 : 4);
  }

  public void settle(long receipt, Actor operator, Fields f) {
    var row = db.one("select order_id from trade_mock_channel where id=?", receipt);
    var o = lock(row.id("order_id"));
    var ch = db.one("select * from trade_mock_channel where id=? for update", receipt);
    if (operator != null) operator.require("FINANCE", "ADMIN");
    if (Set.of("POSTED", "REVERSED").contains(ch.s("state"))) return;
    if (ch.s("state").equals("EXCEPTION")) {
      check(operator != null, "差异待核查");
      reverse(ch, o, f.text("reason", 160));
      return;
    }
    check(ch.s("state").equals("CAPTURED"), "该记录无扣款");
    if (o.dec("total").compareTo(ch.dec("amount")) != 0) {
      db.run("update trade_mock_channel set state='EXCEPTION' where id=?", receipt);
      db.notifyUser(o.id("buyer"), "模拟渠道金额异常，正在核查");
    } else if (!o.s("state").equals("PENDING") || !o.time("expires").isAfter(LocalDateTime.now())) {
      reverse(ch, o, "已关单、超时或其他渠道已处理");
    } else {
      paid(o, "MOCK_ASYNC");
      db.run("update trade_mock_channel set state='POSTED' where id=?", receipt);
    }
  }

  private void reverse(Fields ch, Fields o, String reason) {
    db.run(
        "update trade_mock_channel set state='REVERSED',resolution=? where id=?", reason, ch.id());
    db.run(
        "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)"
            + " values(?,?,?,'REVERSAL','REVERSED',now())",
        o.id(),
        "REV-" + ch.id(),
        ch.dec("amount").negate());
    db.notifyUser(o.id("buyer"), "模拟扣款已原路冲回，未新增预约");
  }

  private void paid(Fields o, String channel) {
    if (channel.equals("MOCK"))
      db.run(
          "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)"
              + " values(?,?,?,'INSTANT','POSTED',now())",
          o.id(),
          "PAY-" + o.id(),
          o.dec("total"));
    if (channel.equals("MOCK_ASYNC")) channel = "MOCK";
    long id = o.id();
    db.run("update trade_order set state='PAID' where id=?", id);
    db.run(
        "insert into trade_cash(order_id,reference_id,amount,channel) values(?,?,?,?)",
        id,
        "PAY-" + id,
        o.dec("total"),
        channel);
    db.run("update marketing_coupon set state='USED' where id=?", o.ref("coupon"));
    var p = db.one("select * from course_product where id=?", o.id("product"));
    if (p.s("kind").equals("PACK")) {
      long pass =
          db.add(
              "insert into"
                  + " trade_pass(origin,child,sport,duration,coach,free_venue,units,expires,venue_credit,eligible_venues,eligible_grades)"
                  + " values(?,?,?,?,?,?,?,?,?,?,?)",
              id,
              o.id("child"),
              p.s("sport"),
              p.i("duration"),
              p.ref("coach"),
              p.i("free_venue"),
              p.i("units"),
              LocalDateTime.now().plusDays(p.i("valid_days")),
              p.dec("venue_credit"),
              p.s("eligible_venues"),
              p.s("eligible_grades"));
      log(pass, id, "ISSUE", p.i("units"));
    } else if (p.s("kind").equals("GROUP")) {
      joinGroup(id);
    } else db.run("update booking_entry set state='BOOKED' where order_id=?", id);
    db.notifyUser(o.id("buyer"), o.s("title") + " · 已确认收款，请在课表或课时卡中查看");
  }

  private void joinGroup(long id) {
    var s =
        db.one(
            "select s.* from booking_slot s join booking_entry b on b.slot=s.id where"
                + " b.order_id=? for update",
            id);
    check(!s.s("status").equals("VOID"), "拼课已取消");
    db.run("update booking_entry set state='WAIT' where order_id=?", id);
    if (s.s("status").equals("FORMED")
        || db.count("select count(*) from booking_entry where slot=? and state='WAIT'", s.id())
            >= s.i("minimum")) {
      db.run("update booking_slot set status='FORMED' where id=?", s.id());
      db.run("update booking_entry set state='BOOKED' where slot=? and state='WAIT'", s.id());
    }
  }

  public void cancel(Actor a, long id) {
    a.require("ADMIN", "STUDENT");
    var o = lock(id);
    allow(a.is("ADMIN") || o.id("buyer") == a.uid());
    check(o.s("state").equals("PENDING"), "仅待支付订单可关闭");
    release(o, false);
  }

  public void release(Fields o, boolean refund) {
    for (var row : db.rows("select * from booking_entry where order_id=? for update", o.id())) {
      var b = new Fields(row);
      check(Set.of("HOLD", "BOOKED", "WAIT", "PAUSED").contains(b.s("state")), "已开始履约");
      if (b.ref("pass_id") != null) {
        db.run("update trade_pass set frozen=frozen-1 where id=?", b.id("pass_id"));
        log(b.id("pass_id"), o.id(), "UNFREEZE", 1);
      }
    }
    db.run("update booking_entry set state='CANCEL' where order_id=?", o.id());
    for (var row : db.rows("select distinct slot from booking_entry where order_id=?", o.id()))
      schedule.promote(new Fields(row).id("slot"));
    if (o.s("state").equals("REVIEW"))
      db.run("update trade_order set needs_check=1 where id=?", o.id());
    new Benefits(db).release(o);
    if (!refund || o.yes("return_coupon"))
      db.run("update marketing_coupon set state='READY' where id=?", o.ref("coupon"));
    db.run("update trade_order set state=? where id=?", refund ? "REFUNDED" : "CLOSED", o.id());
    db.notifyUser(o.id("buyer"), o.s("title") + (refund ? " · 已退订" : " · 已关闭，名额已释放"));
  }

  public record RefundQuote(BigDecimal amount, int units, int attended) {}

  @org.springframework.transaction.annotation.Transactional(
      isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
  public RefundQuote preview(Actor a, Fields f) {
    return quote(a, f, lock(f.id()), false);
  }

  public long request(Actor a, Fields f) {
    var o = lock(f.id());
    RefundQuote q = quote(a, f, o, true);
    if (!f.s("expected").isEmpty())
      check(q.amount().compareTo(f.money("expected")) == 0, "退款金额变化，请重新试算");
    db.run("update booking_entry set state='PAUSED' where order_id=? and state='WAIT'", o.id());
    db.run("update trade_order set state='REFUNDING' where id=?", o.id());
    return db.add(
        "insert into trade_refund(requested_by,order_id,units,amount,reason,state,attended)"
            + " values(?,?,?,?,?,'REQUEST',?)",
        a.uid(),
        o.id(),
        q.units(),
        q.amount(),
        f.text("reason", 180),
        q.attended());
  }

  private RefundQuote quote(Actor a, Fields f, Fields o, boolean reserve) {
    a.require("ADMIN", "STUDENT");
    allow(a.is("ADMIN") || o.id("buyer") == a.uid());
    int attended = 0;
    check(o.s("state").equals("PAID"), "当前不可退款");
    var cards = db.rows("select * from trade_pass where origin=? for update", o.id());
    int count = 0;
    var value = o.dec("total");
    if (!cards.isEmpty()) {
      var card = new Fields(cards.getFirst());
      count = f.range("units", 1, card.i("units"));
      check(o.yes("allow_partial") || count == card.i("units"), "该产品只允许未使用整包退回");
      check(
          card.i("units") - card.i("used") - card.i("returned") - card.i("frozen") >= count,
          "可退次数不足");
      value = Pricing.refund(value, card.i("returned"), count, card.i("units"));
      if (reserve) {
        db.run("update trade_pass set reserved=? where id=?", count, card.id());
        log(card.id(), o.id(), "RESERVE", count);
      }
    } else {
      var product = db.one("select kind,units from course_product where id=?", o.id("product"));
      boolean fixed = product.s("kind").equals("CLASS");
      for (var row :
          db.rows(
              "select b.state,s.starts,s.status from booking_entry b join booking_slot s on"
                  + " s.id=b.slot where order_id=? for update",
              o.id())) {
        var b = new Fields(row);
        if (fixed) {
          if (Set.of("MOVED", "CANCEL", "LEAVE").contains(b.s("state"))) continue;
          if (Set.of("DONE", "ABSENT").contains(b.s("state"))) {
            attended++;
            continue;
          }
        }
        check(
            List.of("BOOKED", "WAIT").contains(b.s("state"))
                && (a.is("ADMIN")
                    || (!b.s("status").equals("FORMED")
                        && b.time("starts")
                            .minusHours(o.i("cancel_hours"))
                            .isAfter(LocalDateTime.now()))),
            "已履约、已成团或超过取消时限");
      }
    }
    if (attended > 0) {
      int units = db.one("select units from course_product where id=?", o.id("product")).i("units");
      check(o.yes("allow_partial") && attended < units, "该班已结束或不支持中途退班");
      value = value.subtract(Pricing.portion(value, attended, units));
    }
    return new RefundQuote(value, count, attended);
  }

  public void processRefund(Actor a, Fields f, String op) {
    long id = f.id();
    var row = db.one("select order_id from trade_refund where id=?", id);
    var o = lock(row.id("order_id"));
    var r = db.one("select * from trade_refund where id=? for update", id);
    if (op.equals("withdrawRefund")) {
      a.require("STUDENT");
      allow(a.uid() == o.id("buyer") && !r.yes("mandatory"));
      check(r.s("state").equals("REQUEST"), "仅可撤回待审核退款");
      check(r.ref("requested_by") == null || r.id("requested_by") == a.uid(), "仅可撤回本人申请");
      decide(id, false);
      db.run("update trade_refund set state='WITHDRAWN' where id=?", id);
      return;
    }
    a.require("ADMIN", "FINANCE");
    if (op.equals("payout")) {
      check(
          r.s("state").equals("PAYOUT") && r.dec("amount").compareTo(f.money("amount")) == 0,
          "待退金额或状态不符");
      db.run(
          "update trade_refund set state='VERIFY',payout_by=?,proof=?,method=? where id=?",
          a.uid(),
          f.text("proof", 150),
          f.choice("method", "QR", "TRANSFER", "CASH"),
          id);
      return;
    }
    if (op.equals("verifyRefund")) {
      check(r.s("state").equals("VERIFY"), "未登记退款");
      allow(a.uid() != r.id("payout_by"));
      db.run(
          "update trade_refund set checked_at=now(),verified_by=?,state='REQUEST' where id=?",
          a.uid(),
          id);
      complete(id, true);
      return;
    }
    f.choice("approve", "1", "0", "true", "false");
    allow(r.ref("requested_by") == null || a.uid() != r.id("requested_by"));
    db.run(
        "update trade_refund set decided_by=?,decision_note=? where id=?",
        a.uid(),
        f.opt("reason", 170),
        id);
    decide(id, f.yes("approve"));
  }

  private void decide(long id, boolean approve) {
    var r = db.one("select * from trade_refund where id=? and state='REQUEST' for update", id);
    if (approve
        && db.count(
                "select count(*) from trade_cash where reference_id=? and channel='OFFLINE'",
                "PAY-" + r.id("order_id"))
            > 0) {
      db.run("update trade_refund set state='PAYOUT' where id=?", id);
      return;
    }
    complete(id, approve);
  }

  private void complete(long id, boolean approve) {
    var r = db.one("select * from trade_refund where id=? and state='REQUEST' for update", id);
    var o = lock(r.id("order_id"));
    check(o.s("state").equals("REFUNDING"), "退款状态已改变");
    db.run("update trade_refund set state=? where id=?", approve ? "DONE" : "REJECTED", id);
    db.run("update trade_order set state='PAID' where id=?", o.id());
    if (!approve
        && db.count(
                "select count(*) from booking_entry where order_id=? and state='PAUSED'", o.id())
            > 0) joinGroup(o.id());
    if (r.i("units") > 0) {
      var card = db.one("select * from trade_pass where origin=? for update", o.id());
      db.run(
          "update trade_pass set reserved=0,returned=returned+? where id=?",
          approve ? r.i("units") : 0,
          card.id());
      log(card.id(), o.id(), approve ? "RETURN" : "RESTORE", r.i("units"));
      if (approve && card.i("returned") + r.i("units") == card.i("units")) release(o, true);
    } else if (approve
        && (r.i("attended") > 0
            || db.count(
                    "select count(*) from booking_entry where order_id=? and state in"
                        + " ('MOVED','LEAVE','CANCEL')",
                    o.id())
                > 0)) {
      db.run(
          "update booking_entry set state='CANCEL' where order_id=? and state in"
              + " ('BOOKED','LEAVE')",
          o.id());
      db.run(
          "update trade_order set state=? where id=?",
          r.i("attended") > 0 ? "PARTIAL" : "REFUNDED",
          o.id());
      if (r.i("attended") == 0) new Benefits(db).release(o);
      if (r.i("attended") == 0 && o.yes("return_coupon"))
        db.run("update marketing_coupon set state='READY' where id=?", o.ref("coupon"));
    } else if (approve) release(o, true);
    if (approve) {
      db.run("update trade_order set refunded=refunded+? where id=?", r.dec("amount"), o.id());
      if (o.ref("promoter") != null && (r.i("units") > 0 || r.i("attended") > 0)) {
        var prior =
            db.one(
                    "select coalesce(sum(amount),0) credited from finance_line where coach=? and"
                        + " (source=? or source like ?)",
                    o.id("promoter"),
                    "PROMO-" + o.id(),
                    "REV-" + o.id() + "-%")
                .dec("credited");
        if (prior.signum() > 0) {
          var net = o.dec("total").subtract(o.dec("refunded")).subtract(r.dec("amount"));
          var delta =
              net.multiply(o.dec("promo_pct"))
                  .movePointLeft(2)
                  .setScale(2, RoundingMode.HALF_UP)
                  .subtract(prior);
          if (delta.signum() != 0)
            db.run(
                "insert into finance_line(coach,source,amount,memo,period) values(?,?,?,?,?)",
                o.id("promoter"),
                "REV-" + o.id() + "-" + id,
                delta,
                "退次冲回招生提成 · 订单 " + o.id(),
                YearMonth.now().toString());
        }
      }
      db.run(
          "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due) select"
              + " order_id,?,?,'REFUND','POSTED',now() from trade_cash where reference_id=? and"
              + " channel='MOCK'",
          "REF-" + id,
          r.dec("amount").negate(),
          "PAY-" + o.id());
      db.run(
          "insert into trade_cash(order_id,reference_id,amount,channel) select order_id,?,?,channel"
              + " from trade_cash where reference_id=?",
          "REF-" + id,
          r.dec("amount").negate(),
          "PAY-" + o.id());
    }
    db.notifyUser(
        o.id("buyer"), o.s("title") + (approve ? " · 已退款 ¥" + r.s("amount") : " · 退款申请结束，已恢复原状态"));
  }

  public void expire(long id) {
    var o = lock(id);
    if (List.of("PENDING", "REVIEW").contains(o.s("state"))
        && !o.time("expires").isAfter(LocalDateTime.now())) release(o, false);
  }

  public void disband(long slot) {
    var s = db.one("select * from booking_slot where id=? for update", slot);
    if (!s.s("status").equals("OPEN") || s.time("deadline").isAfter(LocalDateTime.now())) return;
    db.run("update booking_slot set status='VOID' where id=?", slot);
    for (var item :
        db.rows(
            "select order_id from booking_entry where slot=? and state in ('HOLD','WAIT','PAUSED')",
            slot)) {
      var o = lock(new Fields(item).id("order_id"));
      if (o.s("state").equals("PAID")) {
        long refund =
            request(
                new Actor(0, "ADMIN", null), new Fields(Map.of("id", o.id(), "reason", "未达到成团人数")));
        decide(refund, true);
      } else if (o.s("state").equals("REFUNDING")) {
        var r =
            db.one(
                "select * from trade_refund where order_id=? and state in"
                    + " ('REQUEST','PAYOUT','VERIFY')",
                o.id());
        if (r.s("state").equals("REQUEST")) decide(r.id(), true);
      } else release(o, false);
    }
  }
}
