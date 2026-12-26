package com.sporttutor.trade.internal.marketing;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.Promotions.View;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
record PromotionReader(Store db) {
  private record Query(String sql, String id, String name, Object... args) {}

  private Query query(Actor a, View view) {
    a.require("ADMIN", "STUDENT");
    a.demand("marketingRead");
    boolean admin = a.is("ADMIN");
    Object[] owner = admin ? new Object[0] : new Object[] {a.uid()};
    return switch (view) {
      case CAMPAIGNS -> new Query("select g.*" + (admin ? "" :
          ",exists(select 1 from marketing_coupon c where c.owner=? and c.campaign=g.id) claimed")
          + " from marketing_campaign g where 1=1 " + (admin ? "" : """
           and g.mode='MANUAL' and g.active=1 and (g.begins is null or g.begins<=now())
           and g.expires>now() and (g.target is null or g.target=?)
          """), "g.id", "g.name", admin ? owner : new Object[] {a.uid(), a.uid()});
      case COUPONS -> new Query("""
          select c.id,c.state,c.owner,c.campaign,g.discount,g.expires,g.name,g.percent,
                 g.threshold,g.product,g.campus from marketing_coupon c
          join marketing_campaign g on g.id=c.campaign where 1=1
          """ + (admin ? "" : " and c.owner=?"), "c.id", "g.name", owner);
      case OFFERS -> new Query("""
          select o.*,p.name title from marketing_offer o join course_product p on p.id=o.product
          where 1=1
          """ + (admin ? "" : """
          and o.active=1 and p.active=1 and o.price<p.price and o.starts<=now()
          and o.ends>now() and o.remaining>0
          """), "o.id", "concat_ws(' ',o.name,p.name)");
    };
  }

  DirectoryFilter.Page choices(Actor a, View view, long product, Long campus, DirectoryFilter filter) {
    var q = query(a, view);
    if (view == View.OFFERS)
      return filter.read(db, q.sql() + " and o.product=?", q.id(), q.name(), product);
    return filter.read(db, q.sql() + """
         and c.state='READY' and g.expires>now()
         and (g.product is null or g.product=?) and (g.campus is null or g.campus=?)
        """, q.id(), q.name(), a.uid(), product, campus);
  }

  DirectoryFilter.Page list(Actor a, View view, DirectoryFilter filter) {
    var query = query(a, view);
    return filter.read(db, query.sql(), query.id(), query.name(), query.args());
  }

  Map<String, Object> snapshot(Actor a, boolean details) {
    var data = new LinkedHashMap<String, Object>();
    for (View view : View.values()) {
      if (!details && view == View.CAMPAIGNS) continue;
      var q = query(a, view);
      String eligibility = !details && view == View.COUPONS
          ? " and c.state='READY' and g.expires>now()" : "";
      data.put(view.name().toLowerCase(Locale.ROOT), db.rows(q.sql() + eligibility + " order by " + q.id()
          + " desc" + (view == View.CAMPAIGNS ? "" : " limit 300"), q.args()));
    }
    return data;
  }
}
