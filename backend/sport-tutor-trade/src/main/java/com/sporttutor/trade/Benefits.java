package com.sporttutor.trade;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public record Benefits(Store db) {
  public BigDecimal discount(long buyer, Fields p, com.sporttutor.trade.api.Checkout.Selection input, boolean reserve) {
    Long id = input.offer();
    if (id == null) return BigDecimal.ZERO;
    valid(input.pass() == null, "早鸟价不能与课时卡同时使用");
    var o = db.one("select *,active=1 and starts<=now() and ends>now() and remaining>0 available"
        + " from marketing_offer where id=? and product=?" + (reserve ? " for update" : ""), id, p.id());
    check(o.yes("available"), "早鸟活动不可用或已售罄");
    var discount = p.dec("price").subtract(o.dec("price"));
    check(discount.signum() > 0, "当前售价已不高于早鸟价，请重新选择");
    check(o.yes("stackable") || input.coupon() == null, "该早鸟价不叠加优惠券");
    check(
        db.count(
                "select count(*) from trade_order where offer_id=? and buyer=? and"
                    + " offer_released=0",
                id,
                buyer)
            < o.i("per_family"),
        "已达到家庭限购数量");
    if (reserve) check(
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
}
