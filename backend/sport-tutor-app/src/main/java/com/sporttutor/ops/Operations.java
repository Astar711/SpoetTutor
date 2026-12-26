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
    if (java.util.Set.of("announce", "reply", "assignTicket", "closeTicket").contains(op))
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
      case "announce":
        db.notifyUser(0, f.text("body", 350));
        return 0;
      case "retryJob":
        a.require("ADMIN");
        f.text("reason", 160);
        Integer attempt = revision(f);
        check(db.run("""
            delete from ops_incident where id=? and (? is null or attempts=?)
            and not exists(select 1 from ops_job_claim c where c.job=ops_incident.job
                and c.ref_id=ops_incident.ref_id and c.expires>now(3))
            """, f.id(), attempt, attempt) == 1, "该任务正在执行或状态已变化");
        return f.id();
      case "retryEvent":
        a.require("ADMIN");
        f.text("reason", 170);
        Integer version = revision(f);
        check(
            db.run(
                    "update ops_event set attempts=0,retry_at=now(),last_error=null,revision=revision+1"
                        + " where id=? and sent=0 and attempts>0 and lease is null"
                        + " and (? is null or revision=?)",
                    f.id(), version, version)
                == 1,
            "事件不在可重试状态");
        return f.id();
      default:
        throw new Fault(400, "未知运营操作");
    }
  }

  // Legacy commands predate revision fields. The typed endpoints require them.
  private Integer revision(Fields input) {
    return input.values().containsKey("revision") ? input.range("revision", 0, Integer.MAX_VALUE) : null;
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
