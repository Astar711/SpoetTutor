package com.sporttutor.teaching.internal;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class TrainingService {
  private final Store db;
  private final TeachingAccess access;

  public TrainingService(Store db, TeachingAccess access) {
    this.db = db;
    this.access = access;
  }

  public long assign(Actor actor, Fields input) {
    actor.require("ADMIN", "COACH");
    var due = input.time("due");
    valid(due.isAfter(LocalDateTime.now()), "截止时间应在未来");
    var slot = input.ref("slot");
    if (slot == null) return create(actor, actor.uid(), input.id("child"), input, due);
    valid(input.ref("child") == null, "请指定单个学员或整班");
    var lesson = db.one("select coach from booking_slot where id=? for update", slot);
    long teacher = lesson.id("coach");
    allow(actor.is("ADMIN") || actor.uid() == teacher);
    var students = db.rows("""
        select child from booking_entry where slot=? and state in ('BOOKED','PRESENT','DONE')
        order by child,id for update
        """, slot);
    check(!students.isEmpty(), "没有符合条件的学员");
    for (var row : students) create(actor, teacher, new Fields(row).id("child"), input, due);
    return db.add("insert into teaching_batch(slot,author,action,affected) values(?,?,'assign',?)",
        slot, actor.uid(), students.size());
  }

  private long create(Actor actor, long teacher, long child, Fields input, LocalDateTime due) {
    long parent = access.writer(actor, child);
    long id = db.add("""
        insert into teaching_assignment(child,teacher,slot,title,details,due) values(?,?,?,?,?,?)
        """, child, teacher, input.ref("slot"), input.text("title", 80), input.text("details", 480), due);
    db.notifyUser(parent, "收到课后任务，请在任务页查看");
    return id;
  }

  public long submit(Actor actor, Fields input) {
    actor.require("STUDENT");
    var task = lock(input.id());
    db.child(actor, task.id("child"));
    // Late submissions are allowed. Only the owner can change OPEN to SUBMITTED.
    check(task.s("state").equals("OPEN"), "已提交");
    long id = db.add("""
        insert into teaching_record(child,author,kind,title,body) values(?,?,'TRAIN',?,?)
        """, task.id("child"), actor.uid(), task.s("title"), input.text("body", 480));
    check(db.run("""
        update teaching_assignment set state='SUBMITTED',submission=? where id=? and state='OPEN'
        """, id, task.id()) == 1, "已提交");
    db.notifyUser(task.id("teacher"), "课后任务已提交，请点评");
    return id;
  }

  public long comment(Actor actor, Fields input) {
    actor.require("ADMIN", "COACH");
    var task = lock(input.id());
    allow(actor.is("ADMIN") || actor.uid() == task.id("teacher"));
    long parent = access.writer(actor, task.id("child"));
    check(db.run("""
        update teaching_assignment set feedback=?,state='REVIEWED'
        where id=? and state='SUBMITTED' and submission is not null
        """, input.text("feedback", 440), task.id()) == 1, "任务状态已变化");
    db.notifyUser(parent, "教练已点评课后任务");
    return task.id();
  }

  private Fields lock(long id) {
    return db.one("select id,teacher,child,title,state from teaching_assignment where id=? for update", id);
  }
}
