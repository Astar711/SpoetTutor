package com.sporttutor;

import static com.sporttutor.core.Fault.*;
import com.sporttutor.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Shared atomic boundary for legacy and typed writes, including replays and audit. */
@Service
public class CommandExecutor {
  private final Store db;
  public CommandExecutor(Store db) {
    this.db = db;
  }

  // The idempotency signature must keep V16's canonical JSON encoding.
  private static final tools.jackson.databind.ObjectMapper SIGNATURE_JSON =
      new tools.jackson.databind.ObjectMapper();
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public String execute(Actor a, String op, Fields f, String nonce, java.util.function.LongSupplier action) {
    valid(nonce.matches("[a-zA-Z0-9_-]{12,64}") && op.matches("[a-zA-Z]{2,30}"), "请求标识无效");
    valid(
        f.values().size() <= 40
            && f.values().entrySet().stream()
                .allMatch(
                    e ->
                        e.getKey().length() <= 48
                            && (e.getValue() == null
                                || e.getValue() instanceof Boolean
                                || e.getValue() instanceof Number
                                || e.getValue() instanceof String text
                                    && text.length()
                                        <= (op.equals("importRoster") && e.getKey().equals("sheet")
                                            ? 16000
                                            : op.equals("policy") && e.getKey().equals("rights")
                                                ? 1600
                                                : 512))),
        "请求字段超出约定");
    a.demand(op);
    if (a.is("STUDENT") && !op.equals("withdrawClosure")) {
      var actor =
          db.one(
              "select lifecycle from member_account where id=? and enabled=1 for share", a.uid());
      check(actor.s("lifecycle").equals("ACTIVE"), "注销申请处理中，请先撤回申请");
    }
    String signature;
    try {
      String canonical = SIGNATURE_JSON.writeValueAsString(new java.util.TreeMap<>(f.values()));
      signature =
          java.util.HexFormat.of()
              .formatHex(
                  java.security.MessageDigest.getInstance("SHA-256")
                      .digest(
                          (a.role() + canonical)
                              .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
    db.run(
        "insert into ops_command(uid,nonce,op,signature) values(?,?,?,?) on duplicate key update"
            + " nonce=nonce",
        a.uid(),
        nonce,
        op,
        signature);
    var cmd =
        db.one("select * from ops_command where uid=? and nonce=? for update", a.uid(), nonce);
    check(cmd.s("op").equals(op) && cmd.s("signature").equals(signature), "请求内容已变化，请重新打开表单");
    if (cmd.get("response") != null) return cmd.s("response");
    long id = action.getAsLong();
    db.run(
        "update ops_command set response=? where uid=? and nonce=?",
        String.valueOf(id),
        a.uid(),
        nonce);
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace,reason) values(?,?,?,?,?,?)",
        a.uid(),
        a.role(),
        op,
        id,
        org.slf4j.MDC.get("trace"),
        f.opt("reason", 190));
    return String.valueOf(id);
  }

}
