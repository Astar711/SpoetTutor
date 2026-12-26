package com.sporttutor.member.api;

import static com.sporttutor.core.Fault.*;
import com.sporttutor.core.Actor;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/** Minimal name projection for authorized trades. Never return contact or profile data. */
@Service
public class StudentDirectory {
  private final NamedParameterJdbcTemplate jdbc;

  public StudentDirectory(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  private String scope(Actor actor) {
    actor.require("STUDENT", "ADMIN", "FINANCE");
    actor.demand("tradeRead");
    return actor.is("STUDENT") ? " and parent=:owner" : "";
  }

  public List<Long> findExact(Actor actor, String name) {
    var ids = jdbc.queryForList(
        "select id from member_child where name=:name" + scope(actor) + " limit 101",
        Map.of("name", name, "owner", actor.uid()), Long.class);
    valid(ids.size() <= 100, "同名学员过多，请使用订单号");
    return ids;
  }

  public Map<String, String> names(Actor actor, Collection<String> ids) {
    if (ids.isEmpty()) return Map.of();
    valid(ids.size() <= 101, "学员数量超限");
    var result = new HashMap<String, String>();
    jdbc.query("select id,name from member_child where id in (:ids)" + scope(actor),
        Map.of("ids", ids, "owner", actor.uid()),
        (org.springframework.jdbc.core.RowCallbackHandler)
            rs -> result.put(rs.getString(1), rs.getString(2)));
    return result;
  }
}
