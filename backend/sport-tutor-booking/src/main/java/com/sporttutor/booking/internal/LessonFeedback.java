package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import org.springframework.stereotype.Component;

@Component
public class LessonFeedback {
  private final Store db;

  public LessonFeedback(Store db) {
    this.db = db;
  }

  public long apply(Actor a, String op, Fields f) {
    if (op.equals("hide") || op.equals("publish")) a.require("ADMIN");
    switch (op) {
      case "request":
        {
          db.child(a, f.id("child"));
          return db.add(
              "insert into booking_request(child,kind,detail) values(?,?,?)",
              f.id("child"),
              f.choice("kind", "GROUP", "CUSTOM"),
              f.text("detail", 460));
        }
      case "withdraw":
        {
          a.require("STUDENT");
          check(
              db.run(
                      "update booking_request r join member_child c on c.id=r.child set"
                          + " r.state='CANCEL' where r.id=? and c.parent=? and r.state='OPEN'",
                      f.id(),
                      a.uid())
                  == 1,
              "不可撤回");
          return f.id();
        }
      case "review":
        {
          a.require("STUDENT");
          check(
              db.run(
                      "update booking_entry b join member_child c on c.id=b.child set"
                          + " b.score=?,b.review=? where b.id=? and c.parent=? and b.state='DONE'"
                          + " and b.score is null",
                      f.range("score", 1, 5),
                      f.text("review", 220),
                      f.id(),
                      a.uid())
                  == 1,
              "请在完课后评价一次");
          return f.id();
        }
      case "hide":
        check(
            db.run(
                    "update booking_entry set published=0,moderation=? where id=? and score is not"
                        + " null",
                    f.text("reason", 160),
                    f.id())
                == 1,
            "评价不存在");
        return f.id();
      case "publish":
        check(
            db.run(
                    "update booking_entry set published=1,moderation=null where id=? and score is"
                        + " not null",
                    f.id())
                == 1,
            "评价不存在");
        return f.id();
      default:
        throw new Fault(400, "未知预约反馈操作");
    }
  }
}
