package com.sporttutor.booking;

import com.sporttutor.booking.internal.EntryChanges;
import com.sporttutor.booking.internal.LessonFeedback;
import com.sporttutor.booking.internal.PlanningService;
import com.sporttutor.booking.internal.SlotRescheduler;
import com.sporttutor.booking.internal.Waitlist;

import com.sporttutor.booking.api.BookingCommands;
import com.sporttutor.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Routes legacy and typed booking commands inside the common command transaction. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Schedule implements BookingCommands {
  private final PlanningService planning;
  private final SlotRescheduler rescheduler;
  private final EntryChanges changes;
  private final Waitlist waiting;
  private final LessonFeedback feedback;

  public Schedule(PlanningService planning, SlotRescheduler rescheduler, EntryChanges changes,
      Waitlist waiting, LessonFeedback feedback) {
    this.rescheduler = rescheduler;
    this.feedback = feedback;
    this.planning = planning;
    this.changes = changes;
    this.waiting = waiting;
  }

  @Override
  public long apply(Actor actor, String op, Fields input) {
    actor.demand(op);
    return switch (op) {
      case "request", "withdraw", "review", "publish", "hide" -> feedback.apply(actor, op, input);
      case "schedule" -> planning.schedule(actor, input);
      case "shift" -> planning.shifts(actor, input);
      case "block", "unblock" -> planning.block(actor, input, op.equals("unblock"));
      case "stopSlot" -> planning.stop(actor, input);
      case "reschedule" -> rescheduler.reschedule(actor, input);
      case "substitute" -> planning.substitute(actor, input);
      case "watch", "unwatch" -> waiting.watch(actor, input, op.equals("unwatch"));
      case "move", "makeup", "leave", "cancelMakeup" -> changes.change(actor, input, op);
      default -> throw new Fault(400, "未知预约操作");
    };
  }
}
