package com.sporttutor.trade;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.*;
import com.sporttutor.trade.internal.order.OrderLifecycle;
import com.sporttutor.trade.internal.payment.PaymentService;
import com.sporttutor.trade.internal.refund.RefundService;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class Trade implements TradeFacade {
  private final Checkout checkout;
  private final OrderLifecycle lifecycle;
  private final PaymentService payments;
  private final RefundService refunds;
  private final boolean local;

  public Trade(Checkout checkout, OrderLifecycle lifecycle, PaymentService payments,
               RefundService refunds, Environment environment) {
    this.checkout = checkout;
    this.lifecycle = lifecycle;
    this.payments = payments;
    this.refunds = refunds;
    this.local = environment.matchesProfiles("local");
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long apply(Actor actor, String op, Fields fields) {
    actor.demand(op);
    switch (op) {
      case "order":
        return checkout.create(actor, Checkout.Selection.from(fields), fields.money("expected"));
      case "simulate":
        return payments.channel(actor, fields, local);
      case "settle":
        payments.settle(fields.id(), actor, fields);
        break;
      case "pay", "offline", "approveOffline", "rejectOffline", "clearReceipt":
        payments.pay(actor, fields, op, local);
        break;
      case "cancel":
        lifecycle.cancel(actor, fields.id());
        break;
      case "refund":
        return refunds.request(actor, fields);
      case "decide", "payout", "verifyRefund", "withdrawRefund":
        refunds.processRefund(actor, fields, op);
        break;
      default:
        throw new Fault(400, "未知交易操作");
    }
    return fields.id();
  }

  @Override
  public RefundQuote preview(Actor actor, Fields input) {
    actor.demand("tradeRead");
    return refunds.preview(actor, input);
  }

  @Override
  public void recoverPayment(long receipt) { payments.settle(receipt, null, null); }

  @Override
  public void expire(long order) { lifecycle.expire(order); }

  @Override
  public void disband(long slot) { refunds.disband(slot); }
}
