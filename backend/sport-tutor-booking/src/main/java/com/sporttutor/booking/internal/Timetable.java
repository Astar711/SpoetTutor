package com.sporttutor.booking.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.api.BookingQueries;
import com.sporttutor.core.*;
import com.sporttutor.booking.internal.domain.BusyCalendar;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Role-scoped read projections. Candidate results are advisory and never hold a seat. */
@Service
@Transactional(readOnly = true, timeout = 6)
public class Timetable implements BookingQueries {
  private static final String OCCUPIED = """
      (select count(*) from booking_entry x where x.slot=s.id
        and x.state not in ('LEAVE','CANCEL','MOVED'))
      """;
  // On MySQL 8.4, hash joins on small lookup tables discarded time order and sorted all slots.
  // Preserve ordered range access for deep pages. See the booking scale regression.
  private static final String SLOT_SELECT = """
      select /*+ JOIN_PREFIX(s) NO_BNL() */
        s.id,s.product,s.series_id,s.coach,s.campus,s.venue,s.starts,s.ends,s.capacity,
        s.minimum,s.deadline,s.request_id,s.place,s.status,p.name,p.kind,p.duration,p.sport,p.price,p.units,p.cancel_hours,
        a.name teacher,v.name venue_name,coalesce(v.fee,0) fee,t.premium,c.parent requester,
      """ + OCCUPIED + """
         occupied from booking_slot s join course_product p on p.id=s.product
        join resource_coach t on t.id=s.coach join member_account a on a.id=s.coach
        left join resource_venue v on v.id=s.venue left join booking_request r on r.id=s.request_id
        left join member_child c on c.id=r.child
      """;
  private static final String ENTRY_SELECT = """
      select b.id,b.slot,b.child,b.state,b.attendance_revision,b.makeup,b.order_id,b.score,b.review,b.published,b.feedback,
        s.starts,s.ends,s.coach,s.venue,s.product,c.name student,p.name,p.kind,a.name teacher,
        coalesce(v.name,s.place) location from booking_entry b join booking_slot s on s.id=b.slot
        join member_child c on c.id=b.child join course_product p on p.id=s.product
        join member_account a on a.id=s.coach left join resource_venue v on v.id=s.venue
      """;
  private static final Set<String> ENTRY_STATES = Set.of("HOLD", "WAIT", "PAUSED", "BOOKED",
      "PRESENT", "DONE", "ABSENT", "LEAVE", "MOVED", "CANCEL");
  private static final Set<String> WATCH_STATES = Set.of("WAIT","OFFER","BOOKED","EXPIRED","CANCEL");
  private final Store db;
  private final FieldProtector privacy;

  public Timetable(Store db, FieldProtector privacy) {
    this.db = db;
    this.privacy = privacy;
  }

  private static void readAccess(Actor a, Filter f) {
    a.require("ADMIN", "STUDENT", "COACH", "CAMPUS");
    a.demand("scheduleRead");
    if (a.is("CAMPUS")) allow(a.campus() != null);
    valid(f.limit() > 0 && f.limit() <= 100, "每次可查询 1 至 100 条");
    valid(f.from() == null || f.to() == null || !f.from().isAfter(f.to()), "日期区间无效");
    valid(f.kind() == null || Set.of("GROUP","CLASS","SINGLE").contains(f.kind()), "课程类型无效");
  }

  private static void lessonScope(BookingSelect q, Actor a, Filter f) {
    if (a.is("CAMPUS")) q.and("s.campus=?", a.campus());
    if (a.is("COACH")) q.and("s.coach=?", a.uid());
    q.scope("s.coach", "s.campus");
    q.dates("s.starts", "s.ends");
    if (f.kind() != null) q.and("p.kind=?", f.kind());
  }

  @Override
  public Page<Slot> slots(Actor a, Filter f, boolean classesOnly) {
    readAccess(a, f);
    valid(f.child() == null && f.state() == null, "课次不支持此筛选");
    if (classesOnly) a.require("ADMIN", "COACH");
    return findSlots(a, f, classesOnly, null, false);
  }

  @Override
  public Page<Slot> alternatives(Actor a, long entry, Filter f) {
    readAccess(a, f);
    a.require("STUDENT", "ADMIN");
    valid(entry > 0 && f.state() == null && f.child() == null, "预约编号或条件无效");
    var src = db.one("""
        select b.id,b.child,b.slot,b.state,s.coach,s.venue,s.product,p.kind,t.expires,
          o.state payment, date_sub(s.starts, interval o.cancel_hours hour)>now() changeable
        from booking_entry b join booking_slot s on b.slot=s.id
        join course_product p on p.id=s.product join member_child c on c.id=b.child
        join trade_order o on b.order_id=o.id left join trade_pass t on t.id=b.pass_id
        where b.id=?
        """ + (a.is("ADMIN") ? "" : " and c.parent=?"),
        a.is("ADMIN") ? new Object[]{entry} : new Object[]{entry,a.uid()});
    check(src.s("payment").equals("PAID") &&
        (src.s("kind").equals("CLASS") && src.s("state").equals("LEAVE")
        || src.s("kind").equals("SINGLE") && src.s("state").equals("BOOKED") && src.yes("changeable")),
        "当前预约不可改期或补课");
    return availableTimes(a, f, src);
  }

  // Avoid checking the entire student timetable once for every potential lesson.
  // Bound both the candidate batch and the number of extra reads in a single request.
  private Page<Slot> availableTimes(Actor actor, Filter f, Fields source) {
    String cursor = f.cursor();
    var accepted = new ArrayList<Slot>();
    for (int batch = 0; batch < 4; batch++) {
      var window = new Filter(cursor, Math.max(32, f.limit() + 1), f.from(), f.to(), f.q(),
          f.kind(), null, f.coach(), f.campus(), null, f.window());
      var page = findSlots(actor, window, false, source, false);
      var slots = page.items();
      if (slots.isEmpty()) return new Page<>(List.copyOf(accepted), null);
      var occupied = busyTimes(source, slots);
      for (var candidate : slots) {
        if (occupied.overlaps(LocalDateTime.parse(candidate.starts()),
            LocalDateTime.parse(candidate.ends()))) continue;
        if (accepted.size() == f.limit()) {
          var last = accepted.getLast();
          return new Page<>(List.copyOf(accepted), last.starts() + "~" + last.id());
        }
        accepted.add(candidate);
      }
      cursor = page.nextCursor();
      if (cursor == null) break;
    }
    // A dense calendar can have no matches in this scan window. Keep the continuation.
    return new Page<>(List.copyOf(accepted), cursor);
  }

  private BusyCalendar busyTimes(Fields source, List<Slot> slots) {
    var start = slots.stream().map(s -> LocalDateTime.parse(s.starts())).min(LocalDateTime::compareTo);
    var end = slots.stream().map(s -> LocalDateTime.parse(s.ends())).max(LocalDateTime::compareTo);
    var calendar = new BusyCalendar();
    var rows = db.rows("""
        select u.starts,u.ends from booking_entry z join booking_slot u on u.id=z.slot
        where z.child=? and z.id<>? and z.state not in ('CANCEL','LEAVE','MOVED')
          and u.starts<? and u.ends>? order by u.starts
        """, source.id("child"), source.id(), end.orElseThrow(), start.orElseThrow());
    for (var row : rows) {
      var interval = new Fields(row);
      calendar.addInOrder(interval.time("starts"), interval.time("ends"));
    }
    return calendar;
  }

  private Page<Slot> findSlots(Actor a, Filter f, boolean classesOnly, Fields src, boolean legacy) {
    var q = new BookingSelect(SLOT_SELECT, f);
    lessonScope(q, a, f);
    q.and("s.status<>'VOID'");
    if (legacy) q.and("s.ends>date_sub(now(),interval 30 day)");
    if (a.is("STUDENT")) {
      q.and("s.request_id is null or p.kind='GROUP' or c.parent=?", a.uid());
      if (!legacy && src == null) {
        q.and("s.id=s.series_id and s.starts>now() and p.active=1 and t.active=1 and a.enabled=1");
        q.and("s.deadline is null or s.deadline>now() or s.status='FORMED'");
      }
    }
    if (classesOnly) q.and("p.kind<>'SINGLE' and " + OCCUPIED + ">0");
    if (src != null) {
      q.and("s.product=? and s.id<>? and s.request_id is null and s.starts>now()"
          + " and s.status in ('OPEN','FORMED')", src.id("product"), src.id("slot"));
      if (src.s("kind").equals("SINGLE")) {
        q.and("s.coach=? and s.venue<=>?", src.id("coach"), src.ref("venue"));
        if (src.get("expires") != null) q.and("s.starts<?", src.time("expires"));
      }
      q.and(OCCUPIED + "<s.capacity");
      q.and("""
          coalesce((select child from booking_watch w where w.slot=s.id and w.state='OFFER'
                     and expires>now() limit 1),
                   (select child from booking_watch w where w.slot=s.id and w.state='WAIT'
                     order by turn_no,created_at,id limit 1),?)=?
          """, src.id("child"), src.id("child"));
    }
    q.contains("p.name","a.name","v.name");
    return q.page(db, "s.starts","s.id", f.window() == Window.PAST, r -> slot(a, r));
  }

  // Never expose the stored ciphertext or third-party locations.
  private Slot slot(Actor actor, Fields r) {
    String place = nullable(r,"place");
    if (place != null && r.ref("venue") == null) {
      place = actor.is("STUDENT") && !Objects.equals(r.ref("requester"), actor.uid())
          ? "自备场地 · 报名后查看" : privacy.open("place", r.id(), place);
    }
    return new Slot(r.s("id"),r.s("product"),nullable(r,"series_id"),r.s("coach"),r.s("campus"),
        nullable(r,"venue"),r.s("starts"),r.s("ends"),r.i("capacity"),
        r.get("minimum") == null ? 1 : r.i("minimum"),nullable(r,"deadline"),
        nullable(r,"request_id"),place,r.s("status"),r.s("name"),r.s("kind"),r.i("duration"),
        r.s("sport"),r.dec("price"),r.s("teacher"),nullable(r,"venue_name"),r.dec("fee"),
        r.dec("premium"),r.i("occupied"),r.i("units"),r.i("cancel_hours"));
  }

  private static String nullable(Fields row, String key) {
    return row.get(key) == null ? null : row.s(key);
  }

  @Override
  public Page<Entry> entries(Actor a, Filter f) {
    readAccess(a, f);
    return findEntries(a, f);
  }

  private Page<Entry> findEntries(Actor a, Filter f) {
    var q = new BookingSelect(ENTRY_SELECT, f);
    lessonScope(q, a, f);
    if (a.is("STUDENT")) q.and("c.parent=?", a.uid());
    if (a.is("COACH")) q.and("b.state in ('BOOKED','PRESENT','DONE','ABSENT','LEAVE')");
    if (f.child() != null) q.and("b.child=?", f.child());
    if (f.state() != null) {
      valid(ENTRY_STATES.contains(f.state()), "预约状态无效");
      q.and("b.state=?", f.state());
    }
    q.contains("p.name","a.name","v.name","c.name");
    return q.page(db,"s.starts","b.id", f.window() != Window.UPCOMING, r -> {
      String location = r.ref("venue") == null
          ? privacy.open("place",r.id("slot"),r.s("location")) : r.s("location");
      return new Entry(r.s("id"),r.s("slot"),r.s("child"),r.s("state"),nullable(r,"makeup"),
          r.s("order_id"),r.get("score") == null ? null : r.i("score"),nullable(r,"review"),
          r.i("published"),nullable(r,"feedback"),r.s("starts"),r.s("ends"),r.s("coach"),
          nullable(r,"venue"),r.s("product"),r.s("student"),r.s("name"),r.s("kind"),
          r.s("teacher"),location,r.i("attendance_revision"));
    });
  }

  @Override
  public Slot offered(Actor a, long watch) {
    a.require("STUDENT");
    a.demand("scheduleRead");
    valid(watch > 0, "候补编号无效");
    var row = db.one(SLOT_SELECT + """
         join booking_watch w on w.slot=s.id join member_child child on child.id=w.child
         where w.id=? and w.owner=? and child.parent=? and w.state='OFFER' and w.expires>now()
           and s.status='OPEN' and s.starts>now() and s.request_id is null
           and p.kind='SINGLE' and p.active=1 and t.active=1 and a.enabled=1
         """, watch, a.uid(), a.uid());
    return slot(a,row);
  }

  @Override
  public Page<Watch> watches(Actor a, Filter f) {
    readAccess(a, f);
    a.require("STUDENT");
    valid(f.kind() == null, "候补仅适用于公开私教");
    return findWatches(a, f);
  }

  private Page<Watch> findWatches(Actor a, Filter f) {
    var q = new BookingSelect("""
        select w.id,w.slot,w.child,w.owner,w.state,w.created_at,w.expires,p.name,c.name student,
          s.starts,a.name teacher from booking_watch w join booking_slot s on s.id=w.slot
          join course_product p on p.id=s.product join member_child c on c.id=w.child
          join member_account a on a.id=s.coach
        """, f);
    q.and("w.owner=? and c.parent=?", a.uid(), a.uid());
    lessonScope(q, a, f);
    if (f.child() != null) q.and("w.child=?", f.child());
    if (f.state() != null) {
      valid(WATCH_STATES.contains(f.state()), "候补状态无效");
      q.and("w.state=?", f.state());
    }
    q.contains("p.name","c.name","a.name");
    return q.page(db,"w.created_at","w.id",true, r -> new Watch(r.s("id"),r.s("slot"),r.s("child"),
        r.s("owner"),r.s("state"),r.s("created_at"),nullable(r,"expires"),r.s("name"),
        r.s("student"),r.s("starts"),r.s("teacher")));
  }

  @Override
  public Page<Shift> shifts(Actor a, Filter f) {
    staff(a,f);
    return findShifts(a,f);
  }

  private static void staff(Actor a, Filter f) {
    readAccess(a,f);
    a.require("ADMIN", "CAMPUS", "COACH");
    valid(f.kind() == null && f.state() == null && f.child() == null, "排班条件无效");
  }

  private Page<Shift> findShifts(Actor a, Filter f) {
    var q = new BookingSelect("""
        select s.id,s.coach,s.starts,s.ends from resource_shift s
          join resource_coach c on c.id=s.coach join member_account a on a.id=c.id
        """, f);
    if (a.is("CAMPUS")) q.and("c.campus=?", a.campus());
    if (a.is("COACH")) q.and("c.id=?", a.uid());
    q.dates("s.starts","s.ends");
    q.scope("s.coach","c.campus");
    q.contains("a.name");
    return q.page(db,"s.starts","s.id",f.window() == Window.PAST,
        r -> new Shift(r.s("id"),r.s("coach"),r.s("starts"),r.s("ends")));
  }

  @Override
  public Page<Block> blocks(Actor a, Filter f) {
    staff(a,f);
    return findBlocks(a,f);
  }

  private Page<Block> findBlocks(Actor a, Filter f) {
    var q = new BookingSelect("""
        select b.id,b.kind,b.resource_id,b.campus,b.starts,b.ends,b.reason from resource_block b
          left join member_account a on b.kind='COACH' and a.id=b.resource_id
          left join resource_venue v on b.kind='VENUE' and v.id=b.resource_id
        """, f);
    q.and("b.active=1");
    if (a.is("CAMPUS")) q.and("b.campus=?", a.campus());
    if (a.is("COACH")) q.and("b.kind='COACH' and b.resource_id=?", a.uid());
    if (f.coach() != null) q.and("b.kind='COACH' and b.resource_id=?", f.coach());
    if (f.campus() != null) q.and("b.campus=?", f.campus());
    q.dates("b.starts","b.ends");
    q.contains("a.name","v.name","b.reason");
    return q.page(db,"b.starts","b.id",f.window() == Window.PAST,r -> new Block(r.s("id"),
        r.s("kind"),r.s("resource_id"),r.s("campus"),r.s("starts"),r.s("ends"),r.s("reason")));
  }

  private static Filter legacy(int size, Window window) {
    return new Filter(null,size,null,null,null,null,null,null,null,null,window);
  }

  @Override
  public Map<String,Object> snapshot(Actor a) {
    readAccess(a,legacy(1, Window.ALL));
    Map<String,Object> result = new LinkedHashMap<>();
    result.put("slots",findSlots(a,legacy(600,Window.ALL),false,null,true).items());
    result.put("entries",findEntries(a,legacy(500,Window.ALL)).items());
    if (a.is("STUDENT")) {
      result.put("watches",findWatches(a,legacy(100,Window.ALL)).items());
    } else {
      result.put("shifts",findShifts(a,legacy(300,Window.UPCOMING)).items());
      result.put("blocks",findBlocks(a,legacy(200,Window.UPCOMING)).items());
    }
    return result;
  }
}
