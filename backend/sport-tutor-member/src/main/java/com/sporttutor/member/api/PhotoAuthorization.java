package com.sporttutor.member.api;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Captured on the server before decoding. Holding a snapshot never grants write access. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class PhotoAuthorization {
  public record Snapshot(long child, long parent, int childRevision, long author,
                         long accountRevision, long roleRevision, Long policy) {}

  private final Store db;

  public PhotoAuthorization(Store db) {
    this.db = db;
  }

  public Snapshot inspect(Actor actor, long child) {
    actor.require("STUDENT", "ADMIN", "COACH");
    actor.demand("photoWrite");
    var row = db.one("""
        select c.parent,c.revision,c.media_blocked,p.lifecycle,a.revision account_revision,
               r.revision role_revision,r.policy_id
        from member_child c join member_account p on p.id=c.parent
        join member_account a on a.id=? join member_role r on r.uid=a.id and r.kind=?
        where c.id=?
        """, actor.uid(), actor.role(), child);
    long parent = row.id("parent");
    allow(!actor.is("STUDENT") || parent == actor.uid());
    check(row.s("lifecycle").equals("ACTIVE"), "家庭已冻结或注销");
    check(!row.yes("media_blocked"), "家庭已停用影像功能");
    return new Snapshot(child, parent, row.i("revision"), actor.uid(),
        Long.parseLong(row.s("account_revision")), Long.parseLong(row.s("role_revision")),
        row.ref("policy_id"));
  }

  /** Lock accounts before the learner, and the policy before the role, like closure and policy edits. */
  public void lockForUpload(Actor actor, Snapshot expected) {
    actor.require("STUDENT", "ADMIN", "COACH");
    actor.demand("photoWrite");
    allow(actor.uid() == expected.author());
    allow(!actor.is("STUDENT") || expected.parent() == actor.uid());
    db.requireActiveFamily(expected.parent());
    var author = db.one("""
        select enabled,lifecycle,revision from member_account where id=? for share
        """, actor.uid());
    allow(author.yes("enabled") && author.s("lifecycle").equals("ACTIVE")
        && Long.parseLong(author.s("revision")) == expected.accountRevision());
    if (expected.policy() != null) {
      allow(!db.rows("""
          select id from member_policy where id=? and kind=?
            and find_in_set('photoWrite',rights_csv)>0 for share
          """, expected.policy(), actor.role()).isEmpty());
    }
    allow(!db.rows("""
        select uid from member_role where uid=? and kind=? and granted=1
          and revision=? and policy_id <=> ?
          and (valid_from is null or valid_from<=now())
          and (valid_until is null or valid_until>now()) for share
        """, actor.uid(), actor.role(), expected.roleRevision(), expected.policy()).isEmpty());
    Fields learner = db.one("""
        select parent,media_blocked,revision from member_child where id=? for update
        """, expected.child());
    check(!learner.yes("media_blocked"), "家庭已停用影像功能");
    check(learner.id("parent") == expected.parent() && learner.i("revision") == expected.childRevision(),
        "学员档案或影像授权已变化，请刷新后重新上传");
  }
}
