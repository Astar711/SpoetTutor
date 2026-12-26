package com.sporttutor.resource.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.api.CoachAppointment;
import com.sporttutor.resource.api.ResourceCommands;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ResourceService implements ResourceCommands {
  private final Store db;
  private final CoachAppointment appointments;
  private final CoachProfiles profiles;

  ResourceService(Store db, CoachProfiles profiles, CoachAppointment appointments) {
    this.appointments = appointments;
    this.db = db;
    this.profiles = profiles;
  }

  @Override
  public void onboard(Actor a, long uid, long campus, Fields f) {
    allow(a.root());
    profiles.onboard(a, uid, campus, f);
  }

  @Override
  public long apply(Actor a, String op, Fields f) {
    a.demand(op);
    if (op.equals("venue")) return venue(a, f);
    a.require("ADMIN");
    if (op.equals("campus")) return campus(f);
    allow(a.root());
    return switch (op) {
      case "qualification" -> profiles.qualification(a, f);
      case "rates" -> profiles.rates(a, f);
      case "toggle" -> changeState(f);
      default -> throw new Fault(400, "未知资源操作");
    };
  }

  private long campus(Fields f) {
    return db.add(
        "insert into resource_campus(name,address) values(?,?)",
        f.text("name", 60),
        f.text("address", 160));
  }

  private long venue(Actor a, Fields f) {
    a.require("ADMIN", "CAMPUS");
    a.scope(f.id("campus"));
    db.one("select id from resource_campus where active=1 and id=? for share", f.id("campus"));
    int opens = f.range("opens", 0, 23);
    return db.add(
        "insert into resource_venue(campus,name,fee,capacity,opens,closes,shared,address)"
            + " values(?,?,?,?,?,?,?,?)",
        f.id("campus"),
        f.text("name", 70),
        f.money("fee"),
        f.range("capacity", 1, 500),
        opens,
        f.range("closes", opens + 1, 24),
        f.yes("shared"),
        f.opt("address", 140));
  }

  private long changeState(Fields f) {
    boolean coach = f.choice("target", "coach", "venue").equals("coach");
    String table = coach ? "resource_coach" : "resource_venue";
    String column = coach ? "coach" : "venue";
    long id = f.id();
    // Planning locks the same row before checking availability. Read slots after acquiring it.
    var current = db.one("select active,revision from " + table + " where id=? for update", id);
    int active = current.i("active");
    int desired = StateChange.resolve(current, f);
    if (desired == 0) {
      check(db.count("select exists(select 1 from booking_slot where " + column
          + "=? and ends>now() and status<>'VOID')", id) == 0, "请先处理已有课次");
    }
    check(db.run("update " + table + " set active=?,revision=revision+1 where id=? and revision=?",
        desired, id, current.i("revision")) == 1, "资源已变化");
    if (coach) appointments.setGranted(id, active == 1, desired == 1);
    return id;
  }
}
