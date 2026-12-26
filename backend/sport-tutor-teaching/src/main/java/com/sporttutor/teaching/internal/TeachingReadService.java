package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.*;
import static com.sporttutor.teaching.internal.TeachingAccess.*;

import com.sporttutor.core.*;
import com.sporttutor.teaching.api.TeachingQueries;
import java.util.*;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class TeachingReadService implements TeachingQueries {
  private final Store db;
  private final TeachingAccess access;

  public TeachingReadService(Store db, TeachingAccess access) {
    this.db = db;
    this.access = access;
  }

  private static void authorize(Actor actor) {
    actor.require("ADMIN", "COACH", "STUDENT");
    actor.demand("teachingRead");
  }

  private static void validate(Filter f) {
    valid(f.limit() >= 1 && f.limit() <= 100 && (f.cursor() == null || f.cursor() > 0)
        && (f.child() == null || f.child() > 0), "分页参数或学员编号无效");
  }

  @Override
  public Page<Growth> records(Actor actor, Filter filter, Kind kind) {
    authorize(actor);
    validate(filter);
    return growth(actor, filter, kind, null);
  }

  @Override
  public Growth record(Actor actor, long id) {
    authorize(actor);
    return single(growth(actor, detail(id), null, id));
  }

  // Apply the same guardian cutoff to both sides of a comparison. A hidden earlier result
  // must never be recoverable from a delta, even when only one record is requested.
  private Page<Growth> growth(Actor actor, Filter f, Kind kind, Long id) {
    String select = """
        select %s t.id,t.child,c.name student,t.author,a.name writer,t.kind,t.title,t.body,t.result,
               t.unit,t.standard_id,t.points,t.created_at,
               case when (%s) and t.photo is not null then 1 else 0 end has_photo,
               s.region,s.season,s.direction,s.target,
               case when t.kind='TEST' then (
                   select p.result from teaching_record p
                   where p.child=t.child and p.kind='TEST' and p.standard_id <=> t.standard_id
                     and p.title=t.title and p.unit=t.unit and p.id<t.id and (%s)
                   order by p.id desc limit 1
               ) end previous_result
        from teaching_record t join member_child c on c.id=t.child
        join member_account a on a.id=t.author
        left join teaching_standard s on s.id=t.standard_id
        %s
        where (%s)
        """.formatted(
            // Keep primary-key order and stop after the requested number of visible records.
            actor.is("ADMIN") && id == null && f.child() == null && (f.q() == null || f.q().isBlank())
                ? "/*+ JOIN_PREFIX(t) NO_BNL() */" : "",
            actor.is("STUDENT") ? visible(actor, "t", true) : actor.can("photoRead"),
            actor.is("STUDENT") ? visible(actor, "p", false) : "true",
            guardians(actor), visible(actor, "t", false));
    var query = new Query(select).filters(f, id, kind == null ? null : kind.name(), "t.kind");
    return query.page(f.limit(), "t.id desc", x -> x.s("id"), x -> new Growth(
        x.s("id"), x.s("child"), x.s("student"), x.s("author"), x.s("writer"), x.s("kind"),
        x.s("title"), x.s("body"), decimal(x, "result"), nullable(x, "unit"), nullable(x, "standard_id"),
        decimal(x, "points"), x.s("created_at"), x.i("has_photo"), nullable(x, "region"),
        x.get("season") == null ? null : x.i("season"), nullable(x, "direction"),
        decimal(x, "target"), decimal(x, "previous_result")));
  }

  @Override
  public Page<Assignment> assignments(Actor actor, Filter filter, State state) {
    authorize(actor);
    validate(filter);
    return tasks(actor, filter, state, null);
  }

  @Override
  public Assignment assignment(Actor actor, long id) {
    authorize(actor);
    return single(tasks(actor, detail(id), null, id));
  }

  private Page<Assignment> tasks(Actor actor, Filter f, State state, Long id) {
    var query = new Query("""
        select t.id,t.child,c.name student,t.teacher,t.slot,t.title,t.details,t.due,t.state,
               t.submission,r.body answer,r.created_at submitted_at,t.feedback,t.created_at
        from teaching_assignment t join member_child c on c.id=t.child
        left join teaching_record r on r.id=t.submission and r.child=t.child
        where
        """ + "(" + roster(actor) + ")");
    if (actor.is("COACH")) query.and("t.teacher=?", actor.uid());
    query.filters(f, id, state == null ? null : state.name(), "t.state");
    return query.page(f.limit(), "t.id desc", x -> x.s("id"), x -> new Assignment(
        x.s("id"), x.s("child"), x.s("student"), x.s("teacher"), nullable(x, "slot"),
        x.s("title"), x.s("details"), x.s("due"), x.s("state"), nullable(x, "submission"),
        nullable(x, "answer"), nullable(x, "submitted_at"), nullable(x, "feedback"), x.s("created_at")));
  }

  private static Filter detail(long id) {
    valid(id > 0, "编号无效");
    return new Filter(null, 1, null, null);
  }

  private static <T> T single(Page<T> page) {
    if (page.items().isEmpty()) throw new Fault(404, "记录不存在或不可用");
    return page.items().getFirst();
  }

  @Override
  public Page<Standard> standards(Actor actor, String cursor, int limit, String q) {
    authorize(actor);
    validate(new Filter(null, limit, q, null));
    return bands(cursor, limit, q);
  }

  private Page<Standard> bands(String cursor, int limit, String q) {
    var query = new Query("""
        select id,region,season,title,unit,direction,target,scale,created_at
        from teaching_standard where true
        """);
    if (cursor != null) {
      valid(cursor.matches("[0-9]{4}-[1-9][0-9]{0,18}"), "标准游标无效");
      int year = Integer.parseInt(cursor.substring(0, 4));
      valid(year >= 2000 && year <= 2100, "标准年份无效");
      query.and("(season<? or (season=? and id<?))", year, year, Long.parseLong(cursor.substring(5)));
    }
    query.search(q, "concat_ws(' ',region,season,title,unit)");
    return query.page(limit, "season desc,id desc", x -> x.s("season") + "-" + x.s("id"),
        x -> new Standard(x.s("id"), x.s("region"), x.i("season"), x.s("title"), x.s("unit"),
            x.s("direction"), x.dec("target"), x.s("scale"), x.s("created_at")));
  }

  @Override
  public Page<Learner> learners(Actor actor, Long cursor, int limit, String q) {
    actor.demand("rosterRead");
    validate(new Filter(cursor, limit, q, null));
    var query = new Query("""
        select c.id,c.name from member_child c join member_account a on a.id=c.parent
        where a.lifecycle='ACTIVE' and
        """ + roster(actor));
    if (cursor != null) query.and("c.id<?", cursor);
    query.search(q, "c.name");
    return query.page(limit, "c.id desc", x -> x.s("id"), x -> new Learner(x.s("id"), x.s("name")));
  }

  @Override
  public Map<String, Object> snapshot(Actor actor) {
    authorize(actor);
    var recent = new Filter(null, 300, null, null);
    return Map.of("standards", bands(null, 500, null).items(),
        "records", growth(actor, recent, null, null).items(),
        "assignments", tasks(actor, recent, null, null).items());
  }

  @Override
  @Transactional
  public long photoOwner(Actor actor, long id) {
    actor.demand("photoWrite");
    var row = db.one("select child,author from teaching_record where id=?", id);
    allow(actor.uid() == row.id("author"));
    access.writer(actor, row.id("child"));
    return row.id("child");
  }

  @Override
  public byte[] photo(Actor actor, long id) {
    actor.demand("photoRead");
    String from = " from teaching_record t join member_child c on c.id=t.child "
        + guardians(actor) + " where t.id=? and t.photo is not null";
    var row = db.one("select c.parent,case when " + visible(actor, "t", true)
        + " then 1 else 0 end permitted" + from, id);
    allow(row.yes("permitted"));
    if (!actor.is("STUDENT") || row.id("parent") == actor.uid()) {
      check(db.one("select lifecycle from member_account where id=?", row.id("parent"))
          .s("lifecycle").equals("ACTIVE"), "家庭账号状态已变化");
    }
    return db.photo(id);
  }

  private static String nullable(Fields row, String field) {
    return row.get(field) == null ? null : row.s(field);
  }

  private static java.math.BigDecimal decimal(Fields row, String field) {
    return row.get(field) == null ? null : row.dec(field);
  }

  private final class Query {
    private final StringBuilder sql;
    private final List<Object> args = new ArrayList<>();

    Query(String source) {
      sql = new StringBuilder(source);
    }

    void and(String clause, Object... values) {
      sql.append(" and ").append(clause);
      Collections.addAll(args, values);
    }

    Query filters(Filter filter, Long id, String value, String column) {
      if (id != null) and("t.id=?", id);
      if (filter.child() != null) and("t.child=?", filter.child());
      if (filter.cursor() != null) and("t.id<?", filter.cursor());
      if (value != null) and(column + "=?", value);
      search(filter.q(), "concat_ws(' ',c.name,t.title)");
      return this;
    }

    void search(String text, String expression) {
      if (text == null || text.isBlank()) return;
      valid(text.length() <= 80, "搜索词过长");
      and("locate(?," + expression + ")>0", text.strip());
    }

    <T> Page<T> page(int limit, String order, Function<Fields,String> key, Function<Fields,T> map) {
      sql.append(" order by ").append(order).append(" limit ?");
      args.add(limit + 1);
      var rows = db.projection(sql.toString(), args.toArray());
      var items = rows.stream().limit(limit).map(Fields::new).map(map).toList();
      String next = rows.size() > limit ? key.apply(new Fields(rows.get(limit - 1))) : null;
      return new Page<>(items, next);
    }
  }
}
