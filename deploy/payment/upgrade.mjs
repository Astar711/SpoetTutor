import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
assert.match(process.env.SPORT_UPGRADE_LAB, /^sporttutor-lab-[a-f0-9]{32}$/);
assert.equal(process.env.ST_DB_PORT, "13310");
assert.equal(process.env.SERVER_PORT, "18085");
async function call(path, auth, body, expected = 200) {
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
  assert.equal(r.status, expected, path);
  if (expected !== 200) return;
  const data = await r.json();
  if (path !== "login") return data;
  return data.token
    ? { Authorization: "Bearer " + data.token }
    : { Cookie: r.headers.get("set-cookie").split(";")[0] };
}
const login = (login, role) =>
  call("login", {}, { login, role, password: "Sprint2026!" });
const family = await login("parent", "STUDENT");
const admin = await login("admin", "ADMIN");
if (process.argv[2] === "seed") {
  const product = (
    await call("commands/product", admin, {
      name: "upgrade",
      sport: "体能",
      price: 1300,
      duration: 60,
      kind: "PACK",
      units: 10,
      valid_days: 180,
      hold_minutes: 30,
      cancel_hours: 1,
    })
  ).id;
  const child = (
    await call("commands/child", family, {
      name: "upgrade",
      age: 10,
      goal: "test",
    })
  ).id;
  for (const n of [1, 2]) {
    const { id } = await call("commands/order", family, {
      child,
      product,
      expected: 1300,
    });
    assert.equal(Number(id), n);
  }
  await call("orders/1/payments", family, {});
} else {
  assert.equal(process.argv[2], "verify");
  const a = await call("orders/1", family);
  assert.equal(a.payment.channel, "MOCK");
  assert.equal(a.card.available, 10);
  assert.equal((await call("orders/2", family)).order.state, "PENDING");
  await call("orders/2/payments", family, {});
  assert.equal((await call("orders/2", family)).card.available, 10);
  const refund = await call("commands/refund", family, {
    id: "1",
    units: 5,
    reason: "upgrade",
  });
  await call("commands/decide", admin, { id: refund.id, approve: 1 });
  assert.equal((await call("orders/1", family)).card.returned, 5);
  assert.equal((await call("workspace", family)).remoteChannel, undefined);
}
