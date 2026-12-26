package com.sporttutor.teaching.internal;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class TeachingClosureStep implements FamilyClosureStep {
  private final Store db;

  public TeachingClosureStep(Store db) {
    this.db = db;
  }

  public Owner owner() {
    return Owner.TEACHING;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void inspect(long uid, List<String> blocked) {
    // Completed records do not prevent closure.
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void erase(long uid) {
    db.run("""
        update teaching_correction t join booking_entry b on b.id=t.entry_id
        join member_child c on c.id=b.child set t.reason='' where c.parent=?
        """, uid);
    db.run("""
        update ops_audit a join booking_entry b on b.id=a.ref_id
        join member_child c on c.id=b.child set a.reason=null
        where a.action='correctAttendance' and c.parent=?
        """, uid);
    db.run(
        "delete from teaching_record where child in (select id from member_child where parent=?)",
        uid);
    db.run(
        "delete from teaching_assignment where child in (select id from member_child where"
            + " parent=?)",
        uid);
  }
}
