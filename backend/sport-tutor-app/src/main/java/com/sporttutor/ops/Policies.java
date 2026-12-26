package com.sporttutor.ops;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.util.*;

/** Role-specific allowlists. Account administration and policy editing cannot be delegated. */
public record Policies(Store db) {
  private static final String GENERAL = "seen=消息已读 ticket=提交工单";
  private static final String PLAN =
      "scheduleRead=课表和排班 schedule=排课 shift=排班 block=停用时段 unblock=恢复时段 reschedule=整节改期"
          + " substitute=代课 venue=新增场地 scheduleExport=导出课表";
  private static final String LESSON =
      "rosterRead=学员档案 teachingRead=成长与作业 photoRead=查看照片 photoWrite=附图 checkin=签到 finish=完课"
          + " absent=缺勤 checkinAll=整班签到 finishAll=整班完课 assign=布置任务 commentTask=点评 record=成长记录";
  private static final String FINANCE =
      "tradeRead=订单与退款 financeRead=财务收支 payrollRead=薪酬账单 ordersExport=导出订单 cashExport=导出流水"
          + " payrollExport=导出账单 approveOffline=确认收款 rejectOffline=拒绝收款 clearReceipt=核实差异"
          + " settle=处理模拟扣款 decide=审核退款 payout=登记退款 verifyRefund=复核退款 expense=新增支出"
          + " reverseExpense=冲销支出 bill=生成账单 adjust=薪酬调整 payBill=标记发薪";
  private static final String ADMIN =
      "campus=新增校区 product=上架产品 price=调价 marketingRead=营销查询 campaign=发券活动 pauseCampaign=暂停发券"
          + " claim=定向发券 offer=早鸟活动 pauseOffer=暂停早鸟 child=新增学员 editChild=编辑学员 importRoster=批量导入"
          + " standard=评分标准 order=代下单 offline=登记线下收款 cancel=关闭订单 refund=发起退款 opsRead=客服管理"
          + " reply=工单回复 closeTicket=关闭工单 announce=发公告 publish=发布评价 hide=隐藏评价 retryJob=重试任务"
          + " retryEvent=重试事件 monitorRead=查看监控 acknowledge=确认告警 auditRead=审计查询 extendDecision=审核延期";

  public static Map<String, String> catalog(String role) {
    var result = new LinkedHashMap<String, String>();
    String list =
        switch (role) {
          case "ADMIN" -> String.join(" ", PLAN, LESSON, FINANCE, ADMIN);
          case "COACH" -> LESSON + " scheduleRead=课表和排班 payrollRead=个人薪酬 confirmBill=核对账单";
          case "CAMPUS" -> PLAN;
          case "FINANCE" -> FINANCE;
          default -> throw new Fault(400, "仅支持员工身份");
        };
    for (String pair : (GENERAL + " " + list).split(" ")) {
      var parts = pair.split("=");
      result.put(parts[0], parts[1]);
    }
    return result;
  }

  public void populate(Map<String, Object> data) {
    var catalog = new TreeMap<String, Object>();
    for (String role : List.of("ADMIN", "COACH", "CAMPUS", "FINANCE"))
      catalog.put(role, catalog(role));
    data.put("catalog", catalog);
    data.put("policies", db.rows("select * from member_policy order by id desc"));
    data.put(
        "staff",
        db.rows(
            "select"
                + " r.uid,r.kind,r.campus,r.policy_id,r.valid_from,r.valid_until,r.revision,r.granted,a.name,a.login,p.name"
                + " policy_name from member_role r join member_account a on a.id=r.uid left join"
                + " member_policy p on p.id=r.policy_id where r.kind<>'STUDENT' order by r.uid"
                + " desc"));
    data.put("policyLog", db.rows("select * from member_policy_log order by id desc limit 100"));
  }

  public long apply(Actor a, String op, Fields f) {
    allow(a.root());
    var kind = f.s("kind");
    var allowed = catalog(kind);
    if (op.equals("authorize")) return assign(a, f.id(), kind, f, false);
    String reason = f.text("reason", 170);
    var rights = new TreeSet<>(Arrays.asList(f.text("rights", 1600).split(",", -1)));
    valid(allowed.keySet().containsAll(rights), "权限超出身份范围");
    for (var k : List.of("photoRead", "photoWrite"))
      valid(!rights.contains(k) || rights.contains("teachingRead"), "影像访问需成长查询权限");
    String csv = String.join(",", rights);
    var name = f.text("name", 48);
    long id;
    if (f.ref("id") == null)
      id = db.add("insert into member_policy(name,kind,rights_csv) values(?,?,?)", name, kind, csv);
    else {
      id = f.id();
      check(
          db.run(
                  "update member_policy set name=?,rights_csv=?,revision=revision+1 where id=? and"
                      + " revision=? and kind=?",
                  name,
                  csv,
                  id,
                  f.i("revision"),
                  kind)
              == 1,
          "策略版本冲突，请刷新");
      db.run("update member_role set revision=revision+1 where policy_id=?", id);
    }
    log(a, null, kind, id, name + " " + csv, reason);
    return id;
  }

  long assign(Actor a, long uid, String kind, Fields f, boolean creating) {
    allow(a.root() && uid != a.uid());
    Long policy = f.ref("policy");
    valid(!"ADMIN".equals(kind) || policy != null, "委派管理员必须指定模板");
    if (policy != null)
      db.one("select id from member_policy where id=? and kind=? for share", policy, kind);
    var row = db.one("select * from member_role where uid=? and kind=? for update", uid, kind);
    allow(creating || !kind.equals("ADMIN") || row.ref("policy_id") != null);
    if (!creating) check(row.i("revision") == f.i("revision"), "任职已变化，请刷新");
    var from = f.s("from").isEmpty() ? null : f.time("from");
    var until = f.s("until").isEmpty() ? null : f.time("until");
    valid(until == null || from == null || until.isAfter(from), "任职结束需晚于开始");
    db.run(
        "update member_role set policy_id=?,valid_from=?,valid_until=?,revision=revision+1 where"
            + " uid=? and kind=?",
        policy,
        from,
        until,
        uid,
        kind);
    log(a, uid, kind, policy, "from=" + from + " until=" + until, f.text("reason", 170));
    return uid;
  }

  private void log(Actor a, Long uid, String kind, Long policy, String snapshot, String reason) {
    db.run(
        "insert into member_policy_log(operator_id,subject,kind,policy_id,snapshot,reason)"
            + " values(?,?,?,?,?,?)",
        a.uid(),
        uid,
        kind,
        policy,
        snapshot,
        reason);
  }
}
