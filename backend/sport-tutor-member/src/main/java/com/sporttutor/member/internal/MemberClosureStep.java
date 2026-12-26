package com.sporttutor.member.internal;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class MemberClosureStep implements FamilyClosureStep {
  private final Store db;

  public MemberClosureStep(Store db) {
    this.db = db;
  }

  public Owner owner() {
    return Owner.MEMBER;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void inspect(long uid, List<String> blocked) {
    if (db.count("select count(*) from member_role where uid=? and kind<>'STUDENT'", uid) > 0)
      blocked.add("含员工身份，须先办理离职和职责移交");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void erase(long uid) {
    db.run("delete from member_wechat where uid=?", uid);
    db.run("update member_role set granted=0,revision=revision+1 where uid=?", uid);
    db.run(
        "update member_guardian g join member_child c on c.id=g.child set"
            + " g.state='REVOKED',g.allow_media=0,g.share_scope='SUMMARY' where c.parent=? or"
            + " g.guardian=?",
        uid,
        uid);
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
