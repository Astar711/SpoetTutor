package com.sporttutor.trade.internal.passbook;

import static com.sporttutor.core.Fault.check;
import static com.sporttutor.trade.internal.passbook.domain.PassBalance.Action.*;

import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import com.sporttutor.trade.Pricing;
import com.sporttutor.trade.api.PassRedemption;
import com.sporttutor.trade.internal.passbook.domain.PassBalance;
import com.sporttutor.trade.internal.passbook.domain.PassBalance.Action;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.sporttutor.trade.internal.passbook.domain.VenueAllowance;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Only writer of unit balances and their journal. Never commit apart from the source command. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class PassLedger implements PassRedemption {
  private final Store db;

  public PassLedger(Store db) {
    this.db = db;
  }

  public void issue(Fields order, Fields product) {
    int count = product.i("units");
    var balance = new PassBalance(count, 0, 0, 0, 0);
    long id = db.add("""
        insert into trade_pass(origin,child,sport,duration,coach,free_venue,units,expires,
            venue_credit,eligible_venues,eligible_grades) values(?,?,?,?,?,?,?,?,?,?,?)
        """, order.id(), order.id("child"), product.s("sport"), product.i("duration"),
        product.ref("coach"), product.yes("free_venue"), count,
        LocalDateTime.now().plusDays(product.i("valid_days")), product.dec("venue_credit"),
        product.s("eligible_venues"), product.s("eligible_grades"));
    journal(id, order.id(), "ISSUE", count, order.id(), balance);
  }

  public record LessonCost(BigDecimal lesson, BigDecimal venue) {}

  /** The advisory selector cannot authorize spending. Recheck terms at quote and checkout. */
  public LessonCost forLesson(long id, long child, Fields product, Fields slot, Fields coach,
      BigDecimal venueFee, boolean reserve) {
    var card = db.one("select * from trade_pass where id=? and child=?" + lock(reserve), id, child);
    check(card.s("sport").equals(product.s("sport"))
        && card.i("duration") == product.i("duration")
        && card.time("expires").isAfter(slot.time("starts")), "卡种、时长或有效期不匹配");
    check(card.ref("coach") == null || card.id("coach") == slot.id("coach"), "不适用此教练");
    balance(card).apply(FREEZE, 1);
    var premium = card.ref("coach") == null ? coach.dec("premium") : BigDecimal.ZERO;
    var allowance = new VenueAllowance(card.s("eligible_venues"), card.s("eligible_grades"),
        card.yes("free_venue"), card.dec("venue_credit"));
    return new LessonCost(premium, allowance.fee(slot.s("venue"), coach.s("grade"), venueFee));
  }

  public void freeze(long pass, long order) {
    change(locked(pass), order, FREEZE, 1, order);
  }

  public void release(long pass, long order) {
    change(locked(pass), order, UNFREEZE, 1, order);
  }

  @Override
  public Receipt redeem(long pass, long lessonOrder) {
    // Match refund lock order: issuing order, then card. The origin is immutable.
    long origin = db.one("select origin from trade_pass where id=?", pass).id("origin");
    var paid = db.one("select total from trade_order where id=? for update", origin);
    var card = locked(pass);
    check(card.id("origin") == origin, "发卡订单已变化");
    var result = change(card, lessonOrder, USE, 1, lessonOrder);
    // Redemptions allocate cents from the back and refunds from the front.
    return new Receipt(origin, Pricing.refund(paid.dec("total"),
        result.units() - result.used(), 1, result.units()));
  }

  public Optional<PassBalance> forRefund(long origin, boolean reserve) {
    var cards = db.rows("select * from trade_pass where origin=?" + lock(reserve), origin);
    return cards.stream().findFirst().map(Fields::new).map(PassLedger::balance);
  }

  public void reserveRefund(long origin, long refund, int count) {
    change(byOrigin(origin), origin, RESERVE, count, refund);
  }

  /** Return true only when every issued unit was returned. */
  public boolean settleRefund(long origin, long refund, int count, boolean approve) {
    var card = byOrigin(origin);
    // V18 pending requests lack an ID on the card. Their locked source order and count must match.
    check(card.ref("reserved_refund") == null || card.id("reserved_refund") == refund,
        "退款申请与预占记录不一致");
    var result = change(card, origin, approve ? RETURN : RESTORE, count, refund);
    return result.returned() == result.units();
  }

  private Fields locked(long id) {
    return db.one("select * from trade_pass where id=? for update", id);
  }

  private Fields byOrigin(long order) {
    return db.one("select * from trade_pass where origin=? for update", order);
  }

  private static String lock(boolean reserve) {
    return reserve ? " for update" : "";
  }

  private static PassBalance balance(Fields row) {
    return new PassBalance(row.i("units"), row.i("frozen"), row.i("used"),
        row.i("returned"), row.i("reserved"));
  }

  private PassBalance change(Fields card, long order, Action action, int count, long reference) {
    var before = balance(card);
    var next = before.apply(action, count);
    Long reservation = switch (action) {
      case RESERVE -> Long.valueOf(reference);
      case RESTORE, RETURN -> null;
      default -> card.ref("reserved_refund");
    };
    check(db.run("""
        update trade_pass set frozen=?,used=?,returned=?,reserved=?,reserved_refund=?
        where id=? and frozen=? and used=? and returned=? and reserved=?
        """, next.frozen(), next.used(), next.returned(), next.reserved(), reservation,
        card.id(), before.frozen(), before.used(), before.returned(), before.reserved()) == 1,
        "课时余额已变化，请重新确认");
    journal(card.id(), order, action.name(), count, reference, next);
    return next;
  }

  private void journal(long pass, long order, String action, int count, long reference,
      PassBalance after) {
    db.run("""
        insert into trade_pass_log(pass_id,order_id,action,units,operation_id,available_after)
        values(?,?,?,?,?,?)
        """, pass, order, action, count, reference, after.available());
  }
}
