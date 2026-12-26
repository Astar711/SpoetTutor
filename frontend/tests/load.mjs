// Intentionally fixed to the isolated loopback QA port. No production target override.
import { randomUUID } from "node:crypto";
import { writeFile, readFile } from "node:fs/promises";
import { setTimeout as sleep } from "node:timers/promises";
import assert from "node:assert/strict";
const soak = process.argv.includes("--sustained");
const root = soak
  ? "http://127.0.0.1:18084/api/v1/"
  : "http://127.0.0.1:18080/api/v1/";
let epoch,
  setupLimits = 0;
const run = randomUUID().slice(0, 8);
const key = await readFile(
  new URL("../../deploy/.secrets/local/sport.metrics.token", import.meta.url),
  "utf8",
);
const password = "Sprint2026!";
const minutes = Number(process.env.ST_LAB_MINUTES || 6);
const families = Number(process.env.ST_LAB_FAMILIES || 100);
if (soak) {
  assert.ok(Number.isInteger(minutes) && minutes >= 1 && minutes <= 30);
  assert.ok(Number.isInteger(families) && families >= 1 && families <= 200);
}
const profile = soak
  ? { seconds: minutes * 60, thinkMs: 350, stages: [families] }
  : { seconds: 25, thinkMs: 220, stages: [4, 12, 24] };
let samples = null, profiler;
async function request(path, body, headers = {}, nonce = randomUUID()) {
  const start = performance.now();
  let status = 0;
  try {
    const response = await fetch(root + path, {
      headers: {
        "X-Sport": "1",
        "Idempotency-Key": nonce,
        "Content-Type": "application/json",
        ...headers,
      },
      method: body ? "POST" : "GET",
      body: body && JSON.stringify(body),
      signal: AbortSignal.timeout(8000),
    });
    status = response.status;
    if (
      path === "login" &&
      status === 429 &&
      !samples &&
      nonce !== "retry-login-after-rate-limit"
    ) {
      setupLimits++;
      await sleep(1000 * Number(response.headers.get("retry-after") || 60));
      return request(path, body, headers, "retry-login-after-rate-limit");
    }
    if (!response.ok) throw Error(path + " HTTP " + status);
    const data = await response.json();
    if (path === "login")
      return data.token
        ? { Authorization: "Bearer " + data.token }
        : { Cookie: response.headers.get("set-cookie").split(";")[0] };
    return data;
  } finally {
    samples?.push({
      path,
      status,
      second: Math.floor((start - epoch) / 1000),
      ms: performance.now() - start,
    });
  }
}
const profileName=soak && process.env.ST_LAB_PROFILE;
if (profileName) assert.ok(["baseline","tuned"].includes(profileName));
const admin = await request("login", {
  login: "admin",
  role: "ADMIN",
  password,
});
const state = await request("dashboard", null, admin);
assert.equal(state.simulation, true);
const product = state.products.find(
  (x) => x.id === "2" && x.kind === "PACK" && +x.active,
);
assert.ok(product);
const users = [];
for (let i = 0; i < Math.max(...profile.stages); i++) {
  const login = "load" + i + run;
  await request(
    "commands/account",
    { login, role: "STUDENT", name: login, password },
    admin,
  );
  const auth = await request("login", { login, role: "STUDENT", password });
  const { id: child } = await request(
    "commands/child",
    { age: 12, goal: "压测", name: login },
    auth,
  );
  users.push({ child, auth, results: new Map() });
  if (soak && users.length % 10 === 0) console.log("ready", users.length);
}
if(profileName){
  profiler=await import("./profile.mjs");
  await profiler.init(profileName);
}
async function pool() {
  const response = await fetch(new URL("/actuator/prometheus", root), {
    headers: { Authorization: "Bearer " + key },
    signal: AbortSignal.timeout(6000),
  });
  assert.ok(response.ok);
  const text = await response.text();
  profiler?.sample(text);
  function metric(name) {
    const line = text
      .split("\n")
      .find((s) => s.startsWith(name + "{") || s.startsWith(name + " "));
    assert.ok(line, name);
    return Number(line.split(" ")[1]);
  }
  return {
    active: metric("hikaricp_connections_active"),
    pending: metric("hikaricp_connections_pending"),
    max: metric("hikaricp_connections_max"),
  };
}
function histogram(rows) {
  const latency = rows.map((x) => x.ms).sort((a, b) => a - b);
  const pct = (q) =>
    Math.round(latency[Math.ceil(latency.length * q) - 1] * 10) / 10;
  return {
    requests: rows.length,
    errors: rows.filter((x) => x.status !== 200).length,
    rateLimited: rows.filter((x) => x.status === 429).length,
    p50: pct(0.5),
    p95: pct(0.95),
    p99: pct(0.99),
    max: pct(1),
  };
}
// dashboard returns the newest 300 of each type. Check before a batch can age out.
let checked = 0,
  issued = 0,
  violations = 0;
function verify(user, data) {
  const orders = new Map(data.orders.map((o) => [o.id, o.state]));
  const cards = new Map();
  for (const p of data.passes)
    cards.set(p.origin, 1 + (cards.get(p.origin) || 0));
  for (const [id, wanted] of user.results) {
    checked++;
    if (wanted === "PAID") issued++;
    if (
      orders.get(id) !== wanted ||
      (cards.get(id) || 0) !== Number(wanted === "PAID")
    )
      violations++;
  }
  if (
    data.orders.length !== Math.min(300, user.orders || 0) ||
    data.passes.length !== Math.min(300, user.cards || 0)
  )
    violations++;
  user.results.clear();
}
async function worker(index, deadline) {
  const { auth, child, results } = users[index];
  let i = 0;
  if (soak) await sleep(index * 10);
  while (performance.now() < deadline) {
    const paid = i++ % 3 === 0;
    try {
      const latest = await request("dashboard", null, auth);
      if (results.size >= 200) verify(users[index], latest);
      await sleep(profile.thinkMs);
      await request("catalog", null, auth);
      await sleep(profile.thinkMs);
      const { id } = await request(
        "commands/order",
        { child, product: product.id, expected: product.price },
        auth,
      );
      await sleep(profile.thinkMs);
      await request(paid ? "commands/pay" : "commands/cancel", { id }, auth);
      results.set(id, paid ? "PAID" : "CLOSED");
      users[index].orders = 1 + (users[index].orders || 0);
      if (paid) users[index].cards = 1 + (users[index].cards || 0);
    } catch (e) {
      if (!samples.some((x) => x.status !== 200)) throw e;
    }
    await sleep(profile.thinkMs);
  }
}
const report = {
  timestamp: new Date().toISOString(),
  target: soak ? "127.0.0.1:18084 isolated" : "127.0.0.1:18080 QA",
  setupLimits,
  node: process.version,
  profile,
  stages: [],
};
for (const n of profile.stages) {
  const observations = [await pool()];
  samples = [];
  const start = performance.now();
  epoch = start;
  const end = start + 1000 * profile.seconds;
  if(profiler){
    report.startMs=Date.now();
    report.binary=process.env.ST_LAB_BINARY;
    report.driver=await profiler.begin(report.startMs);
  }
  const probes = (async () => {
    while (performance.now() < end) {
      await sleep(2000);
      observations.push(await pool());
      if (soak && observations.length % 15 === 0)
        console.log(
          "duration",
          Math.round((performance.now() - start) / 1000),
          "requests",
          samples?.length,
        );
    }
  })();
  await Promise.all(users.slice(0, n).map((_, i) => worker(i, end)));
  const elapsed = (performance.now() - start) / 1000;
  const rows = samples;
  samples = null;
  await probes;
  const stage = {
    workers: n,
    elapsed: +elapsed.toFixed(2),
    rps: +(rows.length / elapsed).toFixed(2),
    ...histogram(rows),
    endpoints: Object.fromEntries(
      [...new Set(rows.map((r) => r.path))].map((p) => [
        p,
        histogram(rows.filter((r) => r.path === p)),
      ]),
    ),
    pool: {
      probes: observations.length,
      size: observations[0].max,
      activePeak: Math.max(...observations.map((o) => o.active)),
      pendingPeak: Math.max(...observations.map((o) => o.pending)),
    },
  };
  if (soak) {
    stage.windows = Array.from({ length: profile.seconds / 60 }, (_, i) => ({
      minute: i + 1,
      ...histogram(
        rows.filter(
          (r) =>
            Math.min(Math.floor(r.second / 60), profile.seconds / 60 - 1) === i,
        ),
      ),
    }));
    stage.observedAt = new Date().toISOString();
  }
  if(profiler) await profiler.finish(rows,report.startMs);
  report.stages.push(stage);
  console.log(JSON.stringify(stage));
}
for (const u of users) verify(u, await request("dashboard", null, u.auth));
report.invariants = { checked, issued, violations };
report.passed =
  violations === 0 &&
  checked > 0 &&
  report.stages.every((x) => x.errors === 0 && x.p95 < 1000);
await writeFile(
  new URL(
    profileName ? `../../验证记录/${profileName}/load.json` : soak
      ? minutes === 6 && families === 100
        ? "../../验证记录/持续压测.json"
        : `../../验证记录/持续压测-${families}x${minutes}.json`
      : "../../验证记录/阶梯压测.json",
    import.meta.url,
  ),
  JSON.stringify(report, null, 2) + "\n",
);
console.log(
  report.passed ? "PASS" : "FAIL",
  "orders and pass counts",
  checked,
  issued,
  violations,
);
if (!report.passed) process.exitCode = 1;
