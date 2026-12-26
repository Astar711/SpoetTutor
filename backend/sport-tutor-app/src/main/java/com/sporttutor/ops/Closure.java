package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.core.FamilyClosureStep.Owner;
import java.util.*;
import org.springframework.transaction.annotation.*;
import org.springframework.stereotype.Service;

@Service
public class Closure {
  private final Store db;
  private final Accounts accounts;
  private final int delay;
  private final EnumMap<Owner, FamilyClosureStep> owners = new EnumMap<>(Owner.class);

  public Closure(Store db, Accounts accounts, org.springframework.core.env.Environment env,
      List<FamilyClosureStep> participants) {
    this.db = db;
    this.accounts = accounts;
    for (var step : participants)
      if (owners.putIfAbsent(step.owner(), step) != null)
        throw new IllegalStateException("Duplicate closure handler " + step.owner());
    if (!owners.keySet().equals(EnumSet.allOf(Owner.class)))
      throw new IllegalStateException("Incomplete closure handlers");
    delay = env.getProperty("sport.closure.seconds", Integer.class, 604800);
    if (delay < 1 || delay > 7776000 || (!env.matchesProfiles("local") && delay < 86400))
      throw new IllegalArgumentException("Invalid closure window");
  }

  @Transactional(readOnly = true)
  public Map<String, Object> preview(Actor a) {
    a.require("STUDENT");
    return Map.of(
        "blocking",
        blockers(a.uid()),
        "seconds",
        delay,
        "children",
        db.count("select count(*) from member_child where parent=?", a.uid()));
  }

  private List<String> blockers(long uid) {
    List<String> blocked = new ArrayList<>();
    for (var step : owners.values()) step.inspect(uid, blocked);
    return blocked;
  }

  private void eligible(long uid) {
    var problems = blockers(uid);
    check(problems.isEmpty(), String.join("，", problems));
  }

  // Keep password verification out of the generic command digest and business audit.
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Map<String, String> request(
      Actor a, Map<String, Object> body) {
    a.require("STUDENT");
    var f = new Fields(body);
    long uid = a.uid();
    accounts.confirmClosure(a, f);
    eligible(uid);
    long id =
        db.add(
            "insert into member_closure(uid,eligible_at) values(?,timestampadd(second,?,now()))",
            uid,
            delay);
    db.run("update member_account set lifecycle='CLOSING',revision=revision+1 where id=?", uid);
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace)"
            + " values(?,'STUDENT','requestClosure',?,?)",
        uid,
        id,
        org.slf4j.MDC.get("trace"));
    return Map.of("id", Long.toString(id));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public long finish(Actor a, Fields f, boolean withdraw) {
    if (withdraw) a.require("STUDENT");
    else allow(a.root());
    var r =
        db.one(
            "select uid,state,eligible_at<=now() ready from member_closure where id=? for update",
            f.id());
    long uid = r.id("uid");
    allow(withdraw ? uid == a.uid() : uid != a.uid());
    check("REQUEST".equals(r.s("state")), "申请已处理");
    db.one("select id from member_account where id=? and lifecycle='CLOSING' for update", uid);
    String action = withdraw ? "WITHDRAWN" : f.choice("decision", "APPROVE", "REJECT");
    if (action.equals("APPROVE")) {
      check(r.yes("ready"), "冷静期内不可执行注销");
      valid(f.s("confirm").equals("注销并清除"), "请确认不可逆操作");
      db.rows("select id from member_child where parent=? order by id for update", uid);
      eligible(uid);
      for (var step : owners.values()) step.erase(uid);
    } else
      db.run("update member_account set lifecycle='ACTIVE',revision=revision+1 where id=?", uid);
    db.run(
        "update member_closure set state=?,operator_id=?,completed_at=now(),decision=? where id=?",
        action.equals("APPROVE") ? "CLOSED" : action,
        a.uid(),
        action.equals("REJECT") ? f.choice("code", "DISPUTE", "IDENTITY", "OTHER") : action,
        f.id());
    return f.id();
  }
}
