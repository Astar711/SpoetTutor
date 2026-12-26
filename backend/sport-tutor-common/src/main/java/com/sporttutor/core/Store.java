package com.sporttutor.core;

import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class Store {
  private final JdbcTemplate jdbc;

  public Store(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public byte[] photo(long id) {
    return jdbc.queryForObject(
        "select photo from teaching_record where id=?", (rs, n) -> rs.getBytes(1), id);
  }

  public int run(String sql, Object... args) {
    return jdbc.update(sql, args);
  }

  public long add(String sql, Object... args) {
    var holder = new GeneratedKeyHolder();
    jdbc.update(
        c -> {
          var statement = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
          for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
          return statement;
        },
        holder);
    return Objects.requireNonNull(holder.getKey()).longValue();
  }

  public int count(String sql, Object... args) {
    return Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, args));
  }

  public List<Map<String, Object>> rows(String sql, Object... args) {
    var list = jdbc.queryForList(sql, args);
    for (var row : list) row.replaceAll(Store::external);
    return list;
  }

  private static Object external(String k, Object v) {
    return switch (v) {
      case null -> null;
      case Long n -> k.equals("available") || k.equals("occupied") ? n : n.toString();
      case Timestamp t -> t.toLocalDateTime().toString();
      case Boolean b -> b ? 1 : 0;
      default -> v;
    };
  }

  // For flat, read-only projections with unique column names. Keep writable rows on rows().
  public List<Map<String, Object>> projection(String sql, Object... args) {
    return jdbc.query(
        sql,
        rs -> {
          var meta = rs.getMetaData();
          var labels = new String[meta.getColumnCount()];
          for (int i = 0; i < labels.length; i++) labels[i] = meta.getColumnLabel(i + 1);
          List<Map<String, Object>> result = new ArrayList<>();
          while (rs.next()) {
            var row = LinkedHashMap.<String, Object>newLinkedHashMap(labels.length);
            for (int i = 0; i < labels.length; i++) {
              Object raw = org.springframework.jdbc.support.JdbcUtils.getResultSetValue(rs, i + 1);
              row.put(labels[i], external(labels[i], raw));
            }
            result.add(row);
          }
          return result;
        },
        args);
  }

  public Fields one(String sql, Object... args) {
    var rows = rows(sql, args);
    if (rows.isEmpty()) throw new Fault(404, "记录不存在或不可用");
    return new Fields(rows.getFirst());
  }

  public void notifyUser(long recipient, String text) {
    run("insert into ops_event(recipient,body) values(?,?)", recipient, text);
  }

  public Fields child(Actor actor, long id) {
    var child = one("select * from member_child where id=? for update", id);
    Fault.allow(actor.is("ADMIN") || (actor.is("STUDENT") && child.id("parent") == actor.uid()));
    requireActiveFamily(child.id("parent"));
    return child;
  }

  public void requireActiveFamily(long uid) {
    Fault.check(
        one("select lifecycle from member_account where id=? for share", uid)
            .s("lifecycle")
            .equals("ACTIVE"),
        "家庭已冻结或注销");
  }
}
