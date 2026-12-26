package com.sporttutor.booking.internal;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class BookingClosureStep implements FamilyClosureStep {
  private final Store db;

  public BookingClosureStep(Store db) {
    this.db = db;
  }

  public Owner owner() {
    return Owner.BOOKING;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void inspect(long uid, List<String> blocked) {
    if (db.count(
            "select count(*) from member_child c join booking_entry b on b.child=c.id where"
                + " c.parent=? and b.state in ('HOLD','WAIT','BOOKED','PRESENT','LEAVE')",
            uid)
        > 0) blocked.add("有未履约课次或待补课资格");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void erase(long uid) {
    db.run(
        "update booking_entry b join member_child c on c.id=b.child set"
            + " b.review=null,b.feedback=null,b.score=null,b.moderation=null,b.published=0 where"
            + " c.parent=?",
        uid);
    db.run(
        "update booking_slot s join booking_request r on r.id=s.request_id join member_child c on"
            + " c.id=r.child set s.place=null where c.parent=?",
        uid);
    db.run(
        "update booking_request r join member_child c on c.id=r.child set"
            + " r.detail='',r.state='CANCEL' where c.parent=?",
        uid);
    db.run("update booking_watch set state='CANCEL' where owner=?", uid);
  }
}
