package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.*;
import static com.sporttutor.teaching.internal.TeachingAccess.*;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Store;
import com.sporttutor.member.api.PhotoAuthorization;
import com.sporttutor.teaching.api.TeachingMedia;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class TeachingMediaService implements TeachingMedia {
  private final Store db;
  private final TeachingAccess access;
  private final PhotoAuthorization authorization;

  public TeachingMediaService(Store db, TeachingAccess access, PhotoAuthorization authorization) {
    this.db = db;
    this.access = access;
    this.authorization = authorization;
  }

  @Override
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Upload prepare(Actor actor, long record) {
    actor.demand("photoWrite");
    var row = db.one("select child,author,photo_revision from teaching_record where id=?", record);
    allow(actor.uid() == row.id("author"));
    var family = authorization.inspect(actor, row.id("child"));
    access.requireCoachLesson(actor, family.child(), false);
    return new Upload(record, Long.parseLong(row.s("photo_revision")), family);
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void attach(Actor actor, Upload upload, byte[] encrypted, int keyVersion) {
    var family = upload.family();
    authorization.lockForUpload(actor, family);
    access.requireCoachLesson(actor, family.child(), true);
    check(db.run("""
        update teaching_record set photo=?,protected_photo=?,photo_revision=photo_revision+1
        where id=? and child=? and author=? and photo_revision=?
        """, encrypted, keyVersion, upload.record(), family.child(), actor.uid(), upload.photoRevision()) == 1,
        "照片已变化，请刷新后重新上传");
  }

  @Override
  @Transactional(readOnly = true)
  public byte[] read(Actor actor, long record) {
    actor.demand("photoRead");
    String from = " from teaching_record t join member_child c on c.id=t.child "
        + guardians(actor) + " where t.id=? and t.photo is not null";
    var row = db.one("select c.parent,case when " + visible(actor, "t", true)
        + " then 1 else 0 end permitted" + from, record);
    allow(row.yes("permitted"));
    if (!actor.is("STUDENT") || row.id("parent") == actor.uid()) {
      check(db.one("select lifecycle from member_account where id=?", row.id("parent"))
          .s("lifecycle").equals("ACTIVE"), "家庭账号状态已变化");
    }
    return (byte[]) db.one("select photo from teaching_record where id=?", record).get("photo");
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long delete(Actor actor, long record) {
    actor.require("STUDENT");
    long child = db.one("select child from teaching_record where id=?", record).id("child");
    db.child(actor, child);
    check(db.run("""
        update teaching_record set photo=null,photo_revision=photo_revision+1
        where id=? and child=? and photo is not null
        """, record, child) == 1, "影像已删除");
    return record;
  }
}
