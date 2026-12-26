package com.sporttutor.member.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.member.api.StaffAdministration;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly = true)
public class StaffService implements StaffAdministration {
  private final Store db;
  private final Accounts accounts;
  private final Policies policies;

  StaffService(Store db, Accounts accounts, Policies policies) {
    this.db = db;
    this.accounts = accounts;
    this.policies = policies;
  }

  private static final String DIRECTORY = """
      select a.id,a.login,a.name,a.enabled,a.revision,
        (select group_concat(r.kind order by r.kind) from member_role r
         where r.uid=a.id and r.granted=1) roles
      from member_account a where a.lifecycle='ACTIVE'
      """;

  @Override
  public DirectoryFilter.Page accounts(Actor a, DirectoryFilter filter) {
    allow(a.root());
    return filter.read(db, DIRECTORY, "a.id", "concat_ws(' ',a.name,a.login,a.id)");
  }

  @Override
  public Map<String, Object> snapshot(Actor a) {
    var data = new LinkedHashMap<String, Object>();
    if (a.root()) {
      data.putAll(policies(a));
      data.put("accounts", db.rows(DIRECTORY + " order by a.id desc limit 500"));
    } else data.putAll(parents(a));
    return data;
  }

  @Override
  public DirectoryFilter.Page parentPage(Actor a, DirectoryFilter filter) {
    a.require("ADMIN");
    Fault.allow(a.can("child") || a.can("claim") || a.can("campaign"));
    return filter.read(db, """
        select a.id,a.name,'STUDENT' roles from member_account a join member_role r on a.id=r.uid
        where r.kind='STUDENT' and a.enabled=1 and r.granted=1 and a.lifecycle='ACTIVE'
        """, "a.id", "concat_ws(' ',a.id,a.name)");
  }

  @Override
  public Map<String, Object> parents(Actor a) {
    if (!a.is("ADMIN") || !(a.can("child") || a.can("claim") || a.can("campaign"))) return Map.of();
    return Map.of("families", db.rows("""
        select a.id,a.name,'STUDENT' roles from member_account a join member_role r on a.id=r.uid
        where r.kind='STUDENT' and a.enabled=1 and r.granted=1 and a.lifecycle='ACTIVE'
        order by a.id desc limit 500
        """));
  }

  @Override
  public Map<String, Object> policies(Actor a) {
    allow(a.root());
    var data = new LinkedHashMap<String, Object>();
    policies.populate(data);
    return data;
  }

  @Override
  public Map<String, Object> choices(Actor a) {
    allow(a.root());
    return Map.of("accounts", db.rows("select id,name,login from member_account"
            + " where lifecycle='ACTIVE' order by id desc limit 500"),
        "policies", db.rows("select id,name,kind from member_policy order by id desc"));
  }

  @Override
  public Map<String, Object> assignees(Actor a) {
    if (!a.is("ADMIN") || !a.can("assignTicket")) return Map.of();
    return Map.of("accounts", db.rows("""
        select a.id,a.name,a.enabled,'ADMIN' roles from member_account a
        join member_role r on r.uid=a.id where r.kind='ADMIN' and r.granted=1
        and a.enabled=1 and a.lifecycle='ACTIVE' order by a.id desc limit 500
        """));
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long apply(Actor a, String op, Fields f) {
    allow(a.root());
    return switch (op) {
      case "account" -> appoint(a, f);
      case "authorize", "policy" -> policies.apply(a, op, f);
      case "accountState", "revoke" -> invalidate(a, f, op.equals("revoke"));
      default -> throw new Fault(400, "未知任职操作");
    };
  }

  private long appoint(Actor a, Fields f) {
    String role = f.choice("role", "STUDENT", "COACH", "CAMPUS", "FINANCE", "ADMIN");
    Long campus = Set.of("COACH", "CAMPUS").contains(role) ? f.id("campus") : null;
    if (campus != null) db.one("select id from resource_campus where id=? and active=1 for share", campus);
    long uid;
    if (f.ref("uid") == null) uid = accounts.create(f, role, campus);
    else {
      uid = f.id("uid");
      db.one(
          "select id from member_account where id=? and lifecycle=\'ACTIVE\' for update",
          uid);
      db.run("insert into member_role(uid,kind,campus) values(?,?,?)", uid, role, campus);
    }
    if (!role.equals("STUDENT")
        && (role.equals("ADMIN")
            || f.ref("policy") != null
            || !f.s("until").isBlank()
            || !f.s("from").isBlank())) policies.assign(a, uid, role, f, true);
    return uid;
  }

  private long invalidate(Actor a, Fields f, boolean sessionsOnly) {
    long uid = f.id();
    allow(uid != a.uid());
    f.text("reason", 170);
    var user = db.one("select enabled,revision,lifecycle from member_account where id=? for update", uid);
    allow(db.count("select count(*) from member_role where uid=? and kind='ADMIN' and policy_id is null",
        uid) == 0);
    check(user.s("lifecycle").equals("ACTIVE"), "账号状态已变化");
    if (f.values().containsKey("revision")) {
      check(user.s("revision").equals(f.s("revision")), "账号版本已变化");
    }
    int desired = sessionsOnly ? user.i("enabled") : f.range("enabled", 0, 1);
    check(sessionsOnly || desired != user.i("enabled"), "账号状态已变化");
    check(db.run("update member_account set enabled=?,revision=revision+1 where id=? and revision=?",
        desired, uid, user.s("revision")) == 1, "账号版本已变化");
    return uid;
  }
}
