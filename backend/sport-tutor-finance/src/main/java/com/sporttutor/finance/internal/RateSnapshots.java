package com.sporttutor.finance.internal;

import com.sporttutor.core.Store;
import com.sporttutor.finance.api.RateHistory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class RateSnapshots implements RateHistory {
  private final Store db;

  public RateSnapshots(Store db) {
    this.db = db;
  }

  @Override
  public void ensureBaseline(long coach) {
    if (db.count("select count(*) from finance_rate where coach=?", coach) == 0)
      db.run("""
          insert into finance_rate(coach,base,rate,pay_mode,commission,operator_id,starts,reason)
          select id,base,rate,pay_mode,commission,0,'2000-01-01','期初基准' from resource_coach where id=?
          """, coach);
  }

  @Override
  public long snapshot(long coach, long operator, String reason) {
    return db.add("""
        insert into finance_rate(coach,base,rate,pay_mode,commission,operator_id,reason)
        select id,base,rate,pay_mode,commission,?,? from resource_coach where id=?
        """, operator, reason, coach);
  }
}
