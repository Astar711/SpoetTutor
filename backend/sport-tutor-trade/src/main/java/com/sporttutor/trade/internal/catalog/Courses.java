package com.sporttutor.trade.internal.catalog;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.CourseCatalog;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly = true)
public class Courses implements CourseCatalog {
  private final Store db;

  Courses(Store db) {
    this.db = db;
  }

  private static final String PRODUCTS = """
      select id,name,sport,kind,price,duration,units,valid_days,coach,free_venue,cancel_hours,
             hold_minutes,active,allow_partial,return_coupon,venue_credit,eligible_venues,
             eligible_grades,revision from course_product
      """;

  @Override
  public DirectoryFilter.Page packs(Actor actor, DirectoryFilter filter) {
    actor.require("STUDENT", "ADMIN", "CAMPUS");
    actor.demand("scheduleRead");
    return filter.read(db, """
        select p.id,p.name,p.sport,p.kind,p.price,p.duration,p.units,p.valid_days,p.coach,
               p.free_venue,p.cancel_hours,p.active,p.venue_credit,p.eligible_venues,p.eligible_grades,a.name teacher
        from course_product p left join member_account a on a.id=p.coach
        where p.active=1 and p.kind='PACK'
        """, "p.id", "concat_ws(' ',p.name,p.sport,a.name)");
  }

  @Override
  public DirectoryFilter.Page list(Actor a, DirectoryFilter filter) {
    a.require("ADMIN", "CAMPUS");
    a.demand("scheduleRead");
    return filter.read(db, PRODUCTS + (a.is("ADMIN") ? " where 1=1" : " where active=1"),
        "id", "concat_ws(' ',name,sport,kind,id)");
  }

  @Override
  public List<Map<String, Object>> snapshot(Actor a) {
    a.demand("scheduleRead");
    return db.rows(PRODUCTS + (a.is("ADMIN") ? "" : " where active=1") + " order by id desc");
  }

  @Override
  public List<Map<String, Object>> published() {
    return db.projection("select id,name,kind,sport,price,duration,units from course_product"
        + " where active=1 order by id desc limit 100");
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public long apply(Actor a, String op, Fields f) {
    a.require("ADMIN");
    a.demand(op);
    return switch (op) {
      case "product" -> create(f);
      case "price" -> reprice(a, f);
      case "toggle" -> changeState(f);
      default -> throw new Fault(400, "未知课程操作");
    };
  }

  private long changeState(Fields f) {
    f.choice("target", "product");
    var row = db.one("select active,revision from course_product where id=? for update", f.id());
    int desired = StateChange.resolve(row, f);
    check(db.run("update course_product set active=?,revision=revision+1 where id=? and revision=?",
        desired, f.id(), row.i("revision")) == 1, "课程已更新");
    return f.id();
  }

  private long reprice(Actor a, Fields f) {
    var row = db.one("select price,revision from course_product where id=? for update", f.id());
    var before = row.dec("price");
    check(before.compareTo(f.money("before")) == 0
        && (!f.values().containsKey("revision") || row.i("revision") == f.i("revision")),
        "价格已更新，刷新后再试");
    var price = f.money("price");
    db.run("insert into course_price_history(product,operator_id,before_price,after_price,reason)"
        + " values(?,?,?,?,?)", f.id(), a.uid(), before, price, f.text("reason", 170));
    check(db.run("update course_product set price=?,revision=revision+1 where id=? and revision=?",
        price, f.id(), row.i("revision")) == 1, "课程已更新");
    return f.id();
  }

  private long create(Fields f) {
    String kind = f.choice("kind", "SINGLE", "PACK", "CLASS", "GROUP");
    boolean pack = kind.equals("PACK");
    int units = pack || kind.equals("CLASS") ? f.range("units", 1, 100) : 1;
    Long coach = pack ? f.ref("coach") : null;
    if (coach != null)
      db.one("select id from resource_coach where active=1 and id=? for share", coach);
    String grades = f.opt("eligible_grades", 500);
    if (!grades.isEmpty()) {
      for (String grade : grades.split(",", -1)) {
        valid(!grade.isBlank() && grade.length() <= 30, "等级无效");
        db.one("select id from resource_coach where binary grade=? and active=1"
            + " and (? is null or id=?) limit 1 for share", grade, coach, coach);
      }
    }
    String venues = pack ? f.opt("eligible_venues", 500) : "";
    if (!venues.isEmpty()) {
      for (String venue : venues.split(",", -1)) {
        valid(venue.matches("[1-9][0-9]{0,17}"), "场地编号无效");
        db.one("select id from resource_venue where id=? and active=1 for share", Long.parseLong(venue));
      }
    }
    BigDecimal credit = pack && !f.s("venue_credit").isEmpty() ? f.money("venue_credit") : BigDecimal.ZERO;
    valid(!f.yes("free_venue") || credit.signum() == 0, "全免与部分抵扣不可同时选择");
    return db.add("""
        insert into course_product(name,sport,kind,price,duration,units,valid_days,coach,free_venue,
            cancel_hours,hold_minutes,allow_partial,return_coupon,eligible_venues,eligible_grades,venue_credit)
        values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """, f.text("name", 80), f.text("sport", 48), kind, f.money("price"),
        f.range("duration", 15, 240), units, pack ? f.range("valid_days", 1, 1800) : null,
        coach, f.yes("free_venue"), f.range("cancel_hours", 0, 240), f.range("hold_minutes", 1, 120),
        f.get("allow_partial") == null || f.yes("allow_partial"),
        f.get("return_coupon") == null || f.yes("return_coupon"), pack ? venues : null,
        !pack && grades.isEmpty() ? null : grades, credit);
  }
}
