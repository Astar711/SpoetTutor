// Join read-only one-second performance_schema snapshots to the request timeline.
import { readFileSync, writeFileSync } from "node:fs";
import assert from "node:assert/strict";
const run = process.argv[2] ?? "final";
assert.ok(["baseline", "tuned", "final"].includes(run));
const root = new URL("../验证记录/" + run + "/", import.meta.url);
const read = (file) => readFileSync(new URL(file, root), "utf8").trim();
const save = (file, data) => writeFileSync(new URL(file, root), data + "\n");
const start = JSON.parse(read("load.json")).startMs;
const latency = read("seconds.csv")
  .split(/\r?\n/)
  .slice(1)
  .map((line) => line.split(",").map(Number));
const timeline = new Map();
for (const line of read("io.tsv").split(/\r?\n/)) {
  const [stamp, kind, ...values] = line.split("\t");
  if (!timeline.has(stamp))
    timeline.set(stamp, { time: Number(stamp) - start / 1000 });
  const sample = timeline.get(stamp);
  assert.ok(!sample[kind], "Ambiguous or duplicate row");
  sample[kind] = values.map(Number);
}
const snapshots = Array.from(timeline.values()).filter(
  (x) => x.commit && x.innodb_log_file && x.innodb_data_file && x.binlog,
);
assert.ok(snapshots.length > 850, "Not enough complete I/O samples");
const round = (x) => Math.round(x * 10000) / 10000;
const ratio = (sum, count) => (count > 0 ? round(sum / count) : null);
const rows = [];
for (let i = 1; i < snapshots.length; i++) {
  const a = snapshots[i - 1],
    b = snapshots[i];
  const row = { from: round(a.time), to: round(b.time) };
  for (const [key, source, offset] of [
    ["commit", "commit", 0],
    ["redoWrite", "innodb_log_file", 0],
    ["redoMisc", "innodb_log_file", 2],
    ["binlogWrite", "binlog", 0],
    ["binlogMisc", "binlog", 2],
    ["dataWrite", "innodb_data_file", 0],
    ["dataMisc", "innodb_data_file", 2],
  ]) {
    const delta = (j) => b[source][offset + j] - a[source][offset + j];
    const count = delta(0),
      time = delta(1);
    assert.ok(count >= 0 && time >= 0, "File counter reset");
    row[key + "Count"] = count;
    row[key + "Ms"] = round(time);
    row[key + "AvgMs"] = ratio(time, count);
  }
  const secs = latency.filter(([s]) => s + 0.5 >= a.time && s + 0.5 < b.time);
  row.peakSecondP95Ms = secs.length ? Math.max(...secs.map((r) => r[3])) : null;
  rows.push(row);
}
function summarize(subset) {
  const sum = (key) => subset.reduce((a, b) => a + b[key], 0);
  const result = {
    intervals: subset.length,
    withSecondOver1s: subset.filter((x) => x.peakSecondP95Ms > 1000).length,
  };
  for (const key of [
    "commit",
    "redoMisc",
    "binlogMisc",
    "redoWrite",
    "binlogWrite",
    "dataWrite",
    "dataMisc",
  ]) {
    result[key + "AvgMs"] = ratio(sum(key + "Ms"), sum(key + "Count"));
  }
  return result;
}
const sample = rows.filter(
  (x) => x.to - x.from >= 0.8 && x.to - x.from <= 1.25 && x.commitCount > 0,
);
const result = {
  firstSecond: rows[0].from,
  lastSecond: rows.at(-1).to,
  completeSnapshots: snapshots.length,
  excludedIntervals: rows.length - sample.length,
  commitBelow5ms: summarize(sample.filter((x) => x.commitAvgMs < 5)),
  commit5to20ms: summarize(
    sample.filter((x) => x.commitAvgMs >= 5 && x.commitAvgMs < 20),
  ),
  commitAtLeast20ms: summarize(sample.filter((x) => x.commitAvgMs >= 20)),
  slowestCommit: sample
    .slice()
    .sort((a, b) => b.commitAvgMs - a.commitAvgMs)[0],
};
save(
  "io-windows.csv",
  [
    Object.keys(rows[0]).join(","),
    ...rows.map((row) => Object.values(row).join(",")),
  ].join("\n"),
);
save("io-summary.json", JSON.stringify(result, null, 2));
console.log(result);
