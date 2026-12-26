package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.TradeFacade;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Work {
  private final Store db;
  private final com.sporttutor.booking.api.BookingInventory schedule;
  private final TradeFacade trade;
  private final TransactionTemplate tx;

  public Work(
      Store db,
      TradeFacade trade,
      com.sporttutor.booking.api.BookingInventory schedule,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this.db = db;
    this.schedule = schedule;
    this.trade = trade;
    this.tx = new TransactionTemplate(manager);
    tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Work.class);

  // One failed row must not roll back a batch or starve another job.
  private void scan(String job, String sql, java.util.function.LongConsumer action) {
    if (!java.util.Set.of("PAYMENT", "WATCH", "ORDER", "GROUP").contains(job))
      throw new IllegalArgumentException();

    for (var row : db.rows(sql, job)) {
      long id = new Fields(row).id();
      try {
        tx.executeWithoutResult(
            t -> {
              action.accept(id);
              db.run("delete from ops_incident where job=? and ref_id=?", job, id);
            });
      } catch (RuntimeException ex) {
        String type = ex.getClass().getSimpleName();
        db.run(
            """
insert into ops_incident(job,ref_id,attempts,retry_at,last_error) values(?,?,1,now()+interval 15 second,?)
on duplicate key update attempts=attempts+1,retry_at=timestampadd(second,least(3600,15*pow(2,least(8,attempts))),now()),last_error=?
""",
            job,
            id,
            type,
            type);
        log.warn("scheduled job={} row={} error={}", job, id, type);
      }
    }
  }

  @Scheduled(fixedDelay = 60000)
  public void reminders() {
    db.run(
        """
insert into ops_event(recipient,body,dedup)
select c.parent,concat('即将开课 · ',p.name,' ',s.starts),concat('CLASS-',b.id,'-',s.starts)
from booking_slot s join course_product p on p.id=s.product join booking_entry b on b.slot=s.id join member_child c on c.id=b.child
where b.state='BOOKED' and s.starts>now() and s.starts<=now()+interval 2 hour
on duplicate key update id=ops_event.id
""");
    db.run(
        """
insert into ops_event(recipient,body,dedup)
select c.parent,concat('课时卡即将到期 · ',p.sport,' ',p.expires),concat('PASS-',p.id,'-',p.expires)
from trade_pass p join member_child c on p.child=c.id where p.units>p.used+p.returned and p.expires>now() and p.expires<=now()+interval 7 day
on duplicate key update id=ops_event.id
""");
  }

  @Scheduled(fixedDelay = 3000)
  public void reconcile() {
    scan(
        "PAYMENT",
        "select id from trade_mock_channel m where not exists(select 1 from ops_incident i where"
            + " i.job=? and i.ref_id=m.id and (i.attempts>=6 or i.retry_at>now())) and"
            + " state='CAPTURED' and due<=now() order by due limit 50",
        trade::recoverPayment);
  }

  @Scheduled(fixedDelay = 10000)
  public void close() {
    scan(
        "WATCH",
        "select distinct w.slot id from booking_watch w join booking_slot s on s.id=w.slot where"
            + " not exists(select 1 from ops_incident i where i.job=? and i.ref_id=w.slot and"
            + " (i.attempts>=6 or i.retry_at>now())) and ((w.state='OFFER' and w.expires<=now()) or"
            + " (w.state='WAIT' and s.starts<=now())) limit 100",
        schedule::promote);
    scan(
        "ORDER",
        "select id from trade_order o where not exists(select 1 from ops_incident i where i.job=?"
            + " and i.ref_id=o.id and (i.attempts>=6 or i.retry_at>now())) and state in"
            + " ('PENDING','REVIEW') and expires<=now() order by expires limit 100",
        trade::expire);
    scan(
        "GROUP",
        "select id from booking_slot s where not exists(select 1 from ops_incident i where i.job=?"
            + " and i.ref_id=s.id and (i.attempts>=6 or i.retry_at>now())) and status='OPEN' and"
            + " deadline<=now() order by deadline limit 50",
        trade::disband);
  }
}
