package com.sporttutor.trade.internal.order;

import static com.sporttutor.core.Fault.*;
import com.sporttutor.core.*;
import com.sporttutor.member.api.StudentDirectory;
import com.sporttutor.trade.api.OrderQueries;
import com.sporttutor.trade.internal.payment.PaymentChannel;
import java.util.*;
import java.util.function.Function;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One short read transaction per request. No offsets, implicit counts or per-row JDBC calls. */
@Service
@Transactional(readOnly = true, timeout = 6)
public class OrderQueryService implements OrderQueries {
  private static final Set<String> ORDERS =
      Set.of("PENDING", "REVIEW", "PAID", "REFUNDING", "PARTIAL", "REFUNDED", "CLOSED");
  private static final Set<String> REFUNDS =
      Set.of("REQUEST", "PAYOUT", "SENDING", "VERIFY", "DONE", "REJECTED", "WITHDRAWN");
  private final Store db;
  private final StudentDirectory directory;
  private final NamedParameterJdbcTemplate jdbc;

  public OrderQueryService(Store db, StudentDirectory directory, NamedParameterJdbcTemplate jdbc) {
    this.db = db;
    this.directory = directory;
    this.jdbc = jdbc;
  }

  private record Row(Fields data, String student) {}

  private static final String STAFF_REVIEW =
      ",o.proof,o.offline_by,o.needs_check,o.offline_method,o.check_note,o.reviewed_by";
  private static final String STAFF_PAYOUT =
      ",r.proof,r.method,r.payout_by,r.verified_by,r.requested_by";

  private static void requireRead(Actor actor) {
    actor.require("STUDENT", "ADMIN", "FINANCE");
    actor.demand("tradeRead");
  }

  @Override
  public Map<String, List<Map<String, Object>>> snapshot(Actor actor) {
    requireRead(actor);
    boolean family = actor.is("STUDENT");
    String scope = family ? " where o.buyer=?" : "";
    Object[] params = family ? new Object[] {actor.uid()} : new Object[0];
    // Preserve the legacy inner join, flat review fields and independent order/refund limits.
    var orders = db.projection("""
        select o.id,o.buyer,o.code,o.title,o.total,o.offer_id,o.early_discount,o.venue_fee,
               o.discount,o.refunded,o.state,o.expires,o.created_at,o.cancel_hours,
               c.name student,o.review_reason,
        """ + PaymentChannel.COLUMNS + (family ? "" : STAFF_REVIEW)
        + " from trade_order o join member_child c on c.id=o.child"
        + scope + " order by o.id desc limit 300", params);
    orders.forEach(PaymentChannel::projectLegacy);
    var refunds = db.rows("""
        select r.id,r.order_id,r.amount,r.attended,r.units,r.reason,r.state,r.created_at,
               r.decision_note,o.title
        """ + (family ? "" : STAFF_PAYOUT)
        + " from trade_refund r join trade_order o on o.id=r.order_id"
        + scope + " order by r.id desc limit 200", params);
    return Map.of("orders", orders, "refunds", refunds);
  }

  private List<Row> fetch(Actor actor, Filter f, boolean refunds) {
    requireRead(actor);
    valid(f.limit() >= 1 && f.limit() <= 100 && (f.before() == null || f.before() > 0)
        && (f.orderId() == null || f.orderId() > 0), "分页参数无效");
    valid(f.from() == null || f.to() == null || !f.from().isAfter(f.to()), "日期区间无效");
    boolean family = actor.is("STUDENT");
    String table = refunds ? "r" : "o";
    String columns = refunds
        ? "r.id,r.order_id,r.amount,r.units,r.attended,r.reason,r.state,r.created_at,r.decision_note"
            + (family ? "" : STAFF_PAYOUT)
        : """
          o.id,o.total,o.refunded,o.venue_fee,o.discount,o.early_discount,o.state,o.created_at,
          o.expires,o.review_reason,
          """ + PaymentChannel.COLUMNS + (family ? "" : STAFF_REVIEW);
    var sql = new StringBuilder("select o.code,o.title,o.child,").append(columns)
        .append(" from trade_order o ")
        .append(refunds ? "join trade_refund r on r.order_id=o.id " : "")
        .append("where 1=1");
    var params = new HashMap<String, Object>();
    if (family) {
      sql.append(" and o.buyer=:owner");
      params.put("owner", actor.uid());
    }
    if (f.orderId() != null) {
      sql.append(" and o.id=:orderId");
      params.put("orderId", f.orderId());
    }
    if (f.code() != null) {
      valid(f.code().matches("[A-Za-z0-9_-]{1,40}"), "订单号格式无效");
      sql.append(" and o.code=:code");
      params.put("code", f.code());
    }
    if (f.state() != null) {
      valid((refunds ? REFUNDS : ORDERS).contains(f.state()), "状态无效");
      sql.append(" and ").append(table).append(".state=:state");
      params.put("state", f.state());
    }
    if (f.from() != null) {
      sql.append(" and ").append(table).append(".created_at>=:start");
      params.put("start", f.from().atStartOfDay());
    }
    if (f.to() != null) {
      sql.append(" and ").append(table).append(".created_at<:end");
      params.put("end", f.to().plusDays(1).atStartOfDay());
    }
    if (f.student() != null) {
      valid(!f.student().isBlank() && f.student().length() <= 40, "学员姓名无效");
      var children = directory.findExact(actor, f.student());
      if (children.isEmpty()) return List.of();
      sql.append(" and o.child in (:children)");
      params.put("children", children);
    }
    if (f.before() != null) {
      sql.append(" and ").append(table).append(".id<:before");
      params.put("before", f.before());
    }
    sql.append(" order by ").append(table).append(".id desc limit :count");
    params.put("count", f.limit() + 1);
    var rows = jdbc.queryForList(sql.toString(), params).stream().map(Fields::new).toList();
    var names = directory.names(actor, rows.stream().map(r -> r.s("child")).distinct().toList());
    return rows.stream().map(r -> new Row(r, names.getOrDefault(r.s("child"), "已归档学员"))).toList();
  }

  private static <T> Page<T> page(List<Row> rows, int limit, Function<Row, T> mapper) {
    String cursor = rows.size() > limit ? rows.get(limit - 1).data().s("id") : null;
    return new Page<>(rows.stream().limit(limit).map(mapper).toList(), cursor);
  }

  @Override
  public Page<OrderRow> orders(Actor actor, Filter f) {
    return page(fetch(actor, f, false), f.limit(), row -> {
      var r = row.data();
      var review = actor.is("STUDENT") ? null : new Review(r.s("proof"), r.s("offline_by"),
          r.s("offline_method"), r.s("check_note"), r.s("reviewed_by"), r.i("needs_check"));
      var channel = PaymentChannel.from(r.values());
      return new OrderRow(r.s("id"), r.s("code"), r.s("title"), row.student(), r.dec("total"),
          r.dec("refunded"), r.dec("venue_fee"), r.dec("discount"), r.dec("early_discount"),
          r.s("state"), r.s("created_at"), r.s("expires"),
          Objects.toString(channel.legacyState(), ""), r.s("review_reason"), review,
          channel.channelState(), channel.paymentBlocked(), channel.blockReason(), channel.channelMessage());
    });
  }

  @Override
  public Page<RefundRow> refunds(Actor actor, Filter f) {
    return page(fetch(actor, f, true), f.limit(), row -> {
      var r = row.data();
      var payout = actor.is("STUDENT") ? null : new Payout(r.s("proof"), r.s("method"),
          r.s("payout_by"), r.s("verified_by"), r.s("requested_by"));
      return new RefundRow(r.s("id"), r.s("order_id"), r.s("code"), r.s("title"), row.student(),
          r.dec("amount"), r.i("units"), r.i("attended"), r.s("reason"), r.s("state"),
          r.s("created_at"), r.s("decision_note"), payout);
    });
  }

  @Override
  public Detail detail(Actor actor, long id) {
    var filter = new Filter(null, 10, null, null, null, null, null, id);
    var order = orders(actor, filter).items().stream().findFirst()
        .orElseThrow(() -> new Fault(404, "订单不存在或不可用"));
    // The authorized parent row gates all subordinate reads, also for old cards.
    var card = db.rows("select id,units,used,frozen,reserved,returned,"
        + "units-used-frozen-reserved-returned available from trade_pass where origin=?", id)
        .stream().map(Fields::new).map(r -> new Card(r.s("id"), r.i("units"), r.i("used"),
            r.i("frozen"), r.i("reserved"), r.i("returned"), r.i("available"))).findFirst().orElse(null);
    var payment = db.rows("select reference_id,amount,channel,created_at from trade_cash"
        + " where order_id=? and reference_id=?", id, "PAY-" + id)
        .stream().map(Fields::new).map(r -> new Payment(r.s("reference_id"), r.dec("amount"),
            r.s("channel"), r.s("created_at"))).findFirst().orElse(null);
    return new Detail(order, card, payment, refunds(actor, filter));
  }
}
