package com.sporttutor.ops;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SupportReader {
  private final Store db;

  public SupportReader(Store db) {
    this.db = db;
  }

  private static final String TICKETS = """
      select t.id,t.owner,t.body,t.reply,t.category,t.state,t.assignee,t.created_at,t.closed_at,t.revision
      from ops_ticket t where 1=1
      """;

  private boolean global(Actor a) {
    if (!a.is("ADMIN")) return false;
    a.demand("opsRead");
    return true;
  }

  public DirectoryFilter.Page tickets(Actor a, DirectoryFilter filter) {
    boolean global = global(a);
    return filter.read(db, TICKETS + (global ? "" : " and t.owner=?"),
        "t.id", "concat_ws(' ',t.body,t.reply,t.id)", global ? new Object[0] : new Object[] {a.uid()});
  }

  public DirectoryFilter.Page history(Actor a, long id, DirectoryFilter filter) {
    Fault.valid(id > 0, "工单编号无效");
    boolean global = global(a);
    db.one("select id from ops_ticket where id=? and (? or owner=?)", id, global, a.uid());
    return filter.read(db, """
        select f.id,f.ticket,f.note,f.created_at from ops_followup f join ops_ticket t on t.id=f.ticket
        where f.ticket=? and (? or t.owner=?)
        """, "f.id", "f.note", id, global, a.uid());
  }

  public DirectoryFilter.Page notices(Actor a, DirectoryFilter filter) {
    return filter.read(db, """
        select n.id,n.body,n.created_at,r.uid is not null seen from ops_notice n
        left join ops_read_notice r on r.uid=? and r.notice=n.id
        where n.recipient in(0,?)
        """, "n.id", "n.body", a.uid(), a.uid());
  }

  public Map<String, Object> snapshot(Actor a, boolean details) {
    long uid = a.uid();
    boolean student = a.is("STUDENT"), admin = a.is("ADMIN");
    var data = new LinkedHashMap<String, Object>();
    if (student)
      data.put(
          "reviews",
          db.rows(
              "select p.name,b.score,b.review from booking_entry b join booking_slot s on"
                  + " b.slot=s.id join course_product p on p.id=s.product where b.published=1 order"
                  + " by b.id desc limit 60"));
    if (!details) return data;
    data.put(
        "notices",
        db.projection(
            """
select n.*,r.uid is not null seen from (
  (select id from ops_notice where recipient=0 order by id desc limit 50)
  union all
  (select id from ops_notice where recipient=? order by id desc limit 50)
) recent join ops_notice n on n.id=recent.id
left join ops_read_notice r on r.uid=? and r.notice=n.id
order by n.id desc limit 50
""",
            uid,
            uid));
    if (admin && !a.can("opsRead")) return data;
    data.put(
        "tickets",
        db.rows(
            "select * from ops_ticket "
                + (admin ? "" : "where owner=" + uid)
                + " order by id desc limit 100"));
    data.put(
        "followups",
        db.rows(
            "select f.id,f.ticket,f.note,f.created_at from ops_followup f join ops_ticket t on"
                + " f.ticket=t.id "
                + (admin ? "" : "where t.owner=" + uid)
                + " order by f.id desc limit 200"));
    return data;
  }
}
