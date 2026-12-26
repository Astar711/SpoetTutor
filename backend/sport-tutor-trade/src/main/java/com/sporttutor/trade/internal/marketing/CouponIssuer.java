package com.sporttutor.trade.internal.marketing;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.api.WelcomeCoupons;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class CouponIssuer implements WelcomeCoupons {
  private final Store db;

  CouponIssuer(Store db) {
    this.db = db;
  }

  @Override
  public void grant(long uid) {
    for (var item :
        db.rows(
            "select id from marketing_campaign where mode='NEW' and active=1 and (begins is null"
                + " or begins<=now()) and (target is null or target=?) and expires>now() and"
                + " remaining>0 order by id limit 20",
            uid)) {
      long id = new Fields(item).id();
      if (reserve(id, uid, "NEW")) {
        issue(uid, id);
        db.notifyUser(uid, "已获得新家庭优惠券，请在优惠页查看");
      }
    }
  }

  public long claim(Actor a, Fields f) {
    a.require("STUDENT", "ADMIN");
    var c =
        db.one(
            "select * from marketing_campaign where id=? and active=1 and mode=\'MANUAL\' and"
                + " (begins is null or begins<=now()) and expires>now() for update",
            f.id());
    long owner = a.is("ADMIN") ? f.id("target") : a.uid();
    allow(c.ref("target") == null || c.id("target") == owner);
    db.one(
        "select uid from member_role r join member_account m on m.id=r.uid where uid=? and"
            + " kind='STUDENT' and granted=1 and m.enabled=1 and lifecycle='ACTIVE' for share",
        owner);
    check(reserve(c.id(), owner, "MANUAL"), "已领完或活动已结束");
    return issue(owner, c.id());
  }

  private boolean reserve(long campaign, long uid, String mode) {
    return db.run("""
        update marketing_campaign set remaining=remaining-1
        where id=? and mode=? and active=1 and remaining>0 and expires>now()
          and (begins is null or begins<=now()) and (target is null or target=?)
        """, campaign, mode, uid) == 1;
  }

  private long issue(long owner, long campaign) {
    // UNIQUE(owner,campaign) conflicts must escape and roll back the reservation.
    return db.add("insert into marketing_coupon(owner,campaign) values(?,?)", owner, campaign);
  }
}
