package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.teaching.api.TeachingMedia;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PhotoStorage {
  private final Store db;
  private final Privacy privacy;
  private final TeachingMedia media;

  public PhotoStorage(Store db, Privacy privacy, TeachingMedia media) {
    this.media = media;
    this.db = db;
    this.privacy = privacy;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
  public void attach(Actor actor, TeachingMedia.Upload upload, byte[] encrypted) {
    privacy.requireCurrentKey();
    media.attach(actor, upload, encrypted, privacy.version());
    audit(actor, "photoWrite", upload.record());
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
