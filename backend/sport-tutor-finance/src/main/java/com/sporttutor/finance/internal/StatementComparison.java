package com.sporttutor.finance.internal;

import static com.sporttutor.core.Fault.valid;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import com.sporttutor.finance.api.ChannelStatements;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StatementComparison implements ChannelStatements {
  private final Store db;

  public StatementComparison(Store db) {
    this.db = db;
  }

  @Override
  @Transactional(timeout = 8)
  public Comparison compare(Actor actor, LocalDateTime from, LocalDateTime until, List<Entry> entries) {
    actor.require("ADMIN", "FINANCE");
    actor.demand("financeRead");
    valid(from != null && until != null && from.isBefore(until) && !until.isAfter(from.plusDays(1))
        && from.getNano() == 0 && until.getNano() == 0, "请提供一天以内的整秒入账区间");
    valid(entries != null && entries.size() <= 2000, "每批最多核对 2000 条");
    var remaining = new LinkedHashMap<String, Entry>();
    for (var entry : entries) {
      valid(entry != null && entry.reference() != null && entry.reference().matches("(PAY|REF)-[1-9][0-9]{0,18}")
          && entry.orderId() > 0 && entry.amount() != null && entry.amount().scale() <= 2
          && entry.amount().precision() - (long) entry.amount().scale() <= 12
          && (entry.reference().startsWith("PAY-") ? entry.amount().signum() >= 0 : entry.amount().signum() <= 0),
          "交易号、订单或金额不合法");
      valid(remaining.putIfAbsent(entry.reference(), entry) == null, "同一账单交易号重复");
    }
    var rows = db.projection("""
        select reference_id,order_id,amount from trade_cash where channel='MOCK'
        and created_at>=? and created_at<? order by created_at,id limit 2001
        """, from, until);
    valid(rows.size() <= 2000, "平台流水过多，请缩短账单区间");
    var gaps = new ArrayList<Difference>();
    for (var raw : rows) {
      var row = new Fields(raw);
      String ref = row.s("reference_id");
      var entry = remaining.remove(ref);
      var amount = row.dec("amount");
      if (entry == null) gaps.add(new Difference(ref, "CASH_ONLY", null, amount));
      else if (row.id("order_id") != entry.orderId())
        gaps.add(new Difference(ref, "ORDER", entry.amount(), amount));
      else if (amount.compareTo(entry.amount()) != 0)
        gaps.add(new Difference(ref, "AMOUNT", entry.amount(), amount));
    }
    remaining.values().forEach(x -> gaps.add(new Difference(x.reference(), "CHANNEL_ONLY", x.amount(), null)));
    db.run("insert into ops_audit(uid,kind,action,ref_id,trace,reason) values(?,?,?,?,?,?)",
        actor.uid(), actor.role(), "compareMockBill", gaps.size(), org.slf4j.MDC.get("trace"),
        from + " / " + until + " entries=" + entries.size() + " rows=" + rows.size());
    return new Comparison(entries.size(), rows.size(), List.copyOf(gaps));
  }
}
