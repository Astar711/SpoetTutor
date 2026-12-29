package com.sporttutor.trade.internal.booking;

import static com.sporttutor.core.Fault.check;

import com.sporttutor.booking.api.BookingTradePolicy;
import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Only depends on persistence. In particular, do not call back into checkout or scheduling. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class BookingTradePolicyAdapter implements BookingTradePolicy {
  private final Store db;

  public BookingTradePolicyAdapter(Store db) {
    this.db = db;
  }

  @Override
  public Map<Long, PaidOrder> lockPaid(Collection<Long> orderIds) {
    if (orderIds.isEmpty()) return Map.of();
    var ids = new TreeSet<>(orderIds);
    var orders = new HashMap<Long, PaidOrder>();
    // Ascending primary-key access, including for bulk changes. Do not lock via a roster join.
    for (var row : db.rows("""
        select id,state,child,product,buyer,cancel_hours from trade_order force index (primary)
        where id in (%s) order by id for update
        """.formatted(params(ids.size())), ids.toArray())) {
      var o = new Fields(row);
      check(o.s("state").equals("PAID"), "退款中或支付状态已变更");
      orders.put(o.id(), new PaidOrder(o.id("child"), o.id("product"), o.id("buyer"), o.i("cancel_hours")));
    }
    check(orders.size() == ids.size(), "关联订单已变化，请刷新");
    return Map.copyOf(orders);
  }

  @Override
  public void requireCoverage(Collection<PassUse> uses, LocalDateTime starts) {
    if (uses.isEmpty()) return;
    // ExtensionService also locks the learner before changing expiry. A new card lock here
    // would invert the card/learner join. Read the committed terms after the learner lock.
    var ids = uses.stream().map(PassUse::pass).distinct().toArray();
    var valid = new HashSet<PassUse>();
    for (var row : db.rows("select id,child,expires from trade_pass where id in (" + params(ids.length) + ")",
        ids)) {
      var card = new Fields(row);
      if (card.time("expires").isAfter(starts)) valid.add(new PassUse(card.id(), card.id("child")));
    }
    check(valid.containsAll(uses), "课时卡不匹配或已超有效期");
  }

  @Override
  public void requireSubstitute(Collection<Long> passIds, String grade) {
    if (passIds.isEmpty()) return;
    var ids = new TreeSet<>(passIds);
    var cards = db.rows("select coach,eligible_grades from trade_pass where id in (" + params(ids.size()) + ")",
        ids.toArray());
    check(cards.size() == ids.size(), "课时卡已变化，请刷新");
    for (var row : cards) {
      var card = new Fields(row);
      check(card.ref("coach") == null, "存在指定教练权益");
      var grades = card.s("eligible_grades");
      check(grades.isEmpty() || Arrays.asList(grades.split(",")).contains(grade), "代课等级不符合已购卡权益");
    }
  }

  private static String params(int n) {
    return String.join(",", Collections.nCopies(n, "?"));
  }
}
