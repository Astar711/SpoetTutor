package com.sporttutor.teaching.internal;

import com.sporttutor.core.Store;
import com.sporttutor.member.api.FamilyMedia;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class FamilyMediaAdapter implements FamilyMedia {
  private final Store db;

  FamilyMediaAdapter(Store db) {
    this.db = db;
  }

  public void clearPhotos(long child) {
    db.run("""
        update teaching_record set photo=null,photo_revision=photo_revision+1
        where child=? and photo is not null
        """, child);
  }

  public long lastRecord(long child) {
    return Long.parseLong(db.one("select coalesce(max(id),0) latest from teaching_record where child=?",
        child).s("latest"));
  }
}
