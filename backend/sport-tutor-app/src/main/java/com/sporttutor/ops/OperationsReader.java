package com.sporttutor.ops;

import com.sporttutor.core.*;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class OperationsReader {
  private final Store db;
  private static final String OUTBOX = """
      select id,attempts,retry_at,last_error,created_at,revision,
        (attempts>0 and lease is null) retryable from ops_event where sent=0
      """;
  private static final String INCIDENTS = """
      select id,job,ref_id,attempts,retry_at,last_error,attempts revision
      from ops_incident where 1=1
      """;

  public OperationsReader(Store db) {
    this.db = db;
  }

  private String audit(Actor actor) {
    return "select id,uid,kind,action,ref_id,trace,created_at" + (actor.root() ? ",reason" : "")
        + " from ops_audit where 1=1";
  }

  private String alerts(Actor actor) {
    return "select a.id,a.metric,a.observed,a.threshold_value,a.state,a.opened_at,a.resolved_at,"
        + "a.acknowledged_at,a.acknowledged_by,s.title" + (actor.root() ? ",a.note" : "")
        + " from ops_alert a join ops_signal s on s.metric=a.metric where 1=1";
  }

  public DirectoryFilter.Page page(Actor actor, String view, DirectoryFilter filter) {
    actor.require("ADMIN");
    actor.demand(view.equals("audit") ? "auditRead" : "monitorRead");
    return switch (view) {
      case "audit" -> filter.read(db, audit(actor), "id",
          "concat_ws(' ',id,uid,kind,action,ref_id,trace)");
      case "alerts" -> filter.read(db, alerts(actor), "a.id",
          "concat_ws(' ',a.id,a.metric,a.state,s.title)");
      case "outbox" -> filter.read(db, OUTBOX, "id", "concat_ws(' ',id,last_error)");
      case "incidents" -> filter.read(db, INCIDENTS, "id",
          "concat_ws(' ',id,job,ref_id,last_error)");
      default -> throw new Fault(400, "未知运维列表");
    };
  }

  public void signals(Actor a, Map<String, Object> data) {
    a.require("ADMIN");
    a.demand("monitorRead");
    data.put("signals", db.rows("select * from ops_signal order by metric"));
  }

  public void legacy(Actor a, Map<String, Object> data) {
    a.require("ADMIN");
    if (a.can("monitorRead")) {
      signals(a, data);
      data.put("alerts", db.rows(alerts(a) + " order by (a.state='RESOLVED'),a.id desc limit 100"));
      data.put("outbox", db.rows(OUTBOX + " order by attempts desc,id limit 100"));
      data.put("incidents", db.rows(INCIDENTS + " order by attempts desc,id limit 100"));
    }
    if (a.can("auditRead")) data.put("audit", db.rows(audit(a) + " order by id desc limit 120"));
  }
}
