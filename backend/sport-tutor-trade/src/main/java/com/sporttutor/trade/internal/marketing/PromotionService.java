package com.sporttutor.trade.internal.marketing;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.Promotions;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly = true)
public class PromotionService implements Promotions {
  private final Store db;
  private final CouponIssuer coupons;
  private final PromotionReader reader;

  PromotionService(Store db, CouponIssuer coupons, PromotionReader reader) {
    this.db = db;
    this.coupons = coupons;
    this.reader = reader;
  }

  @Override
  public DirectoryFilter.Page choices(Actor actor, View view, long product, Long campus, DirectoryFilter filter) {
    actor.require("STUDENT");
    valid(product > 0 && (campus == null || campus > 0), "产品或校区无效");
    valid(view != View.CAMPAIGNS, "不支持的优惠类型");
    return reader.choices(actor, view, product, campus, filter);
  }

  @Override
  public DirectoryFilter.Page list(Actor actor, View view, DirectoryFilter filter) {
    return reader.list(actor, view, filter);
  }

  @Override
  public Map<String, Object> snapshot(Actor actor, boolean details) {
    return reader.snapshot(actor, details);
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long apply(Actor a, String op, Fields f) {
    a.demand(op);
    if (op.equals("claim")) return coupons.claim(a, f);
    a.require("ADMIN");
    return switch (op) {
      case "campaign" -> campaign(f);
      case "offer" -> offer(f);
      case "pauseCampaign", "pauseOffer" -> change(f, op.equals("pauseOffer"));
      default -> throw new Fault(400, "未知营销操作");
    };
  }

  private long change(Fields f, boolean offer) {
    if (offer) f.text("reason", 170);
    int desired = f.range("active", 0, 1);
    Integer revision = f.values().containsKey("revision") ? f.range("revision", 0, Integer.MAX_VALUE) : null;
    String table = offer ? "marketing_offer" : "marketing_campaign";
    check(db.run("update " + table + " set active=?,revision=revision+1"
        + " where id=? and active<>? and (? is null or revision=?)"
        + (offer ? " and ends>now()" : ""), desired, f.id(), desired, revision, revision) == 1,
        "活动已变化或结束");
    return f.id();
  }

  private long campaign(Fields f) {
    valid(f.time("expires").isAfter(LocalDateTime.now()), "有效期已过");
    if (f.ref("target") != null)
      db.one(
          "select r.uid from member_role r join member_account a on a.id=r.uid where r.uid=?"
              + " and r.kind='STUDENT' and r.granted=1 and a.enabled=1 and"
              + " a.lifecycle='ACTIVE' for share",
          f.id("target"));
    if (f.ref("product") != null)
      db.one("select id from course_product where id=?", f.id("product"));
    if (f.ref("campus") != null)
      db.one("select id from resource_campus where id=?", f.id("campus"));
    valid(
        f.s("begins").isEmpty() || f.time("begins").isBefore(f.time("expires")), "发放起止时间错误");
    if (f.yes("percent")) f.range("discount", 1, 100);
    valid(f.money("discount").signum() > 0, "优惠需大于零");
    return db.add(
        "insert into"
            + " marketing_campaign(name,discount,threshold,remaining,expires,target,product,percent,mode,begins,campus)"
            + " values(?,?,?,?,?,?,?,?,?,?,?)",
        f.text("name", 56),
        f.money("discount"),
        f.money("threshold"),
        f.range("remaining", 1, 100000),
        f.time("expires"),
        f.ref("target"),
        f.ref("product"),
        f.yes("percent"),
        f.s("mode").isBlank() ? "MANUAL" : f.choice("mode", "MANUAL", "NEW"),
        f.s("begins").isEmpty() ? null : f.time("begins"),
        f.ref("campus"));
  }

  private long offer(Fields f) {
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
}
