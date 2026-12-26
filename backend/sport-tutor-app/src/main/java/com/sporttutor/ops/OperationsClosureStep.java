package com.sporttutor.ops;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class OperationsClosureStep implements FamilyClosureStep {
  private final Store db;

  public OperationsClosureStep(Store db) {
    this.db = db;
  }

  public Owner owner() {
    return Owner.OPERATIONS;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void inspect(long uid, List<String> blocked) {
    if (db.count("select count(*) from ops_ticket where owner=? and state<>'CLOSED'", uid) > 0)
      blocked.add("请先完成客服工单");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void erase(long uid) {
    db.run("delete f from ops_followup f join ops_ticket t on t.id=f.ticket where t.owner=?", uid);
    db.run("update ops_ticket set body='',reply=null where owner=?", uid);
    db.run("delete from ops_read_notice where uid=?", uid);
    db.run("delete from ops_event where recipient=?", uid);
    db.run("delete from ops_notice where recipient=?", uid);
    db.run("delete from ops_command where uid=?", uid);
    db.run("update ops_audit set reason=null where uid=?", uid);
  }
}
