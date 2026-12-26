package com.sporttutor.member.api;

import com.sporttutor.core.Fault;
import java.util.*;

/** Upper bounds for delegated roles. Root-only operations are deliberately absent. */
public final class StaffRights {
  private StaffRights() {}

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
}
