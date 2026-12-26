import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
const tag = randomUUID().slice(0, 10);
const password = "Sprint2026!";
const url = (i) => "http://127.0.0.1:" + (18080 + (i % 2)) + "/api/v1/";
async function request(
  i,
  path,
  body,
  auth = {},
  nonce = randomUUID(),
  allowConflict = false,
  allowUnavailable = false,
) {
  const r = await fetch(url(i) + path, {
    method: body ? "POST" : "GET",
    headers: {
      "Content-Type": "application/json",
      "Idempotency-Key": nonce,
      "X-Sport": "1",
      ...auth,
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const data = await r.json();
  if (
    !r.ok &&
    !(allowUnavailable && r.status === 404) &&
    !(
      (allowConflict || ["commands/order", "orders"].includes(path)) &&
      r.status === 409
    )
  )
    throw Error(path + " " + r.status + " " + data.message);
  if (path === "login")
    return data.token
      ? { Authorization: "Bearer " + data.token }
      : { Cookie: r.headers.get("set-cookie").split(";")[0] };
  return { ...data, status: r.status };
}
const run = (i, op, args, auth, key) =>
  request(i, "commands/" + op, args, auth, key);
const admin = await request(0, "login", {
  role: "ADMIN",
  login: "admin",
  password,
});
const prefix = "cross" + tag;
await request(0, "register", { login: prefix, password, name: prefix });
const parent = await request(1, "login", {
  role: "STUDENT",
  login: prefix,
  password,
});
const children = [];
for (let g = 0; g < 4; g++)
  children.push(
    ...(await Promise.all(
      Array.from({ length: 8 }, (_, i) =>
        run(
          i,
          "child",
          { age: 13, name: "runner" + g + i, goal: "运动" },
          parent,
        ),
      ),
    )),
  );
const p = await run(
  1,
  "product",
  {
    kind: "SINGLE",
    name: tag,
    sport: "田径",
    price: 100,
    duration: 30,
    cancel_hours: 0,
    hold_minutes: 2,
  },
  admin,
);
const campus = await run(
  1,
  "venue",
  { campus: 1, opens: 0, closes: 24, capacity: 1, name: tag, fee: 0 },
  admin,
);
const teacher = await run(
  0,
  "account",
  {
    role: "COACH",
    login: "cc" + tag,
    name: tag,
    password,
    campus: 1,
    grade: "A",
    specialty: "田径",
    rate: 10,
    base: 0,
    premium: 0,
    commission: 0,
  },
  admin,
);
const slot = await run(
  0,
  "schedule",
  {
    product: p.id,
    coach: teacher.id,
    venue: campus.id,
    starts: "2088-07-10T10:00",
  },
  admin,
);
const payload = (child) => ({
  product: p.id,
  slot: slot.id,
  expected: 100,
  child,
});
const first = performance.now();
const results = await Promise.all(
  children.map((c, i) =>
    request(i, i % 4 < 2 ? "orders" : "commands/order", payload(c.id), parent),
  ),
);
const elapsed = performance.now() - first;
assert.equal(results.filter((r) => r.status === 200).length, 1);
assert.equal(results.filter((r) => r.status === 409).length, 31);
const winner = results.find((x) => x.id);
const retry = randomUUID();
await Promise.all(
  Array.from({ length: 12 }, (_, i) =>
    i % 4 < 2
      ? request(i, "orders/" + winner.id + "/payments", {}, parent, retry)
      : run(i, "pay", { id: winner.id }, parent, retry),
  ),
);
for (const i of [0, 1]) {
  const detail = await request(i, "orders/" + winner.id, null, parent);
  assert.equal(detail.order.state, "PAID");
  assert.equal(detail.payment.amount, 100);
}
const state = await request(1, "dashboard", null, parent);
const ledger = await request(0, "dashboard", null, admin);
assert.equal(
  state.entries.filter((e) => e.slot === slot.id && e.state === "BOOKED")
    .length,
  1,
);
assert.equal(ledger.cash.filter((c) => c.order_id === winner.id).length, 1);
console.log(
  "PASS typed and legacy routes on two JVMs shared MySQL + Redis: 32 children in one family, one slot, 1 booked, 31 conflicts, 12 payment retries, 1 cash row; burst wall time " +
    elapsed.toFixed(1) +
    " ms",
);
const entry = state.entries.find(
  (e) => e.slot === slot.id && e.state === "BOOKED",
);
const queue = children.filter((c) => c.id !== entry.child).slice(0, 2);
for (const [i, child] of queue.entries()) {
  await request(
    i,
    "booking/slots/" + slot.id + "/watches",
    { child: child.id },
    parent,
  );
}
const target = async (i, starts) =>
  request(
    i,
    "booking/slots",
    {
      product: p.id,
      coach: teacher.id,
      venue: campus.id,
      starts,
    },
    admin,
  );
const destinations = [
  await target(0, "2088-07-10T13:00"),
  await target(1, "2088-07-10T14:00"),
];
const changes = await Promise.all(
  destinations.map((to, i) =>
    request(
      i,
      "booking/entries/" + entry.id + "/move",
      { slot: to.id, source: slot.id },
      parent,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(changes.map((x) => x.status).sort(), [200, 409]);
const winningSlot = destinations[changes.findIndex((x) => x.status === 200)].id;
for (const i of [0, 1]) {
  const entries = await request(i, "booking/entries", null, parent);
  assert.equal(entries.items.length, 1);
  assert.equal(entries.items[0].slot, winningSlot);
  const watches = await request(i, "booking/watches", null, parent);
  assert.deepEqual(
    watches.items.filter((x) => x.state === "OFFER").map((x) => x.child),
    [queue[0].id],
  );
  assert.deepEqual(
    watches.items.filter((x) => x.state === "WAIT").map((x) => x.child),
    [queue[1].id],
  );
}
console.log(
  "PASS two competing moves: one success, one stale-source conflict, only the FIFO head offered",
);
let delivered = false;
for (let i = 0; i < 20; i++) {
  const d = await request(i, "dashboard", null, parent);
  const notices = d.notices.filter((x) => x.body.includes(tag));
  if (notices.length) {
    assert.equal(notices.length, 1);
    console.log("PASS only one matching notice in recipient inbox");
    delivered = true;
    break;
  }
  await new Promise((resolve) => setTimeout(resolve, 1000));
}
if (!delivered) throw Error("delivery timeout");
await raceLastUnit();

async function raceLastUnit() {
  const product = await run(
    0,
    "product",
    {
      kind: "PACK",
      name: "pass" + tag,
      sport: "田径",
      price: 100,
      duration: 30,
      cancel_hours: 0,
      hold_minutes: 5,
      units: 1,
      free_venue: 1,
      valid_days: 180,
    },
    admin,
  );
  const child = queue[0].id;
  const origin = await request(
    0,
    "orders",
    { child, product: product.id, expected: 100 },
    parent,
  );
  await request(1, "orders/" + origin.id + "/payments", {}, parent);
  const { card } = await request(0, "orders/" + origin.id, null, parent);
  const when =
    new Date(Date.now() + 100 * 86400000).toISOString().slice(0, 10) + "T09:00";
  const lesson = await target(1, when);
  const [held, refund] = await Promise.all([
    request(
      0,
      "orders",
      { product: p.id, slot: lesson.id, pass_id: card.id, child, expected: 0 },
      parent,
    ),
    request(
      1,
      "commands/refund",
      { id: origin.id, units: 1, reason: "跨进程退次" },
      parent,
      randomUUID(),
      true,
    ),
  ]);
  assert.deepEqual([held.status, refund.status].sort(), [200, 409]);
  for (const i of [0, 1]) {
    const balance = await request(i, "passes/" + card.id, null, parent);
    assert.deepEqual(
      [balance.available, balance.frozen, balance.reserved],
      held.id ? [0, 1, 0] : [0, 0, 1],
    );
    const journal = await request(
      i,
      "passes/" + card.id + "/journal",
      null,
      parent,
    );
    assert.deepEqual(
      journal.items.map((x) => x.action),
      [held.id ? "FREEZE" : "RESERVE", "ISSUE"],
    );
    assert.equal(journal.items[0].operationId, held.id || refund.id);
  }
  console.log(
    "PASS two JVMs competing for the last unit: one holder, one conflict, matching journal on both nodes",
  );
}

{
  const child = children[0].id;
  const title = "cluster-task-" + tag;
  const assigned = await request(
    0,
    "teaching/learners/" + child + "/assignments",
    { title, details: "训练两组", due: "2099-10-01T10:00" },
    admin,
  );
  const route = "teaching/assignments/" + assigned.id;
  const submitted = await Promise.all(
    [0, 1].map((i) =>
      request(
        i,
        route + "/submit",
        { body: "打卡" + i },
        parent,
        randomUUID(),
        true,
      ),
    ),
  );
  assert.deepEqual(submitted.map((x) => x.status).sort(), [200, 409]);
  const winner = submitted.find((x) => x.status === 200);
  for (const i of [0, 1]) {
    const task = await request(i, route, null, parent);
    const records = await request(
      i,
      "teaching/records?child=" + child + "&q=" + title,
      null,
      parent,
    );
    assert.equal(task.submission, winner.id);
    assert.deepEqual(
      records.items.map((x) => x.id),
      [winner.id],
    );
  }
  console.log(
    "PASS two JVMs submitting one assignment with distinct keys, exactly one training record",
  );
}

{
  // Race the first issue and one adjustment. The adjustment is either included or rejected.
  const cycle = { coach: teacher.id, period: "2025-09" };
  const [bill, adjustment] = await Promise.all([
    request(0, "finance/bills", cycle, admin),
    request(
      1,
      "finance/adjustments",
      { ...cycle, amount: "87.45", memo: tag },
      admin,
      randomUUID(),
      true,
    ),
  ]);
  const path = "finance/bills/" + bill.id;
  for (const node of [0, 1]) {
    const current = await request(node, path, null, admin);
    const lines = await request(node, path + "/lines", null, admin);
    assert.equal(current.bill.total, adjustment.status === 200 ? 87.45 : 0);
    assert.deepEqual(
      lines.items.map((x) => x.id),
      adjustment.status === 200 ? [adjustment.id] : [],
    );
  }
  const teacherToken = await request(1, "login", {
    login: "cc" + tag,
    password,
    role: "COACH",
  });
  await request(0, path + "/review", { revision: 1 }, teacherToken);
  const payments = await Promise.all(
    [0, 1].map((i) =>
      request(
        i,
        path + "/payment",
        { revision: 2, note: "proof" + i },
        admin,
        randomUUID(),
        true,
      ),
    ),
  );
  assert.deepEqual(payments.map((x) => x.status).sort(), [200, 409]);
  for (const i of [0, 1]) {
    const result = await request(i, path, null, teacherToken);
    assert.equal(result.bill.state, "PAID");
    assert.equal(
      result.bill.note,
      "proof" + payments.findIndex((x) => x.status === 200),
    );
    assert.deepEqual(
      result.events.items.map((e) => e.action),
      ["PAID", "CONFIRMED", "ISSUE"],
    );
  }
  console.log(
    "PASS two JVMs, first issue vs adjustment (" +
      adjustment.status +
      "), one payment receipt, one PAID event",
  );
}

const court = await request(
  0,
  "resources/venues",
  {
    name: "dual" + tag,
    campus: 1,
    capacity: 2,
    opens: 0,
    closes: 24,
    fee: "0",
  },
  admin,
);
const statuses = await Promise.all(
  [0, 1].map((i) =>
    request(
      i,
      "resources/venues/" + court.id + "/status",
      { revision: 0, active: 0 },
      admin,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(statuses.map((x) => x.status).sort(), [200, 409]);
console.log("PASS V22 one state change across JVMs");

const courseUpdates = await Promise.all(
  [0, 1].map((i) =>
    request(
      i,
      "courses/" + p.id + "/price",
      { before: "100", price: String(105 + i), reason: "教研", revision: 0 },
      admin,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(courseUpdates.map((x) => x.status).sort(), [200, 409]);
console.log("PASS V23 one accepted price across JVMs");

const campaign24 = await request(
  0,
  "promotions/campaigns",
  {
    name: tag,
    discount: "3",
    threshold: "10",
    remaining: 1,
    expires: "2088-08-01T12:00",
  },
  admin,
);
const claims24 = await Promise.all(
  [0, 1].map((i) =>
    request(
      i,
      "promotions/campaigns/" + campaign24.id + "/claim",
      {},
      parent,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(claims24.map((x) => x.status).sort(), [200, 409]);
console.log("PASS V24 one remaining coupon across JVMs");

const ticket26 = await request(
  0,
  "support/tickets",
  { body: tag, category: "QUESTION" },
  parent,
);
const replyPath = "support/tickets/" + ticket26.id + "/replies";
const replies26 = await Promise.all(
  [0, 1].map((i) =>
    request(
      i,
      replyPath,
      { reply: tag + i, revision: 0 },
      admin,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(replies26.map((x) => x.status).sort(), [200, 409]);
assert.equal((await request(1, replyPath, null, parent)).items.length, 1);
console.log("PASS V26 one reply across JVMs");

// Across different tables, whichever operation gets the venue row first determines the outcome.
for (const i of [0, 1]) {
  const name = "race" + i + tag;
  const venue = await request(
    i,
    "resources/venues",
    { name, campus: 1, capacity: 2, opens: 0, closes: 24, fee: "0" },
    admin,
  );
  const disable = () =>
    request(
      i,
      "resources/venues/" + venue.id + "/status",
      { revision: 0, active: 0 },
      admin,
      randomUUID(),
      true,
    );
  const plan = () =>
    request(
      1 - i,
      "commands/schedule",
      {
        product: p.id,
        coach: teacher.id,
        venue: venue.id,
        starts: "2088-09-1" + i + "T09:00",
      },
      admin,
      randomUUID(),
      false,
      true,
    );
  const [off, slot] =
    i === 0
      ? await Promise.all([disable(), plan()])
      : (await Promise.all([plan(), disable()])).reverse();
  assert.deepEqual(
    [off.status, slot.status],
    off.status === 200 ? [200, 404] : [409, 200],
  );
  const current = (
    await request(1 - i, "resources/venues?q=" + name, null, admin)
  ).items[0];
  assert.equal(current.id, venue.id);
  assert.equal(+current.active, slot.status === 200 ? 1 : 0);
  assert.equal(current.revision, off.status === 200 ? 1 : 0);
  console.log("PASS V22 concurrent disable/schedule", off.status, slot.status);
}

const staff25 = await request(
  0,
  "staff/appointments",
  { login: "access" + tag, name: tag, password, role: "FINANCE" },
  admin,
);
const revokes = await Promise.all(
  [0, 1].map((i) =>
    request(
      i,
      "staff/accounts/" + staff25.id + "/revoke",
      { revision: 0, reason: "设备" + i },
      admin,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(revokes.map((x) => x.status).sort(), [200, 409]);
const account25 = (
  await request(0, "staff/accounts?q=access" + tag, null, admin)
).items[0];
assert.equal(account25.id, staff25.id);
assert.equal(+account25.revision, 1);
console.log(
  "PASS V25 concurrent session revocations increment account version once",
);

const signal = (
  await request(0, "workspace?section=MONITOR", null, admin)
).signals.find((x) => x.metric === "job_errors");
const thresholdChanges = await Promise.all(
  [0, 1].map((i) =>
    request(
      i,
      "operations/signals/threshold",
      {
        metric: signal.metric,
        revision: signal.revision,
        threshold: signal.threshold_value,
        reason: "并发阈值版本 " + tag,
      },
      admin,
      randomUUID(),
      true,
    ),
  ),
);
assert.deepEqual(thresholdChanges.map((x) => x.status).sort(), [200, 409]);
console.log(
  "PASS V30 concurrent threshold updates accept exactly one revision",
);
