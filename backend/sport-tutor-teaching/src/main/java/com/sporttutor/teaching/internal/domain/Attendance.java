package com.sporttutor.teaching.internal.domain;

import static com.sporttutor.core.Fault.check;

import java.time.LocalDateTime;

public enum Attendance {
  CHECK_IN("BOOKED", "PRESENT", 15),
  FINISH("PRESENT", "DONE", 0),
  ABSENT("BOOKED", "ABSENT", 0);

  public final String from;
  public final String to;
  private final int leadMinutes;

  Attendance(String from, String to, int leadMinutes) {
    this.from = from;
    this.to = to;
    this.leadMinutes = leadMinutes;
  }

  public void validate(String payment, String state, LocalDateTime starts, LocalDateTime now) {
    check("PAID".equals(payment), "未付款或退款中");
    check(from.equals(state), "出勤状态已变化，请刷新");
    check(!starts.minusMinutes(leadMinutes).isAfter(now),
        this == CHECK_IN ? "距离开课超过 15 分钟" : "未到上课时间");
  }
}
