package com.sporttutor.trade.internal;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.PassExtensions;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class TradeClosureStep implements FamilyClosureStep {
  private final Store db;
  private final PassExtensions extensions;

  public TradeClosureStep(Store db, PassExtensions extensions) {
    this.db = db;
    this.extensions = extensions;
  }

  public Owner owner() {
    return Owner.TRADE;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void inspect(long uid, List<String> blocked) {
    if (db.count("""
        select count(*) from trade_channel_task t join trade_order o on t.order_id=o.id
        where o.buyer=? and t.state not in ('DONE','CANCELLED')
        """, uid)>0) blocked.add("有独立渠道款项待核查");
    if (db.count(
                "select count(*) from trade_order where buyer=? and (state in"
                    + " ('PENDING','REVIEW','REFUNDING') or needs_check=1)",
                uid)
            > 0
        || db.count(
                "select count(*) from trade_order o join trade_mock_channel m on m.order_id=o.id"
                    + " where o.buyer=? and m.state in ('CAPTURED','EXCEPTION')",
                uid)
            > 0) blocked.add("有待付、核账或退款中的订单");
    if (db.count(
            "select count(*) from member_child c join trade_pass p on p.child=c.id where c.parent=?"
                + " and (p.frozen>0 or p.reserved>0 or (p.expires>now() and"
                + " p.units>p.used+p.returned))",
            uid)
        > 0) blocked.add("还有有效或冻结中的课时卡");
    if (db.count("select count(*) from trade_extension where owner=? and state='REQUEST'", uid) > 0)
      blocked.add("有待审核的延期申请");
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void erase(long uid) {
    db.run("delete from marketing_coupon where owner=? and state='READY'", uid);
    extensions.redact(uid);
    db.run(
        "update trade_refund r join trade_order o on o.id=r.order_id set"
            + " r.reason='',r.decision_note=null where o.buyer=?",
        uid);
  }
}
