package com.sporttutor.member.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.api.FamilyMedia;
import org.springframework.stereotype.Component;

@Component
record GuardianGrants(Store db, FamilyMedia records) {
  private void consent(Actor a, String action, long id) {
    db.run(
        "insert into member_consent(child,guardian,actor,action,share_scope,allow_media,expires)"
            + " select child,guardian,?,?,share_scope,allow_media,expires from member_guardian"
            + " where id=?",
        a.uid(),
        action,
        id);
  }

  long apply(Actor a, String op, Fields f) {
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
          "update member_guardian set state='REVOKED',revision=revision+1 where child=? and expires<=now() and"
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
          "update member_guardian set share_scope=?,allow_media=?,expires=?,revision=revision+1 where id=?",
          scope,
          media,
          expires,
          id);
      consent(a, op, id);
      return id;
    }
    valid(op.equals("acceptInvite") || op.equals("unbind"), "未知授权操作");
    // Serialize with invite, media revocation and profile edits: learner before grant.
    var target = db.one("select g.child from member_guardian g join member_child c on c.id=g.child"
        + " where g.id=? and (g.guardian=? or c.parent=?)", f.id(), a.uid(), a.uid());
    var child = db.one("select parent from member_child where id=? for update", target.id("child"));
    var g = db.one("select * from member_guardian where id=? and child=? for update",
        f.id(), target.id("child"));
    long parent = child.id("parent");
    boolean accept = op.equals("acceptInvite");
    allow(g.id("guardian") == a.uid() || (!accept && parent == a.uid()));
    if (f.values().containsKey("revision"))
      check(g.i("revision") == f.i("revision"), "邀请已更新，请刷新");
    if (accept) {
      db.requireActiveFamily(parent);
      check(db.run("""
          update member_guardian set state='ACTIVE',after_record=?,revision=revision+1
          where id=? and revision=? and state='INVITED' and (expires is null or expires>now())
          """, records.lastRecord(g.id("child")), g.id(), g.i("revision")) == 1, "邀请已过期或已处理");
    } else {
      check(db.run("update member_guardian set state='REVOKED',revision=revision+1"
          + " where id=? and revision=? and state<>'REVOKED'", g.id(), g.i("revision")) == 1,
          "授权状态已变化");
    }
    consent(a, op, g.id());
    db.notifyUser(parent == a.uid() ? g.id("guardian") : parent,
        accept ? "家庭共享已确认" : "家庭共享已终止");
    return g.id();
  }
}
