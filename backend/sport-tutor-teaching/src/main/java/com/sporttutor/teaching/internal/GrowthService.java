package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.teaching.Grading;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class GrowthService {
  private final Store db;
  private final TeachingAccess access;

  public GrowthService(Store db, TeachingAccess access) {
    this.db = db;
    this.access = access;
  }

  public long standard(Actor a, Fields f) {
    a.require("ADMIN");
    var scale = f.text("scale", 480);
    String direction = f.choice("direction", "LOW", "HIGH");
    Grading.points(scale, direction.equals("LOW"), f.money("target"));
    return db.add(
        "insert into teaching_standard(region,season,title,unit,direction,target,scale)"
            + " values(?,?,?,?,?,?,?)",
        f.text("region", 40),
        f.range("season", 2000, 2100),
        f.text("title", 70),
        f.text("unit", 10),
        direction,
        f.money("target"),
        scale);
  }

  public long deletePhoto(Actor actor, long id) {
    actor.require("STUDENT");
    var record = db.one("select child from teaching_record where id=?", id);
    db.child(actor, record.id("child"));
    check(db.run("update teaching_record set photo=null where id=? and photo is not null", id) == 1,
        "影像已删除");
    return id;
  }

  public long record(Actor a, Fields f) {
    access.writer(a, f.id("child"));
    String kind = f.choice("kind", "PLAN", "TEST", "TRAIN", "REPORT");
    allow(!a.is("STUDENT") || kind.equals("TRAIN"));
    if (kind.equals("TEST") && f.ref("standard_id") != null) {
      var standard = db.one("select * from teaching_standard where id=?", f.id("standard_id"));
      var result = f.money("result");
      var score =
          Grading.points(standard.s("scale"), standard.s("direction").equals("LOW"), result);
      return db.add(
          "insert into teaching_record(child,author,kind,title,body,result,unit,standard_id,points)"
              + " values(?,?,?,?,?,?,?,?,?)",
          f.id("child"),
          a.uid(),
          kind,
          standard.s("title"),
          f.text("body", 480),
          result,
          standard.s("unit"),
          standard.id(),
          score);
    }
    return db.add(
        "insert into teaching_record(child,author,kind,title,body,result,unit)"
            + " values(?,?,?,?,?,?,?)",
        f.id("child"),
        a.uid(),
        kind,
        f.text("title", 80),
        f.text("body", 480),
        kind.equals("TEST") ? f.money("result") : null,
        kind.equals("TEST") ? f.text("unit", 10) : null);
  }
}
