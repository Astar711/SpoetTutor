package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.ops.Privacy;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class WorkspaceQueries {
  private final Store db;
  private final Privacy privacy;
  private final boolean simulation;
  private final boolean remoteChannel;

  WorkspaceQueries(Store db, Privacy privacy, org.springframework.core.env.Environment env) {
    this.db = db;
    this.privacy = privacy;
    this.simulation = env.matchesProfiles("local");
    this.remoteChannel = simulation && env.getProperty("sport.remote.enabled", Boolean.class, false);
  }

  Map<String, Object> session(Actor a) {
    long uid = a.uid();
    boolean student = a.is("STUDENT");
    var data = new LinkedHashMap<String, Object>();
    data.put("simulation", simulation);
    if (student && remoteChannel) data.put("remoteChannel", true);
    if (a.grants() != null) data.put("permissions", a.grants());
    data.put(
        "me",
        db.one("select id,name,login,? role from member_account where id=?", a.role(), uid)
            .values());
    if (student)
      data.put(
          "closure",
          db.rows(
              "select id,state,eligible_at,requested_at,decision from member_closure where uid=?"
                  + " order by id desc limit 1",
              uid));
    return data;
  }

  DirectoryFilter.Page closures(Actor a, DirectoryFilter filter, boolean pending) {
    Fault.allow(a.root());
    return filter.read(db, """
        select id,uid,state,requested_at,eligible_at,eligible_at<=now() ready,operator_id,completed_at,decision
        from member_closure where 1=1
        """ + (pending ? " and state='REQUEST'" : ""), "id", "concat_ws(' ',uid,state,decision)");
  }

  DirectoryFilter.Page requests(Actor a, DirectoryFilter filter) {
    a.require("ADMIN", "STUDENT");
    a.demand("scheduleRead");
    return filter.read(db, """
        select r.id,r.child,r.kind,r.detail,r.state,c.name student
        from booking_request r join member_child c on c.id=r.child where 1=1
        """ + (a.is("ADMIN") ? "" : " and c.parent=?"), "r.id", "concat_ws(' ',r.id,c.name,r.detail,r.state)",
        a.is("ADMIN") ? new Object[0] : new Object[]{a.uid()});
  }

  void closures(Actor a, Map<String, Object> data) {
    Fault.allow(a.root());
    data.put(
        "closures",
        db.rows(
            "select id,uid,state,requested_at,eligible_at,eligible_at<=now()"
                + " ready,operator_id,completed_at,decision from member_closure order by"
                + " (state='REQUEST') desc,id desc limit 300"));
  }

  void keys(Actor a, Map<String, Object> data) {
    if (a.root()) {
      data.put("keyVersion", privacy.version());
      data.put("keyHistory", db.rows("select * from member_key_history order by version_no desc"));
    }
  }

  void utilization(Actor a, Map<String, Object> data) {
    a.require("ADMIN", "CAMPUS");
    a.demand("scheduleRead");
    boolean site = a.is("CAMPUS");
    Fault.allow(!site || a.campus() != null);
    data.put(
        "utilization",
        db.rows(
            """
    select date_format(s.starts,'%Y-%m') period,s.campus,count(*) lessons,sum(s.capacity) seats,
    sum(coalesce(b.occupied,0)) occupied
    from booking_slot s left join (
      select slot,count(*) occupied from booking_entry where state in ('BOOKED','PRESENT','DONE','ABSENT') group by slot
    ) b on b.slot=s.id
    where s.status<>'VOID' and (? is null or s.campus=?) group by period,s.campus order by period desc,s.campus limit 120
    """,
            site ? a.campus() : null, site ? a.campus() : null));
  }

  void requests(Actor a, Map<String, Object> data) {
    a.require("ADMIN", "STUDENT");
    a.demand("scheduleRead");
    boolean admin = a.is("ADMIN");
    long uid = a.uid();
    data.put(
        "requests",
        db.rows(
            "select r.*,c.name student from booking_request r join member_child c on c.id=r.child"
                + (admin ? "" : " where c.parent=" + uid)
                + " order by r.id desc limit 200"));
  }
}
