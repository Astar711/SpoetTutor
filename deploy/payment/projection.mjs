import { join } from "node:path";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { writeFileSync, readFileSync } from "node:fs";
assert.match(process.env.SPORT_PROJECTION_LAB, /^sporttutor-lab-[a-f0-9]{32}$/);
assert.equal(process.env.ST_DB_PORT, "13310");
assert.equal(process.env.SERVER_PORT, "18085");
async function call(path, auth, body, status = 200) {
  const r = await fetch("http://127.0.0.1:18085/api/v1/" + path, {
    method: body ? "POST" : "GET",
    headers: {
      "X-Sport": "1",
      "Idempotency-Key": randomUUID(),
      "Content-Type": "application/json",
      ...auth,
    },
    body: body && JSON.stringify(body),
    signal: AbortSignal.timeout(8000),
    redirect: "error",
  });
  const buf = await r.arrayBuffer(),
    data = JSON.parse(Buffer.from(buf).toString());
  assert.equal(
    r.status,
    status,
    path + " " + r.status + " " + (data.message ?? ""),
  );
  if (path === "login")
    return data.token
      ? { Authorization: "Bearer " + data.token }
      : { Cookie: r.headers.get("set-cookie").split(";")[0] };
  return { data, bytes: buf.byteLength };
}
const login = (login, role) =>
  call("login", {}, { login, role, password: "Sprint2026!" });
const actor = await login("parent", "STUDENT");
const [phase, out] = process.argv.slice(2);
assert.match(phase, /^(seed|[AB][12])$/);
if (phase === "seed") {
  const admin = await login("admin", "ADMIN");
  const { id } = (
    await call("orders", actor, { child: "1", product: "2", expected: 1300 })
  ).data;
  assert.equal(id, "1");
  const old = (await call("dashboard", actor)).data.orders[0];
  assert.equal(old.channel_state, null);
  assert.equal((await call("orders/1", actor)).data.order.channel_state, "");
  const receipt = (
    await call("commands/simulate", actor, { id, scenario: "MISMATCH" })
  ).data;
  await call("commands/settle", admin, { id: receipt.id });
  await call("orders/1/simulations", actor, { scenario: "FAIL" });
  const masked = (await call("orders/1", actor)).data.order;
  assert.equal(masked.channel_state, "FAIL");
  await call("orders/1/payments", actor, {}, 409);
  console.log("PASS masked", masked.channel_state, "payment refused 409");
} else {
  const paths = ["orders?limit=20", "dashboard"];
  const snapshots = [];
  const samples = Object.fromEntries(paths.map((p) => [p, []]));
  for (let n = 0; n < 50; n++) {
    for (const path of n % 2 ? paths : [...paths].reverse()) {
      const start = performance.now();
      const { data, bytes } = await call(path, actor);
      const ms = performance.now() - start;
      if (n >= 10) samples[path].push({ ms, bytes });
      const rows = data.orders ?? data.items;
      assert.equal(rows.length, path === "dashboard" ? 300 : 20);
      if (n === 0 && phase.startsWith("B")) {
        for (const row of rows) {
          const mod = Number(row.id) % 5;
          assert.equal(row.paymentBlocked, mod === 2 || mod === 3);
          assert.equal(
            row.blockReason,
            mod === 2
              ? "PAYMENT_CONFIRMING"
              : mod === 3
                ? "PAYMENT_REVIEW"
                : null,
          );
        }
      }
      if (n === 0)
        snapshots.push(
          rows.map(
            ({
              paymentBlocked,
              blockReason,
              channelMessage,
              channelState,
              ...old
            }) => old,
          ),
        );
    }
  }
  const snap = join(out, "legacy-orders.json");
  if (phase === "A1") writeFileSync(snap, JSON.stringify(snapshots));
  else {
    assert.deepEqual(snapshots, JSON.parse(readFileSync(snap)));
  }
  if (phase.startsWith("B")) {
    const masked = (await call("orders/1", actor)).data.order;
    assert.equal(masked.channelState, "EXCEPTION");
    assert.equal(masked.channel_state, "FAIL");
    assert.equal(masked.paymentBlocked, true);
    assert.equal(masked.blockReason, "PAYMENT_REVIEW");
    await call("orders/1/payments", actor, {}, 409);
    await call("orders/1/simulations", actor, { scenario: "CANCEL" }, 409);
  }
  writeFileSync(join(out, phase + ".json"), JSON.stringify(samples));
  for (const [path, rows] of Object.entries(samples)) {
    const sorted = rows.map((r) => r.ms).sort((x, y) => x - y);
    console.log(phase, path, sorted[19], sorted[37], rows[0].bytes);
  }
}
