package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Serializes a public one-to-one lesson queue on its slot row, including re-entry. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Waitlist {
  private final Store db;

  public Waitlist(Store db) {
    this.db = db;
  }

  // FIFO for public one-to-one lessons. Never debit a pass or create an order on promotion.
  public long watch(Actor a, Fields f, boolean remove) {
    a.require("STUDENT");
    if (remove) {
      var row = db.one("select slot from booking_watch where id=? and owner=?", f.id(), a.uid());
      db.one("select id from booking_slot where id=? for update", row.id("slot"));
      check(
          db.run(
                  "update booking_watch set state='CANCEL' where id=? and state in"
                      + " ('WAIT','OFFER')",
                  f.id())
              == 1,
          "候补已结束");
      promote(row.id("slot"));
      return f.id();
    }
    db.child(a, f.id("child"));
    var s =
        db.one(
            "select s.*,p.kind from booking_slot s join course_product p on p.id=s.product where"
                + " s.id=? and p.active=1 and s.status='OPEN' and starts>now() for update",
            f.id());
    check(s.ref("request_id") == null && s.s("kind").equals("SINGLE"), "限公开私教");
    check(
        db.count(
                "select count(*) from booking_entry where slot=? and child=? and state<>'CANCEL'",
                f.id(),
                f.id("child"))
            == 0,
        "已预订");
    check(
        db.count("select count(*) from booking_entry where slot=? and state<>'CANCEL'", f.id()) > 0
            || db.count(
                    "select count(*) from booking_watch where slot=? and state in ('WAIT','OFFER')",
                    f.id())
                > 0,
        "有空位，请直接下单");
    // The locked slot serializes joins, including same-millisecond re-joins using an old ID.
    long turn = db.one("select coalesce(max(turn_no),0)+1 n from booking_watch where slot=?",
        f.id()).id("n");
    var old =
        db.rows("select id from booking_watch where slot=? and child=?", f.id(), f.id("child"));
    if (old.isEmpty())
      return db.add(
          "insert into booking_watch(slot,child,owner,state,turn_no) values(?,?,?,'WAIT',?)",
          f.id(),
          f.id("child"),
          a.uid(),
          turn);
    long id = new Fields(old.getFirst()).id();
    check(
        db.run(
                "update booking_watch set state='WAIT',created_at=now(3),expires=null,turn_no=? where id=?"
                    + " and state not in ('OFFER','WAIT')",
                turn, id)
            == 1,
        "已候补");
    return id;
  }

  /** Expire obsolete offers before inviting at most one waiting learner. */
  public void promote(long slot) {
    var s = db.one("select * from booking_slot where id=? for update", slot);
    db.run(
        "update booking_watch set state='EXPIRED' where slot=? and state='OFFER' and"
            + " expires<=now()",
        slot);
    if (!s.time("starts").isAfter(LocalDateTime.now()) || s.s("status").equals("VOID")) {
      db.run(
          "update booking_watch set state='EXPIRED' where slot=? and state in ('WAIT','OFFER')",
          slot);
      return;
    }
    if (db.count("select count(*) from booking_entry where slot=? and state<>'CANCEL'", slot) > 0
        || db.count("select count(*) from booking_watch where slot=? and state='OFFER'", slot) > 0)
      return;
    var next =
        db.rows(
            "select id,owner from booking_watch where slot=? and state='WAIT' order by"
                + " turn_no,created_at,id limit 1 for update",
            slot);
    if (next.isEmpty()) return;
    var w = new Fields(next.getFirst());
    db.run(
        "update booking_watch set state='OFFER',expires=least(?,now()+interval 10 minute) where"
            + " id=?",
        s.time("starts"),
        w.id());
    db.notifyUser(w.id("owner"), "候补已轮到你，请在十分钟内且开课前重新核价下单");
  }

  /** Preview must respect the same FIFO owner without promoting or consuming an offer. */
  public void checkPriority(long slot, long child, boolean reserve) {
    if (db.count("select count(*) from booking_watch where slot=? and state in ('WAIT','OFFER')",
        slot) == 0) return;
    if (reserve) promote(slot);
    var first = db.rows(
        "select child from booking_watch where slot=? and (state='WAIT' or"
            + " (state='OFFER' and expires>now())) order by (state='OFFER') desc,"
            + " turn_no,created_at,id limit 1", slot);
    if (first.isEmpty()) return;
    check(new Fields(first.getFirst()).id("child") == child, "候补确认中");
    if (reserve) {
      check(db.run("update booking_watch set state='BOOKED' where slot=? and child=?"
              + " and state='OFFER' and expires>now()", slot, child) == 1, "候补时限已过，请刷新");
    }
  }
}
