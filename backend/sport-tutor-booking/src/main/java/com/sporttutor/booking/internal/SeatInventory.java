package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.booking.api.BookingInventory;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shared availability rules for checkout and learner changes in the caller transaction. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class SeatInventory implements BookingInventory {
  private final Store db;
  private final Waitlist waiting;

  public SeatInventory(Store db, Waitlist waiting) {
    this.db = db;
    this.waiting = waiting;
  }

  @Override
  public List<Fields> series(long product, long series, long child, boolean reserve) {
    var slots = db.rows("select * from booking_slot where product=? and series_id=? order by id"
        + (reserve ? " for update" : ""), product, series).stream().map(Fields::new).toList();
    for (var slot : slots) checkRoom(slot, child, 0, reserve);
    return slots;
  }

  @Override
  public void hold(long slot, long child, long order, Long pass) {
    db.run("insert into booking_entry(slot,child,order_id,pass_id,state) values(?,?,?,?,'HOLD')",
        slot, child, order, pass);
  }

  public void room(long slot, long child, long ignore) {
    checkRoom(db.one("select * from booking_slot where id=? for update", slot), child, ignore, true);
  }

  private void checkRoom(Fields s, long child, long ignore, boolean reserve) {
    long slot = s.id();
    check(
        Set.of("OPEN", "FORMED").contains(s.s("status"))
            && s.time("starts").isAfter(LocalDateTime.now()),
        "课次已停止预约");
    check(
        db.count(
                "select count(*) from booking_entry where slot=? and state not in"
                    + " ('CANCEL','LEAVE','MOVED')",
                slot)
            < s.i("capacity"),
        "本节已满");
    waiting.checkPriority(slot, child, reserve);
    check(
        db.count(
                "select count(*) from booking_entry b join booking_slot s on b.slot=s.id where"
                    + " b.child=? and b.id<>? and b.state not in ('CANCEL','LEAVE','MOVED') and"
                    + " s.starts<? and s.ends>?",
                child,
                ignore,
                s.get("ends"),
                s.get("starts"))
            == 0,
        "学员时间冲突");
  }

  @Override
  public void promote(long slot) {
    waiting.promote(slot);
  }
}
