package com.sporttutor.finance.internal;

import static com.sporttutor.core.Fault.check;

import com.sporttutor.core.Store;
import com.sporttutor.finance.api.EarningsLedger;
import com.sporttutor.finance.internal.domain.Earning;
import java.math.BigDecimal;
import java.time.YearMonth;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class LedgerPostings implements EarningsLedger {
  private final Store db;

  public LedgerPostings(Store db) {
    this.db = db;
  }

  @Override
  public void lesson(Lesson lesson) {
    var value = Earning.lesson(lesson.slot(), lesson.entry(), lesson.mode(), lesson.rate(), lesson.served());
    post(lesson.coach(), value, "授课 · 课次 " + lesson.slot(), lesson.campus(), lesson.period(),
        lesson.mode(), lesson.served(), lesson.rate());
  }

  @Override
  public void commission(long coach, long order, BigDecimal net, BigDecimal rate, YearMonth period) {
    if (net.signum() <= 0 || rate.signum() <= 0) return;
    post(coach, new Earning("PROMO-" + order, Earning.percentage(net, rate)), "招生 · 订单 " + order,
        null, period, "PERCENT", net, rate);
  }

  @Override
  public void refund(long coach, long order, long refund, BigDecimal netAfterRefund, BigDecimal rate) {
    // The order lock serializes first completion and partial refunds, including different months.
    var credited = db.one("""
        select coalesce(sum(amount),0) credited from finance_line
        where coach=? and (source=? or source like ?)
        """, coach, "PROMO-" + order, "REV-" + order + "-%").dec("credited");
    if (credited.signum() <= 0) return;
    var delta = Earning.percentage(netAfterRefund, rate).subtract(credited);
    if (delta.signum() == 0) return;
    post(coach, new Earning("REV-" + order + "-" + refund, delta),
        "退次冲回招生提成 · 订单 " + order, null, YearMonth.now(), "REVERSAL", netAfterRefund, rate);
  }

  private void post(long coach, Earning value, String memo, Long campus, YearMonth period,
      String mode, BigDecimal basis, BigDecimal rate) {
    // Multiple completions may share this lock. Closing a month takes the same row exclusively.
    // A first posting must never slip into an already issued statement at a month boundary.
    db.one("select id from resource_coach where id=? for share", coach);
    if (db.count("select count(*) from finance_line where source=?", value.source()) > 0) return;
    check(db.count("select count(*) from finance_bill where coach=? and period=?", coach,
        period.toString()) == 0, "本期已出账，请刷新后重试");
    db.run("""
        insert into finance_line(coach,source,amount,memo,campus,period,pay_mode,basis,rate)
        values(?,?,?,?,?,?,?,?,?) on duplicate key update source=source
        """, coach, value.source(), value.amount(), memo, campus, period.toString(), mode, basis, rate);
  }
}
