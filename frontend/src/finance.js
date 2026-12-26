// Keep business IDs as decimal strings and omit unrelated, hidden form state.
export function financeCommand(op, input) {
  const route = (path, keys) => {
    const values = {};
    for (const key of keys.split(" ")) {
      if (input[key] !== undefined && input[key] !== null && input[key] !== "")
        values[key] = String(input[key]);
    }
    return ["finance/" + path, values];
  };
  switch (op) {
    case "bill":
      return route("bills", "coach period revision");
    case "adjust":
      return route("adjustments", "coach period amount memo negative");
    case "expense":
      return route(
        "expenses",
        "campus period amount memo expense_day category proof",
      );
    case "reverseExpense":
      return route(
        "expenses/" + encodeURIComponent(input.id) + "/reversal",
        "reason",
      );
    case "confirmBill":
    case "payBill":
      if (input.revision == null) throw new Error("请刷新账单后再操作");
      return route(
        "bills/" +
          encodeURIComponent(input.id) +
          (op === "confirmBill" ? "/review" : "/payment"),
        "revision note",
      );
    default:
      return null;
  }
}

export function financePath(view, filters = {}, cursor = null) {
  const params = ["limit=20"];
  if (cursor) params.push("cursor=" + encodeURIComponent(cursor));
  for (const field of ["coach", "period", "state", "q", "revision"]) {
    const value = String(filters[field] ?? "").trim();
    if (value) params.push(field + "=" + encodeURIComponent(value));
  }
  return "finance/" + view + "?" + params.join("&");
}
