package com.sporttutor.trade.api;

import com.sporttutor.core.Actor;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Stable read contracts. IDs are decimal strings at the JSON boundary. */
public interface OrderQueries {
  record Filter(Long before, int limit, String code, String student, String state,
                LocalDate from, LocalDate to, Long orderId) {}
  record Page<T>(List<T> items, String nextCursor) {}
  record Review(String proof, String offline_by, String offline_method,
                String check_note, String reviewed_by, int needs_check) {}
  record OrderRow(String id, String code, String title, String student, BigDecimal total,
                  BigDecimal refunded, BigDecimal venue_fee, BigDecimal discount,
                  BigDecimal early_discount, String state, String created_at, String expires,
                  String channel_state, String review_reason, Review review,
                  String channelState, boolean paymentBlocked, String blockReason,
                  String channelMessage) {}
  record Payout(String proof, String method, String payout_by, String verified_by, String requested_by) {}
  record RefundRow(String id, String order_id, String code, String title, String student,
                   BigDecimal amount, int units, int attended, String reason, String state,
                   String created_at, String decision_note, Payout payout) {}
  record Card(String id, int units, int used, int frozen, int reserved, int returned, int available) {}
  record Payment(String reference, BigDecimal amount, String channel, String createdAt) {}
  record Detail(OrderRow order, Card card, Payment payment, Page<RefundRow> refunds) {}

  /** Legacy flat projections. Roles, ownership and field visibility are enforced by trade. */
  Map<String, List<Map<String, Object>>> snapshot(Actor actor);
  Page<OrderRow> orders(Actor actor, Filter filter);
  Page<RefundRow> refunds(Actor actor, Filter filter);
  Detail detail(Actor actor, long id);
}
