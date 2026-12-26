package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.ops.SupportReader;
import com.sporttutor.member.api.StaffAdministration;
import com.sporttutor.trade.api.Promotions;
import com.sporttutor.trade.api.CourseCatalog;
import com.sporttutor.booking.api.BookingQueries;
import com.sporttutor.trade.api.PassQueries;
import com.sporttutor.finance.api.FinanceQueries;
import com.sporttutor.teaching.api.TeachingQueries;
import com.sporttutor.resource.api.ResourceDirectory;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Dashboard {
  private final CourseCatalog courses;
  private final Promotions promotions;
  private final StaffAdministration staff;
  private final SupportReader support;
  private final Store db;
  private final BookingQueries booking;
  private final PassQueries passes;
  private final FinanceQueries accounts;
  private final TeachingQueries teaching;
  private final com.sporttutor.ops.Privacy privacy;
  private final ResourceDirectory resources;

  private final boolean simulation;

  public Dashboard(
      Store db,
      SupportReader support,
      StaffAdministration staff,
      Promotions promotions,
      CourseCatalog courses,
      BookingQueries booking,
      PassQueries passes,
      FinanceQueries accounts,
      TeachingQueries teaching,
      com.sporttutor.ops.Privacy privacy,
      ResourceDirectory resources,
      org.springframework.core.env.Environment env) {
    this.simulation = env.matchesProfiles("local");
    this.db = db;
    this.support = support;
    this.staff = staff;
    this.promotions = promotions;
    this.courses = courses;
    this.booking = booking;
    this.passes = passes;
    this.accounts = accounts;
    this.teaching = teaching;
    this.privacy = privacy;
    this.resources = resources;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> view(Actor a, boolean includeTrade, boolean includeBooking, boolean includePasses, boolean includeTeaching, boolean includeFinance, boolean includeResources, boolean includeMarketing, boolean includeSupport) {
    var data = new LinkedHashMap<String, Object>();
    boolean admin = a.is("ADMIN"),
        student = a.is("STUDENT"),
        teacher = a.is("COACH"),
        site = a.is("CAMPUS"),
        finance = a.is("FINANCE");
    long uid = a.uid();
    data.put("simulation", simulation);
    data.putAll(staff.snapshot(a));
    if (a.grants() != null) data.put("permissions", a.grants());
    data.put(
        "me",
        db.one("select id,name,login,? role from member_account where id=?", a.role(), uid)
            .values());
    if (student)
      data.put(
          "closure",
          db.rows(
              "select id,state,eligible_at,requested_at,decision from member_closure where uid=?"
                  + " order by id desc limit 1",
              uid));
    if (a.root()) {
      data.put(
          "closures",
          db.rows(
              "select id,uid,state,requested_at,eligible_at,eligible_at<=now()"
                  + " ready,operator_id,completed_at,decision from member_closure order by"
                  + " (state='REQUEST') desc,id desc limit 300"));
      data.put("keyVersion", privacy.version());
      data.put("keyHistory", db.rows("select * from member_key_history order by version_no desc"));
    }
    data.putAll(resources.snapshot(a, includeResources));
    if (student) {
      data.put(
          "guardians",
          db.rows(
              """
select g.id,g.state,g.share_scope,g.allow_media,g.expires,g.guardian,g.child,c.parent,if(g.guardian=? and g.state='INVITED',null,c.name) student,a.name other_name
from member_guardian g join member_child c on c.id=g.child join member_account a on a.id=if(g.guardian=?,c.parent,g.guardian)
where (g.guardian=? or c.parent=?) and g.state<>'REVOKED' and (g.expires is null or g.expires>now()) order by g.id desc
""",
              uid,
              uid,
              uid,
              uid));
      data.put(
          "consents",
          db.rows(
              "select h.* from member_consent h join member_child c on h.child=c.id where"
                  + " c.parent=? or h.guardian=? order by h.id desc limit 50",
              uid,
              uid));
      data.put(
          "shared",
          db.rows(
              """
select c.id,c.name,c.goal,c.age,
(select count(*) from booking_entry b where b.child=c.id and b.state='DONE') completed,
(select min(s.starts) from booking_slot s join booking_entry b on b.slot=s.id where b.child=c.id and b.state='BOOKED' and s.starts>now()) upcoming
from member_child c join member_guardian g on g.child=c.id where g.guardian=? and g.state='ACTIVE' and (g.expires is null or g.expires>now())
""",
              uid));
    }
    data.putAll(support.snapshot(a, includeSupport));
    if (!finance && a.can("scheduleRead")) {
      data.put("products", courses.snapshot(a));
      if (includeBooking) data.putAll(booking.snapshot(a));
    }
    if (admin || site)
      data.put(
          "utilization",
          db.rows(
              """
select date_format(s.starts,'%Y-%m') period,s.campus,count(*) lessons,sum(s.capacity) seats,
sum((select count(*) from booking_entry b where b.slot=s.id and b.state in ('BOOKED','PRESENT','DONE','ABSENT'))) occupied
from booking_slot s where s.status<>'VOID' and (? is null or s.campus=?) group by period,s.campus order by period desc limit 120
""",
              site ? a.campus() : null, site ? a.campus() : null));
    if ((admin || teacher || student) && (a.can("rosterRead") || a.can("teachingRead"))) {
      String scope =
          admin
              ? ""
              : student
                  ? " where c.parent=" + uid
                  : " where exists(select 1 from booking_entry b join booking_slot s on s.id=b.slot"
                      + " where b.child=c.id and b.state in ('BOOKED','PRESENT','DONE') and"
                      + " s.ends>now()-interval 30 day and s.coach="
                      + uid
                      + ")";
      if (a.can("rosterRead")) {
        var children =
            db.rows(
                "select"
                    + " c.id,c.name,c.goal,c.age,c.media_blocked,c.share_caution,c.caution,c.grade,c.foundation,c.revision"
                    + (teacher ? "" : ",c.parent,c.contact")
                    + " from member_child c"
                    + (admin
                        ? " where c.parent in (select id from member_account where"
                            + " lifecycle=\'ACTIVE\')"
                        : scope)
                    + (admin ? " order by c.id desc limit 500" : " order by c.id limit 500"));
        for (var row : children) {
          var f = new Fields(row);
          if (!teacher)
            row.put(
                "contact",
                student
                    ? privacy.open("contact", f.id(), f.s("contact"))
                    : f.s("contact").isEmpty() ? "" : "已保护");
          row.put(
              "caution",
              student || teacher && f.yes("share_caution")
                  ? privacy.open("caution", f.id(), f.s("caution"))
                  : "");
        }
        data.put("children", children);
      }
      if (includeTeaching && a.can("teachingRead")) data.putAll(teaching.snapshot(a));
    }
    if (student || admin) {
      if (includePasses && a.can("tradeRead")) data.putAll(passes.snapshot(a));
      if (a.can("marketingRead")) data.putAll(promotions.snapshot(a, includeMarketing));
      data.put(
          "requests",
          db.rows(
              "select r.*,c.name student from booking_request r join member_child c on c.id=r.child"
                  + (admin ? "" : " where c.parent=" + uid)
                  + " order by r.id desc limit 200"));
    }
    if (includeTrade && (student || admin || finance) && a.can("tradeRead")) {
      String scope = student ? " where o.buyer=" + uid : "";
      data.put(
          "orders",
          db.projection(
              "select"
                  + " o.id,o.buyer,o.code,o.title,o.total,o.offer_id,o.early_discount,o.venue_fee,o.discount,o.refunded,o.state,o.expires,o.created_at,o.cancel_hours,c.name"
                  + " student,o.review_reason,(select m.state from trade_mock_channel m where"
                  + " m.order_id=o.id order by m.id desc limit 1) channel_state"
                  + (student
                      ? ""
                      : ",o.proof,o.offline_by,o.needs_check,o.offline_method,o.check_note,o.reviewed_by")
                  + " from trade_order o join member_child c on c.id=o.child"
                  + scope
                  + " order by o.id desc limit 300"));
      data.put(
          "refunds",
          db.rows(
              "select"
                  + " r.id,r.order_id,r.amount,r.attended,r.units,r.reason,r.state,r.created_at,r.decision_note,o.title"
                  + (student ? "" : ",r.proof,r.method,r.payout_by,r.verified_by,r.requested_by")
                  + " from trade_refund r join trade_order o on o.id=r.order_id"
                  + scope
                  + " order by r.id desc limit 200"));
    }
    if (includeFinance && (admin || finance || teacher)
        && (a.can("payrollRead") || a.can("financeRead"))) data.putAll(accounts.snapshot(a));
    if (admin)
      data.put(
          "outbox",
          db.rows(
              "select id,attempts,retry_at,last_error,created_at from ops_event where sent=0 order"
                  + " by attempts desc,id limit 100"));
    if (admin)
      data.put(
          "incidents", db.rows("select * from ops_incident order by attempts desc,id limit 100"));
    if (admin && a.can("auditRead"))
      data.put(
          "audit",
          db.rows(
              "select "
                  + (a.root() ? "*" : "id,uid,kind,action,ref_id,trace,created_at")
                  + " from ops_audit order by id desc limit 120"));
    if (admin && a.can("monitorRead")) {
      data.put("signals", db.rows("select * from ops_signal order by metric"));
      data.put(
          "alerts",
          db.rows(
              "select a.*,s.title from ops_alert a join ops_signal s on a.metric=s.metric order by"
                  + " (a.state='RESOLVED'),a.id desc limit 100"));
    }
    if (a.grants() != null) {
      data.keySet()
          .removeIf(
              key ->
                  !switch (key) {
                    case "me", "resources", "notices", "coaches", "permissions", "simulation" ->
                        true;
                    case "venues",
                        "products",
                        "slots",
                        "entries",
                        "shifts",
                        "blocks",
                        "utilization",
                        "requests" ->
                        a.can("scheduleRead");
                    case "families" -> true;
                    case "children" -> a.can("rosterRead");
                    case "standards", "records", "assignments" -> a.can("teachingRead");
                    case "orders", "refunds", "passes", "extensions" -> a.can("tradeRead");
                    case "bills", "rates" -> a.can("payrollRead");
                    case "lines" -> a.can("payrollRead") || a.can("financeRead");
                    case "totals",
                        "months",
                        "cash",
                        "reconciliation",
                        "earned",
                        "liability",
                        "channels",
                        "receipts",
                        "differences" ->
                        a.can("financeRead");
                    case "campaigns", "coupons", "offers" -> a.can("marketingRead");
                    case "tickets", "followups" -> !admin || a.can("opsRead");
                    case "outbox", "incidents", "alerts", "signals" -> a.can("monitorRead");
                    case "audit" -> a.can("auditRead");
                    default -> false;
                  });
    }
    return data;
  }
}
