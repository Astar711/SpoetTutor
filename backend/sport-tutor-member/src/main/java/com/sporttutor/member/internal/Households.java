package com.sporttutor.member.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.member.api.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class Households implements FamilyProfiles {
  private final Store db;
  private final Accounts accounts;
  private final GuardianGrants guardians;
  private final FieldProtector privacy;
  private final FamilyMedia records;

  Households(Store db, Accounts accounts, GuardianGrants guardians, FieldProtector privacy, FamilyMedia records) {
    this.db = db;
    this.accounts = accounts;
    this.guardians = guardians;
    this.privacy = privacy;
    this.records = records;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long apply(Actor a, String op, Fields f) {
    a.demand(op);
    return switch (op) {
      case "child" -> create(a, f);
      case "editChild" -> edit(a, f);
      case "mediaConsent" -> mediaConsent(a, f);
      case "invite", "acceptInvite", "unbind" -> guardians.apply(a, op, f);
      default -> throw new Fault(400, "未知家庭操作");
    };
  }

  private long create(Actor a, Fields f) {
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
    save(id, f);
    return id;
  }

  private long edit(Actor a, Fields f) {
    a.require("STUDENT", "ADMIN");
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
    if (a.is("STUDENT")) save(f.id(), f);
    return f.id();
  }

  private void save(long id, Fields f) {
    privacy.requireCurrentKey();
    db.run(
        "update member_child set protected_data=?,contact=?,caution=?,share_caution=? where id=?",
        privacy.version(),
        privacy.seal("contact", id, f.opt("contact", 70)),
        privacy.seal("caution", id, f.opt("caution", 180)),
        f.yes("share_caution"),
        id);
  }

  private long mediaConsent(Actor a, Fields f) {
    a.require("STUDENT");
    var c = db.child(a, f.id());
    if (f.values().containsKey("revision"))
      check(c.i("revision") == f.i("revision"), "学员档案已更新");
    boolean block = f.range("blocked", 0, 1) == 1;
    Fault.check(c.yes("media_blocked") != block, "影像授权已变化");
    if (block) {
      Fault.valid(f.text("confirm", 40).equals(c.s("name")), "请输入学员姓名确认清除全部照片");
      records.clearPhotos(c.id());
      db.run("update member_guardian set allow_media=0,revision=revision+1 where child=? and allow_media=1", c.id());
    }
    db.run("update member_child set media_blocked=?,revision=revision+1 where id=?", block, c.id());
    db.run(
        "insert into member_consent(child,guardian,actor,action,allow_media) values(?,?,?,?,?)",
        c.id(),
        a.uid(),
        a.uid(),
        block ? "mediaBlock" : "mediaResume",
        !block);
    return c.id();
  }

  @Override
  @Transactional
  public Map<String, String> emergency(Actor a, Fields f) {
    allow(a.root());
    accounts.limit("emergency:" + a.uid(), 5);
    var c = db.one("select contact,caution from member_child where id=?", f.id());
    String reason = f.choice("reason", "EMERGENCY", "GUARDIAN_REQUEST");
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace,reason) values(?,?,'emergency',?,?,?)",
        a.uid(),
        a.role(),
        f.id(),
        org.slf4j.MDC.get("trace"),
        reason);
    return Map.of("contact", privacy.open("contact", f.id(), c.s("contact")),
        "caution", privacy.open("caution", f.id(), c.s("caution")));
  }

  @Override
  @Transactional(readOnly = true)
  public Map<String, Object> snapshot(Actor a) {
    var data = new LinkedHashMap<String, Object>();
    boolean admin = a.is("ADMIN"), teacher = a.is("COACH"), student = a.is("STUDENT");
    long uid = a.uid();
    if (student) {
      data.put(
          "guardians",
          db.rows(
              """
select g.id,g.revision,g.state,g.share_scope,g.allow_media,g.expires,g.guardian,g.child,c.parent,if(g.guardian=? and g.state='INVITED',null,c.name) student,a.name other_name
from member_guardian g join member_child c on c.id=g.child join member_account a on a.id=if(g.guardian=?,c.parent,g.guardian)
where (g.guardian=? or c.parent=?) and g.state<>'REVOKED' and (g.expires is null or g.expires>now()) order by g.id desc
""",
              uid,
              uid,
              uid,
              uid));
      data.put(
          "consents",
          db.rows(
              "select h.* from member_consent h join member_child c on h.child=c.id where"
                  + " c.parent=? or h.guardian=? order by h.id desc limit 50",
              uid,
              uid));
      data.put(
          "shared",
          db.rows(
              """
select c.id,c.name,c.goal,c.age,
(select count(*) from booking_entry b where b.child=c.id and b.state='DONE') completed,
(select min(s.starts) from booking_slot s join booking_entry b on b.slot=s.id where b.child=c.id and b.state='BOOKED' and s.starts>now()) upcoming
from member_child c join member_guardian g on g.child=c.id where g.guardian=? and g.state='ACTIVE' and (g.expires is null or g.expires>now())
""",
              uid));
    }
    if ((admin || teacher || student) && a.can("rosterRead")) {
      var children =
          db.rows(
              "select"
                  + " c.id,c.name,c.goal,c.age,c.media_blocked,c.share_caution,c.caution,c.grade,c.foundation,c.revision"
                  + (teacher ? "" : ",c.parent,c.contact")
                  + " from member_child c"
                  + scope(a));
      protect(a, children);
      data.put("children", children);
    }
    return data;
  }

  @Override
  @Transactional(readOnly = true)
  public int childCount(Actor a) {
    a.require("STUDENT");
    return db.count("select count(*) from member_child where parent=?", a.uid());
  }

  @Override
  @Transactional(readOnly = true)
  public List<Map<String, Object>> children(Actor a) {
    a.require("STUDENT", "COACH", "ADMIN");
    a.demand("rosterRead");
    return db.rows("select c.id,c.name,c.goal" + (a.is("COACH") ? "" : ",c.parent")
        + " from member_child c" + scope(a));
  }

  private void protect(Actor a, List<Map<String,Object>> children) {
    boolean student = a.is("STUDENT"), teacher = a.is("COACH");
    for (var row : children) {
      var f = new Fields(row);
      if (!teacher)
        row.put(
            "contact",
            student
                ? privacy.open("contact", f.id(), f.s("contact"))
                : f.s("contact").isEmpty() ? "" : "已保护");
      row.put(
          "caution",
          student || teacher && f.yes("share_caution")
              ? privacy.open("caution", f.id(), f.s("caution"))
              : "");
    }
  }

  @Override
  @Transactional(readOnly = true)
  public DirectoryFilter.Page roster(Actor a, DirectoryFilter filter) {
    a.require("ADMIN", "COACH");
    a.demand("rosterRead");
    String select = "select c.id,c.name,c.goal,c.age,c.media_blocked,c.share_caution,c.caution,"
        + "c.grade,c.foundation,c.revision" + (a.is("ADMIN") ? ",c.parent,c.contact" : "")
        + " from member_child c";
    var page = filter.read(db, select + visibility(a), "c.id", "concat_ws(' ',c.id,c.name,c.goal)");
    protect(a, page.items());
    return page;
  }

  private String visibility(Actor a) {
    long uid = a.uid();
    return a.is("ADMIN")
            ? " straight_join member_account a on a.id=c.parent where a.lifecycle='ACTIVE'"
            : a.is("STUDENT")
                ? " where c.parent=" + uid
                : " where exists(select 1 from booking_entry b join booking_slot s on s.id=b.slot"
                    + " where b.child=c.id and b.state in ('BOOKED','PRESENT','DONE') and"
                    + " s.ends>now()-interval 30 day and s.coach="
                    + uid
                    + ")";
  }

  private String scope(Actor a) {
    return visibility(a) + (a.is("ADMIN") ? " order by c.id desc limit 500" : " order by c.id limit 500");
  }
}
