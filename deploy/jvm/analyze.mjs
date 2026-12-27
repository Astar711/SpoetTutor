import { readFile, writeFile } from "node:fs/promises";
import assert from "node:assert/strict";
import { join } from "node:path";
const dir = process.argv[2];
const cases = [
  "platform-12-448",
  "virtual-12-448",
  "platform-4-448",
  "virtual-4-448",
  "platform-12-224",
];
const rows = [];
function pct(xs, p) {
  return xs.toSorted((a, b) => a - b)[Math.ceil((xs.length * p) / 100) - 1];
}
for (const [index, name] of [...cases, ...cases.toReversed()].entries()) {
  const label = index + 1 + "-" + name;
  const s = JSON.parse(await readFile(join(dir, label + ".json"), "utf8"));
  assert.equal(s.label, label);
  assert.equal(s.read.length, 960);
  assert(s.read.every((x) => Number.isFinite(x) && x > 0));
  assert.equal(s.races.length, 5);
  for (const race of s.races) {
    assert.equal(race.length, 12);
    assert.ok(race.every((x) => Number.isFinite(x.ms) && x.ms > 0));
    assert.equal(race.filter((x) => x.status === 200).length, 1);
    assert.equal(race.filter((x) => x.status === 409).length, 11);
  }
  const delta = (k) => (s.after[k] ?? 0) - (s.before[k] ?? 0);
  const count = delta("hikaricp_connections_acquire_seconds_count");
  assert(count >= 960);
  const round = (n) => +n.toFixed(3);
  const attempts = s.races.flat();
  const race = attempts.map((x) => x.ms);
  const byStatus = (status) =>
    attempts.filter((x) => x.status === status).map((x) => x.ms);
  rows.push({
    label,
    rps: round(960000 / s.elapsed),
    p50: pct(s.read, 50),
    p95: pct(s.read, 95),
    p99: pct(s.read, 99),
    borrowMs: round(
      (1000 * delta("hikaricp_connections_acquire_seconds_sum")) / count,
    ),
    timeouts: delta("hikaricp_connections_timeout_total"),
    cpuMs: round(delta("process_cpu_time_ns_total") / 1e6),
    gc: delta("jvm_gc_pause_seconds_count"),
    pauseMs: round(1000 * delta("jvm_gc_pause_seconds_sum")),
    raceP95: pct(race, 95),
    winnerP50: pct(byStatus(200), 50),
    conflictP50: pct(byStatus(409), 50),
    vt: s.events.VirtualThreadStart,
    pinned: s.events.VirtualThreadPinned,
  });
}
console.table(rows);
await writeFile(
  join(dir, "summary.json"),
  JSON.stringify(rows, null, 2) + "\n",
);
