package com.sporttutor.trade.internal.passbook;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.PassExtensions;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Serialize applications and reviews on the same card, including the cumulative day limit. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ExtensionService implements PassExtensions {
  private final Store db;

  public ExtensionService(Store db) {
    this.db = db;
  }

  @Override
  public void redact(long owner) {
    db.run("update trade_extension set reason='',decision_note=null where owner=?", owner);
  }

  @Override
  public long apply(Actor a, Fields f, boolean decision) {
    if (decision) a.require("ADMIN");
    else a.require("STUDENT");
    long id =
        decision
            ? db.one("select pass_id from trade_extension where id=?", f.id()).id("pass_id")
            : f.id();
    var pass =
        db.one(
            "select p.*,c.parent from trade_pass p join member_child c on c.id=p.child where p.id=?"
                + " for update",
            id);
    if (!decision) allow(pass.id("parent") == a.uid());
    if (decision) {
      var r = db.one("select * from trade_extension where id=? for update", f.id());
      check(r.id("pass_id") == id && r.s("state").equals("REQUEST"), "申请已处理");
      allow(a.uid() != r.id("owner"));
      String state = f.choice("decision", "APPROVED", "REJECTED");
      LocalDateTime after = null;
      if (state.equals("APPROVED")) {
        eligible(pass, r.i("days"));
        check(pass.time("expires").equals(r.time("before_expiry")), "有效期已变更");
        after = pass.time("expires").plusDays(r.i("days"));
        check(after.isAfter(LocalDateTime.now()), "延后仍过期，请驳回后重提");
        db.run("update trade_pass set expires=? where id=?", after, id);
      }
      db.run(
          "update trade_extension set"
              + " state=?,after_expiry=?,decided_at=now(),reviewer=?,decision_note=? where id=?",
          state,
          after,
          a.uid(),
          f.text("reason", 170),
          f.id());
      db.notifyUser(r.id("owner"), "课时卡延期申请已" + (after == null ? "驳回" : "通过"));
      return f.id();
    }
    int days = f.range("days", 1, 90);
    eligible(pass, days);
    check(
        db.count("select count(*) from trade_extension where pass_id=? and state='REQUEST'", id)
            == 0,
        "已有待审申请");
    return db.add(
        "insert into trade_extension(pass_id,owner,days,reason,before_expiry) values(?,?,?,?,?)",
        id,
        a.uid(),
        days,
        f.text("reason", 170),
        pass.time("expires"));
  }

  private void eligible(Fields pass, int days) {
    check(
        pass.i("units") > pass.i("used") + pass.i("returned") && pass.i("reserved") == 0,
        "无剩余课时或退款中");
    check(
        pass.time("expires").isAfter(LocalDateTime.now().minusDays(30))
            && pass.time("expires").plusDays(days).isAfter(LocalDateTime.now()),
        "到期超过30天或延期后仍过期");
    check(
        db.one(
                        "select coalesce(sum(days),0) n from trade_extension where pass_id=? and"
                            + " state='APPROVED'",
                        pass.id())
                    .i("n")
                + days
            <= 90,
        "每卡累计延期不超过90天");
  }
}
