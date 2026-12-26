// Offline summary, also usable with a partial run. Input contains only local aggregate telemetry.
import { readFileSync, writeFileSync, existsSync } from "node:fs";
import assert from "node:assert/strict";
const run = process.argv[2];
assert.ok(["baseline", "tuned", "final"].includes(run));
const dir = new URL("../验证记录/" + run + "/", import.meta.url);
const file = (name) => new URL(name, dir);
function lines(name) {
  const src = readFileSync(file(name), "utf8").trim().split(/\r?\n/);
  return src.filter(Boolean);
}
const probes = lines("probes.jsonl").map((x) => JSON.parse(x));
const report = existsSync(file("load.json"))
  ? JSON.parse(readFileSync(file("load.json"), "utf8"))
  : null;
const t0 = report?.startMs || probes[0].ms;
const end =
  t0 + (report ? report.stages[0].elapsed * 1000 : probes.at(-1).ms - t0);
const currentLog = new URL("../logs/perf-" + run + ".log", import.meta.url);
const gcLog = existsSync(currentLog) ? currentLog : new URL("../perf-" + run + ".log", import.meta.url);
const pauses = [];
if (existsSync(gcLog)) {
  for (const line of readFileSync(gcLog, "utf8").split(/\r?\n/)) {
    const d = line.match(/^\[([^\]]+)\]/);
    const gc = line.match(/Pause .*? ([\d.]+)ms\s*$/);
    const sp = line.match(/Total: (\d+) ns/);
    if (!d || !(gc || sp)) continue;
    const ms = Date.parse(d[1]);
    if (ms < t0 || ms > end) continue;
    pauses.push({
      ms,
      kind: gc ? "gc" : "safepoint",
      durationMs: gc ? +gc[1] : +sp[1] / 1e6,
    });
  }
} else if (existsSync(file("pauses.json")))
  pauses.push(...JSON.parse(readFileSync(file("pauses.json"), "utf8")));
const text = new Map(),
  snapshots = [];
let cur = { sql: {}, counters: {} };
for (const line of lines("db.tsv")) {
  const [type, ...r] = line.split("\t");
  if (type === "key") text.set(r[0], r[1]?.replaceAll("`", ""));
  if (type === "sql") cur.sql[r[1]] = r.slice(2).map(Number);
  if (type === "db") cur.counters[r[1].toLowerCase()] = Number(r[2]);
  if (type === "end") {
    snapshots.push({ ...cur, ms: +r[1] * 1000 });
    cur = { sql: {}, counters: {} };
  }
}
assert.ok(
  snapshots.length >= 2 && Object.keys(snapshots.at(-1).sql).length > 1,
  "Need multiple database snapshots",
);
const round = (v, digits = 3) => Math.round(v * 10 ** digits) / 10 ** digits;
function sqlDelta(a, b) {
  return Object.entries(b.sql)
    .map(([key, now]) => {
      const [calls, time, examined, sent, locks, unindexed, , tmpDisk] =
        now.map((v, i) => v - (a.sql[key]?.[i] || 0));
      return {
        digest: key.slice(0, 12),
        calls,
        timeMs: round(time),
        avgMs: round(time / calls, 4),
        examined,
        sent,
        scannedPerCall: round(examined / calls, 1),
        lockMs: round(locks),
        unindexed,
        tmpDisk,
        sql: text.get(key) || "",
      };
    })
    .filter((x) => x.calls > 0 && !/^SELECT SLEEP\s*\(/i.test(x.sql))
    .sort((x, y) => y.timeMs - x.timeMs);
}
const max = (values) => values.reduce((a, b) => Math.max(a, b), 0);
const sum = (values) => values.reduce((a, b) => a + b, 0);
const avg = (values) => round(sum(values) / values.length, 4);
const high = (values, q) =>
  values.slice().sort((a, b) => a - b)[Math.ceil(q * values.length) - 1];
const closest = (array, ms) =>
  array.reduce((a, b) => (Math.abs(b.ms - ms) < Math.abs(a.ms - ms) ? b : a));
const seconds = report
  ? lines("seconds.csv")
      .slice(1)
      .map((s) => s.split(",").map(Number))
  : [];
function stats(start, finish) {
  const a = closest(probes, start),
    b = closest(probes, finish);
  const pts = probes.filter((x) => x.ms >= start && x.ms <= finish);
  const d = (key) =>
    b["hikaricp_connections_" + key] - a["hikaricp_connections_" + key];
  const acq = d("acquire_seconds_count"),
    ret = d("usage_seconds_count");
  const pause = (k) =>
    pauses
      .filter((x) => x.kind === k && x.ms >= start && x.ms < finish)
      .map((x) => x.durationMs);
  const x = closest(snapshots, start),
    y = closest(snapshots, finish);
  const db = (k) => y.counters[k] - x.counters[k];
  const groups = sqlDelta(x, y);
  const p = pts.map((v) => v.hikaricp_connections_pending);
  const sqlTop = groups.slice(0, 3).map((row) => [row.digest, row.timeMs]);
  const delays = seconds.filter(
    ([s]) => s >= (start - t0) / 1000 && s < (finish - t0) / 1000,
  );
  const slow = delays.sort((a, b) => b[3] - a[3])[0];
  return {
    peakPending: max(p),
    waitingSamples: p.filter((v) => v > 0).length,
    samples: p.length,
    meanPending: avg(p),
    p95Pending: high(p, 0.95),
    activeAvg: avg(pts.map((v) => v.hikaricp_connections_active)),
    saturated: pts.filter(
      (v) => v.hikaricp_connections_active === v.hikaricp_connections_max,
    ).length,
    borrows: acq,
    meanAcquireMs: round((1000 * d("acquire_seconds_sum")) / acq, 4),
    meanHoldMs: round((1000 * d("usage_seconds_sum")) / ret, 4),
    totalAcquireSec: round(d("acquire_seconds_sum")),
    totalUsageSec: round(d("usage_seconds_sum")),
    timeouts: d("timeout_total"),
    maxProbeLagMs: max(pts.map((p) => p.deltaMs)),
    nodeLagMaxMs: max(pts.map((p) => p.lagMaxMs)),
    gcCount: pause("gc").length,
    gcTotalMs: round(sum(pause("gc"))),
    gcMaxMs: round(max(pause("gc"))),
    safeMaxMs: round(max(pause("safepoint"))),
    cpuAvg: avg(pts.map((v) => v.system_cpu_usage)),
    javaCpuAvg: avg(pts.map((v) => v.process_cpu_usage)),
    cpuPeak: round(max(pts.map((v) => v.system_cpu_usage))),
    dbRowWaits: db("innodb_row_lock_waits"),
    dbRowWaitMs: db("innodb_row_lock_time"),
    dbLogWaits: db("innodb_log_waits"),
    dbDiskReads: db("innodb_buffer_pool_reads"),
    commitAvgMs: groups.find((g) => g.sql === "COMMIT")?.avgMs ?? null,
    pendingEvents: b.event_pending,
    eventAgeSec: b.event_age,
    sqlCalls: sum(groups.map((v) => v.calls)),
    sqlTimeMs: round(sum(groups.map((v) => v.timeMs))),
    sqlExamined: sum(groups.map((v) => v.examined)),
    sqlTop,
    worstSecond: slow?.[0],
    worstSecondP95: slow?.[3],
  };
}
const first = snapshots[0],
  last = snapshots.at(-1);
const sql = sqlDelta(first, last);
const total = stats(t0, end);
const windows = Array.from(
  {
    length: report?.stages[0].windows.length ?? Math.floor((end - t0) / 60000),
  },
  (_, i) => ({
    ...report?.stages[0].windows[i],
    minute: i + 1,
    ...stats(t0 + i * 60000, Math.min(end, t0 + (i + 1) * 60000)),
  }),
);
const intervals = [];
for (let i = 1; i < probes.length; i++) {
  const a = probes[i - 1],
    b = probes[i];
  const delta = (k) =>
    b["hikaricp_connections_" + k] - a["hikaricp_connections_" + k];
  const average = (k) =>
    round(
      (1000 * delta(k + "_seconds_sum")) / (delta(k + "_seconds_count") || 1),
    );
  const bucket = seconds.filter(
    ([s]) => t0 + 1000 * (s + 0.5) >= a.ms && t0 + 1000 * (s + 0.5) < b.ms,
  );
  intervals.push({
    second: round((b.ms - t0) / 1000),
    pending: b.hikaricp_connections_pending,
    active: b.hikaricp_connections_active,
    acquireMs: average("acquire"),
    holdMs: average("usage"),
    maxOneSecP95: max(bucket.map((r) => r[3])),
    pauseMs: round(
      sum(
        pauses
          .filter((p) => p.kind === "safepoint" && p.ms >= a.ms && p.ms < b.ms)
          .map((p) => p.durationMs),
      ),
    ),
    cpu: round(b.system_cpu_usage),
    lag: b.lagMaxMs,
    backlog: b.event_pending,
  });
}
const sorted = intervals.slice().sort((a, b) => a.acquireMs - b.acquireMs);
const quarter = Math.floor(sorted.length / 4);
function band(list) {
  return Object.fromEntries(
    Object.keys(intervals[0])
      .slice(1)
      .map((k) => [k, avg(list.map((r) => r[k]))]),
  );
}
// Timestamp deltas are actual probe boundaries. SQL time is summed across sessions.
const databaseWindows = [];
for (let i = 1; i < snapshots.length; i++) {
  const a = snapshots[i - 1],
    b = snapshots[i];
  const delta = (k) => b.counters[k] - a.counters[k];
  const subset = sqlDelta(a, b);
  const commit = subset.find((q) => q.sql === "COMMIT");
  const from = closest(probes, a.ms),
    to = closest(probes, b.ms);
  if (!commit || from === to) continue;
  const diff = (k) =>
    to["hikaricp_connections_" + k] - from["hikaricp_connections_" + k];
  const range = probes.filter((p) => p.ms > from.ms && p.ms <= to.ms);
  const sqlMs = sum(subset.map((s) => s.timeMs));
  const p95list = seconds.filter(
    ([s]) => t0 + 1000 * (s + 0.5) >= a.ms && t0 + 1000 * (s + 0.5) < b.ms,
  );
  databaseWindows.push({
    from: round((a.ms - t0) / 1000),
    to: round((b.ms - t0) / 1000),
    commits: commit.calls,
    commitAvgMs: commit.avgMs,
    sqlElapsedMs: round(sqlMs),
    commitSharePct: round((100 * commit.timeMs) / sqlMs, 2),
    fsyncs: delta("innodb_data_fsyncs"),
    dbRowWaitMs: delta("innodb_row_lock_time"),
    dbRowWaits: delta("innodb_row_lock_waits"),
    acquired: diff("acquire_seconds_count"),
    acquireMs: round(
      (1000 * diff("acquire_seconds_sum")) / diff("acquire_seconds_count"),
    ),
    holdMs: round(
      (1000 * diff("usage_seconds_sum")) / diff("usage_seconds_count"),
    ),
    pendingMax: max(range.map((p) => p.hikaricp_connections_pending)),
    maxOneSecP95: max(p95list.map((v) => v[3])),
    safeMaxMs: round(
      max(
        pauses
          .filter((p) => p.kind === "safepoint" && p.ms > a.ms && p.ms <= b.ms)
          .map((p) => p.durationMs),
      ),
    ),
    cpuAvg: avg(range.map((p) => p.system_cpu_usage)),
    messages: to.event_pending,
  });
}
// Compare equal-duration windows. Exclude the partial tail and do not pool the per-second quantiles.
const complete = databaseWindows.filter(
  (w) => w.to - w.from >= 9 && w.to - w.from <= 11,
);
const summarize = (rows) => ({
  count: rows.length,
  acquireMeanMs: rows.length ? avg(rows.map((w) => w.acquireMs)) : null,
  holdMeanMs: rows.length ? avg(rows.map((w) => w.holdMs)) : null,
  windowsWithSecondOver1s: rows.filter((w) => w.maxOneSecP95 > 1000).length,
});
const diagnostic = {
  secondsMeasured: seconds.length,
  secondsOver1s: seconds.filter((row) => row[3] > 1000).length,
  minutesOver1s: windows.filter((w) => w.p95 > 1000).map((w) => w.minute),
  rowWaitsPer10kOrders: report
    ? round((10000 * total.dbRowWaits) / report.invariants.checked)
    : null,
  commitsPerOrder: report
    ? round(
        sql.find((q) => q.sql === "COMMIT").calls / report.invariants.checked,
      )
    : null,
  commitBelow5ms: summarize(complete.filter((w) => w.commitAvgMs < 5)),
  commit5to20ms: summarize(
    complete.filter((w) => w.commitAvgMs >= 5 && w.commitAvgMs < 20),
  ),
  commitAtLeast20ms: summarize(complete.filter((w) => w.commitAvgMs >= 20)),
  slowestCommitWindow: complete
    .slice()
    .sort((a, b) => b.commitAvgMs - a.commitAvgMs)[0],
};
const metrics = {
  total,
  diagnostic,
  windows,
  sql,
  byMeanAcquire: {
    lowestQuarter: band(sorted.slice(0, quarter)),
    highestQuarter: band(sorted.slice(-quarter)),
  },
  worstWindows: intervals
    .slice()
    .sort((a, b) => b.maxOneSecP95 - a.maxOneSecP95)
    .slice(0, 6),
};

console.log(total);
for (const row of sql.slice(0, 12))
  console.log(
    row.digest,
    row.calls,
    row.timeMs,
    row.scannedPerCall,
    row.sql.slice(0, 90),
  );
if (report) {
  assert.equal(report.stages.length, 1);
  assert.equal(
    seconds.reduce((count, row) => count + row[1], 0),
    report.stages[0].requests,
  );
  assert.ok(
    databaseWindows.length > 0 &&
      complete.length >= report.profile.seconds / 10 - 2,
  );
  assert.ok(
    total.samples > 1 &&
      total.borrows > 0 &&
      total.meanHoldMs > 0 &&
      total.gcCount > 0 &&
      sql.length > 5,
  );
  writeFileSync(
    file("database-windows.csv"),
    [
      Object.keys(databaseWindows[0]).join(","),
      ...databaseWindows.map((row) => Object.values(row).join(",")),
    ].join("\n") + "\n",
  );
  writeFileSync(
    file("intervals.csv"),
    [
      Object.keys(intervals[0]).join(","),
      ...intervals.map((row) => Object.values(row).join(",")),
    ].join("\n") + "\n",
  );
  writeFileSync(file("analysis.json"), JSON.stringify(metrics, null, 2) + "\n");
  writeFileSync(file("pauses.json"), JSON.stringify(pauses) + "\n");
}
