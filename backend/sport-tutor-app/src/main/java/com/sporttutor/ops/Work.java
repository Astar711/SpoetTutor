package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.TradeFacade;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import com.sporttutor.booking.api.BookingInventory;
import com.sporttutor.ops.JobRunner.Job;

@Component
public class Work {
  private final Store db;
  private final BookingInventory schedule;
  private final TradeFacade trade;
  private final JobRunner jobs;

  public Work(Store db, TradeFacade trade, BookingInventory schedule, JobRunner jobs) {
    this.db = db;
    this.schedule = schedule;
    this.trade = trade;
    this.jobs = jobs;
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
    jobs.scan(Job.PAYMENT, trade::recoverPayment);
  }

  @Scheduled(fixedDelay = 10000)
  public void close() {
    jobs.scan(Job.WATCH, schedule::promote);
    jobs.scan(Job.ORDER, trade::expire);
    jobs.scan(Job.GROUP, trade::disband);
  }
}
