package com.sporttutor.trade.api;

import com.sporttutor.core.Actor;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Current owner or authorized administrator only. Business IDs cross JSON as strings. */
public interface PassQueries {
  enum Status { AVAILABLE, EXPIRED, EXHAUSTED, FROZEN, REFUNDING }
  enum Decision { REQUEST, APPROVED, REJECTED }

  record Page<T>(List<T> items, String nextCursor) {}
  record Filter(Long cursor, int limit, String q, Long child, Long slot, Status state) {}
  record Card(String id, String origin, String code, String title, String student, String child,
      String sport, int duration, String coach, String teacher, String expires, boolean expired,
      int units, int available, int frozen, int used, int reserved, int returned,
      boolean freeVenue, BigDecimal venueCredit, String eligibleVenues, String eligibleGrades,
      boolean pendingExtension) {}
  record Entry(String id, String action, int units, String orderId, String operationId,
      Integer availableAfter, String createdAt) {}
  record Extension(String id, String pass_id, String student, String title, String state,
      int days, String reason, String decision_note, String before_expiry, String after_expiry,
      String created_at) {}

  Page<Card> cards(Actor actor, Filter filter);
  Card detail(Actor actor, long id);
  Page<Entry> journal(Actor actor, long id, Long cursor, int limit);
  Page<Extension> extensions(Actor actor, Long cursor, int limit, Decision state, Long passId);

  /** Legacy dashboard only. Neither snapshot is a source of authorization. */
  Map<String, Object> snapshot(Actor actor);
}
