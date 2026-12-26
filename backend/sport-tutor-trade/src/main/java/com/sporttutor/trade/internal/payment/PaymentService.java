package com.sporttutor.trade.internal.payment;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.trade.internal.passbook.PassLedger;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import com.sporttutor.trade.internal.order.OrderLifecycle;
import com.sporttutor.trade.internal.order.domain.OrderState;

@Service
public class PaymentService {
  private final Store db;
  private final PassLedger passes;
  private final OrderLifecycle orders;

  public PaymentService(Store db, OrderLifecycle orders, PassLedger passes) {
    this.db = db;
    this.passes = passes;
    this.orders = orders;
  }

  public void pay(Actor a, Fields f, String op, boolean local) {
    var o = orders.lock(f.id());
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
      orders.transition(o, OrderState.REVIEW);
      db.run(
          "update trade_order set"
              + " submitted_at=now(),review_reason=null,offline_method=?,offline_by=?,proof=?"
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
        orders.transition(o, OrderState.PENDING);
        db.run(
            "update trade_order set review_reason=? where id=?",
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
    var o = orders.lock(f.id());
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
    var o = orders.lock(row.id("order_id"));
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

  public void paid(Fields o, String channel) {
    if (channel.equals("MOCK"))
      db.run(
          "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)"
              + " values(?,?,?,'INSTANT','POSTED',now())",
          o.id(),
          "PAY-" + o.id(),
          o.dec("total"));
    if (channel.equals("MOCK_ASYNC")) channel = "MOCK";
    long id = o.id();
    orders.transition(o, OrderState.PAID);
    db.run(
        "insert into trade_cash(order_id,reference_id,amount,channel) values(?,?,?,?)",
        id,
        "PAY-" + id,
        o.dec("total"),
        channel);
    db.run("update marketing_coupon set state='USED' where id=?", o.ref("coupon"));
    var p = db.one("select * from course_product where id=?", o.id("product"));
    if (p.s("kind").equals("PACK")) {
      passes.issue(o, p);
    } else if (p.s("kind").equals("GROUP")) {
      orders.joinGroup(id);
    } else db.run("update booking_entry set state='BOOKED' where order_id=?", id);
    db.notifyUser(o.id("buyer"), o.s("title") + " · 已确认收款，请在课表或课时卡中查看");
  }

}
