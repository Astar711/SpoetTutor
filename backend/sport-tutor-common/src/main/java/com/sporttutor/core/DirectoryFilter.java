package com.sporttutor.core;

import static com.sporttutor.core.Fault.valid;

import java.util.*;

/** A descending primary-key page. SQL fragments are provided only by server-side repositories. */
public record DirectoryFilter(Long cursor, int limit, String q) {
  public DirectoryFilter {
    valid(cursor == null || cursor > 0, "游标无效");
    valid(limit > 0 && limit <= 50, "每页 1 至 50 条");
    q = q == null ? "" : q.strip();
    valid(q.length() <= 64, "搜索内容最多 64 字");
  }

  public record Page(List<Map<String, Object>> items, String next) {}

  /** The supplied query must already restrict visibility and contain a WHERE clause. */
  public Page read(Store db, String sql, String id, String search, Object... scope) {
    var args = new ArrayList<>(Arrays.asList(scope));
    if (cursor != null) {
      sql += " and " + id + "<?";
      args.add(cursor);
    }
    if (q.matches("#[1-9][0-9]{0,18}")) {
      try {
        args.add(Long.parseLong(q.substring(1)));
      } catch (NumberFormatException e) {
        throw new Fault(400, "编号超出范围");
      }
      sql += " and " + id + "=?";
    } else if (!q.isEmpty()) {
      sql += " and locate(?, " + search + ")>0";
      args.add(q);
    }
    args.add(limit + 1);
    var rows = db.projection(sql + " order by " + id + " desc limit ?", args.toArray());
    if (rows.size() <= limit) return new Page(rows, null);
    return new Page(List.copyOf(rows.subList(0, limit)), rows.get(limit - 1).get("id").toString());
  }
}
