package com.sporttutor.member.internal;

import com.sporttutor.core.*;
import com.sporttutor.member.api.CoachAppointment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class CoachRole implements CoachAppointment {
  private final Store db;

  CoachRole(Store db) {
    this.db = db;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void setGranted(long uid, boolean expected, boolean desired) {
    Fault.check(db.run("update member_role set granted=?,revision=revision+1"
        + " where uid=? and kind='COACH' and granted=?", desired, uid, expected) == 1,
        "教练任职缺失或状态不一致");
  }
}
