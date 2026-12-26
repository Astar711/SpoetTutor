export function passCommand(op, input) {
  if (op === "extend")
    return [
      "passes/" + input.id + "/extensions",
      { days: input.days, reason: input.reason },
    ];
  if (op === "extendDecision")
    return [
      "passes/extensions/" + input.id + "/decision",
      { decision: input.decision, reason: input.reason },
    ];
  return null;
}

export function passPath(resource, filter = {}, cursor, limit = 20) {
  const query = Object.entries({ limit, ...filter, cursor })
    .filter(([, v]) => v != null && String(v).trim() !== "")
    .map(
      ([key, value]) => key + "=" + encodeURIComponent(String(value).trim()),
    );
  return "passes" + (resource ? "/" + resource : "") + "?" + query.join("&");
}

export const journalLabels = {
  ISSUE: "购卡发放",
  FREEZE: "预约冻结",
  UNFREEZE: "预约解冻",
  USE: "履约核销",
  RESERVE: "退款预占",
  RESTORE: "撤销预占",
  RETURN: "退款退次",
};
export const extensionLabels = {
  REQUEST: "延期待审",
  APPROVED: "延期通过",
  REJECTED: "延期驳回",
};
