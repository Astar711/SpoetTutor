import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import { setTimeout as wait } from "node:timers/promises";

const mode = process.argv[2];
assert.equal(process.env.SERVER_PORT, "18086");
assert.equal(process.env.ST_DB_PORT, "13311");
const app = "http://127.0.0.1:18086";
const peer = "http://127.0.0.1:19091";
const key = Buffer.from(process.env.SPORT_REMOTE_KEY, "hex");
async function api(
  path,
  auth = {},
  data,
  status = 200,
  id = randomUUID(),
  origin = app,
) {
  const res = await fetch(origin + "/api/v1/" + path, {
    method: data ? "POST" : "GET",
    headers: {
      ...auth,
      "Content-Type": "application/json",
      "Idempotency-Key": id,
      "X-Sport": "1",
    },
    body: data && JSON.stringify(data),
    redirect: "error",
    signal: AbortSignal.timeout(8000),
  });
  const body = await res.json();
  assert.equal(
    res.status,
    status,
    path + " " + res.status + " " + (body.message ?? ""),
  );
  if (path === "login")
    return body.token
      ? { Authorization: "Bearer " + body.token }
      : { Cookie: res.headers.get("set-cookie").split(";")[0] };
  return body;
}
const login = (login, role) =>
  api("login", {}, { login, role, password: "Sprint2026!" });
const admin = await login("admin", "ADMIN");
const family = await login("parent", "STUDENT");
const detail = (id) => api("orders/" + id, family);
async function checkProjection(id, state, reason) {
  const dashboard = await api("dashboard", family);
  const page = await api("orders?orderId=" + id, family);
  for (const row of [
    dashboard.orders.find((x) => x.id === String(id)),
    page.items[0],
    (await detail(id)).order,
  ]) {
    assert.equal(row.channel_state, state);
    assert.equal(row.channelState, state);
    assert.equal(row.paymentBlocked, true);
    assert.equal(row.blockReason, reason);
    assert.ok(row.channelMessage && !row.channelMessage.includes("金额差异"));
  }
}
async function eventually(check, label) {
  for (let i = 0; i < 100; i++) {
    if (await check()) return;
    await wait(400);
  }
  throw Error("No convergence: " + label);
}
function sign(path, body, offset = 0) {
  const nonce = Math.floor(Date.now() / 1000) + offset + "." + randomUUID();
  return (
    nonce +
    "." +
    createHmac("sha256", key)
      .update(path + "\n" + nonce + "\n" + body)
      .digest("hex")
  );
}
async function signed(
  host,
  path,
  body,
  header = sign(path, body),
  expected = 200,
) {
  const res = await fetch(host + path, {
    method: "POST",
    headers: { "Content-Type": "text/plain", "X-Sport-Receipt": header },
    body,
    redirect: "error",
    signal: AbortSignal.timeout(6000),
  });
  assert.equal(res.status, expected, path + " " + res.status);
  return res.text();
}
const find = (id) =>
  signed(peer, "/channel/find", "PAY-" + id + "," + id + ",130000");
async function create(n, pay = true) {
  const child = (
    await api("commands/child", family, {
      name: "student" + n,
      age: 12,
      goal: "跳远",
    })
  ).id;
  const product = (
    await api("commands/product", admin, {
      name: "pack" + n,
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
  const { id } = await api("commands/order", family, {
    child,
    product,
    expected: 1300,
  });
  assert.equal(Number(id), n);
  if (!pay) return;
  const k = randomUUID();
  await Promise.all([
    api("orders/" + id + "/payments", family, {}, 200, k),
    api("orders/" + id + "/payments", family, {}, 200, k),
  ]);
}
const compare = () => api("channel/comparison", admin);
if (mode === "normal") {
  assert.equal((await api("workspace", family)).remoteChannel, true);
  assert.equal((await api("workspace", admin)).remoteChannel, undefined);
  await create(1);
  await eventually(
    async () => (await detail(1)).order.state === "PAID",
    "callback",
  );
  const bill = await detail(1);
  assert.equal(bill.card.available, 10);
  assert.equal(bill.payment.channel, "REMOTE");
  await api("channel/comparison", family, undefined, 403);
  const route = "/callbacks/settlement",
    line = "PAY-1,1,130000";
  const signature = sign(route, line);
  await signed(app, route, line + "0", signature, 403);
  await signed(app, route, line, sign(route, line, -180), 403);
  await signed(app, route, line, signature);
  await signed(app, route, line, signature, 403);
  await signed(app, route, line + "0", sign(route, line + "0"), 409);
  const pay = "/channel/submit";
  assert.equal(await signed(peer, pay, line + "0"), "CONFLICT");
  assert.equal(await signed(peer, pay, line), "ACCEPTED");
  const refund = await api("commands/refund", family, {
    id: "1",
    units: 5,
    reason: "test",
  });
  await api("commands/decide", admin, { id: refund.id, approve: 1 });
  await eventually(async () => (await detail(1)).card.returned === 5, "refund");
  assert.equal((await detail(1)).card.available, 5);
  await signed(peer, pay, "REF-981,1,65001", sign(pay, "REF-981,1,65001"), 400);
  assert.deepEqual(await compare(), { entries: 2, differences: [] });
  await wait(800);
} else if (mode === "outage") {
  await create(2);
  await wait(1800);
  await checkProjection(2, "REMOTE_WAIT", "PAYMENT_CONFIRMING");
  await api("orders/2/payments", family, {}, 409);
  await api(
    "commands/offline",
    admin,
    { id: "2", amount: 1300, proof: "test", method: "CASH" },
    409,
  );
  await api("channel/comparison", admin, undefined, 503);
} else if (mode === "ambiguous") {
  await eventually(
    async () => (await find(2)) === "PAY-2,2,130000",
    "channel commit",
  );
  await api("orders/2/cancel", family, {});
  assert.equal((await detail(2)).order.state, "CLOSED");
  await create(3);
  await eventually(
    async () => (await find(3)) === "PAY-3,3,130000",
    "debit before crash",
  );
} else if (mode === "restart") {
  await eventually(
    async () => (await detail(3)).order.state === "PAID",
    "restart recovery",
  );
  assert.equal((await detail(3)).card.available, 10);
  const closed = await detail(2);
  assert.equal(closed.order.state, "CLOSED");
  assert.ok(!closed.card && !closed.payment);
  await eventually(async () => {
    const r = await compare();
    return r.entries === 5 && !r.differences.length;
  }, "reversal");
  assert.deepEqual(await api("channel/review", admin), []);
} else if (mode === "comparison") {
  assert.deepEqual((await compare()).differences, ["PAY-99998", "PAY-99999"]);
} else if (mode === "review") {
  // An independently reported debit has the right reference but the wrong amount.
  assert.equal(await signed(peer, "/channel/submit", "PAY-4,4,1"), "ACCEPTED");
  await create(4);
  const needsReview = async () =>
    (await api("channel/review", admin)).some(
      (row) => row.reference_id === "PAY-4",
    );
  await eventually(needsReview, "mismatch held");
  const path = "channel/review/PAY-4/retry";
  await api(path, family, { reason: "test" }, 403);
  const nonce = randomUUID();
  const retry = () =>
    api(path, admin, { reason: "preserve discrepancy" }, 200, nonce);
  await Promise.all([retry(), retry()]);
  await eventually(needsReview, "mismatch still held");
  const order = await detail(4);
  await checkProjection(4, "EXCEPTION", "PAYMENT_REVIEW");
  assert.ok(!order.card && !order.payment);
  await create(5, false);
} else if (mode === "missing") {
  await api("channel/review/PAY-5/retry", admin, { reason: "query only" });
  await eventually(
    async () =>
      (await api("channel/review", admin)).some(
        (row) => row.reference_id === "PAY-5" && row.attempts >= 1,
      ),
    "missing debit remains under review",
  );
  assert.equal(await find(5), "MISSING");
  const order = await detail(5);
  assert.ok(!order.card && !order.payment);
} else if (mode === "pair") {
  const other = "http://127.0.0.1:18087";
  const child = (
    await api("commands/child", family, { name: "pair", age: 11, goal: "test" })
  ).id;
  const product = (
    await api("commands/product", admin, {
      name: "burst",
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
  const ids = [];
  for (let i = 0; i < 8; i++) {
    const o = await api("commands/order", family, {
      child,
      product,
      expected: 1300,
    });
    assert.equal(Number(o.id), 6 + i);
    ids.push(o.id);
  }
  await Promise.all(
    ids.map(async (id) => {
      const nonce = randomUUID();
      const replies = await Promise.all(
        [app, other].map((host) =>
          api("orders/" + id + "/payments", family, {}, 200, nonce, host),
        ),
      );
      assert.deepEqual(replies[0], replies[1]);
    }),
  );
  for (const id of ids) {
    await eventually(
      async () => (await detail(id)).order.state === "PAID",
      "two-node recovery",
    );
    const row = await api(
      "orders/" + id,
      family,
      undefined,
      200,
      randomUUID(),
      other,
    );
    assert.equal(row.payment.amount, 1300);
    assert.equal(row.card.available, 10);
    assert.equal(await find(id), "PAY-" + id + "," + id + ",130000");
  }
} else throw Error("Unknown test phase");
console.log("PASS payment " + mode);
