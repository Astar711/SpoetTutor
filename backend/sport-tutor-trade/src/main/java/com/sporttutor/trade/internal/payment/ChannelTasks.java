package com.sporttutor.trade.internal.payment;

import static com.sporttutor.core.Fault.check;
import com.sporttutor.core.Store;
import com.sportpay.wire.Transfer;
import java.math.BigDecimal;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class ChannelTasks {
  private final Store db;
  private final boolean enabled;

  public ChannelTasks(Store db, Environment env) {
    this.db = db;
    enabled = env.getProperty("sport.remote.enabled", Boolean.class, false);
    if (enabled && (!env.matchesProfiles("local") || env.matchesProfiles("prod","smoke")))
      throw new IllegalStateException("Remote simulation requires isolated local configuration");
  }

  public boolean enabled() { return enabled; }

  /** Called after locking the order for pay, offline receipt and local simulation. */
  public void requireAvailable(long order) {
    check(db.count("select count(*) from trade_channel_task where reference_id=?", "PAY-" + order) == 0,
        "渠道正在核查，请勿重复付款");
    check(db.count("select exists(select 1 from trade_mock_channel m where m.order_id=? and "
        + PaymentChannel.UNRESOLVED + ")", order) == 0, "支付结果核查中，请勿重复付款");
  }

  @Transactional(propagation=Propagation.MANDATORY)
  public void enqueue(String reference, long order, BigDecimal amount) {
    check(enabled, "请启用原支付渠道再处理");
    var item = new Transfer(reference, order, amount.movePointRight(2).longValueExact());
    db.run("insert into trade_channel_task(reference_id,order_id,cents) values(?,?,?)",
        item.reference(), item.order(), item.cents());
  }
}
