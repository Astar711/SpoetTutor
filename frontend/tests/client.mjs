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

import { listPath, tradeCommand } from "../src/orders.js";
test("cursor remains a string, search is encoded and blank filters are omitted", () => {
  assert.equal(
    listPath(false, { student: " 李&明 ", code: " " }, "9007199254740995"),
    "orders?limit=20&before=9007199254740995&student=" +
      encodeURIComponent("李&明"),
  );
  assert.equal(
    listPath(true, { state: "REQUEST" }),
    "refunds?limit=20&state=REQUEST",
  );
});
test("typed routes use path ownership, refund rejection preserves false", () => {
  assert.deepEqual(tradeCommand("decide", { id: "8", approve: 0 }), [
    "refunds/8/decision",
    { approve: false },
  ]);
  assert.deepEqual(tradeCommand("pay", { id: "17" }), [
    "orders/17/payments",
    {},
  ]);
});

import {
  bookingCommand,
  bookingPath,
  initialFilters,
  watchAction,
} from "../src/booking.js";
test("V40 P3 | move and makeup include the original start only when available", () => {
  for (const op of ["move", "makeup"]) {
    const row = {
      id: "3",
      slot: "8",
      source: "7",
      expectedStarts: "2088-01-03T10:00",
    };
    assert.deepEqual(bookingCommand(op, row), [
      "booking/entries/3/" + op,
      { slot: "8", source: "7", expectedStarts: row.expectedStarts },
    ]);
    assert.deepEqual(bookingCommand(op, { id: "3", slot: "8" })[1], {
      slot: "8",
    });
  }
});

test("V18 | routes bind path IDs, preserve source and discard unrelated dialog fields", () => {
  assert.deepEqual(
    bookingCommand("move", {
      id: "9",
      slot: "11",
      source: "10",
      feedback: "x",
    }),
    ["booking/entries/9/move", { slot: "11", source: "10" }],
  );
  assert.deepEqual(
    bookingCommand("schedule", {
      id: "ignored",
      coach: "3",
      venue: "",
      product: "2",
      request_id: "51",
    }),
    ["booking/slots", { product: "2", coach: "3", request_id: "51" }],
  );
  assert.equal(bookingCommand("refund", { id: "9" }), null);
  assert.deepEqual(watchAction({ slot: "7", child: "18" }).args, {
    child: "18",
    slot: "7",
  });
});
test("V18 | cursor preserves tie breaker, special characters and long IDs", () => {
  const path = bookingPath(
    "entries",
    { ...initialFilters("课表"), q: " 孩子 & + " },
    "2031-10-01T10:00:00.123~9007199254740993",
  );
  const p = new URLSearchParams(path.split("?")[1]);
  assert.equal(p.get("q"), "孩子 & +");
  assert.equal(p.get("cursor"), "2031-10-01T10:00:00.123~9007199254740993");
  assert.equal(p.get("window"), "UPCOMING");
  assert.ok(!p.has("from") && !p.has("kind"));
});

import { passCommand, passPath } from "../src/passes.js";
test("V19 | a pass ID stays in its route and review cannot change the number of days", () => {
  const id = "9007199254740993";
  assert.deepEqual(
    passCommand("extend", { id, days: "7", reason: "休假", owner: "9" }),
    ["passes/" + id + "/extensions", { days: "7", reason: "休假" }],
  );
  assert.deepEqual(
    passCommand("extendDecision", {
      id,
      days: 90,
      decision: "REJECTED",
      reason: "资料不完整",
    }),
    [
      "passes/extensions/" + id + "/decision",
      { decision: "REJECTED", reason: "资料不完整" },
    ],
  );
  assert.equal(passCommand("pay", {}), null);
});
test("V19 | pass paging keeps long IDs and encodes literal search characters", () => {
  assert.equal(
    passPath("", { q: " A & # ", state: "", child: "22" }, "9007199254740993"),
    "passes?limit=20&q=A%20%26%20%23&child=22&cursor=9007199254740993",
  );
});

import { teachingCommand, teachingPath } from "../src/teaching.js";
test("V20 commands drop stale fields and keep large string IDs", () => {
  const id = "9007199254740993";
  assert.deepEqual(
    teachingCommand("assign", { slot: id, id: "1", child: "2", title: "作业" }),
    ["teaching/slots/" + id + "/assignments", { title: "作业" }],
  );
  assert.deepEqual(
    teachingCommand("record", {
      child: id,
      kind: "TRAIN",
      body: "内容",
      standard_id: "3",
      result: "12",
    }),
    ["teaching/records", { child: id, kind: "TRAIN", body: "内容" }],
  );
  assert.deepEqual(teachingCommand("checkin", { id, feedback: "旧内容" }), [
    "teaching/entries/" + id + "/checkin",
    {},
  ]);
  assert.throws(() => teachingCommand("assign", {}), /学员/);
  assert.equal(teachingCommand("order", {}), null);
});
test("V20 teaching filters and compound standard cursors", () => {
  assert.equal(
    teachingPath("records", { q: " a+b ", type: "TEST" }, "5"),
    "teaching/records?limit=20&cursor=5&q=a%2Bb&kind=TEST",
  );
  assert.equal(
    teachingPath("standards", {}, "2026-8"),
    "teaching/standards?limit=8&cursor=2026-8",
  );
});

import { financeCommand, financePath } from "../src/finance.js";
test("V21 finance routes retain revision zero and omit non-command fields", () => {
  const id = "9007199254740994";
  assert.deepEqual(
    financeCommand("payBill", { id, revision: 0, note: "receipt", total: "0" }),
    ["finance/bills/" + id + "/payment", { revision: "0", note: "receipt" }],
  );
  assert.throws(() => financeCommand("confirmBill", { id }), /刷新/);
  assert.deepEqual(
    financeCommand("adjust", {
      coach: id,
      period: "2026-01",
      amount: "0.01",
      negative: 0,
      memo: "奖励",
      campus: "1",
    }),
    [
      "finance/adjustments",
      {
        coach: id,
        period: "2026-01",
        amount: "0.01",
        negative: "0",
        memo: "奖励",
      },
    ],
  );
  assert.equal(financeCommand("order", {}), null);
});
test("V21 finance filters preserve an immutable statement version and compound cursors", () => {
  assert.equal(
    financePath("bills/32/lines", { revision: 0 }, "301"),
    "finance/bills/32/lines?limit=20&cursor=301&revision=0",
  );
  assert.equal(
    financePath("earned", { period: "2026-12" }, "2026-12_4"),
    "finance/earned?limit=20&cursor=2026-12_4&period=2026-12",
  );
  assert.equal(
    financePath("expenses", { q: "  A+% " }),
    "finance/expenses?limit=20&q=A%2B%25",
  );
});

import { directoryCommand } from "../src/directory.js";
test("V22 versioned resource commands omit unrelated data", () => {
  assert.deepEqual(
    directoryCommand("toggle", {
      id: "9007199254740993",
      target: "coach",
      active: 0,
      revision: 0,
      credentials: "x",
    }),
    [
      "resources/coaches/9007199254740993/status",
      { active: "0", revision: "0" },
    ],
  );
  assert.throws(() =>
    directoryCommand("toggle", { id: 1, target: "venue", active: 1 }),
  );
});

test("V23 product edits discard stale package fields", () => {
  assert.deepEqual(
    directoryCommand("product", {
      kind: "CLASS",
      units: 3,
      coach: 4,
      venue_credit: 20,
      valid_days: 90,
    }),
    ["courses", { kind: "CLASS", units: "3" }],
  );
});

test("V25 changing identity removes stale credentials and grants", () => {
  assert.deepEqual(
    directoryCommand("account", {
      uid: 9,
      role: "STUDENT",
      login: "a",
      password: "x",
      policy: 3,
      restricted: 1,
      commission: 10,
    }),
    ["staff/appointments", { role: "STUDENT", uid: "9" }],
  );
});

test("V27 and V30 commands keep the version but never post hidden fields", () => {
  const input = {
    id: "11",
    revision: 0,
    reason: "重试",
    recipient: "22",
    lease: "hidden",
    contact: "private",
  };
  assert.deepEqual(directoryCommand("acceptInvite", input), [
    "families/grants/11/accept",
    { revision: "0" },
  ]);
  assert.deepEqual(directoryCommand("retryEvent", input), [
    "operations/outbox/11/retry",
    { revision: "0", reason: "重试" },
  ]);
  assert.deepEqual(directoryCommand("retryJob", input), [
    "operations/incidents/11/retry",
    { revision: "0", reason: "重试" },
  ]);
});

import { navigation } from "../src/navigation.js";
test("V36 navigation preserves scopes without duplicating or losing new sections", () => {
  for (const role of Object.keys(menus)) {
    const menu = [...menus[role].split(" "), "扩展"];
    const tabs = navigation(menu, role).flatMap((g) => g.tabs);
    assert.deepEqual([...tabs].sort(), [...menu].sort());
  }
  assert.deepEqual(
    navigation(["收支"], "ADMIN").flatMap((g) => g.tabs),
    ["收支"],
  );
});

import { cards } from "../src/catalog.js";
test("V39 separate channel hides alternate capture during settlement", () => {
  const row = { id: "12", state: "PENDING", total: 1300 };
  const model = {
    me: { role: "STUDENT" },
    simulation: true,
    remoteChannel: true,
    orders: [row],
  };
  const buttons = () => cards(model, "订单")[0].buttons.map((x) => x.op);
  assert.deepEqual(buttons(), ["pay", "cancel"]);
  for (const state of ["REMOTE_WAIT", "EXCEPTION"]) {
    row.channel_state = state;
    assert.deepEqual(buttons(), ["cancel"]);
    model.me.role = "ADMIN";
    assert.ok(!buttons().includes("offline"));
    model.me.role = "STUDENT";
  }
  delete row.channel_state;
  model.remoteChannel = false;
  assert.ok(buttons().includes("simulate"));
});

test("V40 P1 | server block survives a later failed attempt, legacy fallback is neutral", () => {
  const row = {
    id: "15",
    state: "PENDING",
    total: 1300,
    channel_state: "FAIL",
    channelState: "EXCEPTION",
    paymentBlocked: true,
    blockReason: "PAYMENT_REVIEW",
    channelMessage: "支付结果待核查",
  };
  const model = { me: { role: "STUDENT" }, simulation: true, orders: [row] };
  const card = () => cards(model, "订单")[0];
  const buttons = () => card().buttons.map((x) => x.op);
  assert.deepEqual(buttons(), ["cancel"]);
  assert.match(card().body, /支付结果待核查/);
  assert.doesNotMatch(card().body, /支付失败|金额差异/);
  model.me.role = "ADMIN";
  assert.ok(!buttons().includes("offline"));
  model.me.role = "STUDENT";
  model.orders = [
    { ...row, channelState: "FUTURE", channelMessage: "等待核实" },
  ];
  assert.deepEqual(buttons(), ["cancel"]);
  assert.match(card().body, /等待核实/);
  model.orders = [
    { id: "15", state: "PENDING", total: 1300, channel_state: "EXCEPTION" },
  ];
  assert.doesNotMatch(card().body, /金额差异/);
  assert.deepEqual(buttons(), ["cancel"]);
  model.orders[0].channel_state = "FAIL";
  assert.ok(buttons().includes("pay") && buttons().includes("simulate"));
});

import { uploadMessage } from "../src/teaching.js";
test("V40 P2 | photo upload distinguishes revoked consent, conflict and file errors", () => {
  assert.equal(
    uploadMessage(409, '{"message":"家庭已停用影像功能"}'),
    "家庭已停用影像功能",
  );
  assert.equal(uploadMessage(409, { message: "照片已变化" }), "照片已变化");
  assert.match(uploadMessage(413, "<html>"), /2 MB/);
  assert.match(uploadMessage(400, "not JSON"), /JPG/);
  assert.match(uploadMessage(403), /无权/);
  assert.match(uploadMessage(429), /频繁/);
  assert.match(uploadMessage(503), /稍后/);
  assert.doesNotMatch(uploadMessage(500, { message: "private" }), /private/);
});
