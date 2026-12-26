package com.sporttutor.finance.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.finance.internal.domain.BillState;
import java.time.*;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Expenses {
  private final Store db;

  public Expenses(Store db) {
    this.db = db;
  }

  public long add(Actor actor, Fields input) {
    actor.require("ADMIN", "FINANCE");
    var period = BillState.period(input.s("period"));
    var today = LocalDate.now();
    var day = input.s("expense_day").isEmpty() ? today : LocalDate.parse(input.s("expense_day"));
    var amount = input.money("amount");
    valid(YearMonth.from(day).equals(period) && !day.isAfter(today) && amount.signum() > 0,
        "请选择该月实际支出日期和正数金额");
    if (input.ref("campus") != null)
      db.one("select id from resource_campus where id=?", input.id("campus"));
    return db.add("""
        insert into finance_line(source,amount,memo,period,campus,operator_id,category,expense_day,proof)
        values(?,?,?,?,?,?,?,?,?)
        """, "COST-" + UUID.randomUUID(), amount, input.text("memo", 180), period.toString(),
        input.ref("campus"), actor.uid(), input.opt("category", 30), day, input.opt("proof", 140));
  }

  public long reverse(Actor actor, Fields input) {
    actor.require("ADMIN", "FINANCE");
    var row = db.one("""
        select id,source,amount,reversed_by,campus,category from finance_line
        where id=? and coach is null for update
        """, input.id());
    check(row.s("source").startsWith("COST-") && row.ref("reversed_by") == null,
        "支出已冲销或非原始记录");
    var today = LocalDate.now();
    long reversal = db.add("""
        insert into finance_line(source,amount,memo,period,campus,operator_id,category,expense_day)
        values(?,?,?,?,?,?,?,?)
        """, "VOID-" + row.id(), row.dec("amount").negate(), input.text("reason", 160),
        YearMonth.from(today).toString(), row.ref("campus"), actor.uid(), row.s("category"), today);
    check(db.run("update finance_line set reversed_by=? where id=? and reversed_by is null",
        reversal, row.id()) == 1, "该费用已冲销");
    return reversal;
  }
}
