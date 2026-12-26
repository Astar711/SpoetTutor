package com.sporttutor;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.booking.api.BookingCommands;
import com.sporttutor.core.*;
import com.sporttutor.member.api.StaffAdministration;
import com.sporttutor.trade.api.Promotions;
import com.sporttutor.trade.api.CourseCatalog;
import com.sporttutor.ops.Operations;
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
  private final Store db;
  private final com.sporttutor.ops.Privacy privacy;
  private final com.sporttutor.ops.RosterImport roster;
  private final TradeFacade trade;
  private final PassExtensions extensions;
  private final CommandExecutor executor;
  private final Operations operations;
  private final com.sporttutor.resource.api.ResourceCommands resources;
  private final com.sporttutor.ops.Relationships relationships;
  private final BookingCommands booking;
  private final TeachingCommands teaching;
  private final FinanceCommands finance;
  private final org.springframework.context.ApplicationEventPublisher events;

  public Commands(
      Store db,
      StaffAdministration staff,
      Promotions promotions,
      CourseCatalog courses,
      com.sporttutor.ops.Privacy privacy,
      com.sporttutor.ops.RosterImport roster,
      TradeFacade trade,
      PassExtensions extensions,
      CommandExecutor executor,
      Operations operations,
      com.sporttutor.resource.api.ResourceCommands resources,
      com.sporttutor.ops.Relationships relationships,
      BookingCommands booking,
      TeachingCommands teaching,
      FinanceCommands finance,
      org.springframework.context.ApplicationEventPublisher events) {
    this.events = events;
    this.db = db;
    this.staff = staff;
    this.promotions = promotions;
    this.courses = courses;
    this.privacy = privacy;
    this.roster = roster;
    this.trade = trade;
    this.extensions = extensions;
    this.executor = executor;
    this.operations = operations;
    this.resources = resources;
    this.relationships = relationships;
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
        return com.sporttutor.ops.Closure.finish(db, extensions, a, f, op.equals("withdrawClosure"));
      case "threshold", "acknowledge":
        return com.sporttutor.ops.Monitor.update(db, a, f, op.equals("threshold"));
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
      case "mediaConsent":
        return privacy.mediaConsent(a, f);
      case "invite", "acceptInvite", "unbind", "editChild":
        return relationships.apply(a, op, f);
      case "importRoster":
        return roster.apply(a, f);
      case "child":
        {
          a.require("STUDENT", "ADMIN");
          long parent = a.is("ADMIN") ? f.id("parent") : a.uid();
          db.one(
              "select uid from member_role r join member_account m on m.id=r.uid where"
                  + " kind='STUDENT' and granted=1 and lifecycle='ACTIVE' and uid=? for share",
              parent);
          long id =
              db.add(
                  "insert into member_child(parent,name,goal,age,protected_data) values(?,?,?,?,1)",
                  parent,
                  f.text("name", 36),
                  f.text("goal", 150),
                  f.range("age", 3, 100));
          privacy.save(id, f);
          return id;
        }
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
      case "price", "product":
        return courses.apply(a, op, f);
      case "schedule", "shift", "substitute", "watch", "unwatch", "block", "unblock",
          "reschedule", "move", "leave", "makeup", "cancelMakeup":
        return booking.apply(a, op, f);
      case "order", "simulate", "settle", "pay", "offline", "approveOffline", "rejectOffline",
          "clearReceipt", "cancel", "refund", "decide", "payout", "verifyRefund", "withdrawRefund":
        return trade.apply(a, op, f);
      case "checkin", "finish", "absent", "standard", "assign", "submitTask", "commentTask",
          "checkinAll", "finishAll", "record", "deletePhoto":
        return teaching.apply(a, op, f);
      case "review", "hide", "publish", "seen", "announce", "ticket", "reply", "assignTicket",
          "closeTicket", "retryJob", "retryEvent":
        return operations.apply(a, op, f);
      case "reverseExpense", "expense", "adjust", "bill", "confirmBill", "payBill":
        return finance.apply(a, op, f);
      default:
        throw new Fault(400, "操作不存在");
    }
  }
}
