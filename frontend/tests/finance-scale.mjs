import assert from "node:assert/strict";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
assert.equal(process.env.SERVER_PORT, "18085");
const root = "http://127.0.0.1:18085/api/v1/";
const headers = { "Content-Type": "application/json", "X-Sport": "1" };
async function send(path, data) {
  const start = performance.now();
  const r = await fetch(root + path, {
    method: data ? "POST" : "GET",
    headers: { ...headers, "Idempotency-Key": randomUUID() },
    body: data ? JSON.stringify(data) : undefined,
    signal: AbortSignal.timeout(12000),
  });
  const bytes = await r.arrayBuffer();
  const ms = performance.now() - start;
  assert.equal(r.status, 200, path);
  return { value: JSON.parse(Buffer.from(bytes)), bytes: bytes.byteLength, ms };
}
const login = await fetch(root + "login", {
  method: "POST",
  headers,
  body: JSON.stringify({
    login: "finance",
    password: "Sprint2026!",
    role: "FINANCE",
  }),
});
assert.equal(login.status, 200);
headers.Cookie = login.headers.get("set-cookie").split(";")[0];
const legacy =
  "dashboard?includeTrade=false&includeBooking=false&includePasses=false&includeTeaching=false";
const slim = legacy + "&includeFinance=false";
const first = "finance/earnings?coach=3&period=2025-09&limit=20";
const tail = first + "&cursor=21";
const cash = "finance/cash?limit=20";
const expenses = "finance/expenses?limit=20";
const summary = "finance/summary";
const paths = [legacy, slim, first, tail, cash, expenses, summary];
const samples = Object.fromEntries(paths.map((key) => [key, []]));
for (let n = 0; n < 35; n++) {
  for (const path of n % 2 ? [...paths].reverse() : paths) {
    const { value, bytes, ms } = await send(path);
    if (path === legacy) {
      assert.equal(value.lines.length, 500);
      assert.ok(!value.lines.some((row) => row.coach === "3"));
      assert.equal(value.differences.length, 200);
      assert.equal(value.cash.length, 500);
    }
    if (path === slim)
      assert.ok(!value.lines && !value.cash && !value.bills && !value.totals);
    if (path === first || path === cash) assert.equal(value.nextCursor, "9981");
    if (path === expenses) assert.equal(value.nextCursor, "19981");
    if (path === summary) {
      assert.equal(value.totals.net, 100000);
      assert.equal(value.totals.costs, 20000);
      assert.equal(value.orderDifferences, 0);
      assert.equal(value.channelDifferences, 207);
    }
    if (path === tail) {
      assert.deepEqual(
        value.items.map((x) => x.id),
        Array.from({ length: 20 }, (_, i) => String(20 - i)),
      );
      assert.equal(value.nextCursor, null);
    }
    if (n >= 5) samples[path].push({ bytes, ms });
  }
}
const results = {};
for (const [path, rows] of Object.entries(samples)) {
  const t = rows.map((x) => x.ms).sort((a, b) => a - b);
  results[path] = {
    p50: +t[14].toFixed(2),
    p95: +t[28].toFixed(2),
    p99: +t[29].toFixed(2),
    bytes: rows[0].bytes,
  };
}
const save = (name, data) =>
  writeFile(join(process.argv[2], name), JSON.stringify(data, null, 2) + "\n");
await save("summary.json", {
  earnings: 10000,
  expenses: 10000,
  cash: 10000,
  concurrency: 1,
  warmups: 5,
  samples: 30,
  results,
});
await save("samples.json", samples);
console.log(
  "PASS earnings, expenses, cash, deep cursors and uncapped difference count",
  results,
);
