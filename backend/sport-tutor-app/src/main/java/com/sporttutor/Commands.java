package com.sporttutor;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.api.BookingCommands;
import com.sporttutor.core.*;
import com.sporttutor.member.api.FamilyProfiles;
import com.sporttutor.member.api.StaffAdministration;
import com.sporttutor.trade.api.Promotions;
import com.sporttutor.trade.api.CourseCatalog;
import com.sporttutor.ops.Operations;
import com.sporttutor.ops.Monitor;
import com.sporttutor.teaching.api.TeachingCommands;
import com.sporttutor.finance.api.FinanceCommands;
import com.sporttutor.trade.api.TradeFacade;
import com.sporttutor.trade.api.PassExtensions;
import org.springframework.stereotype.Service;

@Service
public class Commands {
  private final CourseCatalog courses;
  private final Promotions promotions;
  private final StaffAdministration staff;
  private final FamilyProfiles families;
  private final Monitor monitor;
  private final com.sporttutor.member.api.RosterImport roster;
  private final TradeFacade trade;
  private final PassExtensions extensions;
  private final CommandExecutor executor;
  private final Operations operations;
  private final com.sporttutor.ops.Closure closure;
  private final com.sporttutor.resource.api.ResourceCommands resources;
  private final BookingCommands booking;
  private final TeachingCommands teaching;
  private final FinanceCommands finance;
  private final org.springframework.context.ApplicationEventPublisher events;

  public Commands(
      Monitor monitor,
      FamilyProfiles families,
      StaffAdministration staff,
      Promotions promotions,
      CourseCatalog courses,
      com.sporttutor.member.api.RosterImport roster,
      TradeFacade trade,
      PassExtensions extensions,
      CommandExecutor executor,
      Operations operations,
      com.sporttutor.ops.Closure closure,
      com.sporttutor.resource.api.ResourceCommands resources,
      BookingCommands booking,
      TeachingCommands teaching,
      FinanceCommands finance,
      org.springframework.context.ApplicationEventPublisher events) {
    this.events = events;
    this.monitor = monitor;
    this.families = families;
    this.staff = staff;
    this.promotions = promotions;
    this.courses = courses;
    this.roster = roster;
    this.trade = trade;
    this.extensions = extensions;
    this.executor = executor;
    this.operations = operations;
    this.closure = closure;
    this.resources = resources;
    this.booking = booking;
    this.teaching = teaching;
    this.finance = finance;
  }

  public String execute(Actor a, String op, Fields f, String nonce) {
    return executor.execute(a, op, f, nonce, () -> {
      long id = apply(a, op, f);
      if (op.equals("product") || op.equals("price")
          || (op.equals("toggle") && f.s("target").equals("product")))
        events.publishEvent(new com.sporttutor.ops.PublicCatalog.Changed());
      return id;
    });
  }

  private long apply(Actor a, String op, Fields f) {
    switch (op) {
      case "venue", "campus", "qualification", "rates":
        return resources.apply(a, op, f);
      case "toggle":
        return f.choice("target", "product", "coach", "venue").equals("product")
            ? courses.apply(a, op, f) : resources.apply(a, op, f);
      case "withdrawClosure", "reviewClosure":
        return closure.finish(a, f, op.equals("withdrawClosure"));
      case "threshold", "acknowledge":
        return monitor.update(a, f, op.equals("threshold"));
      case "offer", "pauseOffer", "claim", "campaign", "pauseCampaign":
        return promotions.apply(a, op, f);
      case "extend", "extendDecision":
        return extensions.apply(a, f, op.equals("extendDecision"));
      case "account":
        long uid = staff.apply(a, op, f);
        if (f.s("role").equals("COACH")) resources.onboard(a, uid, f.id("campus"), f);
        return uid;
      case "policy", "authorize", "accountState", "revoke":
        return staff.apply(a, op, f);
      case "child", "editChild", "invite", "acceptInvite", "unbind", "mediaConsent":
        return families.apply(a, op, f);
      case "importRoster":
        return roster.apply(a, f);
      case "price", "product":
        return courses.apply(a, op, f);
      case "request", "withdraw", "review", "hide", "publish",
          "schedule", "shift", "substitute", "watch", "unwatch", "block", "unblock",
          "reschedule", "move", "leave", "makeup", "cancelMakeup":
        return booking.apply(a, op, f);
      case "order", "simulate", "settle", "pay", "offline", "approveOffline", "rejectOffline",
          "clearReceipt", "cancel", "refund", "decide", "payout", "verifyRefund", "withdrawRefund":
        return trade.apply(a, op, f);
      case "checkin", "finish", "absent", "standard", "assign", "submitTask", "commentTask",
          "checkinAll", "finishAll", "record", "deletePhoto":
        return teaching.apply(a, op, f);
      case "seen", "announce", "ticket", "reply", "assignTicket",
          "closeTicket", "retryJob", "retryEvent":
        return operations.apply(a, op, f);
      case "reverseExpense", "expense", "adjust", "bill", "confirmBill", "payBill":
        return finance.apply(a, op, f);
      default:
        throw new Fault(400, "操作不存在");
    }
  }
}
