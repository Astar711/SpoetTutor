package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.member.api.FamilyProfiles;
import com.sporttutor.member.api.StaffAdministration;
import com.sporttutor.ops.SupportReader;
import com.sporttutor.ops.OperationsReader;
import com.sporttutor.resource.api.ResourceDirectory;
import com.sporttutor.trade.api.CourseCatalog;
import com.sporttutor.trade.api.Promotions;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Page context only. Board rows come from the corresponding paged API. */
@RestController
@RequestMapping("/api/v1/workspace")
public class Workspace {
  enum Section {
    SESSION, ENROLLMENT, SCHEDULE, RESOURCES, REQUESTS, STATISTICS, HOUSEHOLD,
    ROSTER, PRIVACY, TEACHING, ACCOUNT, COACHES, POLICIES, CLOSURES, REVIEWS,
    OFFERS, SUPPORT, PAYROLL, FINANCE, MONITOR
  }

  private final WorkspaceQueries queries;
  private final StaffAdministration staff;
  private final FamilyProfiles families;
  private final ResourceDirectory resources;
  private final CourseCatalog courses;
  private final Promotions promotions;
  private final SupportReader support;
  private final OperationsReader operations;

  Workspace(WorkspaceQueries queries, StaffAdministration staff, FamilyProfiles families,
      ResourceDirectory resources, CourseCatalog courses, Promotions promotions, SupportReader support,
      OperationsReader operations) {
    this.queries = queries;
    this.staff = staff;
    this.families = families;
    this.resources = resources;
    this.courses = courses;
    this.promotions = promotions;
    this.support = support;
    this.operations = operations;
  }

  @GetMapping("/{list}")
  @Transactional(readOnly = true)
  public DirectoryFilter.Page page(@AuthenticationPrincipal Actor actor, @PathVariable String list,
      @RequestParam(required=false) Long cursor, @RequestParam(defaultValue="20") int limit,
      @RequestParam(required=false) String q) {
    var filter = new DirectoryFilter(cursor, limit, q);
    return switch (list) {
      case "roster" -> families.roster(actor, filter);
      case "parents" -> staff.parentPage(actor, filter);
      case "requests" -> queries.requests(actor, filter);
      case "closures", "pending" -> queries.closures(actor, filter, list.equals("pending"));
      default -> throw new Fault(400, "未知列表");
    };
  }

  @GetMapping
  @Transactional(readOnly = true)
  public Map<String, Object> context(@AuthenticationPrincipal Actor a,
      @RequestParam(defaultValue = "SESSION") String section,
      @RequestParam(defaultValue = "false") boolean paged) {
    Section selected;
    try {
      selected = Section.valueOf(section);
    } catch (IllegalArgumentException e) {
      throw new Fault(400, "未知工作区");
    }
    var data = queries.session(a);
    switch (selected) {
      case SESSION -> { }
      case ENROLLMENT -> {
        a.require("STUDENT");
        if (paged) {
          a.demand("scheduleRead");
          data.put("campuses", resources.campusChoices(a));
        } else schedule(a, data);
        data.put("children", families.children(a));
        data.putAll(promotions.snapshot(a, false));
      }
      case SCHEDULE -> {
        a.require("ADMIN", "CAMPUS");
        schedule(a, data);
      }
      case REQUESTS -> {
        a.require("ADMIN", "STUDENT");
        a.demand("scheduleRead");
        if (!paged) queries.requests(a, data);
        if (a.is("STUDENT")) data.put("children", families.children(a));
        else if (!paged) schedule(a, data);
      }
      case RESOURCES -> {
        a.require("ADMIN", "COACH", "CAMPUS", "STUDENT");
        a.demand("scheduleRead");
        data.putAll(resources.snapshot(a, false));
      }
      case STATISTICS -> {
        queries.utilization(a, data);
        data.putAll(resources.snapshot(a, false));
      }
      case HOUSEHOLD -> {
        a.require("STUDENT");
        data.putAll(families.snapshot(a));
      }
      case ROSTER -> {
        a.require("ADMIN", "COACH");
        a.demand("rosterRead");
        if (paged) break;
        data.putAll(families.snapshot(a));
        if (a.can("child")) data.putAll(staff.parents(a));
      }
      case PRIVACY -> {
        a.require("STUDENT");
        data.put("childCount", families.childCount(a));
      }
      case TEACHING -> {
        a.require("ADMIN", "COACH", "STUDENT");
        a.demand("teachingRead");
        if (a.can("rosterRead")) data.put("children", families.children(a));
      }
      case ACCOUNT, COACHES -> {
        if (selected == Section.ACCOUNT) Fault.allow(a.root());
        else {
          a.require("ADMIN");
          a.demand("payrollRead");
        }
        if (a.root()) data.putAll(staff.choices(a));
        data.putAll(resources.snapshot(a, false));
      }
      case POLICIES -> {
        Fault.allow(a.root());
        data.putAll(staff.policies(a));
      }
      case CLOSURES -> {
        Fault.allow(a.root());
        if (!paged) queries.closures(a, data);
      }
      case REVIEWS -> {
        a.require("STUDENT");
        data.putAll(support.snapshot(a, false));
      }
      case OFFERS -> {
        a.require("ADMIN", "STUDENT");
        a.demand("marketingRead");
        if (a.is("ADMIN")) {
          if (a.can("claim") || a.can("campaign")) data.putAll(staff.parents(a));
          if (a.can("scheduleRead")) data.put("products", courses.snapshot(a));
        }
        data.putAll(resources.snapshot(a, false));
      }
      case SUPPORT -> {
        if (a.is("ADMIN")) {
          a.demand("opsRead");
          data.putAll(staff.assignees(a));
        }
      }
      case PAYROLL, FINANCE -> {
        if (selected == Section.PAYROLL) {
          a.require("ADMIN", "FINANCE", "COACH");
          a.demand("payrollRead");
        } else {
          a.require("ADMIN", "FINANCE");
          a.demand("financeRead");
        }
        data.putAll(resources.snapshot(a, false));
      }
      case MONITOR -> {
        operations.signals(a, data);
        queries.keys(a, data);
      }
    }
    return data;
  }

  private void schedule(Actor a, Map<String, Object> data) {
    a.demand("scheduleRead");
    data.putAll(resources.snapshot(a, false));
    data.put("products", courses.snapshot(a));
  }
}
