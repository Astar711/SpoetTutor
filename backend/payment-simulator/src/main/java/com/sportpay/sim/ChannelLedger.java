package com.sportpay.sim;

import com.sportpay.wire.Transfer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class ChannelLedger {
  private final JdbcTemplate db;

  public ChannelLedger(JdbcTemplate db) { this.db = db; }

  private Transfer row(ResultSet rs, int index) throws SQLException {
    return new Transfer(rs.getString("reference_id"), rs.getLong("order_id"), rs.getLong("cents"));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public String execute(String nonce, String path, String body) {
    if (db.update("insert ignore into pay_nonce(nonce) values(?)", nonce) != 1)
      throw new SecurityException("Replay");
    if (path.equals("/channel/statement")) {
      if (!body.equals("all")) throw new IllegalArgumentException();
      var rows = db.query("select * from pay_entry order by reference_id limit 1001", this::row);
      if (rows.size() > 1000) return "TOO_LARGE";
      return String.join("\n", rows.stream().map(Transfer::line).toList());
    }
    var t = Transfer.parse(body);
    if (path.equals("/channel/find")) {
      var rows = db.query("select * from pay_entry where reference_id=?", this::row, t.reference());
      return rows.isEmpty() ? "MISSING" : rows.getFirst().line();
    }
    if (!path.equals("/channel/submit")) throw new IllegalArgumentException();
    // Refunds and compensations consume the same locked balance, even for different references.
    if (!t.debit()) {
      var original = db.query("select * from pay_entry where reference_id=? for update", this::row, "PAY-" + t.order());
      if (original.isEmpty()) return "CONFLICT";
    }
    var inserted = db.update("insert ignore into pay_entry(reference_id,order_id,cents) values(?,?,?)",
        t.reference(), t.order(), t.cents());
    if (inserted == 0) {
      var previous = db.queryForObject("select * from pay_entry where reference_id=? for update", this::row, t.reference());
      return t.equals(previous) ? "ACCEPTED" : "CONFLICT";
    }
    if (!t.debit() && db.update("update pay_entry set returned=returned+? where reference_id=? and cents-returned>=?",
        t.cents(), "PAY-" + t.order(), t.cents()) != 1)
      throw new IllegalArgumentException("Insufficient original balance");
    return "ACCEPTED";
  }

  @Transactional
  public List<Transfer> claim() {
    var rows = db.query("""
        select * from pay_entry where delivered=false and due<=now(3) and attempts<6
        order by due,reference_id limit 4 for update skip locked
        """, this::row);
    for (var t : rows) db.update("""
        update pay_entry set due=timestampadd(second,least(120,10<<attempts),now()),attempts=attempts+1
        where reference_id=?
        """, t.reference());
    return rows;
  }

  public void delivered(Transfer t) {
    db.update("update pay_entry set delivered=true where reference_id=?", t.reference());
  }

  public void clean() {
    db.update("delete from pay_nonce where created_at<now()-interval 5 minute limit 500");
  }
}
