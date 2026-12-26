import { test } from "node:test";
import assert from "node:assert/strict";
import { can, visible, estimate, menus } from "../src/model.js";
const item = { kind: "SINGLE", price: 150, fee: 30, premium: 30 };
test("finance template only exposes selected sections and no export", () => {
  const d = { me: { role: "FINANCE" }, permissions: ["tradeRead"] };
  assert.deepEqual(
    menus.FINANCE.split(" ").filter((x) => visible(d, x)),
    ["订单", "退款", "消息", "客服"],
  );
  assert.equal(can(d, "ordersExport"), false);
  assert.equal(can(d, "decide"), false);
});
test("read access to records and images does not imply upload", () => {
  const d = {
    me: { role: "COACH" },
    permissions: ["teachingRead", "photoRead"],
  };
  assert.ok(can(d, "photo"));
  assert.ok(!can(d, "upload"));
  assert.ok(!visible(d, "结算"));
});
test("venue allowance never rolls into the teacher premium", () => {
  assert.equal(estimate(item, { venue_credit: 15 }).total, "45.00");
  assert.equal(estimate(item, { venue_credit: 35 }).total, "30.00");
  assert.equal(estimate(item, { coach: "3", free_venue: 1 }).total, "0.00");
});
test("early price replaces base only, coupon threshold then checks subtotal", () => {
  const coupon = { threshold: 160, percent: 1, discount: 10 };
  assert.deepEqual(estimate(item, null, coupon, { price: 100 }), {
    lesson: "130.00",
    fee: "30.00",
    discount: "16.00",
    total: "144.00",
  });
  assert.equal(estimate(item, null, coupon, { price: 99 }).total, "159.00");
});
test("class venue fees accrue per session, early price applies once", () => {
  assert.equal(
    estimate({ ...item, kind: "CLASS", units: 4 }, null, null, { price: 300 })
      .total,
    "420.00",
  );
});

test("pending closure restricts new actions, and review is reserved for the unrestricted admin", () => {
  const current = { me: { role: "STUDENT" }, closure: [{ state: "REQUEST" }] };
  for (const op of [
    "order",
    "pay",
    "invite",
    "child",
    "upload",
    "requestClosure",
  ])
    assert.equal(can(current, op), false);
  assert.ok(can(current, "withdrawClosure"));
  assert.ok(can(current, "photo"));
  assert.ok(can({ ...current, closure: [{ state: "WITHDRAWN" }] }, "order"));
  assert.ok(visible({ me: { role: "ADMIN" } }, "注销审核"));
  assert.ok(
    !visible(
      { me: { role: "ADMIN" }, permissions: ["rosterRead", "monitorRead"] },
      "注销审核",
    ),
  );
});
