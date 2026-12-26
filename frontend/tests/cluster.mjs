import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
const tag = randomUUID().slice(0, 10);
const password = "Sprint2026!";
const url = (i) => "http://127.0.0.1:" + (18080 + (i % 2)) + "/api/v1/";
async function request(i, path, body, auth = {}, nonce = randomUUID()) {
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
  if (!r.ok && !(path === "commands/order" && r.status === 409))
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
  children.map((c, i) => run(i, "order", payload(c.id), parent)),
);
const elapsed = performance.now() - first;
assert.equal(results.filter((r) => r.status === 200).length, 1);
assert.equal(results.filter((r) => r.status === 409).length, 31);
const winner = results.find((x) => x.id);
const retry = randomUUID();
await Promise.all(
  Array.from({ length: 12 }, (_, i) =>
    run(i, "pay", { id: winner.id }, parent, retry),
  ),
);
const state = await request(1, "dashboard", null, parent);
const ledger = await request(0, "dashboard", null, admin);
assert.equal(
  state.entries.filter((e) => e.slot === slot.id && e.state === "BOOKED")
    .length,
  1,
);
assert.equal(ledger.cash.filter((c) => c.order_id === winner.id).length, 1);
console.log(
  "PASS two JVMs shared MySQL + Redis: 32 children in one family, one slot, 1 booked, 31 conflicts, 12 payment retries, 1 cash row; burst wall time " +
    elapsed.toFixed(1) +
    " ms",
);
for (let i = 0; i < 20; i++) {
  const d = await request(i, "dashboard", null, parent);
  const notices = d.notices.filter((x) => x.body.includes(tag));
  if (notices.length) {
    assert.equal(notices.length, 1);
    console.log("PASS only one matching notice in recipient inbox");
    process.exit(0);
  }
  await new Promise((resolve) => setTimeout(resolve, 1000));
}
throw Error("delivery timeout");
