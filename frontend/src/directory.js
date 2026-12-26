// Only currently visible fields enter the canonical command body.
export const directories = {
  学员: [["学员", "children", "workspace/roster"]],
  需求: [["需求", "requests", "workspace/requests"]],
  注销审核: [
    ["待审核", "closures", "workspace/pending"],
    ["全部记录", "closures", "workspace/closures"],
  ],
  审计: [["审计", "audit", "operations/audit"]],
  投递: [
    ["任务异常", "incidents", "operations/incidents"],
    ["待发消息", "outbox", "operations/outbox"],
  ],
  监控: [["告警历史", "alerts", "operations/alerts"]],
  消息: [["消息", "notices", "support/notices"]],
  客服: [["工单", "tickets", "support/tickets"]],
  账号: [["账号", "accounts", "staff/accounts"]],
  优惠: [
    ["发券活动", "campaigns", "promotions/campaigns"],
    ["优惠券", "coupons", "promotions/coupons"],
    ["早鸟价", "offers", "promotions/offers"],
  ],
  课程: [["课程", "products", "courses"]],
  场地: [
    ["校区", "campuses", "resources/campuses"],
    ["场地列表", "venues", "resources/venues"],
  ],
  教练: [["教练", "coaches", "resources/coaches"]],
};

export function directoryCommand(op, input) {
  const route = (path, keys) => {
    const body = {};
    for (const key of keys.split(" ")) {
      const value = input[key];
      if (value != null && value !== "") body[key] = String(value);
    }
    return [path, body];
  };
  const id = encodeURIComponent(input.id);
  switch (op) {
    case "threshold":
      return route(
        "operations/signals/threshold",
        "metric threshold revision reason",
      );
    case "acknowledge":
      return route("operations/alerts/" + id + "/acknowledge", "reason");
    case "retryJob":
      return route("operations/incidents/" + id + "/retry", "revision reason");
    case "retryEvent":
      return route("operations/outbox/" + id + "/retry", "revision reason");
    case "child":
      return route(
        "families/children",
        "parent name age goal contact caution share_caution",
      );
    case "editChild":
      return route(
        "families/children/" + id,
        "name age goal grade foundation contact caution share_caution revision",
      );
    case "invite":
      return route(
        "families/children/" + id + "/invitations",
        "login scope media expires",
      );
    case "acceptInvite":
      return route("families/grants/" + id + "/accept", "revision");
    case "unbind":
      return route("families/grants/" + id + "/revoke", "revision");
    case "mediaConsent":
      return route(
        "families/children/" + id + "/media",
        "blocked confirm revision",
      );
    case "campaign":
      return route(
        "promotions/campaigns",
        "name mode discount threshold remaining begins expires target product campus percent",
      );
    case "offer":
      return route(
        "promotions/offers",
        "product name price starts ends capacity per_family stackable",
      );
    case "claim":
      return route("promotions/campaigns/" + id + "/claim", "target");
    case "pauseCampaign":
      return route("promotions/campaigns/" + id + "/status", "active revision");
    case "pauseOffer":
      return route(
        "promotions/offers/" + id + "/status",
        "active revision reason",
      );
    case "account": {
      const identity = input.uid ? "uid" : "login password name";
      const limits =
        input.role === "ADMIN" ||
        (+input.restricted && input.role !== "STUDENT")
          ? " policy from until reason"
          : "";
      const profile =
        input.role === "COACH"
          ? " campus grade specialty base rate pay_mode premium commission buffer_minutes credentials"
          : input.role === "CAMPUS"
            ? " campus"
            : "";
      return route("staff/appointments", "role " + identity + limits + profile);
    }
    case "accountState":
      return route(
        "staff/accounts/" + id + "/status",
        "revision enabled reason",
      );
    case "revoke":
      return route("staff/accounts/" + id + "/revoke", "revision reason");
    case "policy":
      return route(
        "staff/policies" + (input.id ? "/" + id : ""),
        "name kind rights reason revision",
      );
    case "authorize":
      return route(
        "staff/accounts/" + id + "/grant",
        "kind revision policy from until reason",
      );
    case "ticket":
      return route("support/tickets", "body category");
    case "assignTicket":
      return route(
        "support/tickets/" + id + "/assignment",
        "assignee revision",
      );
    case "reply":
      return route("support/tickets/" + id + "/replies", "reply revision");
    case "closeTicket":
      return route("support/tickets/" + id + "/close", "revision");
    case "announce":
      return route("support/notices", "body");
    case "seen":
      return route("support/notices/" + id + "/seen", "");
    case "product": {
      const base =
        "name sport kind price duration cancel_hours hold_minutes return_coupon eligible_grades";
      const extra =
        input.kind === "PACK"
          ? " units coach valid_days free_venue eligible_venues allow_partial" +
            (+input.free_venue ? "" : " venue_credit")
          : input.kind === "CLASS"
            ? " units allow_partial"
            : "";
      return route("courses", base + extra);
    }
    case "price":
      return route("courses/" + id + "/price", "before price reason revision");
    case "campus":
      return route("resources/campuses", "name address");
    case "venue":
      return route(
        "resources/venues",
        "name address campus opens closes shared capacity fee",
      );
    case "toggle": {
      const base = {
        coach: "resources/coaches",
        venue: "resources/venues",
        product: "courses",
      }[input.target];
      if (!base || input.revision == null || input.active == null)
        throw new Error("请刷新列表后重试");
      return route(base + "/" + id + "/status", "active revision");
    }
    case "qualification":
      return route(
        "resources/coaches/" + id + "/qualification",
        "revision strict_shift qualified_until reason",
      );
    case "rates":
      return route(
        "resources/coaches/" + id + "/rates",
        "revision base rate pay_mode commission premium buffer_minutes credentials reason",
      );
    default:
      return null;
  }
}
