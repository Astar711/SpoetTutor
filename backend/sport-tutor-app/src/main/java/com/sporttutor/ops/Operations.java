package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Operations {
  private final Store db;

  public Operations(Store db) {
    this.db = db;
  }

  public long apply(Actor a, String op, Fields f) {
    a.demand(op);
    if (java.util.Set.of("hide", "publish", "announce", "reply", "assignTicket", "closeTicket").contains(op))
      a.require("ADMIN");
    switch (op) {
      case "reply", "assignTicket", "closeTicket":
        return updateTicket(a, op, f);
      case "ticket":
        return db.add(
            "insert into ops_ticket(owner,body,category) values(?,?,?)",
            a.uid(),
            f.text("body", 480),
            f.s("category").isEmpty()
                ? "QUESTION"
                : f.choice("category", "QUESTION", "COMPLAINT", "SAFETY"));
      case "seen":
        db.one("select id from ops_notice where recipient in(0,?) and id=?", a.uid(), f.id());
        db.run(
            "insert into ops_read_notice(uid,notice) values(?,?) on duplicate key update uid=uid",
            a.uid(),
            f.id());
        return f.id();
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
      case "hide":
        check(
            db.run(
                    "update booking_entry set published=0,moderation=? where id=? and score is not"
                        + " null",
                    f.text("reason", 160),
                    f.id())
                == 1,
            "评价不存在");
        return f.id();
      case "publish":
        check(
            db.run(
                    "update booking_entry set published=1,moderation=null where id=? and score is"
                        + " not null",
                    f.id())
                == 1,
            "评价不存在");
        return f.id();
      case "announce":
        db.notifyUser(0, f.text("body", 350));
        return 0;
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
      default:
        throw new Fault(400, "未知运营操作");
    }
  }

  private long updateTicket(Actor a, String op, Fields f) {
    var ticket = db.one("select owner,state,revision from ops_ticket"
        + " where id=? and state<>'CLOSED' for update", f.id());
    int version = ticket.i("revision");
    if (f.values().containsKey("revision"))
      check(f.i("revision") == version, "工单已更新，请刷新");
    switch (op) {
      case "assignTicket" -> {
        long assignee = f.id("assignee");
        db.one("""
            select r.uid from member_role r join member_account a on a.id=r.uid
            left join member_policy p on p.id=r.policy_id and p.kind=r.kind
            where r.uid=? and r.kind='ADMIN' and r.granted=1 and a.enabled=1
              and a.lifecycle='ACTIVE' and (r.valid_from is null or r.valid_from<=now())
              and (r.valid_until is null or r.valid_until>now())
              and (r.policy_id is null or (find_in_set('opsRead',p.rights_csv)
                and find_in_set('reply',p.rights_csv))) for share
            """, assignee);
        check(db.run("update ops_ticket set assignee=?,state='ASSIGNED',revision=revision+1"
            + " where id=? and revision=?", assignee, f.id(), version) == 1, "工单已更新");
        db.notifyUser(assignee, "有工单待处理 #" + f.id());
        return f.id();
      }
      case "closeTicket" -> {
        check(ticket.s("state").equals("REPLIED"), "请先答复用户");
        check(db.run("update ops_ticket set state='CLOSED',closed_at=now(),revision=revision+1"
            + " where id=? and revision=?", f.id(), version) == 1, "工单已更新");
      }
      case "reply" -> {
        String reply = f.text("reply", 480);
        check(db.run("update ops_ticket set state='REPLIED',reply=?,revision=revision+1"
            + " where id=? and revision=?", reply, f.id(), version) == 1, "工单已更新");
        db.run("insert into ops_followup(ticket,author,note) values(?,?,?)", f.id(), a.uid(), reply);
      }
      default -> throw new Fault(400, "未知工单操作");
    }
    db.notifyUser(ticket.id("owner"), "客服工单已更新 #" + f.id());
    return f.id();
  }
}
