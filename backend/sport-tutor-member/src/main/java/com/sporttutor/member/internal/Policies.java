package com.sporttutor.member.internal;

import static com.sporttutor.core.Fault.*;
import static com.sporttutor.member.api.StaffRights.catalog;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
record Policies(Store db) {
  public void populate(Map<String, Object> data) {
    var catalog = new TreeMap<String, Object>();
    for (String role : List.of("ADMIN", "COACH", "CAMPUS", "FINANCE"))
      catalog.put(role, catalog(role));
    data.put("catalog", catalog);
    data.put("policies", db.rows("select * from member_policy order by id desc"));
    data.put(
        "staff",
        db.rows(
            "select"
                + " r.uid,r.kind,r.campus,r.policy_id,r.valid_from,r.valid_until,r.revision,r.granted,a.name,a.login,p.name"
                + " policy_name from member_role r join member_account a on a.id=r.uid left join"
                + " member_policy p on p.id=r.policy_id where r.kind<>'STUDENT' order by r.uid"
                + " desc"));
    data.put("policyLog", db.rows("select * from member_policy_log order by id desc limit 100"));
  }

  public long apply(Actor a, String op, Fields f) {
    allow(a.root());
    var kind = f.s("kind");
    var allowed = catalog(kind);
    if (op.equals("authorize")) return assign(a, f.id(), kind, f, false);
    String reason = f.text("reason", 170);
    var rights = new TreeSet<>(Arrays.asList(f.text("rights", 1600).split(",", -1)));
    valid(allowed.keySet().containsAll(rights), "权限超出身份范围");
    for (var k : List.of("photoRead", "photoWrite"))
      valid(!rights.contains(k) || rights.contains("teachingRead"), "影像访问需成长查询权限");
    String csv = String.join(",", rights);
    var name = f.text("name", 48);
    long id;
    if (f.ref("id") == null)
      id = db.add("insert into member_policy(name,kind,rights_csv) values(?,?,?)", name, kind, csv);
    else {
      id = f.id();
      check(
          db.run(
                  "update member_policy set name=?,rights_csv=?,revision=revision+1 where id=? and"
                      + " revision=? and kind=?",
                  name,
                  csv,
                  id,
                  f.i("revision"),
                  kind)
              == 1,
          "策略版本冲突，请刷新");
      db.run("update member_role set revision=revision+1 where policy_id=?", id);
    }
    log(a, null, kind, id, name + " " + csv, reason);
    return id;
  }

  long assign(Actor a, long uid, String kind, Fields f, boolean creating) {
    allow(a.root() && uid != a.uid());
    Long policy = f.ref("policy");
    valid(!"ADMIN".equals(kind) || policy != null, "委派管理员必须指定模板");
    if (policy != null)
      db.one("select id from member_policy where id=? and kind=? for share", policy, kind);
    var row = db.one("select * from member_role where uid=? and kind=? for update", uid, kind);
    allow(creating || !kind.equals("ADMIN") || row.ref("policy_id") != null);
    if (!creating) check(row.i("revision") == f.i("revision"), "任职已变化，请刷新");
    var from = f.s("from").isEmpty() ? null : f.time("from");
    var until = f.s("until").isEmpty() ? null : f.time("until");
    valid(until == null || from == null || until.isAfter(from), "任职结束需晚于开始");
    db.run(
        "update member_role set policy_id=?,valid_from=?,valid_until=?,revision=revision+1 where"
            + " uid=? and kind=?",
        policy,
        from,
        until,
        uid,
        kind);
    log(a, uid, kind, policy, "from=" + from + " until=" + until, f.text("reason", 170));
    return uid;
  }

  private void log(Actor a, Long uid, String kind, Long policy, String snapshot, String reason) {
    db.run(
        "insert into member_policy_log(operator_id,subject,kind,policy_id,snapshot,reason)"
            + " values(?,?,?,?,?,?)",
        a.uid(),
        uid,
        kind,
        policy,
        snapshot,
        reason);
  }
}
