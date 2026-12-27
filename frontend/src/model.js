export const roles = {
  STUDENT: "学员家庭",
  COACH: "教练",
  ADMIN: "平台管理",
  CAMPUS: "校区管理",
  FINANCE: "财务",
};
export const kinds = {
  SINGLE: "单次私教",
  CLASS: "固定班",
  GROUP: "拼课",
  PACK: "课时包",
};
export const labels = {
  ...roles,
  ...kinds,
  PENDING: "待付款",
  PAID: "已收款",
  REFUNDING: "退款审核中",
  REFUNDED: "已退款",
  REVIEW: "线下待核",
  CLOSED: "已关闭",
  WAIT: "等待成团",
  HOLD: "待付款",
  BOOKED: "已预约",
  ABSENT: "缺勤",
  MOVED: "已安排补课",
  PRESENT: "已签到",
  DONE: "已完成",
  LEAVE: "已请假",
  CANCEL: "已取消",
  READY: "可用",
  USED: "已使用",
  HELD: "已锁定",
  REQUEST: "待审核",
  REJECTED: "已拒绝",
  OPEN: "待处理",
  OFFER: "已匹配",
  CONFIRMED: "已核对",
  DISPUTED: "有异议",
  TEST: "测评",
  TRAIN: "自主训练",
  PLAN: "训练计划",
  REPORT: "成长报告",
  CUSTOM: "个性需求",
  FORMED: "已成团",
  PARTIAL: "已退剩余课时",
  PAUSED: "退款中",
  REMOTE_WAIT: "渠道处理中",
  SENDING: "原路退款中",
  PAYOUT: "待线下退款",
  VERIFY: "待核实退款",
  WITHDRAWN: "已撤回",
  INVITED: "待确认",
  ACTIVE: "已授权",
  EXPIRED: "已过期",
  SUBMITTED: "已提交",
  REVIEWED: "已点评",
  ASSIGNED: "已分派",
  REPLIED: "已回复",
  CAPTURED: "待补查",
  EXCEPTION: "金额差异",
  REVERSED: "已冲回",
  POSTED: "已入账",
  FAIL: "支付失败",
  LESSON: "按节",
  PERSON: "按人",
  PERCENT: "按履约比例",
};
export const menus = {
  STUDENT:
    "选课 课表 候补 订单 退款 课时卡 成长 任务 家庭 优惠 需求 口碑 消息 客服 隐私",
  COACH: "课表 排班 学员 成长 任务 结算 消息 客服",
  ADMIN:
    "总览 排课 排班 课程 场地 教练 学员 账号 权限 注销审核 订单 课表 课时卡 退款 需求 优惠 成长 任务 结算 收支 对账 统计 消息 客服 审计 投递 监控",
  CAMPUS: "排课 排班 场地 课表 统计 消息 客服",
  FINANCE: "收支 对账 订单 退款 结算 消息 客服",
};
export function can(d, op) {
  if (d.closure?.[0]?.state === "REQUEST")
    return op === "withdrawClosure" || op === "photo";
  return (
    !d.permissions ||
    d.permissions.includes(
      { photo: "photoRead", upload: "photoWrite" }[op] || op,
    )
  );
}
export function visible(d, name) {
  if (
    !d.permissions ||
    name === "消息" ||
    (name === "客服" && d.me.role !== "ADMIN")
  )
    return true;
  const map = {
    scheduleRead: "排课 排班 课程 场地 课表 统计 需求",
    rosterRead: "学员",
    teachingRead: "成长 任务",
    tradeRead: "订单 退款 课时卡",
    financeRead: "收支 对账",
    payrollRead: "教练 结算",
    marketingRead: "优惠",
    opsRead: "客服",
    monitorRead: "监控 投递",
    auditRead: "审计",
  };
  return Object.keys(map).some(
    (k) => can(d, k) && map[k].split(" ").includes(name),
  );
}
export function estimate(item, pass, coupon, offer) {
  const fee =
    pass && Number(pass.free_venue)
      ? 0
      : Math.max(
          0,
          Math.round(
            (Number(item.fee || 0) - Number(pass?.venue_credit || 0)) * 100,
          ) / 100,
        ) * (item.kind === "CLASS" ? +item.units : 1);
  const lesson =
    (pass ? 0 : +(offer?.price ?? item.price)) +
    (item.kind === "SINGLE" && !pass?.coach ? +item.premium : 0);
  const sub = Math.round((fee + lesson) * 100);
  const cut =
    coupon && +coupon.threshold <= sub / 100
      ? Math.min(
          sub,
          Math.round(
            +coupon.discount * (Number(coupon.percent) ? sub / 100 : 100),
          ),
        )
      : 0;
  return {
    fee: fee.toFixed(2),
    lesson: lesson.toFixed(2),
    discount: (cut / 100).toFixed(2),
    total: ((sub - cut) / 100).toFixed(2),
  };
}
export function day(value) {
  return String(value || "")
    .replace("T", " ")
    .slice(0, 16);
}
export const yuan = (v) => "¥" + Number(v || 0).toFixed(2);
