package com.sporttutor.ops;

import com.sporttutor.core.Fields;
import com.sporttutor.core.Store;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Short, database-only jobs. A committed claim survives rollback of its business transaction. */
@Component
public class JobRunner {
  enum Job {
    PAYMENT("m.id", "trade_mock_channel m", "m.state='CAPTURED' and m.due<=now()", "m.due,m.id", 50),
    WATCH("w.slot", "booking_watch w join booking_slot s on s.id=w.slot",
        "((w.state='OFFER' and w.expires<=now()) or (w.state='WAIT' and s.starts<=now()))",
        "w.slot", 100),
    ORDER("o.id", "trade_order o", "o.state in ('PENDING','REVIEW') and o.expires<=now()",
        "o.expires,o.id", 100),
    GROUP("s.id", "booking_slot s", "s.status='OPEN' and s.deadline<=now()", "s.deadline,s.id", 50);

    final String candidates;
    final String eligible;

    Job(String id, String source, String due, String order, int batch) {
      String where = " from " + source + " where " + due
          + " and not exists(select 1 from ops_incident i where i.job=? and i.ref_id=" + id
          + " and (i.attempts>=6 or i.retry_at>now()))";
      candidates = "select " + (id.equals("w.slot") ? "distinct " : "") + id + " id" + where
          + " and not exists(select 1 from ops_job_claim c where c.job=? and c.ref_id=" + id
          + " and c.expires>now(3)) order by " + order + " limit " + batch;
      eligible = "select 1" + where + " and " + id + "=? limit 1";
    }
  }

  private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
  private final Store db;
  private final MeterRegistry registry;
  private final TransactionTemplate tx;

  JobRunner(Store db, MeterRegistry registry, PlatformTransactionManager manager) {
    this.db = db;
    this.registry = registry;
    tx = new TransactionTemplate(manager);
    tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  void scan(Job job, LongConsumer action) {
    try {
      for (var row : db.rows(job.candidates, job.name(), job.name())) {
        long id = new Fields(row).id();
        try {
          record(job, process(job, id, action));
        } catch (RuntimeException failure) {
          // A database failure may prevent recording an incident. Never count it as success.
          record(job, "storage_error");
          log.error("Job storage failure job={} row={} error={}", job, id, type(failure));
        }
      }
    } catch (RuntimeException failure) {
      record(job, "scan_error");
      log.error("Job scan failed job={} error={}", job, type(failure));
    }
  }

  private void record(Job job, String outcome) {
    registry.counter("sport.job.rows", "job", job.name(), "outcome", outcome).increment();
  }

  private String process(Job job, long id, LongConsumer action) {
    String key = job.name();
    String token = UUID.randomUUID().toString();
    // Autocommit here. Never take over an unexpired claim or trust an affected-row count.
    db.run("""
        insert into ops_job_claim(job,ref_id,token,expires) values(?,?,?,now(3)+interval 60 second)
        on duplicate key update token=if(expires<=now(3),?,token),
            expires=if(expires<=now(3),now(3)+interval 60 second,expires)
        """, key, id, token, token);
    try {
      return tx.execute(status -> {
        if (!owns(key, id, token)) return "skipped";
        // A different worker could have finished or backed off since the candidate scan.
        if (db.rows(job.eligible, key, id).isEmpty()) {
          release(key, id, token);
          return "skipped";
        }
        action.accept(id);
        db.run("delete from ops_incident where job=? and ref_id=?", key, id);
        release(key, id, token);
        return "success";
      });
    } catch (RuntimeException failure) {
      String reason = type(failure);
      return tx.execute(status -> {
        if (!owns(key, id, token)) return "skipped";
        db.run("""
            insert into ops_incident(job,ref_id,attempts,retry_at,last_error)
            values(?,?,1,now()+interval 15 second,?)
            on duplicate key update retry_at=timestampadd(second,least(3600,15*pow(2,least(8,attempts))),now()),
                attempts=attempts+1,last_error=?
            """, key, id, reason, reason);
        release(key, id, token);
        log.warn("Job failed job={} row={} error={}", key, id, reason);
        return "failed";
      });
    }
  }

  private boolean owns(String job, long id, String token) {
    return !db.rows("""
        select ref_id from ops_job_claim where job=? and ref_id=? and token=?
        and expires>now(3) for update
        """, job, id, token).isEmpty();
  }

  private void release(String job, long id, String token) {
    db.run("delete from ops_job_claim where job=? and ref_id=? and token=?", job, id, token);
  }

  private static String type(RuntimeException failure) {
    String name = failure.getClass().getSimpleName();
    return name.substring(0, Math.min(name.length(), 96));
  }

  @Scheduled(fixedDelay = 3600000)
  public void cleanAbandonedClaims() {
    // A candidate can disappear while a worker is down (e.g. an order paid manually).
    db.run("delete from ops_job_claim where expires<now()-interval 1 hour order by expires limit 200");
  }
}
