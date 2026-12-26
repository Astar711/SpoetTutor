package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.resource.api.Campuses;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Dashboard {
  private final Store db;
  private final com.sporttutor.ops.Privacy privacy;
  private final Campuses campuses;

  private final boolean simulation;

  public Dashboard(
      Store db,
      com.sporttutor.ops.Privacy privacy,
      Campuses campuses,
      org.springframework.core.env.Environment env) {
    this.simulation = env.matchesProfiles("local");
    this.db = db;
    this.privacy = privacy;
    this.campuses = campuses;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> view(Actor a) {
    var data = new LinkedHashMap<String, Object>();
    boolean admin = a.is("ADMIN"),
        student = a.is("STUDENT"),
        teacher = a.is("COACH"),
        site = a.is("CAMPUS"),
        finance = a.is("FINANCE");
    long uid = a.uid();
    data.put("simulation", simulation);
    if (a.root()) new com.sporttutor.ops.Policies(db).populate(data);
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
    data.put("campuses", campuses.list());
    if (site || admin || teacher)
      data.put(
          "shifts",
          db.rows(
              "select s.* from resource_shift s join resource_coach c on s.coach=c.id where"
                  + " ends>now()"
                  + (site ? " and c.campus=" + a.campus() : teacher ? " and c.id=" + uid : "")
                  + " order by s.starts limit 300"));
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
    if (student)
      data.put(
          "reviews",
          db.rows(
              "select p.name,b.score,b.review from booking_entry b join booking_slot s on"
                  + " b.slot=s.id join course_product p on p.id=s.product where b.published=1 order"
                  + " by b.id desc limit 60"));
    data.put(
        "notices",
        db.projection(
            """
select n.*,r.uid is not null seen from (
  (select id from ops_notice where recipient=0 order by id desc limit 50)
  union all
  (select id from ops_notice where recipient=? order by id desc limit 50)
) recent join ops_notice n on n.id=recent.id
left join ops_read_notice r on r.uid=? and r.notice=n.id
order by n.id desc limit 50
""",
            uid,
            uid));
    data.put(
        "tickets",
        db.rows(
            "select * from ops_ticket "
                + (admin ? "" : "where owner=" + uid)
                + " order by id desc limit 100"));
    data.put(
        "followups",
        db.rows(
            "select f.id,f.ticket,f.note,f.created_at from ops_followup f join ops_ticket t on"
                + " f.ticket=t.id "
                + (admin ? "" : "where t.owner=" + uid)
                + " order by f.id desc limit 200"));
    data.put(
        "coaches",
        db.rows(
            "select c.id,c.grade,c.specialty,c.campus,c.premium,c.active,a.name,c.buffer_minutes"
                + ((admin || finance) && a.can("payrollRead")
                    ? ",c.base,c.rate,c.commission,c.pay_mode,c.revision,c.strict_shift,c.qualified_until"
                    : "")
                + (a.root() ? ",c.credentials" : "")
                + " from resource_coach c join member_account a on c.id=a.id "
                + (site ? "where c.campus=" + a.campus() : "")));
    if (a.root())
      data.put(
          "accounts",
          db.rows(
              "select a.id,login,name,a.enabled,group_concat(if(granted=1,kind,null)) roles from"
                  + " member_account a join member_role r on r.uid=a.id where a.lifecycle='ACTIVE'"
                  + " group by a.id order by a.id desc limit 500"));
    if (!a.root() && admin && (a.can("child") || a.can("claim") || a.can("campaign")))
      data.put(
          "families",
          db.rows(
              "select a.id,a.name,'STUDENT' roles from member_account a join member_role r on"
                  + " a.id=r.uid where r.kind='STUDENT' and a.enabled=1 and r.granted=1 order by"
                  + " a.id desc limit 500"));
    if (!finance && a.can("scheduleRead")) {
      data.put(
          "venues",
          db.rows("select * from resource_venue" + (site ? " where campus=" + a.campus() : "")));
      data.put(
          "products",
          db.rows(
              "select * from course_product "
                  + (admin ? "" : "where active=1")
                  + " order by id desc"));
      String visibility =
          admin
              ? ""
              : site
                  ? " and s.campus=" + a.campus()
                  : teacher
                      ? " and s.coach=" + uid
                      : " and (s.request_id is null or p.kind='GROUP' or c.parent=" + uid + ")";
      var slots =
          db.rows(
              """
select s.id,s.product,s.series_id,s.coach,s.campus,s.venue,s.starts,s.ends,s.capacity,s.minimum,s.deadline,s.request_id,
"""
                  + (student
                      ? "if(c.parent=" + uid + ",s.place,if(s.place is null,null,'自备场地 · 报名后查看'))"
                      : "s.place")
                  + """
 place,s.status,p.name,p.kind,p.duration,p.sport,p.price,a.name teacher,v.name venue_name,coalesce(v.fee,0) fee,
t.premium,(select count(*) from booking_entry b where b.slot=s.id and b.state not in ('LEAVE','CANCEL','MOVED')) occupied
from booking_slot s join course_product p on p.id=s.product join resource_coach t on t.id=s.coach
join member_account a on a.id=t.id left join resource_venue v on v.id=s.venue
left join booking_request r on r.id=s.request_id left join member_child c on c.id=r.child
where s.status<>'VOID' and s.ends>date_sub(now(),interval 30 day)
"""
                  + visibility
                  + " order by starts limit 600");
      for (var row : slots) {
        var slot = new Fields(row);
        if (slot.ref("venue") == null
            && !slot.s("place").isBlank()
            && !slot.s("place").equals("自备场地 · 报名后查看"))
          row.put("place", privacy.open("place", slot.id(), slot.s("place")));
      }
      data.put("slots", slots);
      String scope =
          admin
              ? ""
              : student
                  ? " where c.parent=" + uid
                  : teacher
                      ? " where s.coach="
                          + uid
                          + " and b.state in ('BOOKED','PRESENT','DONE','ABSENT','LEAVE')"
                      : " where s.campus=" + a.campus();
      var entries =
          db.rows(
              "select"
                  + " b.id,b.slot,b.child,b.state,b.makeup,b.order_id,b.score,b.review,b.published,b.feedback,s.starts,s.ends,s.coach,s.venue,s.product,c.name"
                  + " student,p.name,p.kind,a.name teacher,coalesce(v.name,s.place) location from"
                  + " booking_entry b join booking_slot s on s.id=b.slot join member_child c on"
                  + " c.id=b.child join course_product p on p.id=s.product join member_account a on"
                  + " a.id=s.coach left join resource_venue v on v.id=s.venue"
                  + scope
                  + " order by s.starts desc limit 500");
      for (var row : entries) {
        var entry = new Fields(row);
        if (entry.ref("venue") == null)
          row.put("location", privacy.open("place", entry.id("slot"), entry.s("location")));
      }
      data.put("entries", entries);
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
      if (a.can("teachingRead")) {
        data.put(
            "standards",
            db.rows("select * from teaching_standard order by season desc,id desc limit 500"));
        data.put(
            "assignments",
            db.rows(
                """
select t.*,c.name student,r.body answer,r.created_at submitted_at from teaching_assignment t
join member_child c on c.id=t.child left join teaching_record r on t.submission=r.id
"""
                    + scope
                    + (teacher ? " and t.teacher=" + uid : "")
                    + " order by t.id desc limit 300"));
        data.put(
            "records",
            db.rows(
                "select"
                    + " t.id,t.child,t.kind,t.author,t.title,t.body,t.result,t.unit,t.standard_id,t.points,t.created_at,(photo"
                    + " is not null"
                    + (student
                        ? " and (c.parent="
                            + uid
                            + " or exists(select 1 from member_guardian g where g.child=c.id and"
                            + " g.guardian="
                            + uid
                            + " and g.allow_media=1 and "
                            + com.sporttutor.ops.Privacy.VISIBLE
                            + "))"
                        : a.can("photoRead") ? "" : " and false")
                    + ") has_photo,c.name student,a.name writer from teaching_record t"
                    + " join member_child c on c.id=t.child join member_account a on a.id=t.author"
                    + (student
                        ? scope
                            + " or exists(select 1 from member_guardian g where g.child=c.id and"
                            + " g.guardian="
                            + uid
                            + " and "
                            + com.sporttutor.ops.Privacy.VISIBLE
                            + ")"
                        : scope)
                    + " order by t.id desc limit 300"));
      }
    }
    if (student)
      data.put(
          "watches",
          db.rows(
              "select w.*,p.name,c.name student,s.starts from booking_watch w join booking_slot s"
                  + " on s.id=w.slot join course_product p on p.id=s.product join member_child c on"
                  + " c.id=w.child where w.owner=? order by w.id desc limit 100",
              uid));
    if (admin || site || teacher)
      data.put(
          "blocks",
          db.rows(
              "select * from resource_block where active=1 and ends>now()"
                  + (site
                      ? " and campus=" + a.campus()
                      : teacher ? " and kind='COACH' and resource_id=" + uid : "")
                  + " order by starts limit 200"));
    if (student || admin) {
      data.put(
          "extensions",
          db.rows(
              "select * from trade_extension "
                  + (student ? " where owner=" + uid : "")
                  + " order by id desc limit 300"));
      data.put(
          "offers",
          db.rows(
              "select o.*,p.name title from marketing_offer o join course_product p on"
                  + " p.id=o.product "
                  + (admin
                      ? ""
                      : "where o.active=1 and p.active=1 and o.price<p.price and o.starts<=now()"
                          + " and o.ends>now() and o.remaining>0")
                  + " order by o.id desc limit 300"));
      data.put(
          "requests",
          db.rows(
              "select r.*,c.name student from booking_request r join member_child c on c.id=r.child"
                  + (admin ? "" : " where c.parent=" + uid)
                  + " order by r.id desc limit 200"));
      data.put(
          "campaigns",
          db.rows(
              "select * from marketing_campaign "
                  + (admin
                      ? ""
                      : "where mode='MANUAL' and active=1 and (begins is null or begins<=now()) and"
                          + " expires>now() and (target is null or target="
                          + uid
                          + ")")
                  + " order by id desc"));
      data.put(
          "coupons",
          db.rows(
              "select"
                  + " c.id,c.state,c.owner,c.campaign,g.discount,g.expires,g.name,g.percent,g.threshold,g.product,g.campus"
                  + " from marketing_coupon c join marketing_campaign g on g.id=c.campaign"
                  + (admin ? "" : " where c.owner=" + uid)
                  + " order by c.id desc limit 300"));
      data.put(
          "passes",
          db.projection(
              "select p.*,o.title,o.total,c.name student,units-used-frozen-returned-reserved"
                  + " available from trade_pass p join trade_order o on o.id=p.origin join"
                  + " member_child c on c.id=p.child"
                  + (admin ? "" : " where c.parent=" + uid)
                  + " order by p.id desc limit 300"));
    }
    if ((student || admin || finance) && a.can("tradeRead")) {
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
    if ((admin || finance || teacher) && (a.can("payrollRead") || a.can("financeRead"))) {
      String scope =
          teacher
              ? " where coach=" + uid
              : !a.can("financeRead")
                  ? " where coach is not null"
                  : !a.can("payrollRead") ? " where coach is null" : "";
      data.put(
          "lines", db.rows("select * from finance_line" + scope + " order by id desc limit 500"));
      data.put(
          "bills",
          db.rows(
              "select * from finance_bill"
                  + (teacher ? scope : "")
                  + " order by id desc limit 300"));
    }
    if ((admin || finance) && a.can("financeRead")) {
      data.put(
          "totals",
          db.one(
                  "select coalesce((select sum(amount) from trade_cash),0) net,coalesce((select"
                      + " sum(amount) from finance_line where coach is null),0) costs,(select"
                      + " count(*) from trade_refund where state in ('REQUEST','VERIFY','PAYOUT'))"
                      + " pending")
              .values());
      data.put(
          "months",
          db.rows(
              "select date_format(created_at,'%Y-%m') period,sum(if(amount>0,amount,0))"
                  + " received,sum(if(amount<0,-amount,0)) returned,sum(amount) net from trade_cash"
                  + " group by period order by period desc limit 36"));
      data.put("cash", db.rows("select * from trade_cash order by id desc limit 500"));
      data.put(
          "reconciliation",
          db.rows(
              "select o.code,o.total-o.refunded expected,sum(c.amount) actual from trade_order o"
                  + " left join trade_cash c on o.id=c.order_id where o.state in"
                  + " ('PAID','REFUNDED','REFUNDING','PARTIAL') group by o.id having actual is null"
                  + " or expected<>actual"));
    }
    if ((admin || finance) && a.can("payrollRead"))
      data.put("rates", db.rows("select * from finance_rate order by id desc limit 100"));
    if ((admin || finance) && a.can("financeRead")) {
      data.put(
          "earned",
          db.rows(
              """
select date_format(b.fulfilled_at,'%Y-%m') period,s.campus,count(*) fulfilled,
sum(b.value_served) served,sum(if(b.state='ABSENT',b.value_served,0)) absence
from booking_entry b join booking_slot s on s.id=b.slot where b.fulfilled_at is not null group by period,s.campus order by period desc limit 200
"""));
      data.put(
          "liability",
          db.one(
                  """
select coalesce(sum(p.units-p.used-p.returned-p.frozen-p.reserved),0) available,coalesce(sum(p.frozen),0) frozen,coalesce(sum(p.reserved),0) reserved,
coalesce(sum(round(o.total*(p.units-p.used)/p.units,2)-o.refunded),0) outstanding from trade_pass p join trade_order o on o.id=p.origin
""")
              .values());
      data.put(
          "channels",
          db.rows(
              "select m.*,o.title,o.total from trade_mock_channel m join trade_order o on"
                  + " m.order_id=o.id order by (m.state in ('CAPTURED','EXCEPTION')) desc,m.id desc"
                  + " limit 300"));
      data.put("receipts", db.rows("select * from trade_review_log order by id desc limit 200"));
      data.put(
          "differences",
          db.rows(
              "select m.reference_id,m.amount,c.amount actual from trade_mock_channel m left join"
                  + " trade_cash c on m.reference_id=c.reference_id and c.channel='MOCK' where"
                  + " m.state='EXCEPTION' or (m.state='POSTED' and (c.id is null or"
                  + " c.amount<>m.amount or c.order_id<>m.order_id)) limit 200"));
    }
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
                    case "me", "campuses", "notices", "coaches", "permissions", "simulation" ->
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
