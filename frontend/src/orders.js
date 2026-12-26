export function listPath(refunds, filter, before) {
  const params = { limit: "20", before, ...filter };
  const query = Object.entries(params)
    .filter(([, value]) => value && value.trim())
    .map(([key, value]) => key + "=" + encodeURIComponent(value.trim()))
    .join("&");
  return (refunds ? "refunds?" : "orders?") + query;
}
export function flatten(row) {
  return { ...row, ...row.review, ...row.payout };
}

// Legacy operations outside this screen keep their original route.
export function tradeCommand(op, payload) {
  const { id, ...body } = payload;
  const routes = {
    pay: "payments",
    cancel: "cancel",
    offline: "receipts",
    simulate: "simulations",
    approveOffline: "receipts/approve",
    rejectOffline: "receipts/reject",
    clearReceipt: "receipts/resolve",
    refund: "refunds",
  };
  const refunds = {
    decide: "decision",
    payout: "payout",
    verifyRefund: "verify",
    withdrawRefund: "withdraw",
  };
  if (Object.hasOwn(routes, op))
    return ["orders/" + id + "/" + routes[op], body];
  if (Object.hasOwn(refunds, op)) {
    if (op === "decide") body.approve = Number(body.approve) === 1;
    return ["refunds/" + id + "/" + refunds[op], body];
  }
  return ["commands/" + op, payload];
}
