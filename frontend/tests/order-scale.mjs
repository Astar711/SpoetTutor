import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";

assert.equal(process.env.SERVER_PORT, "18084");
const root = "http://127.0.0.1:18084/api/v1/";
let auth = {};
async function call(path, data) {
  const start = performance.now();
  const response = await fetch(root + path, {
    method: data ? "POST" : "GET",
    headers: {
      "X-Sport": "1",
      "Idempotency-Key": randomUUID(),
      "Content-Type": "application/json",
      ...auth,
    },
    body: data && JSON.stringify(data),
    signal: AbortSignal.timeout(15000),
  });
  const bytes = await response.arrayBuffer();
  const ms = performance.now() - start;
  assert.equal(response.status, 200, path + " HTTP " + response.status);
  return {
    value: JSON.parse(Buffer.from(bytes).toString()),
    ms,
    bytes: bytes.byteLength,
    cookie: response.headers.get("set-cookie")?.split(";")[0],
  };
}
const login = await call("login", {
  login: "parent",
  password: "Sprint2026!",
  role: "STUDENT",
});
auth = { Authorization: "Bearer " + login.value.token };
const old = (await call("dashboard")).value;
assert.equal(old.orders.length, 300);
assert.equal(old.passes.length, 300);
assert.ok(
  !old.orders.some((o) => o.id === "1") &&
    !old.passes.some((p) => p.origin === "1"),
);
const one = (
  await call("orders?code=LAB-1&student=" + encodeURIComponent("小林"))
).value;
assert.equal(one.items.length, 1);
assert.equal(one.items[0].id, "1");
assert.equal((await call("orders/1")).value.card.available, 10);
const last = (await call("orders?before=21")).value;
assert.equal(last.items.length, 20);
assert.equal(last.items[19].id, "1");
assert.ok(!last.nextCursor);
const paths = [
  "dashboard",
  "dashboard?includeTrade=false",
  "orders?limit=20",
  "orders?before=21",
  "orders?code=LAB-1",
];
const stats = {};
for (const path of paths) stats[path] = [];
// Interleave the paths and alternate direction to limit fixed-order bias.
for (let i = 0; i < 45; i++) {
  for (const path of i % 2 ? [...paths].reverse() : paths) {
    const { ms, bytes, value } = await call(path);
    if (path === "dashboard?includeTrade=false")
      assert.ok(!("orders" in value));
    if (i >= 5) stats[path].push({ ms, bytes });
  }
}
const summary = {
  orders: 1000000,
  warmups: 5,
  samplesPerPath: 40,
  concurrency: 1,
  results: {},
};
for (const [path, rows] of Object.entries(stats)) {
  const sorted = rows.map((r) => r.ms).sort((a, b) => a - b);
  const p = (q) => Number(sorted[Math.ceil(q * sorted.length) - 1].toFixed(2));
  summary.results[path] = {
    p50Ms: p(0.5),
    p95Ms: p(0.95),
    p99Ms: p(0.99),
    meanBytes: Math.round(rows.reduce((s, r) => s + r.bytes, 0) / rows.length),
  };
}
await writeFile(
  join(process.argv[2], "summary.json"),
  JSON.stringify(summary, null, 2),
);
await writeFile(join(process.argv[2], "samples.json"), JSON.stringify(stats));
console.log(summary);
const preview = (await call("orders/1/refund-preview", { units: 5 })).value;
assert.equal(preview.amount, 650);
const r = await call("orders/1/refunds", {
  units: 5,
  reason: "历史记录回归",
  expected: 650,
});
auth = {};
const staff = await call("login", {
  login: "finance",
  role: "FINANCE",
  password: "Sprint2026!",
});
auth = { Cookie: staff.cookie };
await call("refunds/" + r.value.id + "/decision", { approve: true });
const after = (await call("orders/1")).value;
assert.equal(after.order.refunded, 650);
assert.equal(after.card.available, 5);
assert.equal(after.refunds.items[0].state, "DONE");
