import { strict as assert } from "node:assert";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";

assert.equal(process.env.SERVER_PORT, "18085");
const root = "http://127.0.0.1:18085/api/v1/";
const login = await fetch(root + "login", {
  method: "POST",
  headers: { "X-Sport": "1", "Content-Type": "application/json" },
  body: JSON.stringify({
    login: "parent",
    password: "Sprint2026!",
    role: "STUDENT",
  }),
});
assert.equal(login.status, 200);
const headers = { Authorization: "Bearer " + (await login.json()).token };
async function get(path) {
  const start = performance.now();
  const response = await fetch(root + path, {
    headers,
    signal: AbortSignal.timeout(15000),
  });
  const body = await response.arrayBuffer();
  const ms = performance.now() - start;
  assert.equal(response.status, 200, path);
  return { data: JSON.parse(Buffer.from(body)), bytes: body.byteLength, ms };
}
const full = "dashboard?includeTrade=false";
const slim = full + "&includeBooking=false";
const first = "booking/slots?from=2042-01-01&limit=20";
const visits = "booking/entries?window=UPCOMING&limit=20";
const old = (await get(full)).data;
assert.deepEqual(
  [old.slots.length, old.entries.length, old.watches.length],
  [600, 500, 100],
);
assert.ok(
  !old.slots.some((s) => s.id === "101000") &&
    !old.entries.some((e) => e.id === "1") &&
    !old.watches.some((w) => w.id === "1"),
);
const page = async (path) => (await get(path)).data;
assert.equal((await page(visits)).items[0].id, "1");
assert.equal(
  (await page("booking/entries/1/alternatives?limit=2&from=2042-01-01"))
    .items[0].id,
  "2201",
);
const lastDate = new Date(Date.UTC(2042, 0, 1) + 9999 * 86400000)
  .toISOString()
  .slice(0, 10);
const last = "booking/slots?from=" + lastDate + "&to=" + lastDate;
assert.equal((await page(last)).items.at(-1).id, "101000");
// Boundary after the first 99,980 generated lessons, taken from a real page.
const prior = new Date(Date.UTC(2042, 0, 1) + 9996 * 86400000)
  .toISOString()
  .slice(0, 10);
const boundary = await page("booking/slots?from=" + prior + "&limit=20");
assert.equal(boundary.items.at(-1).id, "100980");
assert.ok(boundary.nextCursor);
const deep = first + "&cursor=" + encodeURIComponent(boundary.nextCursor);
const tail = await page(deep);
assert.deepEqual(
  tail.items.map((s) => s.id),
  Array.from({ length: 20 }, (_, i) => String(100981 + i)),
);
assert.equal(tail.nextCursor, null);
const ids = [];
let cursor = null;
do {
  const result = await page(
    "booking/watches?limit=20" +
      (cursor ? "&cursor=" + encodeURIComponent(cursor) : ""),
  );
  ids.push(...result.items.map((r) => r.id));
  cursor = result.nextCursor;
  assert.ok(ids.length <= 201);
} while (cursor);
assert.deepEqual(
  ids,
  Array.from({ length: 201 }, (_, i) => String(201 - i)),
);
const paths = [
  full,
  slim,
  first,
  visits,
  last,
  deep,
  "booking/entries/1/alternatives?limit=2&from=2042-01-01",
];
const samples = Object.fromEntries(paths.map((path) => [path, []]));
for (let i = 0; i < 35; i++) {
  for (const path of i % 2 ? [...paths].reverse() : paths) {
    const { data, bytes, ms } = await get(path);
    if (path === slim) assert.ok(!data.slots && !data.entries && !data.watches);
    if (path === first || path === visits || path === deep)
      assert.equal(data.items.length, 20);
    if (i >= 5) samples[path].push({ ms, bytes });
  }
}
const stats = {
  syntheticSlots: 100000,
  entries: 1200,
  watches: 201,
  concurrency: 1,
  warmups: 5,
  samples: 30,
  results: {},
};
for (const path of paths) {
  const rows = samples[path];
  const times = rows.map((r) => r.ms).sort((x, y) => x - y);
  const percentile = (q) =>
    Number(times[Math.ceil(rows.length * q) - 1].toFixed(2));
  stats.results[path] = {
    p50: percentile(0.5),
    p95: percentile(0.95),
    p99: percentile(0.99),
    bytes: Math.round(rows.reduce((n, r) => n + r.bytes, 0) / rows.length),
  };
}
await writeFile(join(process.argv[2], "samples.json"), JSON.stringify(samples));
await writeFile(
  join(process.argv[2], "summary.json"),
  JSON.stringify(stats, null, 2),
);
console.log(stats);
