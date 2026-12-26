package com.sporttutor.booking.api;

import com.sporttutor.core.Actor;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Projections are deliberately narrower than their source tables. IDs remain strings in JSON. */
public interface BookingQueries {
  enum Window { ALL, UPCOMING, PAST }

  record Filter(String cursor, int limit, LocalDate from, LocalDate to, String q,
                String kind, String state, Long coach, Long campus, Long child, Window window) {}

  record Page<T>(List<T> items, String nextCursor) {}

  record Slot(String id, String product, String series_id, String coach, String campus,
              String venue, String starts, String ends, int capacity, int minimum,
              String deadline, String request_id, String place, String status, String name,
              String kind, int duration, String sport, BigDecimal price, String teacher,
              String venue_name, BigDecimal fee, BigDecimal premium, int occupied, int units, int cancel_hours) {}

  record Entry(String id, String slot, String child, String state, String makeup, String order_id,
               Integer score, String review, int published, String feedback, String starts,
               String ends, String coach, String venue, String product, String student,
               String name, String kind, String teacher, String location, int attendance_revision) {}

  record Watch(String id, String slot, String child, String owner, String state, String created_at,
               String expires, String name, String student, String starts, String teacher) {}

  record Shift(String id, String coach, String starts, String ends) {}
  record Block(String id, String kind, String resource_id, String campus, String starts,
               String ends, String reason) {}

  Page<Slot> slots(Actor actor, Filter filter, boolean classesOnly);
  Page<Slot> alternatives(Actor actor, long entry, Filter filter);
  Slot offered(Actor actor, long watch);
  Page<Entry> entries(Actor actor, Filter filter);
  Page<Watch> watches(Actor actor, Filter filter);
  Page<Shift> shifts(Actor actor, Filter filter);
  Page<Block> blocks(Actor actor, Filter filter);

  /** Kept only for old clients. Never use this truncated list to authorize a mutation. */
  Map<String, Object> snapshot(Actor actor);
}
