package com.sporttutor.finance.internal;

import com.sporttutor.core.Store;
import java.util.Map;
import com.sporttutor.finance.api.FinanceQueries.Summary;
import org.springframework.stereotype.Component;

/** Fixed, read-only projections shared by both the legacy and paged readers. */
@Component
final class Reports {
  static final String ORDER_GAP = """
      select o.id,o.code,o.total-o.refunded expected,sum(c.amount) actual
      from trade_order o left join trade_cash c on c.order_id=o.id
      where o.state in ('PAID','REFUNDED','REFUNDING','PARTIAL')
      group by o.id having actual is null or expected<>actual
      """;
  // Channel exceptions win over cash-side findings for the same reference.
  // Both sides have independent ID sequences; the page key includes the origin.
  static final String CHANNEL_GAP = """
      select m.id,m.reference_id,m.amount,c.amount actual,m.order_id,1 origin,
        case when m.state='EXCEPTION' then 'EXCEPTION' when c.id is null then 'CHANNEL_ONLY'
             when not (c.order_id <=> m.order_id) then 'ORDER' else 'AMOUNT' end reason
      from trade_mock_channel m left join trade_cash c
        on c.reference_id=m.reference_id and c.channel='MOCK'
      where m.state='EXCEPTION' or (m.state='POSTED'
        and (c.id is null or not (c.amount <=> m.amount) or not (c.order_id <=> m.order_id)))
      union all
      select c.id,c.reference_id,m.amount,c.amount actual,c.order_id,0 origin,
        if(m.id is null,'CASH_ONLY','STATE') reason
      from trade_cash c left join trade_mock_channel m on m.reference_id=c.reference_id
      where c.channel='MOCK' and (m.id is null or m.state not in ('POSTED','EXCEPTION'))
      """;
  static final String MONTHS = """
      select date_format(created_at,'%Y-%m') period,sum(if(amount>0,amount,0)) received,
        sum(if(amount<0,-amount,0)) returned,sum(amount) net
      from trade_cash group by period
      """;
  static final String EARNED = """
      select date_format(b.fulfilled_at,'%Y-%m') period,s.campus,count(*) fulfilled,
        sum(b.value_served) served,sum(if(b.state='ABSENT',b.value_served,0)) absence
      from booking_entry b join booking_slot s on s.id=b.slot
      where b.fulfilled_at is not null group by period,s.campus
      """;

  private final Store db;

  Reports(Store db) {
    this.db = db;
  }

  Map<String, ?> totals() {
    return db.one("""
        select coalesce((select sum(amount) from trade_cash),0) net,
          coalesce((select sum(amount) from finance_line where coach is null),0) costs,
          (select count(*) from trade_refund where state in ('REQUEST','VERIFY','PAYOUT')) pending
        """).values();
  }

  Map<String, ?> liability() {
    return db.one("""
        select coalesce(sum(p.units-p.used-p.returned-p.frozen-p.reserved),0) available,
          coalesce(sum(p.frozen),0) frozen,coalesce(sum(p.reserved),0) reserved,
          coalesce(sum(round(o.total*(p.units-p.used)/p.units,2)-o.refunded),0) outstanding
        from trade_pass p join trade_order o on o.id=p.origin
        """).values();
  }

  Summary summary() {
    return new Summary(totals(), liability(),
        db.count("select count(*) from (" + ORDER_GAP + ") gaps"),
        db.count("select count(*) from (" + CHANNEL_GAP + ") gaps"));
  }
}
