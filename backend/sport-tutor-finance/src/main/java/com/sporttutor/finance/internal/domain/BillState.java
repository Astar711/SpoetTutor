package com.sporttutor.finance.internal.domain;

import static com.sporttutor.core.Fault.check;
import static com.sporttutor.core.Fault.valid;

import java.math.BigDecimal;
import java.time.YearMonth;

public enum BillState {
  OPEN, DISPUTED, CONFIRMED, PAID;

  public BillState review(boolean disputed) {
    check(this == OPEN, "账单已处理");
    return disputed ? DISPUTED : CONFIRMED;
  }

  public BillState reissue() {
    check(this == DISPUTED, "本月已出账，仅异议账单可重算");
    return OPEN;
  }

  public BillState pay() {
    check(this == CONFIRMED, "请先核对账单");
    return PAID;
  }

  public static YearMonth period(String value) {
    valid(value.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])"), "请填写有效月份 YYYY-MM");
    return YearMonth.parse(value);
  }

  public static BigDecimal total(BigDecimal base, BigDecimal extra) {
    var result = base.add(extra);
    check(result.abs().compareTo(new BigDecimal("1000000000000")) < 0, "合计超出可记账范围");
    return result;
  }
}
