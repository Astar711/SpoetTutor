const operations = {
  schedule: [
    "slots",
    [
      "product",
      "coach",
      "venue",
      "starts",
      "capacity",
      "minimum",
      "step",
      "deadline",
      "place",
      "request_id",
    ],
  ],
  shift: ["shifts", ["coach", "starts", "ends", "weeks"]],
  block: ["blocks", ["kind", "resource_id", "starts", "ends", "reason"]],
  unblock: ["blocks/:id/cancel"],
  stopSlot: ["slots/:id/stop", ["starts", "reason"]],
  reschedule: ["slots/:id/reschedule", ["starts", "reason"]],
  substitute: ["slots/:id/substitute", ["coach"]],
  watch: ["slots/:id/watches", ["child"]],
  unwatch: ["watches/:id/cancel"],
  leave: ["entries/:id/leave"],
  move: ["entries/:id/move", ["slot", "source", "expectedStarts"]],
  makeup: ["entries/:id/makeup", ["slot", "source", "expectedStarts"]],
  cancelMakeup: ["entries/:id/cancel-makeup"],
};
export function bookingCommand(op, payload) {
  if (!Object.hasOwn(operations, op)) return null;
  const [route, fields = []] = operations[op];
  const body = {};
  for (const key of fields) {
    if (payload[key] == null || String(payload[key]).trim() === "") continue;
    body[key] = payload[key];
  }
  return ["booking/" + route.replace(":id", payload.id), body];
}

export function bookingPath(resource, filters, cursor, limit = 20) {
  const query = Object.entries({ limit, ...filters, cursor })
    .filter(([, v]) => v != null && String(v).trim())
    .map(([key, v]) => key + "=" + encodeURIComponent(String(v).trim()));
  return "booking/" + resource + "?" + query.join("&");
}

export function initialFilters(tab) {
  return {
    q: "",
    from: "",
    to: "",
    state: "",
    kind: "",
    window: ["排课", "总览", "课表", "排班"].includes(tab) ? "UPCOMING" : "ALL",
  };
}

export function watchAction(row) {
  return {
    op: "order",
    text: "候补预约",
    args: { child: row.child, slot: row.slot },
  };
}
