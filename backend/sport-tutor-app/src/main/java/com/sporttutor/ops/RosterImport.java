package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class RosterImport {
  private final Store db;
  private final com.sporttutor.member.Accounts accounts;

  public RosterImport(Store db, com.sporttutor.member.Accounts accounts) {
    this.db = db;
    this.accounts = accounts;
  }

  public record Row(int line, String name, String status) {}

  private record Candidate(long parent, String name, int age, String goal) {}

  @PostMapping("/api/v1/roster-preview")
  public List<Row> preview(
      @AuthenticationPrincipal Actor actor, @RequestBody Map<String, Object> body) {
    actor.require("ADMIN");
    actor.demand("importRoster");
    accounts.limit("roster:" + actor.uid(), 10);
    var results = new ArrayList<Row>();
    validate(new Fields(body), false, results);
    return results;
  }

  // Copy four spreadsheet columns, no formulas, macros or binary workbook parser.
  private List<Candidate> validate(Fields f, boolean lock, List<Row> messages) {
    var raw = f.get("sheet");
    valid(raw instanceof String && raw.toString().length() <= 16000, "最多 16000 个字符");
    var lines = raw.toString().lines().toList();
    valid(!lines.isEmpty() && lines.size() <= 50, "每批 1 到 50 行");
    List<Candidate> ready = new ArrayList<>();
    Set<String> names = new HashSet<>();
    for (int i = 0; i < lines.size(); i++) {
      var parts = lines.get(i).split("\\t", -1);
      try {
        valid(parts.length == 4, "需要家庭账号、姓名、年龄、训练目标四列");
        var row =
            new Fields(
                Map.of("login", parts[0], "name", parts[1], "age", parts[2], "goal", parts[3]));
        String name = row.text("name", 36), goal = row.text("goal", 150);
        valid(row.s("age").matches("[0-9]{1,3}"), "年龄应为数字");
        int age = row.range("age", 3, 100);
        long parent =
            db.one(
                    "select a.id from member_account a join member_role r on a.id=r.uid where"
                        + " a.login=? and a.enabled=1 and a.lifecycle='ACTIVE' and r.kind='STUDENT'"
                        + " and r.granted=1"
                        + (lock ? " for update" : ""),
                    row.text("login", 40))
                .id();
        check(
            names.add(parent + "-" + name.toLowerCase(Locale.ROOT))
                && db.count(
                        "select count(*) from member_child where parent=? and name=?", parent, name)
                    == 0,
            "同一家庭中姓名重复，重名请单独办理");
        ready.add(new Candidate(parent, name, age, goal));
        messages.add(new Row(i + 1, name, "可导入"));
      } catch (Fault error) {
        messages.add(new Row(i + 1, "", error.status == 404 ? "找不到有效家庭账号" : error.getMessage()));
      }
    }
    return ready;
  }

  public long apply(Actor actor, Fields f) {
    actor.require("ADMIN");
    actor.demand("importRoster");
    var messages = new ArrayList<Row>();
    var rows = validate(f, true, messages);
    for (Row row : messages)
      check(row.status().equals("可导入"), "第 " + row.line() + " 行，" + row.status());
    long batch =
        db.add(
            "insert into member_import(operator_id,quantity) values(?,?)",
            actor.uid(),
            rows.size());
    for (var row : rows)
      db.run(
          "insert into member_child(parent,name,age,goal,batch_id) values(?,?,?,?,?)",
          row.parent(),
          row.name(),
          row.age(),
          row.goal(),
          batch);
    return batch;
  }
}
