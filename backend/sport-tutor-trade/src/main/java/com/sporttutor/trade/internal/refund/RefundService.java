package com.sporttutor.trade.internal.refund;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.trade.internal.payment.SettlementChannel;
import com.sporttutor.trade.internal.payment.ChannelTasks;
import static com.sporttutor.trade.internal.passbook.domain.PassBalance.Action.RESERVE;

import com.sporttutor.trade.*;
import com.sporttutor.core.*;
import com.sporttutor.booking.api.ReservationLifecycle;
import com.sporttutor.trade.internal.passbook.PassLedger;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.sporttutor.finance.api.EarningsLedger;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import com.sporttutor.trade.internal.order.OrderLifecycle;
import com.sporttutor.trade.internal.order.domain.OrderState;
import com.sporttutor.trade.api.TradeFacade.RefundQuote;

@Service
public class RefundService {
  private final Store db;
  private final SettlementChannel channel;
  private final ChannelTasks tasks;
  private final ReservationLifecycle reservations;
  private final EarningsLedger ledger;
  private final PassLedger passes;
  private final OrderLifecycle orders;

  public RefundService(Store db, ReservationLifecycle reservations, OrderLifecycle orders, PassLedger passes,
      EarningsLedger ledger, SettlementChannel channel, ChannelTasks tasks) {
    this.tasks = tasks;
    this.channel = channel;
    this.ledger = ledger;
    this.db = db;
    this.reservations = reservations;
    this.passes = passes;
    this.orders = orders;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 6)
  public RefundQuote preview(Actor a, Fields f) {
    return quote(a, f, db.one("select * from trade_order where id=?", f.id()), false);
  }

  public long request(Actor a, Fields f) {
    var o = orders.lock(f.id());
    RefundQuote q = quote(a, f, o, true);
    if (!f.s("expected").isEmpty())
      check(q.amount().compareTo(f.money("expected")) == 0, "退款金额变化，请重新试算");
    reservations.pauseGroup(o.id());
    orders.transition(o, OrderState.REFUNDING);
    long refundId = db.add(
        "insert into trade_refund(requested_by,order_id,units,amount,reason,state,attended)"
            + " values(?,?,?,?,?,'REQUEST',?)",
        a.uid(),
        o.id(),
        q.units(),
        q.amount(),
        f.text("reason", 180),
        q.attended());
    if (q.units() > 0) passes.reserveRefund(o.id(), refundId, q.units());
    return refundId;
  }

  private RefundQuote quote(Actor a, Fields f, Fields o, boolean reserve) {
    a.require("ADMIN", "STUDENT");
    allow(a.is("ADMIN") || o.id("buyer") == a.uid());
    int attended = 0;
    check(o.s("state").equals("PAID"), "当前不可退款");
    String lock = reserve ? " for update" : "";
    var pass = passes.forRefund(o.id(), reserve);
    int count = 0;
    var value = o.dec("total");
    if (pass.isPresent()) {
      var card = pass.orElseThrow();
      count = f.range("units", 1, card.units());
      check(o.yes("allow_partial") || count == card.units(), "该产品只允许未使用整包退回");
      card.apply(RESERVE, count);
      value = Pricing.refund(value, card.returned(), count, card.units());
    } else {
      var product = db.one("select kind,units from course_product where id=?", o.id("product"));
      boolean fixed = product.s("kind").equals("CLASS");
      for (var row :
          db.rows(
              "select b.state,s.starts,s.status from booking_entry b join booking_slot s on"
                  + " s.id=b.slot where order_id=?" + lock,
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
    var o = orders.lock(row.id("order_id"));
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
    if (approve && r.dec("amount").signum() > 0 && db.count("""
        select count(*) from trade_cash where order_id=? and reference_id=? and channel='REMOTE'
        """, r.id("order_id"), "PAY-" + r.id("order_id")) == 1) {
      tasks.enqueue("REF-" + id, r.id("order_id"), r.dec("amount"));
      db.run("update trade_refund set state='SENDING' where id=?", id);
      return;
    }
    complete(id, approve);
  }

  public void confirmed(long id, long order, BigDecimal amount) {
    check(db.run("""
        update trade_refund set state='REQUEST' where id=? and order_id=? and state='SENDING' and amount=?
        """, id, order, amount) == 1, "渠道退款记录不一致");
    complete(id, true);
  }

  private void complete(long id, boolean approve) {
    var r = db.one("select * from trade_refund where id=? and state='REQUEST' for update", id);
    var o = orders.lock(r.id("order_id"));
    check(o.s("state").equals("REFUNDING"), "退款状态已改变");
    db.run("update trade_refund set state=? where id=?", approve ? "DONE" : "REJECTED", id);
    if (!approve) orders.transition(o, OrderState.PAID);
    if (!approve) reservations.resumeGroup(o.id());
    if (r.i("units") > 0) {
      boolean fullyReturned = passes.settleRefund(o.id(), id, r.i("units"), approve);
      if (approve) {
        if (fullyReturned) orders.release(o, true);
        else orders.transition(o, OrderState.PAID);
      }
    } else if (approve
        && (r.i("attended") > 0
            || db.count(
                    "select count(*) from booking_entry where order_id=? and state in"
                        + " ('MOVED','LEAVE','CANCEL')",
                    o.id())
                > 0)) {
      reservations.cancelRemaining(o.id());
      orders.transition(o, r.i("attended") > 0 ? OrderState.PARTIAL : OrderState.REFUNDED);
      if (r.i("attended") == 0) new Benefits(db).release(o);
      if (r.i("attended") == 0 && o.yes("return_coupon"))
        db.run("update marketing_coupon set state='READY' where id=?", o.ref("coupon"));
    } else if (approve) orders.release(o, true);
    if (approve) {
      db.run("update trade_order set refunded=refunded+? where id=?", r.dec("amount"), o.id());
      if (o.ref("promoter") != null && (r.i("units") > 0 || r.i("attended") > 0)) {
        var net = o.dec("total").subtract(o.dec("refunded")).subtract(r.dec("amount"));
        ledger.refund(o.id("promoter"), o.id(), id, net, o.dec("promo_pct"));
      }
      // A missing or misattributed original payment must roll back the entire refund.
      var payment = db.one("""
          select order_id,channel,amount from trade_cash where reference_id=? for update
          """, "PAY-" + o.id());
      check(payment.id("order_id") == o.id() && payment.dec("amount").compareTo(o.dec("total")) == 0,
          "原收款不匹配，请先核账");
      var reference = "REF-" + id;
      var amount = r.dec("amount").negate();
      if (payment.s("channel").equals("MOCK")) channel.post(o.id(), reference, amount, "REFUND");
      db.run("insert into trade_cash(order_id,reference_id,amount,channel) values(?,?,?,?)",
          o.id(), reference, amount, payment.s("channel"));
    }
    db.notifyUser(
        o.id("buyer"), o.s("title") + (approve ? " · 已退款 ¥" + r.s("amount") : " · 退款申请结束，已恢复原状态"));
  }

  public void disband(long slot) {
    var ids = reservations.groupOrders(slot);
    var group = ids.stream().map(orders::lock).toList();
    if (!reservations.voidExpiredGroup(slot, ids)) return;
    for (var o : group) {
      if (o.s("state").equals("PAID")) {
        long refund =
            request(
                new Actor(0, "ADMIN", null), new Fields(Map.of("id", o.id(), "reason", "未达到成团人数")));
        decide(refund, true);
      } else if (o.s("state").equals("REFUNDING")) {
        var r =
            db.one(
                "select * from trade_refund where order_id=? and state in"
                    + " ('REQUEST','PAYOUT','VERIFY','SENDING')",
                o.id());
        if (r.s("state").equals("REQUEST")) decide(r.id(), true);
      } else orders.release(o, false);
    }
  }
}
