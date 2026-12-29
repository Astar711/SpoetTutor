package com.sporttutor.teaching;

import com.sporttutor.core.*;
import com.sporttutor.teaching.api.TeachingCommands;
import com.sporttutor.teaching.api.TeachingMedia;
import com.sporttutor.teaching.internal.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Teaching implements TeachingCommands {
  private final AttendanceService attendance;
  private final TrainingService training;
  private final GrowthService growth;
  private final TeachingMedia media;

  public Teaching(AttendanceService attendance, TrainingService training, GrowthService growth,
      TeachingMedia media) {
    this.media = media;
    this.attendance = attendance;
    this.training = training;
    this.growth = growth;
  }

  @Override
  public long apply(Actor actor, String operation, Fields input) {
    actor.demand(operation);
    return switch (operation) {
      case "correctAttendance" -> attendance.correct(actor, input);
      case "checkin", "finish", "absent", "checkinAll", "finishAll" ->
          attendance.apply(actor, operation, input);
      case "assign" -> training.assign(actor, input);
      case "submitTask" -> training.submit(actor, input);
      case "commentTask" -> training.comment(actor, input);
      case "standard" -> growth.standard(actor, input);
      case "record" -> growth.record(actor, input);
      case "deletePhoto" -> media.delete(actor, input.id());
      default -> throw new Fault(400, "未知教学操作");
    };
  }
}
