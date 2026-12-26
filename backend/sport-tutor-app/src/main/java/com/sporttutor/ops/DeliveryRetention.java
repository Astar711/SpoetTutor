package com.sporttutor.ops;

import com.sporttutor.core.*;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

@RestController
@RequestMapping("/api/v1/operations/retention")
public class DeliveryRetention {
  private final Store db;
  private final boolean enabled;
  private final int days;

  public DeliveryRetention(Store db, @Value("${sport.outbox.redact:false}") boolean enabled,
      @Value("${sport.outbox.retention-days:90}") int days) {
    if (days < 1 || days > 3650) throw new IllegalArgumentException("Invalid outbox retention days");
    this.db = db;
    this.enabled = enabled;
    this.days = days;
  }

  private static final String CANDIDATES = """
      select e.id from ops_event e join ops_notice n on n.id=e.id and n.recipient=e.recipient
      where e.sent=1 and e.redacted_at is null and e.delivered_at < timestampadd(day,?,now())
        and e.lease is null and binary n.body=binary e.body
      order by e.delivered_at,e.id limit 100
      """;

  @GetMapping
  @Transactional(readOnly = true, timeout = 5)
  public Map<String, Object> preview(@AuthenticationPrincipal Actor a) {
    Fault.allow(a.root());
    return Map.of("enabled", enabled, "days", days, "nextBatch", db.projection(CANDIDATES, -days).size());
  }

  @Scheduled(fixedDelayString = "${sport.outbox.retention-interval-ms:600000}", initialDelayString = "${sport.outbox.retention-delay-ms:60000}")
  @Transactional(timeout = 5)
  public void redact() {
    if (!enabled) return;
    var batch = db.projection(CANDIDATES + " for update skip locked", -days);
    if (batch.isEmpty()) return;
    var ids = batch.stream().map(r -> r.get("id")).toArray();
    var marks = String.join(",", java.util.Collections.nCopies(ids.length, "?"));
    int changed = db.run("update ops_event set body='',redacted_at=now(3),revision=revision+1 where id in ("
        + marks + ") and sent=1 and redacted_at is null", ids);
    db.run("insert into ops_audit(uid,kind,action,ref_id) values(0,'SYSTEM','redactDelivered',?)", changed);
  }
}
