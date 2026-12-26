package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.booking.api.BookingQueries.*;
import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;

/** Per-request SQL builder. Only code-owned expressions are appended, all input is bound. */
final class BookingSelect {
  private final StringBuilder sql;
  private final List<Object> args = new ArrayList<>();
  private final Filter filter;

  BookingSelect(String projection, Filter filter) {
    this.sql = new StringBuilder(projection).append(" where 1=1");
    this.filter = filter;
  }

  void and(String condition, Object... values) {
    sql.append(" and (").append(condition).append(")");
    Collections.addAll(args, values);
  }

  void scope(String coach, String campus) {
    if (filter.coach() != null) and(coach + "=?", filter.coach());
    if (filter.campus() != null) and(campus + "=?", filter.campus());
  }

  void dates(String start, String end) {
    if (filter.from() != null) and(start + ">=?", filter.from().atStartOfDay());
    if (filter.to() != null) and(start + "<?", filter.to().plusDays(1).atStartOfDay());
    if (filter.window() == Window.UPCOMING) and(end + ">now()");
    if (filter.window() == Window.PAST) and(end + "<=now()");
  }

  void contains(String... columns) {
    if (filter.q() == null || filter.q().isBlank()) return;
    var terms = new StringJoiner(" or ");
    for (String column : columns) {
      terms.add("locate(?, " + column + ")>0");
      args.add(filter.q().strip());
    }
    and(terms.toString());
  }

  <T> Page<T> page(Store db, String time, String id, boolean reverse, Function<Fields,T> mapper) {
    String dir = reverse ? " desc" : " asc";
    String op = reverse ? "<" : ">";
    if (filter.cursor() != null) {
      var pair = filter.cursor().split("~", -1);
      valid(pair.length == 2 && pair[1].matches("[1-9][0-9]{0,18}"), "分页位置无效");
      var value = LocalDateTime.parse(pair[0]);
      valid(value.getYear() >= 1000 && value.getYear() <= 9999, "分页时间无效");
      and(time + op + "? or (" + time + "=? and " + id + op + "?)",
          value, value, Long.parseLong(pair[1]));
    }
    sql.append(" order by ").append(time).append(dir).append(",").append(id).append(dir)
        .append(" limit ?");
    int limit = filter.limit();
    args.add(limit + 1);
    var rows = db.rows(sql.toString(), args.toArray());
    String next = null;
    if (rows.size() > limit) {
      var last = new Fields(rows.get(limit - 1));
      next = last.s(time.substring(time.lastIndexOf('.') + 1)) + "~" + last.id();
    }
    return new Page<>(rows.stream().limit(limit).map(Fields::new).map(mapper).toList(), next);
  }
}
