package com.sporttutor.trade;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public record Benefits(Store db) {
  public long offer(Actor a, Fields f, boolean pause) {
    a.require("ADMIN");
    if (pause) {
      f.text("reason", 170);
      int active = f.range("active", 0, 1);
      check(
          db.run(
                  "update marketing_offer set active=? where id=? and active<>? and ends>now()",
                  active,
                  f.id(),
                  active)
              == 1,
          "活动已变化或结束");
      return f.id();
    }
    var p =
        db.one(
            "select price from course_product where id=? and active=1 for share", f.id("product"));
    var price = f.money("price");
    valid(price.signum() > 0 && price.compareTo(p.dec("price")) < 0, "早鸟价应大于零且低于课程价");
    var starts = f.time("starts");
    var ends = f.time("ends");
    valid(ends.isAfter(starts) && ends.isAfter(LocalDateTime.now()), "活动时段无效");
    int n = f.range("capacity", 1, 100000);
    return db.add(
        "insert into"
            + " marketing_offer(product,name,price,starts,ends,capacity,remaining,per_family,stackable)"
            + " values(?,?,?,?,?,?,?,?,?)",
        f.id("product"),
        f.text("name", 60),
        price,
        starts,
        ends,
        n,
        n,
        f.range("per_family", 1, n),
        f.yes("stackable"));
  }

  public BigDecimal hold(long buyer, Fields p, Fields input) {
    Long id = input.ref("offer_id");
    if (id == null) return BigDecimal.ZERO;
    valid(input.ref("pass_id") == null, "早鸟价不能与课时卡同时使用");
    var o = db.one("select * from marketing_offer where id=? and product=? for update", id, p.id());
    var discount = p.dec("price").subtract(o.dec("price"));
    check(discount.signum() > 0, "当前售价已不高于早鸟价，请重新选择");
    check(o.yes("stackable") || input.ref("coupon") == null, "该早鸟价不叠加优惠券");
    check(
        db.count(
                "select count(*) from trade_order where offer_id=? and buyer=? and"
                    + " offer_released=0",
                id,
                buyer)
            < o.i("per_family"),
        "已达到家庭限购数量");
    check(
        db.run(
                "update marketing_offer set remaining=remaining-1 where id=? and remaining>0 and"
                    + " active=1 and starts<=now() and ends>now()",
                id)
            == 1,
        "早鸟活动不可用或已售罄");
    return discount;
  }

  public void release(Fields order) {
    if (order.ref("offer_id") != null
        && db.run(
                "update trade_order set offer_released=1 where id=? and offer_released=0",
                order.id())
            == 1)
      check(
          db.run(
                  "update marketing_offer set remaining=remaining+1 where id=?",
                  order.id("offer_id"))
              == 1,
          "活动库存异常");
  }

  public static BigDecimal venue(Fields card, Fields slot, Fields coach, BigDecimal amount) {
    if (!card.s("eligible_venues").isEmpty())
      check(
          Arrays.asList(card.s("eligible_venues").split(",")).contains(slot.s("venue")),
          "该场地不在课时包范围");
    if (!card.s("eligible_grades").isEmpty())
      check(
          Arrays.asList(card.s("eligible_grades").split(",")).contains(coach.s("grade")),
          "该教练等级不适用此卡");
    return card.yes("free_venue")
        ? BigDecimal.ZERO
        : amount.subtract(card.dec("venue_credit")).max(BigDecimal.ZERO);
  }

  public long extend(Actor a, Fields f, boolean decision) {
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
      check(r.s("state").equals("REQUEST"), "申请已处理");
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
