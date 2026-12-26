package com.sporttutor.ops;

import com.sporttutor.core.*;
import org.springframework.stereotype.Service;

@Service
public class PhotoStorage {
  private final Store db;
  private final Privacy privacy;

  public PhotoStorage(Store db, Privacy privacy) {
    this.db = db;
    this.privacy = privacy;
  }

  @org.springframework.transaction.annotation.Transactional
  public void attach(Actor a, long child, long record, byte[] encrypted) {
    privacy.requireCurrentKey();
    var c = db.one("select parent,media_blocked from member_child where id=? for update", child);
    db.requireActiveFamily(c.id("parent"));
    Fault.check(!c.yes("media_blocked"), "家庭已停用影像功能");
    Fault.check(
        db.run(
                "update teaching_record set photo=?,protected_photo=? where id=? and child=? and"
                    + " author=?",
                encrypted,
                privacy.version(),
                record,
                child,
                a.uid())
            == 1,
        "记录已变化");
    audit(a, "photoWrite", record);
  }

  public void audit(Actor a, String action, long id) {
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace) values(?,?,?,?,?)",
        a.uid(),
        a.role(),
        action,
        id,
        org.slf4j.MDC.get("trace"));
  }
}
