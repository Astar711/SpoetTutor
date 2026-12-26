package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import org.springframework.stereotype.Service;

@Service
public class Relationships {
  private final Store db;

  private final Privacy privacy;

  public Relationships(Store db, Privacy privacy) {
    this.privacy = privacy;
    this.db = db;
  }

  private void consent(Actor a, String action, long id) {
    db.run(
        "insert into member_consent(child,guardian,actor,action,share_scope,allow_media,expires)"
            + " select child,guardian,?,?,share_scope,allow_media,expires from member_guardian"
            + " where id=?",
        a.uid(),
        action,
        id);
  }

  public long apply(Actor a, String op, Fields f) {
    if (op.equals("accountState") || op.equals("revoke")) {
      a.require("ADMIN");
      long uid = f.id();
      allow(
          uid != a.uid()
              && db.count(
                      "select count(*) from member_role where uid=? and kind='ADMIN' and policy_id"
                          + " is null",
                      uid)
                  == 0);
      f.text("reason", 170);
      if (op.equals("revoke")) db.one("select id from member_account where id=? for update", uid);
      else {
        int enabled = f.range("enabled", 0, 1);
        check(
            db.run(
                    "update member_account set enabled=? where id=? and lifecycle='ACTIVE' and"
                        + " enabled<>?",
                    enabled,
                    uid,
                    enabled)
                == 1,
            "账号状态已变化");
      }
      db.run("update member_account set revision=revision+1 where id=?", uid);
      return uid;
    }
    if (op.equals("editChild")) {
      db.child(a, f.id());
      check(
          db.run(
                  "update member_child set"
                      + " name=?,age=?,goal=?,grade=?,foundation=?,revision=revision+1"
                      + " where id=? and revision=?",
                  f.text("name", 36),
                  f.range("age", 3, 100),
                  f.text("goal", 150),
                  f.opt("grade", 30),
                  f.opt("foundation", 130),
                  f.id(),
                  f.i("revision"))
              == 1,
          "档案已有变化，请刷新");
      if (a.is("STUDENT")) privacy.save(f.id(), f);
      return f.id();
    }
    a.require("STUDENT");
    if (op.equals("invite")) {
      long child = f.id();
      var profile = db.child(a, child);
      var user =
          db.one(
              "select a.id from member_account a join member_role r on r.uid=a.id where login=? and"
                  + " enabled=1 and a.lifecycle='ACTIVE' and r.kind='STUDENT' and r.granted=1 for"
                  + " share",
              f.text("login", 40));
      allow(user.id() != a.uid());
      db.run(
          "update member_guardian set state='REVOKED' where child=? and expires<=now() and"
              + " state<>'REVOKED'",
          child);
      check(
          db.count("select count(*) from member_guardian where child=? and state<>'REVOKED'", child)
              < 4,
          "授权人数已达上限");
      var prior =
          db.rows(
              "select id,state from member_guardian where child=? and guardian=? for update",
              child,
              user.id());
      db.notifyUser(user.id(), "收到家庭共享邀请，请在家庭页确认。仅与可信家长共享。");
      String scope =
          f.s("scope").isBlank() ? "SUMMARY" : f.choice("scope", "SUMMARY", "NEW", "ALL");
      boolean media = f.yes("media");
      check(!media || !profile.yes("media_blocked"), "请先恢复影像功能");
      valid(!media || !scope.equals("SUMMARY"), "摘要模式不共享照片");
      var expires = f.s("expires").isBlank() ? null : f.time("expires");
      if (expires != null)
        valid(db.count("select count(*) where ?>now()", expires) == 1, "授权期限应晚于当前时间");
      long id;
      if (prior.isEmpty())
        id =
            db.add(
                "insert into member_guardian(child,guardian,state) values(?,?,'INVITED')",
                child,
                user.id());
      else {
        id = new Fields(prior.getFirst()).id();
        check(
            db.run(
                    "update member_guardian set state='INVITED',created_at=now() where id=? and"
                        + " state='REVOKED'",
                    id)
                == 1,
            "已邀请或授权");
      }
      db.run(
          "update member_guardian set share_scope=?,allow_media=?,expires=? where id=?",
          scope,
          media,
          expires,
          id);
      consent(a, op, id);
      return id;
    }
    var g =
        db.one(
            "select g.*,c.parent from member_guardian g join member_child c on c.id=g.child where"
                + " g.id=? for update",
            f.id());
    boolean accept = op.equals("acceptInvite");
    if (accept) db.requireActiveFamily(g.id("parent"));
    allow(g.id("guardian") == a.uid() || (!accept && g.id("parent") == a.uid()));
    check(accept ? g.s("state").equals("INVITED") : !g.s("state").equals("REVOKED"), "授权状态已变化");
    if (accept)
      check(
          db.run(
                  "update member_guardian set state='ACTIVE',after_record=(select"
                      + " coalesce(max(id),0) from teaching_record where child=?) where id=? and"
                      + " (expires is null or expires>now())",
                  g.id("child"),
                  g.id())
              == 1,
          "邀请已过期");
    else db.run("update member_guardian set state='REVOKED' where id=?", g.id());
    consent(a, op, g.id());
    db.notifyUser(
        g.id("parent") == a.uid() ? g.id("guardian") : g.id("parent"),
        accept ? "家庭共享已确认" : "家庭共享已终止");
    return g.id();
  }
}
