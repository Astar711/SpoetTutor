package com.sporttutor.finance.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.finance.internal.domain.BillState;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** A coach row exists before any statement. It also protects the first issue from concurrent writes. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Payroll {
  private final Store db;

  public Payroll(Store db) {
    this.db = db;
  }

  public long adjust(Actor actor, Fields input) {
    actor.require("ADMIN", "FINANCE");
    var period = BillState.period(input.s("period"));
    var coach = lock(input.id("coach"));
    var bill = current(coach.id(), period);
    check(bill == null || state(bill) == BillState.DISPUTED, "已出账，请在下期调整");
    var amount = input.money("amount");
    valid(amount.signum() > 0, "调整金额必须大于零");
    if (!input.s("negative").isBlank()) input.choice("negative", "0", "1", "true", "false");
    return db.add("""
        insert into finance_line(coach,source,amount,memo,period,operator_id) values(?,?,?,?,?,?)
        """, coach.id(), "ADJ-" + UUID.randomUUID(), input.yes("negative") ? amount.negate() : amount,
        input.text("memo", 180), period.toString(), actor.uid());
  }

  public long issue(Actor actor, Fields input) {
    actor.require("ADMIN", "FINANCE");
    var period = BillState.period(input.s("period"));
    valid(period.isBefore(YearMonth.now()), "仅可结算已结束月份");
    var coach = lock(input.id("coach"));
    var bill = current(coach.id(), period);
    if (bill != null) {
      verifyRevision(input, bill);
      state(bill).reissue();
    }
    // Never replace the first issue's base on a dispute, even after a rate change.
    var base = bill == null ? base(coach, period) : bill.dec("base");
    var lines = aggregate(coach.id(), period.toString());
    var total = BillState.total(base, lines.dec("extra"));
    long id;
    if (bill == null) {
      id = db.add("""
          insert into finance_bill(coach,period,base,total,state,revision,line_through)
          values(?,?,?,?,'OPEN',1,?)
          """, coach.id(), period.toString(), base, total, lines.s("last_id"));
    } else {
      id = bill.id();
      check(db.run("""
          update finance_bill set state='OPEN',total=?,note=null,revision=revision+1,line_through=?
          where id=? and revision=? and state='DISPUTED'
          """, total, lines.s("last_id"), id, bill.i("revision")) == 1, "账单已变化");
    }
    record(id, actor, bill == null ? "ISSUE" : "REISSUE");
    return id;
  }

  public long process(Actor actor, Fields input, boolean payment) {
    if (payment) actor.require("ADMIN", "FINANCE");
    else actor.require("COACH");
    var owner = db.one("select coach from finance_bill where id=?", input.id());
    if (!payment) allow(owner.id("coach") == actor.uid());
    lock(owner.id("coach"));
    var bill = db.one("""
        select id,coach,period,revision,state,base,total,line_through from finance_bill
        where id=? and coach=? for update
        """, input.id(), owner.id("coach"));
    verifyRevision(input, bill);
    String note = payment ? input.text("note", 150) : input.opt("note", 150);
    var next = payment ? state(bill).pay() : state(bill).review(!note.isBlank());
    // A dispute must remain possible when a pre-migration statement does not reconcile.
    if (next != BillState.DISPUTED) {
      var lines = aggregate(bill.id("coach"), bill.s("period"));
      var amount = BillState.total(bill.dec("base"), lines.dec("extra"));
      check(amount.compareTo(bill.dec("total")) == 0
          && (bill.get("line_through") == null || bill.s("line_through").equals(lines.s("last_id"))),
          "账单与明细不一致，请核查");
    }
    check(db.run("""
        update finance_bill set state=?,note=?,revision=revision+1
        where id=? and state=? and revision=?
        """, next.name(), note, bill.id(), bill.s("state"), bill.i("revision")) == 1, "账单已变化");
    record(bill.id(), actor, next.name());
    return bill.id();
  }

  private Fields lock(long coach) {
    return db.one("select id,base from resource_coach where id=? for update", coach);
  }

  private Fields current(long coach, YearMonth period) {
    var rows = db.rows("""
        select id,base,state,revision from finance_bill where coach=? and period=? for update
        """, coach, period.toString());
    return rows.isEmpty() ? null : new Fields(rows.getFirst());
  }

  private static BillState state(Fields bill) {
    return BillState.valueOf(bill.s("state"));
  }

  private static void verifyRevision(Fields input, Fields bill) {
    if (!input.s("revision").isEmpty())
      check(bill.i("revision") == input.i("revision"), "账单版本已变化，请刷新");
  }

  private BigDecimal base(Fields coach, YearMonth period) {
    return db.one("""
        select coalesce(
          (select base from finance_rate where coach=? and starts<? order by starts desc,id desc limit 1),
          (select base from finance_rate where coach=? order by starts,id limit 1),?) salary
        """, coach.id(), period.plusMonths(1).atDay(1), coach.id(), coach.dec("base")).dec("salary");
  }

  private Fields aggregate(long coach, String period) {
    return db.one("""
        select coalesce(sum(amount),0) extra,coalesce(max(id),0) last_id
        from finance_line where coach=? and period=?
        """, coach, period);
  }

  private void record(long bill, Actor actor, String action) {
    check(db.run("""
        insert into finance_bill_event(bill,revision,action,state,base,total,line_through,operator_id,note,created_at)
        select id,revision,?,state,base,total,line_through,?,note,now(3) from finance_bill where id=?
        """, action, actor.uid(), bill) == 1, "账单历史未写入");
  }
}
