package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.trade.api.PassExtensions;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/closure")
public class Closure {
  private final Store db;
  private final Accounts accounts;
  private final int delay;

  public Closure(Store db, Accounts accounts, org.springframework.core.env.Environment env) {
    this.db = db;
    this.accounts = accounts;
    delay = env.getProperty("sport.closure.seconds", Integer.class, 604800);
    if (delay < 1 || delay > 7776000 || (!env.matchesProfiles("local") && delay < 86400))
      throw new IllegalArgumentException("Invalid closure window");
  }

  @GetMapping
  public Map<String, Object> preview(@AuthenticationPrincipal Actor a) {
    a.require("STUDENT");
    return Map.of(
        "blocking",
        blockers(db, a.uid()),
        "seconds",
        delay,
        "children",
        db.count("select count(*) from member_child where parent=?", a.uid()));
  }

  static List<String> blockers(Store db, long uid) {
    List<String> blocked = new ArrayList<>();
    if (db.count("select count(*) from member_role where uid=? and kind<>'STUDENT'", uid) > 0)
      blocked.add("含员工身份，须先办理离职和职责移交");
    if (db.count(
                "select count(*) from trade_order where buyer=? and (state in"
                    + " ('PENDING','REVIEW','REFUNDING') or needs_check=1)",
                uid)
            > 0
        || db.count(
                "select count(*) from trade_order o join trade_mock_channel m on m.order_id=o.id"
                    + " where o.buyer=? and m.state in ('CAPTURED','EXCEPTION')",
                uid)
            > 0) blocked.add("有待付、核账或退款中的订单");
    if (db.count(
            "select count(*) from member_child c join booking_entry b on b.child=c.id where"
                + " c.parent=? and b.state in ('HOLD','WAIT','BOOKED','PRESENT','LEAVE')",
            uid)
        > 0) blocked.add("有未履约课次或待补课资格");
    if (db.count(
            "select count(*) from member_child c join trade_pass p on p.child=c.id where c.parent=?"
                + " and (p.frozen>0 or p.reserved>0 or (p.expires>now() and"
                + " p.units>p.used+p.returned))",
            uid)
        > 0) blocked.add("还有有效或冻结中的课时卡");
    if (db.count("select count(*) from trade_extension where owner=? and state='REQUEST'", uid) > 0)
      blocked.add("有待审核的延期申请");
    if (db.count("select count(*) from ops_ticket where owner=? and state<>'CLOSED'", uid) > 0)
      blocked.add("请先完成客服工单");
    return blocked;
  }

  private static void eligible(Store db, long uid) {
    var problems = blockers(db, uid);
    check(problems.isEmpty(), String.join("，", problems));
  }

  // Keep password verification out of the generic command digest and business audit.
  @PostMapping
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Map<String, String> request(
      @AuthenticationPrincipal Actor a, @RequestBody Map<String, Object> body) {
    a.require("STUDENT");
    var f = new Fields(body);
    long uid = a.uid();
    accounts.confirmClosure(a, f);
    eligible(db, uid);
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

  public static long finish(Store db, PassExtensions extensions, Actor a, Fields f, boolean withdraw) {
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
      eligible(db, uid);
      erase(db, extensions, uid);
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

  private static void erase(Store db, PassExtensions extensions, long uid) {
    db.run("delete from member_wechat where uid=?", uid);
    db.run("update member_role set granted=0,revision=revision+1 where uid=?", uid);
    db.run(
        "update member_guardian g join member_child c on c.id=g.child set"
            + " g.state='REVOKED',g.allow_media=0,g.share_scope='SUMMARY' where c.parent=? or"
            + " g.guardian=?",
        uid,
        uid);
    db.run(
        "delete from teaching_record where child in (select id from member_child where parent=?)",
        uid);
    db.run(
        "delete from teaching_assignment where child in (select id from member_child where"
            + " parent=?)",
        uid);
    db.run(
        "update booking_entry b join member_child c on c.id=b.child set"
            + " b.review=null,b.feedback=null,b.score=null,b.moderation=null,b.published=0 where"
            + " c.parent=?",
        uid);
    db.run(
        "update booking_slot s join booking_request r on r.id=s.request_id join member_child c on"
            + " c.id=r.child set s.place=null where c.parent=?",
        uid);
    db.run(
        "update booking_request r join member_child c on c.id=r.child set"
            + " r.detail='',r.state='CANCEL' where c.parent=?",
        uid);
    db.run("update booking_watch set state='CANCEL' where owner=?", uid);
    db.run("delete from marketing_coupon where owner=? and state='READY'", uid);
    extensions.redact(uid);
    db.run(
        "update trade_refund r join trade_order o on o.id=r.order_id set"
            + " r.reason='',r.decision_note=null where o.buyer=?",
        uid);
    db.run("delete f from ops_followup f join ops_ticket t on t.id=f.ticket where t.owner=?", uid);
    db.run("update ops_ticket set body='',reply=null where owner=?", uid);
    db.run("delete from ops_read_notice where uid=?", uid);
    db.run("delete from ops_event where recipient=?", uid);
    db.run("delete from ops_notice where recipient=?", uid);
    db.run("delete from ops_command where uid=?", uid);
    db.run("update ops_audit set reason=null where uid=?", uid);
    db.run(
        "update member_child set"
            + " name='已注销学员',age=null,contact=null,caution=null,grade=null,foundation=null,goal=null,share_caution=0,media_blocked=1,revision=revision+1"
            + " where parent=?",
        uid);
    db.run(
        "update member_account set"
            + " login=?,hash='!',name='已注销家庭',enabled=0,inviter=null,lifecycle='CLOSED',revision=revision+1"
            + " where id=?",
        "~" + UUID.randomUUID(),
        uid);
  }
}
