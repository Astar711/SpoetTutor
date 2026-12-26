import assert from "node:assert/strict";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
assert.equal(process.env.SERVER_PORT, "18086");
const root = "http://127.0.0.1:18086/api/v1/";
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
const session = await send("login", {
  login: "parent",
  password: "Sprint2026!",
  role: "STUDENT",
});
headers.Authorization = "Bearer " + session.value.token;
const legacy = "dashboard?includeTrade=false&includeBooking=false";
const slim = legacy + "&includePasses=false";
const eligible = "passes?child=1&slot=1";
const tail = "passes?child=1&cursor=21&limit=20";
const paths = [legacy, slim, "passes?limit=20", tail, eligible];
const samples = Object.fromEntries(paths.map((key) => [key, []]));
for (let n = 0; n < 35; n++) {
  for (const path of n % 2 ? [...paths].reverse() : paths) {
    const { value, bytes, ms } = await send(path);
    if (path === legacy) {
      assert.equal(value.passes.length, 300);
      assert.ok(!value.passes.some((c) => c.id === "1"));
    }
    if (path === slim) assert.ok(!value.passes && !value.extensions);
    if (path === eligible)
      assert.deepEqual(
        value.items.map((x) => x.id),
        ["1"],
      );
    if (path === tail)
      assert.deepEqual(
        value.items.map((x) => x.id),
        Array.from({ length: 20 }, (_, i) => String(20 - i)),
      );
    if (path === "passes?limit=20") assert.equal(value.nextCursor, "9981");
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
  cards: 10000,
  concurrency: 1,
  warmups: 5,
  samples: 30,
  results,
});
await save("samples.json", samples);
const order = { product: 1, slot: 1, pass_id: 1, child: 1 };
await send("orders/quotes", order);
const log = async () => (await send("passes/1/journal")).value.items;
assert.equal((await log()).length, 1);
assert.equal((await log())[0].availableAfter, null);
await send("orders", { ...order, expected: 0 });
assert.deepEqual(
  (await log()).map((e) => [e.action, e.availableAfter]),
  [
    ["FREEZE", 9],
    ["ISSUE", null],
  ],
);
console.log("PASS 10000 cards, old history, eligibility and checkout", results);
