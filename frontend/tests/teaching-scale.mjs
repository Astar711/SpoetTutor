import assert from "node:assert/strict";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
assert.equal(process.env.SERVER_PORT, "18084");
const root = "http://127.0.0.1:18084/api/v1/";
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
const legacy =
  "dashboard?includeTrade=false&includeBooking=false&includePasses=false";
const slim = legacy + "&includeTeaching=false";
const first = "teaching/records?child=1&limit=20";
const tail = "teaching/records?child=1&cursor=21&limit=20";
const tasks = "teaching/assignments?child=1&state=OPEN&limit=20";
const item = "teaching/records/10000";
const paths = [legacy, slim, first, tail, tasks, item];
const oldest = await send("teaching/assignments?q=oldest&child=1");
assert.deepEqual(
  oldest.value.items.map((x) => x.id),
  ["1"],
);
const samples = Object.fromEntries(paths.map((key) => [key, []]));
for (let n = 0; n < 35; n++) {
  for (const path of n % 2 ? [...paths].reverse() : paths) {
    const { value, bytes, ms } = await send(path);
    if (path === legacy) {
      assert.equal(value.records.length, 300);
      assert.equal(value.assignments.length, 300);
      assert.ok(!value.records.some((c) => c.id === "1"));
      assert.equal(value.records[0].previous_result, 240);
    }
    if (path === slim)
      assert.ok(!value.records && !value.assignments && !value.standards);
    if (path === first || path === tasks)
      assert.equal(value.nextCursor, "9981");
    if (path === first || path === item) {
      const row = path === first ? value.items[0] : value;
      assert.equal(row.previous_result, 240);
      assert.equal(row.result, 210);
    }
    if (path === tail) {
      assert.deepEqual(
        value.items.map((x) => x.id),
        Array.from({ length: 20 }, (_, i) => String(20 - i)),
      );
      assert.equal(value.items[19].previous_result, null);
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
  records: 10000,
  assignments: 10000,
  concurrency: 1,
  warmups: 5,
  samples: 30,
  results,
});
await save("samples.json", samples);
console.log(
  "PASS history, deep cursors, slim dashboard and scoped comparison",
  results,
);
