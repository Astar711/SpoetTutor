package com.sporttutor.trade.internal.order;

import static com.sporttutor.core.Fault.*;
import com.sporttutor.booking.api.BookingInventory;
import com.sporttutor.core.*;
import com.sporttutor.trade.internal.passbook.PassLedger;
import com.sporttutor.trade.Benefits;
import com.sporttutor.trade.internal.payment.PaymentService;
import com.sporttutor.trade.api.Checkout;
import com.sporttutor.trade.internal.order.domain.PricingPolicy;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class CheckoutService implements Checkout {
  private final Store db;
  private final PassLedger passes;
  private final BookingInventory inventory;
  private final OrderRepository orders;
  private final PaymentService payments;

  public CheckoutService(Store db, BookingInventory inventory, OrderRepository orders, PaymentService payments, PassLedger passes) {
    this.db = db;
    this.passes = passes;
    this.inventory = inventory;
    this.orders = orders;
    this.payments = payments;
  }

  private record Prepared(Fields child, Fields product, LocalDateTime expires,
                          List<Long> slots, Quote price) {}

  @Override
  @Transactional(readOnly = true, timeout = 5)
  public Quote quote(Actor a, Selection selection) {
    return prepare(a, selection, false).price();
  }

  // The command executor owns the transaction, audit and idempotency record.
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long create(Actor a, Selection selection, BigDecimal expected) {
    var prepared = prepare(a, selection, true);
    var price = prepared.price();
    check(price.total().compareTo(expected) == 0, "价格发生变化，请刷新核对");
    long buyer = prepared.child().id("parent");
    var owner = db.one("select a.inviter,coalesce(c.commission,0) pct from member_account a"
        + " left join resource_coach c on c.id=a.inviter where a.id=?", buyer);
    long id = orders.create(selection, buyer, prepared.child(), prepared.product(),
        prepared.expires(), price, owner);
    for (long slot : prepared.slots())
      inventory.hold(slot, selection.child(), id, selection.pass());
    if (selection.pass() != null) passes.freeze(selection.pass(), id);
    if (price.total().signum() == 0) payments.paid(orders.lock(id), "FREE");
    return id;
  }

  private Fields child(Actor a, long id, boolean reserve) {
    if (reserve) return db.child(a, id);
    var child = db.one("select c.id,c.parent,m.lifecycle from member_child c join member_account m"
        + " on m.id=c.parent where c.id=? and m.enabled=1", id);
    allow(a.is("ADMIN") || child.id("parent") == a.uid());
    check(child.s("lifecycle").equals("ACTIVE"), "家庭已冻结或注销");
    return child;
  }

  /** A preview is advisory. Writes repeat every resource check under locks. */
  private Prepared prepare(Actor a, Selection input, boolean reserve) {
    a.require("STUDENT", "ADMIN");
    a.demand("order");
    var child = child(a, input.child(), reserve);
    long buyer = child.id("parent");
    String shared = reserve ? " for share" : "";
    String exclusive = reserve ? " for update" : "";
    var p = db.one("select * from course_product where id=? and active=1" + shared, input.product());
    boolean pack = p.s("kind").equals("PACK");
    valid(pack ? input.slot() == null : input.slot() != null, "课次与产品类型不符");
    if (pack && p.ref("coach") != null)
      db.one("select c.id from resource_coach c join member_account a on c.id=a.id"
          + " where c.id=? and c.active=1 and a.enabled=1" + shared, p.id("coach"));
    Long pass = input.pass(), coupon = input.coupon();
    valid(pass == null || p.s("kind").equals("SINGLE"), "课时包仅用于单次私教");
    BigDecimal fee = BigDecimal.ZERO, amount = p.dec("price");
    Long campus = null;
    List<Long> slots = new ArrayList<>();
    var expires = LocalDateTime.now().plusMinutes(p.i("hold_minutes"));
    if (!pack) {
      for (var s : inventory.series(p.id(), input.slot(), child.id(), reserve)) {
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
                    + " where c.id=? and c.active=1 and m.enabled=1" + shared,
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
          var cost = passes.forLesson(pass, child.id(), p, s, coach, venue, reserve);
          venue = cost.venue();
          amount = cost.lesson();
        } else if (p.s("kind").equals("SINGLE")) amount = amount.add(coach.dec("premium"));
        fee = fee.add(venue);
        slots.add(s.id());
      }
      check(slots.size() == p.i("units"), "课表已变化");
    }
    var early = new Benefits(db).discount(buyer, p, input, reserve);
    PricingPolicy.Coupon voucher = null;
    if (coupon != null) {
      var c = db.one("select g.* from marketing_coupon c join marketing_campaign g on g.id=c.campaign"
          + " where c.id=? and owner=? and state='READY' and expires>now()" + exclusive, coupon, buyer);
      check((c.ref("product") == null || c.id("product") == p.id())
          && (c.ref("campus") == null || Objects.equals(campus, c.ref("campus"))), "优惠券条件不符");
      voucher = new PricingPolicy.Coupon(c.dec("threshold"), c.dec("discount"), c.yes("percent"));
    }
    var price = PricingPolicy.price(amount, fee, early, voucher);
    if (reserve && coupon != null)
      check(db.run("update marketing_coupon set state='HELD' where id=? and state='READY'", coupon) == 1,
          "优惠券状态已变化");
    return new Prepared(child, p, expires, slots, price);
  }
}
