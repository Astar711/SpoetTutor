import assert from "node:assert/strict";
import { readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { setTimeout as wait } from "node:timers/promises";

const [dir, mode] = process.argv.slice(2);
assert.equal(process.env.SERVER_PORT, "18086");
assert.equal(process.env.ST_DB_PORT, "13311");
assert.ok(
  ["1000", "50000", "unmatched", "mismatch", "corrections"].includes(mode),
);
const schema = Number(
  JSON.parse(await readFile(join(dir, "environment.json"), "utf8")).schema,
);
const root = "http://127.0.0.1:18086/api/v1/";
const login = async (login, role) => {
  const r = await fetch(root + "login", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Sport": "1" },
    body: JSON.stringify({ login, role, password: "Sprint2026!" }),
    signal: AbortSignal.timeout(12000),
  });
  assert.equal(r.status, 200, role);
  const { token } = await r.json();
  return token
    ? { Authorization: "Bearer " + token }
    : { Cookie: r.headers.get("set-cookie").split(";")[0] };
};
const finance = await login("finance", "FINANCE");
let retries = 0;
async function read(headers, path) {
  for (let i = 0; i < 2; i++) {
    const t = performance.now();
    const r = await fetch(root + path, {
      headers,
      signal: AbortSignal.timeout(30000),
    });
    const b = Buffer.from(await r.arrayBuffer());
    const ms = performance.now() - t;
    if (r.status === 429 && i === 0) {
      retries++;
      await wait(61000 - (Date.now() % 60000));
      continue;
    }
    assert.equal(r.status, 200, path + " " + b.toString().slice(0, 90));
    return {
      ms,
      bytes: b.length,
      nextBefore: r.headers.get("X-Next-Before"),
      value: path.startsWith("export?") ? b.toString() : JSON.parse(b),
    };
  }
}
const save = async (result) =>
  writeFile(join(dir, mode + ".json"), JSON.stringify(result, null, 2) + "\n");
const counters = async () => {
  const { orderDifferences, channelDifferences } = (
    await read(finance, "finance/summary")
  ).value;
  assert.ok(
    Number.isInteger(channelDifferences) && Number.isInteger(orderDifferences),
  );
  return { orderDifferences, channelDifferences };
};
if (mode === "corrections") {
  const admin = await login("admin", "ADMIN");
  const [open, closed, present] = process.argv[4].split(",");
  async function correct(who, id, key, expected = "ABSENT", revision = 1) {
    const r = await fetch(root + "teaching/entries/" + id + "/correction", {
      method: "POST",
      signal: AbortSignal.timeout(10000),
      headers: {
        ...who,
        "Content-Type": "application/json",
        "X-Sport": "1",
        "Idempotency-Key": key,
      },
      body: JSON.stringify({
        expected,
        revision,
        reason: "fixture",
        feedback: "verified",
      }),
    });
    await r.arrayBuffer();
    return r.status;
  }
  const key = crypto.randomUUID();
  const statuses = [
    await correct(finance, open, crypto.randomUUID()),
    await correct(admin, open, key),
    await correct(admin, open, key),
    await correct(admin, open, crypto.randomUUID()),
    await correct(admin, closed, crypto.randomUUID()),
    await correct(admin, present, crypto.randomUUID(), "PRESENT", 0),
    await correct(admin, present, crypto.randomUUID(), "PRESENT"),
  ];
  assert.deepEqual(statuses, [403, 200, 200, 409, 409, 409, 200]);
  await save({ statuses });
} else if (mode === "unmatched" || mode === "mismatch") {
  const result = await counters();
  assert.equal(result.orderDifferences, 0);
  if (schema >= 32 && mode === "unmatched")
    assert.equal(result.channelDifferences, 1);
  if (mode === "mismatch") assert.ok(result.channelDifferences > 0);
  if (schema >= 32) {
    assert.equal(result.channelDifferences, mode === "mismatch" ? 2 : 1);
    const first = (await read(finance, "finance/differences?limit=1")).value;
    const reasons = [first.items[0].reason];
    if (mode === "mismatch") {
      assert.ok(first.nextCursor);
      const next = (
        await read(
          finance,
          "finance/differences?limit=1&cursor=" + first.nextCursor,
        )
      ).value;
      assert.equal(next.nextCursor, null);
      reasons.push(next.items[0].reason);
    }
    assert.ok(reasons.includes("CASH_ONLY"));
    if (mode === "mismatch") assert.ok(reasons.includes("CHANNEL_ONLY"));
    result.reasons = reasons;
  }
  console.log(mode, result);
  await save(result);
} else {
  const admin = await login("admin", "ADMIN");
  const family = await login("parent", "STUDENT");
  const coach = await login("coach", "COACH");
  const paths = [
    [admin, "workspace"],
    [admin, "workspace?section=ROSTER"],
    [admin, "workspace?section=REQUESTS"],
    [admin, "workspace?section=CLOSURES"],
    [admin, "workspace?section=STATISTICS"],
    [admin, "staff/accounts?q=audit0000000&limit=20"],
    [admin, "operations/audit?q=audit-000000&limit=20"],
    [family, "workspace?section=ENROLLMENT"],
    [family, "booking/slots?limit=20"],
    [family, "promotions/campaigns?limit=20"],
    [family, "support/notices?limit=20"],
    [finance, "finance/summary"],
    ...(schema >= 33 ? [[finance, "finance/overview"]] : []),
    [finance, "finance/cash?limit=20"],
    [finance, "orders?limit=20"],
    [finance, "orders?limit=20&before=21"],
    [admin, "teaching/records?limit=20"],
    [admin, "teaching/records?child=10001&limit=20"],
    [coach, "finance/earnings?coach=3&period=2025-09&limit=20"],
    [admin, "resources/venues?limit=20"],
    [admin, "passes?limit=20"],
  ];
  const timings = Object.fromEntries(paths.map(([, path]) => [path, []]));
  const checks = await counters();
  assert.deepEqual(checks, { orderDifferences: 0, channelDifferences: 0 });
  for (let i = -3; i < 20; i++) {
    for (const [actor, path] of i % 2 ? [...paths].reverse() : paths) {
      const { ms, bytes, value } = await read(actor, path);
      if (i >= 0) timings[path].push([Number(ms.toFixed(3)), bytes]);
      if (i !== 0) continue;
      if (path.endsWith("ROSTER")) {
        checks.roster = value.children.length;
        checks.oldPupilVisible = value.children.some((c) => c.id === "10001");
        checks.parentChoices = value.families.length;
      }
      if (path.endsWith("REQUESTS")) checks.requests = value.requests.length;
      if (path.endsWith("CLOSURES")) checks.closures = value.closures.length;
      if (path.endsWith("STATISTICS"))
        checks.periods = value.utilization.length;
      if (path.endsWith("ENROLLMENT")) {
        checks.products = value.products.length;
        checks.venues = value.venues.length;
        checks.coupons = value.coupons.length;
        checks.oldCouponVisible = value.coupons.some((c) => c.id === "100001");
        assert.ok(value.children.every((c) => c.parent === value.me.id));
      }
      if (path.includes("limit=")) {
        assert.ok(Array.isArray(value.items) && value.items.length <= 20, path);
        if (path.startsWith("orders?")) assert.equal(value.items.length, 20);
        if (path.includes("before=21"))
          assert.equal(value.items.at(-1).id, "1");
        if (path.includes("000000")) assert.equal(value.items.length, 0);
      }
    }
  }
  const coupon = (
    await read(
      family,
      "promotions/coupons?q=audit-coupon-1&limit=2&cursor=100002",
    )
  ).value;
  assert.ok(coupon.items.some((c) => c.id === "100001" && c.state === "READY"));
  checks.oldCouponFoundBySearch = true;
  if (schema >= 31) {
    assert.ok(checks.oldCouponVisible);
    const first = async (who, path) => (await read(who, path)).value;
    const pupil = await first(admin, "workspace/roster?q=%2310001&limit=1");
    assert.equal(pupil.items[0].id, "10001");
    const parent = await first(admin, "workspace/parents?q=%2310001&limit=1");
    assert.equal(parent.items[0].id, "10001");
    for (const list of ["requests", "closures", "roster"]) {
      const p = await first(admin, "workspace/" + list + "?limit=2");
      const p2 = await first(
        admin,
        "workspace/" + list + "?limit=2&cursor=" + p.next,
      );
      assert.ok(Number(p2.items[0].id) < Number(p.next));
    }
    const old = await first(admin, "workspace/requests?cursor=2");
    assert.equal(old.items[0].id, "1");
    const compact = await read(
      family,
      "workspace?section=ENROLLMENT&paged=true",
    );
    checks.compactBytes = compact.bytes;
    assert.equal(compact.value.products, undefined);
    assert.equal(compact.value.venues, undefined);
    const list = await first(admin, "teaching/records?limit=20");
    assert.equal(list.items.length, 20);
    checks.pageChecks = true;
    const eligible = await first(
      family,
      "promotions/choices/coupons?product=1",
    );
    assert.equal(eligible.items[0].id, "100001");
  }
  if (mode === "50000") {
    const exported = await read(finance, "export?type=orders");
    const page = exported.value
      .trim()
      .split(/\r?\n/)
      .slice(1);
    const last = page.at(-1).split(",")[0];
    if (schema >= 31) assert.equal(exported.nextBefore, last);
    const page2 = (
      await read(finance, "export?type=orders&before=" + last)
    ).value
      .trim()
      .split(/\r?\n/)
      .slice(1);
    checks.export = [page.length, last, page2.length, page2[0].split(",")[0]];
    assert.equal(Number(last) - 1, Number(checks.export[3]));
  }
  const samples = {};
  for (const [path, list] of Object.entries(timings)) {
    const sorted = list.map(([ms]) => ms).sort((a, b) => a - b);
    samples[path] = {
      p50: sorted[9],
      p95: sorted[18],
      maxBytes: Math.max(...list.map(([, b]) => b)),
      raw: list,
    };
  }
  // Keep burst measurements independent from the single-request series.
  const bursts = [];
  if (mode === "50000") {
    const active = [
      "finance/summary",
      "finance/cash?limit=20",
      "orders?limit=20",
      "finance/earnings?coach=3&period=2025-09&limit=20",
    ];
    for (const parallel of [4, 16]) {
      for (let round = 0; round < 4; round++) {
        const before = retries;
        const start = performance.now();
        const calls = await Promise.all(
          Array.from({ length: parallel }, async (_, i) => {
            const path = active[(i + round) % active.length];
            const result = await read(
              path.startsWith("finance/earnings") ? coach : finance,
              path,
            );
            return [path, Number(result.ms.toFixed(3))];
          }),
        );
        assert.equal(retries, before, "Quota retry in burst");
        bursts.push({
          parallel,
          round,
          wallMs: Number((performance.now() - start).toFixed(3)),
          calls,
        });
      }
    }
  }
  await save({ retries, checks, samples, bursts });
  console.log("PASS", mode, checks, "quota retries", retries);
}
