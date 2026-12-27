package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.member.api.FamilyProfiles;
import com.sporttutor.ops.SupportReader;
import com.sporttutor.ops.OperationsReader;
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
  private final OperationsReader operations;
  private final FamilyProfiles families;
  private final Store db;
  private final BookingQueries booking;
  private final PassQueries passes;
  private final FinanceQueries accounts;
  private final TeachingQueries teaching;
  private final WorkspaceQueries queries;
  private final ResourceDirectory resources;



  public Dashboard(
      Store db,
      FamilyProfiles families,
      SupportReader support,
      OperationsReader operations,
      StaffAdministration staff,
      Promotions promotions,
      CourseCatalog courses,
      BookingQueries booking,
      PassQueries passes,
      FinanceQueries accounts,
      TeachingQueries teaching,
      WorkspaceQueries queries,
      ResourceDirectory resources) {

    this.db = db;
    this.families = families;
    this.support = support;
    this.operations = operations;
    this.staff = staff;
    this.promotions = promotions;
    this.courses = courses;
    this.booking = booking;
    this.passes = passes;
    this.accounts = accounts;
    this.teaching = teaching;
    this.queries = queries;
    this.resources = resources;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> view(Actor a, boolean includeTrade, boolean includeBooking, boolean includePasses, boolean includeTeaching, boolean includeFinance, boolean includeResources, boolean includeMarketing, boolean includeSupport) {
    var data = queries.session(a);
    boolean admin = a.is("ADMIN"),
        student = a.is("STUDENT"),
        teacher = a.is("COACH"),
        site = a.is("CAMPUS"),
        finance = a.is("FINANCE");
    long uid = a.uid();
    data.putAll(staff.snapshot(a));
    if (a.root()) {
      queries.closures(a, data);
      queries.keys(a, data);
    }
    data.putAll(resources.snapshot(a, includeResources));
    data.putAll(families.snapshot(a));
    data.putAll(support.snapshot(a, includeSupport));
    if (!finance && a.can("scheduleRead")) {
      data.put("products", courses.snapshot(a));
      if (includeBooking) data.putAll(booking.snapshot(a));
    }
    if ((admin || site) && a.can("scheduleRead")) queries.utilization(a, data);
    if ((admin || teacher || student) && (a.can("rosterRead") || a.can("teachingRead"))) {
      if (includeTeaching && a.can("teachingRead")) data.putAll(teaching.snapshot(a));
    }
    if (student || admin) {
      if (includePasses && a.can("tradeRead")) data.putAll(passes.snapshot(a));
      if (a.can("marketingRead")) data.putAll(promotions.snapshot(a, includeMarketing));
      if (a.can("scheduleRead")) queries.requests(a, data);
    }
    if (includeTrade && (student || admin || finance) && a.can("tradeRead")) {
      String scope = student ? " where o.buyer=" + uid : "";
      data.put(
          "orders",
          db.projection(
              "select"
                  + " o.id,o.buyer,o.code,o.title,o.total,o.offer_id,o.early_discount,o.venue_fee,o.discount,o.refunded,o.state,o.expires,o.created_at,o.cancel_hours,c.name"
                  + " student,o.review_reason,coalesce((select if(t.state='REVIEW','EXCEPTION','REMOTE_WAIT')"
                  + " from trade_channel_task t where t.reference_id=concat('PAY-',o.id)"
                  + " and t.state in ('NEW','CHECK','REVIEW')), (select m.state from trade_mock_channel m where"
                  + " m.order_id=o.id order by m.id desc limit 1)) channel_state"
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
    if (admin) operations.legacy(a, data);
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
