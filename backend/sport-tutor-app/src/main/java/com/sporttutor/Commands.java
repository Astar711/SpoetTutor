package com.sporttutor;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.Schedule;
import com.sporttutor.core.*;
import com.sporttutor.ops.Management;
import com.sporttutor.teaching.Teaching;
import com.sporttutor.trade.Trade;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class Commands {
  // The idempotency signature must keep V16's canonical JSON encoding.
  private static final tools.jackson.databind.ObjectMapper SIGNATURE_JSON =
      new tools.jackson.databind.ObjectMapper();
  private final Store db;
  private final com.sporttutor.ops.Privacy privacy;
  private final com.sporttutor.ops.RosterImport roster;
  private final Trade trade;
  private final Management manager;
  private final com.sporttutor.ops.Relationships relationships;
  private final Schedule schedule;
  private final Teaching teaching;
  private final Environment env;
  private final org.springframework.context.ApplicationEventPublisher events;

  public Commands(
      Store db,
      com.sporttutor.ops.Privacy privacy,
      com.sporttutor.ops.RosterImport roster,
      Trade trade,
      Management manager,
      com.sporttutor.ops.Relationships relationships,
      Schedule schedule,
      Teaching teaching,
      Environment env,
      org.springframework.context.ApplicationEventPublisher events) {
    this.events = events;
    this.db = db;
    this.privacy = privacy;
    this.roster = roster;
    this.trade = trade;
    this.manager = manager;
    this.relationships = relationships;
    this.schedule = schedule;
    this.teaching = teaching;
    this.env = env;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public String execute(Actor a, String op, Fields f, String nonce) {
    valid(nonce.matches("[a-zA-Z0-9_-]{12,64}") && op.matches("[a-zA-Z]{2,30}"), "请求标识无效");
    valid(
        f.values().size() <= 40
            && f.values().entrySet().stream()
                .allMatch(
                    e ->
                        e.getKey().length() <= 48
                            && (e.getValue() == null
                                || e.getValue() instanceof Boolean
                                || e.getValue() instanceof Number
                                || e.getValue() instanceof String text
                                    && text.length()
                                        <= (op.equals("importRoster") && e.getKey().equals("sheet")
                                            ? 16000
                                            : op.equals("policy") && e.getKey().equals("rights")
                                                ? 1600
                                                : 512))),
        "请求字段超出约定");
    a.demand(op);
    if (a.is("STUDENT") && !op.equals("withdrawClosure")) {
      var actor =
          db.one(
              "select lifecycle from member_account where id=? and enabled=1 for share", a.uid());
      check(actor.s("lifecycle").equals("ACTIVE"), "注销申请处理中，请先撤回申请");
    }
    String signature;
    try {
      String canonical = SIGNATURE_JSON.writeValueAsString(new java.util.TreeMap<>(f.values()));
      signature =
          java.util.HexFormat.of()
              .formatHex(
                  java.security.MessageDigest.getInstance("SHA-256")
                      .digest(
                          (a.role() + canonical)
                              .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
    db.run(
        "insert into ops_command(uid,nonce,op,signature) values(?,?,?,?) on duplicate key update"
            + " nonce=nonce",
        a.uid(),
        nonce,
        op,
        signature);
    var cmd =
        db.one("select * from ops_command where uid=? and nonce=? for update", a.uid(), nonce);
    check(cmd.s("op").equals(op) && cmd.s("signature").equals(signature), "请求内容已变化，请重新打开表单");
    if (cmd.get("response") != null) return cmd.s("response");
    long id = apply(a, op, f);
    if (op.equals("product") || op.equals("price") || op.equals("toggle"))
      events.publishEvent(new com.sporttutor.ops.PublicCatalog.Changed());
    db.run(
        "update ops_command set response=? where uid=? and nonce=?",
        String.valueOf(id),
        a.uid(),
        nonce);
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace,reason) values(?,?,?,?,?,?)",
        a.uid(),
        a.role(),
        op,
        id,
        org.slf4j.MDC.get("trace"),
        f.opt("reason", 190));
    return String.valueOf(id);
  }

  private long apply(Actor a, String op, Fields f) {
    switch (op) {
      case "withdrawClosure", "reviewClosure":
        return com.sporttutor.ops.Closure.finish(db, a, f, op.equals("withdrawClosure"));
      case "threshold", "acknowledge":
        return com.sporttutor.ops.Monitor.update(db, a, f, op.equals("threshold"));
      case "offer", "pauseOffer":
        return new com.sporttutor.trade.Benefits(db).offer(a, f, op.equals("pauseOffer"));
      case "extend", "extendDecision":
        return new com.sporttutor.trade.Benefits(db).extend(a, f, op.equals("extendDecision"));
      case "policy", "authorize":
        return new com.sporttutor.ops.Policies(db).apply(a, op, f);
      case "mediaConsent":
        return privacy.mediaConsent(a, f);
      case "deletePhoto":
        {
          a.require("STUDENT");
          var record = db.one("select child from teaching_record where id=?", f.id());
          db.child(a, record.id("child"));
          check(
              db.run(
                      "update teaching_record set photo=null where id=? and photo is not null",
                      f.id())
                  == 1,
              "影像已删除");
          return f.id();
        }
      case "invite", "acceptInvite", "unbind", "accountState", "revoke", "editChild":
        return relationships.apply(a, op, f);
      case "importRoster":
        return roster.apply(a, f);
      case "child":
        {
          a.require("STUDENT", "ADMIN");
          long parent = a.is("ADMIN") ? f.id("parent") : a.uid();
          db.one(
              "select uid from member_role r join member_account m on m.id=r.uid where"
                  + " kind='STUDENT' and granted=1 and lifecycle='ACTIVE' and uid=? for share",
              parent);
          long id =
              db.add(
                  "insert into member_child(parent,name,goal,age,protected_data) values(?,?,?,?,1)",
                  parent,
                  f.text("name", 36),
                  f.text("goal", 150),
                  f.range("age", 3, 100));
          privacy.save(id, f);
          return id;
        }
      case "request":
        {
          db.child(a, f.id("child"));
          return db.add(
              "insert into booking_request(child,kind,detail) values(?,?,?)",
              f.id("child"),
              f.choice("kind", "GROUP", "CUSTOM"),
              f.text("detail", 460));
        }
      case "withdraw":
        {
          a.require("STUDENT");
          check(
              db.run(
                      "update booking_request r join member_child c on c.id=r.child set"
                          + " r.state='CANCEL' where r.id=? and c.parent=? and r.state='OPEN'",
                      f.id(),
                      a.uid())
                  == 1,
              "不可撤回");
          return f.id();
        }
      case "claim":
        {
          a.require("STUDENT", "ADMIN");
          var c =
              db.one(
                  "select * from marketing_campaign where id=? and active=1 and mode=\'MANUAL\' and"
                      + " (begins is null or begins<=now()) and expires>now() for update",
                  f.id());
          long owner = a.is("ADMIN") ? f.id("target") : a.uid();
          allow(c.ref("target") == null || c.id("target") == owner);
          db.one(
              "select uid from member_role r join member_account m on m.id=r.uid where uid=? and"
                  + " kind='STUDENT' and granted=1 and lifecycle='ACTIVE' for share",
              owner);
          check(
              db.run(
                      "update marketing_campaign set remaining=remaining-1 where id=? and"
                          + " remaining>0",
                      c.id())
                  == 1,
              "已领完");
          return db.add("insert into marketing_coupon(owner,campaign) values(?,?)", owner, c.id());
        }
      case "schedule":
        return schedule.schedule(a, f);
      case "shift":
        return schedule.shifts(a, f);
      case "price":
        {
          a.require("ADMIN");
          var prior =
              db.one("select price from course_product where id=? for update", f.id()).dec("price");
          check(prior.compareTo(f.money("before")) == 0, "价格已更新，刷新后再试");
          var price = f.money("price");
          db.run(
              "insert into"
                  + " course_price_history(product,operator_id,before_price,after_price,reason)"
                  + " values(?,?,?,?,?)",
              f.id(),
              a.uid(),
              prior,
              price,
              f.text("reason", 170));
          db.run("update course_product set price=? where id=?", price, f.id());
          return f.id();
        }
      case "watch", "unwatch":
        return schedule.watch(a, f, op.equals("unwatch"));
      case "block", "unblock":
        return schedule.block(a, f, op.equals("unblock"));
      case "reschedule":
        return schedule.reschedule(a, f);
      case "move", "leave", "makeup", "cancelMakeup":
        return schedule.change(a, f, op);
      case "order":
        return trade.order(a, f);
      case "simulate":
        return trade.channel(a, f, env.matchesProfiles("local"));
      case "settle":
        trade.settle(f.id(), a, f);
        return f.id();
      case "pay", "offline", "approveOffline", "rejectOffline", "clearReceipt":
        trade.pay(a, f, op, env.matchesProfiles("local"));
        return f.id();
      case "cancel":
        trade.cancel(a, f.id());
        return f.id();
      case "refund":
        return trade.request(a, f);
      case "decide", "payout", "verifyRefund", "withdrawRefund":
        trade.processRefund(a, f, op);
        return f.id();
      case "checkin", "finish", "absent":
        teaching.attend(a, f, op);
        return f.id();
      case "standard", "assign", "submitTask", "commentTask", "checkinAll", "finishAll":
        return teaching.task(a, f, op);
      case "record":
        return teaching.record(a, f);
      case "review":
        {
          a.require("STUDENT");
          check(
              db.run(
                      "update booking_entry b join member_child c on c.id=b.child set"
                          + " b.score=?,b.review=? where b.id=? and c.parent=? and b.state='DONE'"
                          + " and b.score is null",
                      f.range("score", 1, 5),
                      f.text("review", 220),
                      f.id(),
                      a.uid())
                  == 1,
              "请在完课后评价一次");
          return f.id();
        }
      case "seen":
        db.one("select id from ops_notice where recipient in(0,?) and id=?", a.uid(), f.id());
        db.run(
            "insert into ops_read_notice(uid,notice) values(?,?) on duplicate key update uid=uid",
            a.uid(),
            f.id());
        return f.id();
      case "retryJob":
        a.require("ADMIN");
        f.text("reason", 160);
        check(db.run("delete from ops_incident where id=?", f.id()) == 1, "该记录已处理");
        return f.id();
      case "retryEvent":
        a.require("ADMIN");
        f.text("reason", 170);
        check(
            db.run(
                    "update ops_event set attempts=0,retry_at=now(),last_error=null,lease=null"
                        + " where id=? and sent=0 and attempts>0 and lease is null",
                    f.id())
                == 1,
            "事件不在可重试状态");
        return f.id();
      case "ticket":
        return db.add(
            "insert into ops_ticket(owner,body,category) values(?,?,?)",
            a.uid(),
            f.text("body", 480),
            f.s("category").isEmpty()
                ? "QUESTION"
                : f.choice("category", "QUESTION", "COMPLAINT", "SAFETY"));
      case "reverseExpense", "expense", "adjust", "bill", "confirmBill", "payBill":
        return manager.finance(a, op, f);
      default:
        return manager.create(a, op, f);
    }
  }
}
