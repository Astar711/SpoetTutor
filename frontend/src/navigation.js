// Organize only the tabs already granted by the active role. Unknown future tabs remain visible.
const sections = [
  ["教学安排", "总览 排课 排班 课程 场地 教练 课表 成长 任务"],
  ["家庭与报名", "学员 订单 课时卡 退款 需求 优惠"],
  ["财务分析", "结算 收支 对账 统计"],
  ["运营服务", "消息 客服"],
  ["组织与系统", "账号 权限 注销审核 审计 投递 监控"],
];
export function navigation(menu, role) {
  if (role !== "ADMIN") return [{ label: "", tabs: menu }];
  const remaining = new Set(menu);
  const groups = sections.map(([label, names]) => ({
    label,
    tabs: names.split(" ").filter((tab) => remaining.delete(tab)),
  }));
  if (remaining.size) groups.push({ label: "其他", tabs: [...remaining] });
  return groups.filter((group) => group.tabs.length);
}
