package com.sporttutor.trade.internal.payment;

import com.sporttutor.core.Store;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class MockSettlementChannel implements SettlementChannel {
  private final Store db;

  MockSettlementChannel(Store db) {
    this.db = db;
  }

  @Override
  public long capture(long order, BigDecimal total, String scenario) {
    boolean charged = !Set.of("FAIL", "CANCEL").contains(scenario);
    String ref = charged ? "PAY-" + order : "ATTEMPT-" + UUID.randomUUID();
    return db.add(
        "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)"
            + " values(?,?,?,?,?,timestampadd(second,?,now()))",
        order,
        ref,
        !charged
            ? BigDecimal.ZERO
            : scenario.equals("MISMATCH") ? total.add(BigDecimal.ONE) : total,
        scenario,
        charged ? "CAPTURED" : scenario,
        scenario.equals("LOST") ? 15 : 4);
  }

  @Override
  public void post(long order, String reference, BigDecimal amount, String scenario) {
    db.run("""
        insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)
        values(?,?,?,?,'POSTED',now())
        """, order, reference, amount, scenario);
  }
}
