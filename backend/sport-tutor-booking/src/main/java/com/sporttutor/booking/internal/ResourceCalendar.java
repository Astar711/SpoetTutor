package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.booking.internal.domain.VenueCapacity;
import java.time.LocalDateTime;
import java.util.Arrays;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Locks coach and venue before validating a proposed half-open lesson interval. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ResourceCalendar {
  private final Store db;

  public ResourceCalendar(Store db) {
    this.db = db;
  }

  public void available(
      long coach,
      Long venue,
      LocalDateTime start,
      LocalDateTime end,
      long ignore,
      int capacity,
      long product) {
    var teacher =
        db.one(
            "select c.* from resource_coach c join member_account a on a.id=c.id where a.enabled=1"
                + " and c.active=1 and c.id=? for update",
            coach);
    // Maintenance takes this same resource lock. Read the calendar only after both locks.
    var site = venue == null ? null :
        db.one("select * from resource_venue where active=1 and id=? for update", venue);
    check(
        teacher.s("qualified_until").isEmpty() || !teacher.time("qualified_until").isBefore(end),
        "教练资质不能覆盖该课次");
    check(
        db.count(
                "select count(*) from member_role where uid=? and kind='COACH' and granted=1 and"
                    + " (valid_from is null or valid_from<=?) and (valid_until is null or"
                    + " valid_until>=?)",
                coach,
                start,
                end)
            == 1,
        "任职不能覆盖该课次");
    var course = db.one("select eligible_grades from course_product where id=?", product);
    check(
        course.s("eligible_grades").isEmpty()
            || Arrays.asList(course.s("eligible_grades").split(",")).contains(teacher.s("grade")),
        "教练等级不符合课程要求");
    check(
        db.count(
                "select count(*) from resource_block where active=1 and starts<? and ends>? and"
                    + " ((kind='COACH' and resource_id=?) or (kind='VENUE' and resource_id=?))",
                end,
                start,
                coach,
                venue)
            == 0,
        "教练休假或场地维护中");
    int buffer = teacher.i("buffer_minutes");
    if (buffer > 0)
      check(
          db.count(
                  "select count(*) from booking_slot where coach=? and id<>? and status<>'VOID' and"
                      + " (venue is null or ? is null or venue<>?) and starts<? and ends>?",
                  coach,
                  ignore,
                  venue,
                  venue,
                  end.plusMinutes(buffer),
                  start.minusMinutes(buffer))
              == 0,
          "跨场地通勤时间不足");
    if (teacher.yes("strict_shift")
        || db.count(
                "select count(*) from resource_shift where coach=? and starts>=? and starts<?",
                coach,
                start.toLocalDate(),
                start.toLocalDate().plusDays(1))
            > 0)
      check(
          db.count(
                  "select count(*) from resource_shift where coach=? and starts<=? and ends>=?",
                  coach,
                  start,
                  end)
              > 0,
          "超出教练当日排班");
    check(
        db.count(
                "select count(*) from booking_slot where coach=? and id<>? and status<>'VOID' and"
                    + " starts<? and ends>?",
                coach,
                ignore,
                end,
                start)
            == 0,
        "教练时间冲突");
    if (site != null) {
      var v = site;
      check(
          start.getHour() >= v.i("opens")
              && !end.isAfter(start.toLocalDate().atStartOfDay().plusHours(v.i("closes"))),
          "超出场地开放时间");
      // Sum reservations only where their time ranges actually overlap each other.
      var usage = new VenueCapacity();
      usage.reserve(start, end, capacity);
      for (var row :
          db.rows(
              "select starts,ends,capacity from booking_slot where venue=? and id<>? and"
                  + " status<>'VOID' and starts<? and ends>?",
              venue,
              ignore,
              end,
              start)) {
        check(v.yes("shared"), "场地已占用");
        var other = new Fields(row);
        usage.reserve(other.time("starts"), other.time("ends"), other.i("capacity"));
      }
      check(usage.peak() <= v.i("capacity"), "共享时段超过场地容量");
    }
  }
}
