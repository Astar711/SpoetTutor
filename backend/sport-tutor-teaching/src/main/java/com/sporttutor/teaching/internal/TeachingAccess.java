package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.allow;

import com.sporttutor.core.*;
import org.springframework.stereotype.Component;

@Component
public class TeachingAccess {
  private final Store db;

  public TeachingAccess(Store db) {
    this.db = db;
  }

  private static final String COACH_LESSON = """
      select 1 from booking_entry b join booking_slot s on s.id=b.slot
      where b.child=%s and b.state in ('BOOKED','PRESENT','DONE')
        and s.ends>now()-interval 30 day and s.coach=%s
      """;

  // Only a trusted, numeric actor ID enters these static predicates. All filters are bound.
  static String roster(Actor actor) {
    actor.require("STUDENT", "ADMIN", "COACH");
    if (actor.is("STUDENT")) return "c.parent=" + actor.uid();
    if (actor.is("ADMIN")) return "true";
    return "exists(" + COACH_LESSON.formatted("c.id", actor.uid()) + ")";
  }

  void requireCoachLesson(Actor actor, long child, boolean lock) {
    if (!actor.is("COACH")) return;
    String sql = COACH_LESSON.formatted("?", "?") + " limit 1" + (lock ? " for share" : "");
    allow(!db.rows(sql, child, actor.uid()).isEmpty());
  }

  static String guardians(Actor actor) {
    if (!actor.is("STUDENT")) return "";
    return """
        left join member_guardian g on g.child=c.id and g.guardian=%d
            and g.state='ACTIVE' and (g.expires is null or g.expires>now())
        """.formatted(actor.uid());
  }

  static String visible(Actor actor, String record, boolean media) {
    if (media && !actor.can("photoRead")) return "false";
    if (!actor.is("STUDENT")) return roster(actor);
    return "(" + roster(actor) + " or (" + (media ? "g.allow_media=1 and " : "")
        + "(g.share_scope='ALL' or (g.share_scope='NEW' and " + record + ".id>g.after_record))))";
  }

  long writer(Actor actor, long child) {
    if (!actor.is("COACH")) return db.child(actor, child).id("parent");
    long parent = db.one("select parent from member_child where id=?", child).id("parent");
    db.requireActiveFamily(parent);
    requireCoachLesson(actor, child, false);
    return parent;
  }
}
