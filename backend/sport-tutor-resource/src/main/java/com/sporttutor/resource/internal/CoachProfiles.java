package com.sporttutor.resource.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.finance.api.RateHistory;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/** Called inside the resource command transaction. Rate history must commit with the profile. */
@Component
record CoachProfiles(Store db, RateHistory rates) {
  void onboard(Actor a, long uid, long campus, Fields f) {
    valid(f.money("commission").compareTo(new BigDecimal("100")) <= 0, "提成不超过 100%");
    db.run(
        "insert into resource_coach(id,campus,grade,specialty,base,rate,premium,commission)"
            + " values(?,?,?,?,?,?,?,?)",
        uid,
        campus,
        f.text("grade", 30),
        f.text("specialty", 100),
        f.money("base"),
        f.money("rate"),
        f.money("premium"),
        f.money("commission"));
    String mode = payMode(f);
    db.run(
        "update resource_coach set buffer_minutes=?,credentials=?,pay_mode=? where id=?",
        f.s("buffer_minutes").isEmpty() ? 0 : f.range("buffer_minutes", 0, 180),
        f.opt("credentials", 150),
        mode,
        uid);
    rates.snapshot(uid, a.uid(), "入职");
  }

  long qualification(Actor a, Fields f) {
    allow(a.root());
    String reason = f.text("reason", 170);
    db.one("select id from resource_coach where id=? for update", f.id());
    var deadline = f.s("qualified_until").isEmpty() ? null : f.time("qualified_until");
    boolean strict = f.yes("strict_shift");
    check(
        db.count(
                "select exists(select 1 from booking_slot s where s.coach=? and s.status<>'VOID' and"
                    + " s.ends>now() and ((? is not null and s.ends>?) or (? and not"
                    + " exists(select 1 from resource_shift w where w.coach=s.coach and"
                    + " w.starts<=s.starts and w.ends>=s.ends))))",
                f.id(),
                deadline,
                deadline,
                strict)
            == 0,
        "请先处理不符合资质有效期或排班的课次");
    check(
        db.run(
                "update resource_coach set"
                    + " strict_shift=?,qualified_until=?,revision=revision+1 where id=? and"
                    + " revision=?",
                strict,
                deadline,
                f.id(),
                f.i("revision"))
            == 1,
        "教练资料已变化");
    db.run(
        "insert into"
            + " resource_qualification(coach,operator_id,strict_shift,qualified_until,reason)"
            + " values(?,?,?,?,?)",
        f.id(),
        a.uid(),
        strict,
        deadline,
        reason);
    return f.id();
  }

  long rates(Actor a, Fields f) {
    var c = db.one("select id,buffer_minutes from resource_coach where id=? for update", f.id());
    valid(f.money("commission").compareTo(new BigDecimal("100")) <= 0, "提成超限");
    String reason = f.text("reason", 160);
    int buffer = f.range("buffer_minutes", 0, 180);
    if (buffer > c.i("buffer_minutes")) checkTravel(c.id(), buffer);
    rates.ensureBaseline(f.id());
    check(
        db.run(
                "update resource_coach set"
                    + " base=?,rate=?,pay_mode=?,commission=?,premium=?,buffer_minutes=?,credentials=?,revision=revision+1"
                    + " where id=? and revision=?",
                f.money("base"),
                f.money("rate"),
                payMode(f),
                f.money("commission"),
                f.money("premium"),
                buffer,
                f.opt("credentials", 150),
                c.id(),
                f.i("revision"))
            == 1,
        "已有其他人更新，请刷新");
    return rates.snapshot(c.id(), a.uid(), reason);
  }

  // Enlarging the buffer must not invalidate already scheduled travel between two lessons.
  private void checkTravel(long coach, int minutes) {
    check(db.count("""
        select exists(select 1 from booking_slot s join booking_slot n
          on n.coach=s.coach and n.starts>=s.ends and n.starts<timestampadd(minute,?,s.ends)
          where s.coach=? and s.status<>'VOID' and n.status<>'VOID'
            and n.starts>now() and s.ends>timestampadd(minute,-?,now())
            and (s.venue is null or n.venue is null or s.venue<>n.venue))
        """, minutes, coach, minutes) == 0, "请先处理不符合通勤间隔的课次");
  }

  private String payMode(Fields f) {
    String mode =
        f.s("pay_mode").isBlank() ? "LESSON" : f.choice("pay_mode", "LESSON", "PERSON", "PERCENT");
    valid(
        !mode.equals("PERCENT") || f.money("rate").compareTo(BigDecimal.valueOf(100)) <= 0, "比例超限");
    return mode;
  }
}
