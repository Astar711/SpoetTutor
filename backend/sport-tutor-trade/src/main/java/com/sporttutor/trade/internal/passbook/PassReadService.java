package com.sporttutor.trade.internal.passbook;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import com.sporttutor.trade.api.PassQueries;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Apply ownership in SQL before sorting or limiting, including journal and legacy reads. */
@Service
@Transactional(readOnly = true, timeout = 6)
public class PassReadService implements PassQueries {
  private static final String AVAILABLE = "(p.units-p.used-p.frozen-p.returned-p.reserved)";
  private static final String CARDS = """
      select p.id,p.origin,p.child,p.sport,p.duration,p.coach,p.free_venue,p.venue_credit,
          p.eligible_venues,p.eligible_grades,p.expires,p.units,p.used,p.frozen,p.reserved,p.returned,
          o.title,o.code,c.name student,t.name teacher,p.expires<=now() expired,
          exists(select 1 from trade_extension e where e.pending_pass=p.id) pending,
      """ + AVAILABLE + """
           available from trade_pass p join member_child c on p.child=c.id
          join trade_order o on o.id=p.origin left join member_account t on t.id=p.coach
      """;
  private final Store db;

  public PassReadService(Store db) {
    this.db = db;
  }

  private static void access(Actor actor) {
    actor.require("STUDENT", "ADMIN");
    actor.demand("tradeRead");
  }

  private static String nullable(Fields row, String name) {
    return row.get(name) == null ? null : row.s(name);
  }

  private static Card card(Fields r) {
    return new Card(r.s("id"), r.s("origin"), r.s("code"), r.s("title"), r.s("student"),
        r.s("child"), r.s("sport"), r.i("duration"), nullable(r,"coach"), r.s("teacher"),
        r.s("expires"), r.yes("expired"), r.i("units"), r.i("available"), r.i("frozen"),
        r.i("used"), r.i("reserved"), r.i("returned"), r.yes("free_venue"), r.dec("venue_credit"),
        r.s("eligible_venues"), r.s("eligible_grades"), r.yes("pending"));
  }

  @Override
  public Page<Card> cards(Actor actor, Filter f) {
    access(actor);
    var q = new Query(CARDS);
    if (f.slot() != null) {
      actor.demand("order");
      actor.demand("scheduleRead");
      valid(f.child() != null && f.slot() > 0 && f.state() == null, "选卡需指定学员和课次");
      // Advisory match. Checkout still validates the actual lesson, owner and price under locks.
      q.join("""
          join booking_slot s on s.id=? join course_product product on product.id=s.product
          join resource_coach coach on coach.id=s.coach
          left join booking_request req on req.id=s.request_id
          left join member_child requester on requester.id=req.child
          """, f.slot());
      q.and("""
          product.kind='SINGLE' and product.active=1 and s.status in ('OPEN','FORMED')
          and s.starts>now() and p.expires>s.starts and binary p.sport=binary product.sport
          and p.duration=product.duration and (p.coach is null or p.coach=s.coach)
          and (coalesce(p.eligible_venues,'')='' or find_in_set(s.venue,p.eligible_venues)>0)
          and (coalesce(p.eligible_grades,'')='' or find_in_set(binary coach.grade,p.eligible_grades)>0)
          """);
      if (actor.is("STUDENT")) q.and("s.request_id is null or requester.parent=?", actor.uid());
      q.and(AVAILABLE + ">0");
    }
    q.owner(actor);
    if (f.child() != null) q.and("p.child=?", f.child());
    if (f.state() != null) q.and(switch (f.state()) {
      case AVAILABLE -> "p.expires>now() and " + AVAILABLE + ">0";
      case EXPIRED -> "p.expires<=now()";
      case EXHAUSTED -> "p.used+p.returned=p.units";
      case FROZEN -> "p.frozen>0";
      case REFUNDING -> "p.reserved>0";
    });
    if (f.q() != null && !f.q().isBlank()) {
      String key = f.q().strip();
      q.and("cast(p.id as char)=? or o.code=? or locate(?,o.title)>0 or locate(?,c.name)>0",
          key, key, key, key);
    }
    return q.page(db, "p.id", f.cursor(), f.limit(), PassReadService::card);
  }

  @Override
  public Card detail(Actor a, long id) {
    access(a);
    valid(id > 0, "卡号无效");
    var q = new Query(CARDS);
    q.owner(a);
    q.and("p.id=?", id);
    return card(q.one(db));
  }

  @Override
  public Page<Entry> journal(Actor a, long id, Long cursor, int limit) {
    detail(a, id);
    var q = new Query("""
        select id,action,units,order_id,operation_id,available_after,created_at from trade_pass_log
        """);
    q.and("pass_id=?", id);
    return q.page(db, "id", cursor, limit, r -> new Entry(r.s("id"), r.s("action"),
        r.i("units"), r.s("order_id"), nullable(r,"operation_id"),
        r.get("available_after") == null ? null : r.i("available_after"), r.s("created_at")));
  }

  @Override
  public Page<Extension> extensions(Actor a, Long cursor, int limit, Decision state, Long passId) {
    access(a);
    var q = new Query("""
        select e.id,e.pass_id,e.state,e.days,e.reason,e.decision_note,e.before_expiry,
          e.after_expiry,e.created_at,c.name student,o.title from trade_extension e
          join trade_pass p on p.id=e.pass_id join member_child c on c.id=p.child
          join trade_order o on o.id=p.origin
        """);
    q.owner(a);
    if (a.is("STUDENT")) q.and("e.owner=?", a.uid());
    if (state != null) q.and("e.state=?", state.name());
    if (passId != null) q.and("e.pass_id=?", passId);
    return q.page(db, "e.id", cursor, limit, r -> new Extension(r.s("id"), r.s("pass_id"),
        r.s("student"), r.s("title"), r.s("state"), r.i("days"), r.s("reason"),
        r.s("decision_note"), r.s("before_expiry"), nullable(r,"after_expiry"), r.s("created_at")));
  }

  @Override
  public Map<String, Object> snapshot(Actor a) {
    access(a);
    boolean family = a.is("STUDENT");
    Object[] args = family ? new Object[]{a.uid()} : new Object[0];
    var cards = db.projection("""
        select p.id,p.origin,p.child,p.sport,p.duration,p.coach,p.free_venue,p.units,p.frozen,
          p.used,p.returned,p.reserved,p.expires,p.venue_credit,p.eligible_venues,p.eligible_grades,
          o.title,o.total,c.name student,
        """ + AVAILABLE + " available from trade_pass p join trade_order o on o.id=p.origin"
        + " join member_child c on c.id=p.child" + (family ? " where c.parent=?" : "")
        + " order by p.id desc limit 300", args);
    var extensions = db.rows("""
        select id,pass_id,owner,days,reason,state,created_at,before_expiry,after_expiry,
          reviewer,decision_note,decided_at from trade_extension
        """ + (family ? " where owner=?" : "") + " order by id desc limit 300", args);
    return Map.of("passes", cards, "extensions", extensions);
  }

  /** Expressions are code-owned constants. Client values are always bound. */
  private static final class Query {
    private final StringBuilder sql;
    private final List<Object> args = new ArrayList<>();
    private boolean filtered;

    Query(String base) {
      sql = new StringBuilder(base);
    }

    void join(String clause, Object... values) {
      sql.append(' ').append(clause);
      java.util.Collections.addAll(args, values);
    }

    void and(String condition, Object... values) {
      join((filtered ? "and (" : "where (") + condition + ")", values);
      filtered = true;
    }

    void owner(Actor a) {
      if (a.is("STUDENT")) and("c.parent=?", a.uid());
    }

    Fields one(Store db) {
      return db.one(sql.toString(), args.toArray());
    }

    <T> Page<T> page(Store db, String id, Long cursor, int limit, Function<Fields,T> map) {
      valid(limit > 0 && limit <= 100 && (cursor == null || cursor > 0), "分页参数无效");
      if (cursor != null) and(id + "<?", cursor);
      join("order by " + id + " desc limit ?", limit + 1);
      var rows = db.rows(sql.toString(), args.toArray());
      String next = rows.size() > limit ? new Fields(rows.get(limit - 1)).s("id") : null;
      return new Page<>(rows.stream().limit(limit).map(Fields::new).map(map).toList(), next);
    }
  }
}
