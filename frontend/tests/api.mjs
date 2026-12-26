import test from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";

const root = "http://127.0.0.1:18080/api/v1/";
const run = randomUUID().slice(0, 8);
const password = "Sprint2026!";
async function call(
  path,
  body,
  session = {},
  status = 200,
  key = randomUUID(),
) {
  const r = await fetch(root + path, {
    method: body ? "POST" : "GET",
    headers: {
      "Content-Type": "application/json",
      "Idempotency-Key": key,
      "X-Sport": "1",
      ...session,
    },
    body: body && JSON.stringify(body),
  });
  const value = await r.json();
  assert.ok(
    [status].flat().includes(r.status),
    path + " " + r.status + " " + JSON.stringify(value).slice(0, 200),
  );
  if (path === "login" && r.ok)
    return value.token
      ? { Authorization: "Bearer " + value.token }
      : { Cookie: r.headers.get("set-cookie").split(";")[0] };
  return { ...value, status: r.status };
}
const cmd = (auth, name, data, status, key) =>
  call("commands/" + name, data, auth, status, key);
const login = (login, role) => call("login", { login, password, role });
const view = (auth) => call("dashboard", null, auth);
const admin = await login("admin", "ADMIN");
const coach = await login("coach", "COACH");
const finance = await login("finance", "FINANCE");
async function family(name) {
  const user = await call("register", {
    login: name + run,
    name,
    password,
    inviter: "3",
  });
  const auth = await login(name + run, "STUDENT");
  const child = (await cmd(auth, "child", { name, age: 12, goal: "跳远" })).id;
  return { auth, child, uid: user.id };
}
const a = await family("junior"),
  b = await family("other");
const product = async (options) =>
  (
    await cmd(admin, "product", {
      name: "QA" + run,
      sport: "体能",
      price: 150,
      duration: 60,
      kind: "SINGLE",
      hold_minutes: 1,
      cancel_hours: 1,
      ...options,
    })
  ).id;
const date = (offset = 0) =>
  new Date(Date.now() + 8 * 3600000 + offset).toISOString().slice(0, 19);
const bookedDays = new Set(
  (await view(admin)).slots.map((row) => row.starts.slice(0, 10)),
);
let baseDays = 200;
while (
  Array.from({ length: 165 }, (_, i) =>
    date((baseDays + i) * 86400000).slice(0, 10),
  ).some((d) => bookedDays.has(d))
)
  baseDays += 165;
assert.ok(baseDays < 50000, "No open QA calendar block");
const start = (n = 0) =>
  date((baseDays + n) * 86400000).slice(0, 10) + "T12:00";
const slot = async (product, n, extra = {}) =>
  (
    await cmd(admin, "schedule", {
      product,
      coach: "3",
      venue: "1",
      starts: start(n),
      capacity: 2,
      step: 1,
      ...extra,
    })
  ).id;
const order = (u, product, slot, extra = {}, status, key) =>
  cmd(
    u.auth,
    "order",
    { product, slot, expected: 150, child: u.child, ...extra },
    status,
    key,
  );
const pay = (u, id) => cmd(u.auth, "pay", { id });
const one = await product({});
const pack = await product({
  kind: "PACK",
  units: 10,
  price: 1300,
  valid_days: 1800,
  free_venue: 1,
});
const at = await slot(one, 0);
test("authentication, role boundary, family ownership and price tampering", async () => {
  await call("dashboard", null, {}, 401);
  await cmd(a.auth, "campus", { name: "bad" }, 403);
  await cmd(admin, "product", { kind: "BAD" }, 400);
  await order(b, one, at, { child: a.child }, 403);
  await order(a, one, at, { expected: 1 }, 409);
  await cmd(
    b.auth,
    "record",
    { kind: "TRAIN", child: a.child, title: "test", body: "x" },
    403,
  );
  assert.ok(!(await view(a.auth)).children.some((x) => x.id === b.child));
  const bad = await fetch(root + "commands/announce", {
    method: "POST",
    headers: admin,
  });
  assert.equal(bad.status, 403);
});
test("resource conflicts, last seat, retry key, cancellation and payment replay", async () => {
  await cmd(
    admin,
    "schedule",
    { product: one, coach: 3, venue: 2, starts: start() },
    409,
  );
  const raced = await Promise.all(
    [a, b].map((u) => order(u, one, at, {}, [200, 409])),
  );
  assert.deepEqual(raced.map((x) => x.status).sort(), [200, 409]);
  const winner = raced[0].id ? a : b;
  await cmd(winner.auth, "cancel", { id: raced.find((x) => x.id).id });
  const key = randomUUID();
  const repeat = await Promise.all(
    [1, 2].map(() => order(a, one, at, {}, 200, key)),
  );
  assert.equal(repeat[0].id, repeat[1].id);
  const id = repeat[0].id;
  await cmd(b.auth, "pay", { id }, 403);
  await Promise.all([pay(a, id), pay(a, id)]);
  assert.equal(
    (await view(finance)).cash.filter((x) => x.order_id === id).length,
    1,
  );
  const refund = await cmd(a.auth, "refund", { id, reason: "取消" });
  await cmd(finance, "decide", { id: refund.id, approve: 1 });
  assert.equal(
    (await view(a.auth)).orders.find((x) => x.id === id).state,
    "REFUNDED",
  );
});
test("pass issued once, reserve, release and concurrent refund exclusion", async () => {
  const p = await order(a, pack, null, { expected: 1300 });
  await Promise.all([pay(a, p.id), pay(a, p.id)]);
  const card = (await view(a.auth)).passes.find((x) => x.origin === p.id);
  assert.equal(card.available, 10);
  const future = date(25 * 86400000).slice(0, 10) + "T18:00";
  const v = (
    await cmd(admin, "venue", {
      campus: 2,
      name: "test" + run,
      fee: 30,
      capacity: 2,
      opens: 0,
      closes: 24,
    })
  ).id;
  const c = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "staff" + run,
      name: "staff",
      password,
      campus: 2,
      grade: "A",
      specialty: "体能",
      base: 0,
      rate: 60,
      premium: 50,
      commission: 5,
    })
  ).id;
  const seat = await slot(one, 2, { starts: future, venue: v, coach: c });
  const held = await order(a, one, seat, { pass_id: card.id, expected: 50 });
  assert.equal(
    (await view(a.auth)).passes.find((x) => x.id === card.id).frozen,
    1,
  );
  await cmd(a.auth, "cancel", { id: held.id });
  const results = await Promise.all([
    order(a, one, seat, { pass_id: card.id, expected: 50 }, [200, 409]),
    cmd(a.auth, "refund", { id: p.id, units: 10, reason: "测试" }, [200, 409]),
  ]);
  assert.deepEqual(results.map((r) => r.status).sort(), [200, 409]);
  if (results[0].id) await cmd(a.auth, "cancel", { id: results[0].id });
  else await cmd(finance, "decide", { id: results[1].id, approve: 0 });
  const refund = await cmd(a.auth, "refund", {
    id: p.id,
    units: 5,
    reason: "退余次",
  });
  await cmd(finance, "decide", { id: refund.id, approve: 1 });
  const d = await view(a.auth);
  assert.equal(d.orders.find((x) => x.id === p.id).refunded, 650);
  assert.equal(d.passes.find((x) => x.id === card.id).available, 5);
});
test("entire class, personal leave, single makeup redemption", async () => {
  const p = await product({ kind: "CLASS", units: 3 });
  const series = await slot(p, 3);
  const alt = await slot(p, 8);
  const o = await order(a, p, series);
  await pay(a, o.id);
  const entries = (await view(a.auth)).entries.filter(
    (x) => x.order_id === o.id,
  );
  assert.equal(entries.length, 3);
  const id = entries[0].id;
  await cmd(a.auth, "leave", { id });
  await cmd(a.auth, "makeup", { id, slot: alt });
  await cmd(a.auth, "makeup", { id, slot: alt }, 409);
  assert.equal(
    (await view(a.auth)).entries.filter(
      (x) => x.order_id === o.id && x.state === "BOOKED",
    ).length,
    3,
  );
});
test("discount quota and group formation after second payment", async () => {
  const campaign = await cmd(admin, "campaign", {
    name: "限量",
    remaining: 1,
    discount: 20,
    threshold: 100,
    expires: start(20),
  });
  const got = await Promise.all(
    [a, b].map((u) => cmd(u.auth, "claim", { id: campaign.id }, [200, 409])),
  );
  assert.deepEqual(got.map((x) => x.status).sort(), [200, 409]);
  const p = await product({ kind: "GROUP" });
  const s = await slot(p, 13, { minimum: 2, deadline: start(12) });
  for (const [i, u] of [a, b].entries()) {
    const o = await order(
      u,
      p,
      s,
      got[i].id ? { coupon: got[i].id, expected: 130 } : {},
    );
    await pay(u, o.id);
    assert.equal(
      (await view(u.auth)).entries.find((x) => x.order_id === o.id).state,
      i ? "BOOKED" : "WAIT",
    );
  }
  assert.equal(
    (await view(a.auth)).entries.find((x) => x.slot === s).state,
    "BOOKED",
  );
});
test("offline receipt requires a second operator, finance reconciliation", async () => {
  const s = await slot(one, 18);
  const o = await order(a, one, s);
  await cmd(admin, "offline", { id: o.id, amount: 150, proof: "QA" });
  await cmd(admin, "approveOffline", { id: o.id }, 403);
  await cmd(finance, "approveOffline", { id: o.id });
  assert.deepEqual((await view(finance)).reconciliation, []);
});
test("custom request, self supplied site and private matching", async () => {
  const r = await cmd(a.auth, "request", {
    kind: "CUSTOM",
    child: a.child,
    detail: "周末运动场",
  });
  const s = await slot(one, 21, {
    venue: "",
    place: "自备球场",
    request_id: r.id,
  });
  assert.ok(!(await view(b.auth)).slots.some((x) => x.id === s));
  await order(b, one, s, {}, 403);
  const o = await order(a, one, s);
  await pay(a, o.id);
  assert.equal(
    (await view(a.auth)).entries.find((x) => x.slot === s).location,
    "自备球场",
  );
  const v = await call("assistant", { child: a.child, query: "体能" }, a.auth);
  assert.ok(v.answer.length > 4);
  await call("assistant", { child: a.child, query: "体能" }, b.auth, 403);
});
test("real check-in, feedback, payroll exactly once, media access, rebooking and expiry", async () => {
  const alternate = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "alt" + run,
      name: "替补",
      password,
      campus: 1,
      grade: "A",
      specialty: "体能",
      base: 0,
      rate: 95,
      premium: 0,
      commission: 5,
    })
  ).id;
  const assistant = await login("alt" + run, "COACH");
  const place = (
    await cmd(admin, "venue", {
      campus: 1,
      name: "outdoor" + run,
      fee: 0,
      capacity: 2,
      opens: 0,
      closes: 24,
    })
  ).id;
  const late = Number(date().slice(11, 13)) === 23;
  const p = await product({ duration: 15 });
  const later = await slot(p, 29, { venue: place, coach: alternate });
  const next = await slot(p, 31, { venue: place, coach: alternate });
  const initial = await order(a, p, later);
  await pay(a, initial.id);
  const entry = (await view(a.auth)).entries.find(
    (x) => x.order_id === initial.id,
  );
  await cmd(a.auth, "move", { id: entry.id, slot: next });
  assert.equal(
    (await view(a.auth)).entries.find((x) => x.id === entry.id).slot,
    next,
  );
  const group = await product({ kind: "GROUP", duration: 15 });
  const empty = await slot(group, 32, {
    venue: place,
    coach: alternate,
    minimum: 2,
    deadline: date(9000),
  });
  const g = await order(a, group, empty);
  await pay(a, g.id);
  const unpaid = await order(b, group, empty);
  if (!late) {
    const active = await slot(p, 0, {
      venue: place,
      coach: alternate,
      starts: date(5500),
    });
    const o = await order(a, p, active);
    await pay(a, o.id);
    const item = (await view(a.auth)).entries.find((x) => x.order_id === o.id);
    await cmd(coach, "checkin", { id: item.id }, 403);
    await cmd(assistant, "checkin", { id: item.id });
    await new Promise((r) => setTimeout(r, 6000));
    await cmd(assistant, "finish", { id: item.id, feedback: "进步明显" });
    await cmd(assistant, "finish", { id: item.id, feedback: "重复" }, 409);
    const results = await view(assistant);
    assert.equal(
      results.lines.filter((x) => x.source === "LESSON-" + active).length,
      1,
    );
    assert.equal(
      results.lines.find((x) => x.source === "LESSON-" + active).amount,
      95,
    );
    await cmd(a.auth, "review", { id: item.id, score: 5, review: "满意" });
    const rec = await cmd(assistant, "record", {
      child: a.child,
      kind: "TEST",
      title: "跳远",
      result: 1.8,
      unit: "m",
      body: "继续训练",
    });
    const form = new FormData();
    form.append(
      "file",
      new Blob(
        [
          Buffer.from(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
            "base64",
          ),
        ],
        { type: "image/png" },
      ),
      "proof.png",
    );
    const url = root + "photos/" + rec.id;
    assert.equal(
      (
        await fetch(url, {
          method: "POST",
          body: form,
          headers: { ...assistant, "X-Sport": "1" },
        })
      ).status,
      200,
    );
    assert.equal((await fetch(url, { headers: a.auth })).status, 200);
    assert.equal((await fetch(url, { headers: b.auth })).status, 403);
  }
  for (let i = 0; i < 24; i++) {
    const d = await view(a.auth);
    if (
      d.orders.find((x) => x.id === g.id).state === "REFUNDED" &&
      d.notices.some((x) => x.recipient === a.uid)
    ) {
      assert.equal(
        (await view(b.auth)).orders.find((x) => x.id === unpaid.id).state,
        "CLOSED",
      );
      return;
    }
    await new Promise((r) => setTimeout(r, 1000));
  }
  assert.fail("timeout refund or message missing");
});
test("monthly payroll dispute, adjustment and approval", async () => {
  const period = "2025-10";
  const id = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "full" + run,
      name: "全职",
      password,
      campus: 1,
      grade: "A",
      specialty: "体能",
      base: 4000,
      rate: 95,
      premium: 0,
      commission: 5,
    })
  ).id;
  const staff = await login("full" + run, "COACH");
  const bill = await cmd(finance, "bill", { coach: id, period });
  await cmd(staff, "confirmBill", { id: bill.id, note: "补差" });
  await cmd(finance, "adjust", {
    coach: id,
    period,
    amount: 100,
    memo: "补差",
  });
  await cmd(finance, "bill", { coach: id, period });
  assert.equal((await view(staff)).bills[0].total, 4100);
  await cmd(staff, "confirmBill", { id: bill.id });
  await cmd(finance, "payBill", { id: bill.id, note: "QA" });
  await cmd(finance, "payBill", { id: bill.id, note: "QA" }, 409);
});
test("student check-in log, ticket, logout revokes token", async () => {
  await cmd(b.auth, "record", {
    child: b.child,
    kind: "TRAIN",
    title: "居家练习",
    body: "15 分钟",
  });
  const t = await cmd(b.auth, "ticket", { body: "查询" });
  await cmd(admin, "reply", { id: t.id, reply: "已处理" });
  assert.equal((await view(b.auth)).tickets[0].reply, "已处理");
  const secondary = await login("other" + run, "STUDENT");
  await call("logout", {}, secondary);
  await call("dashboard", null, secondary, 401);
});
test("campus isolation, shift limits, price snapshot and hot catalog invalidation", async () => {
  const site = "branch" + run;
  await cmd(admin, "account", {
    role: "CAMPUS",
    campus: 1,
    login: site,
    password,
    name: "教务",
  });
  const staff = await login(site, "CAMPUS");
  const scheduleReport = await fetch(root + "export?type=schedule", {
    headers: staff,
  });
  assert.equal(scheduleReport.status, 200);
  for (const line of (await scheduleReport.text()).trim().split("\n").slice(1))
    assert.equal(line.split(",")[1], "1");
  assert.equal(
    (await fetch(root + "export?type=payroll", { headers: staff })).status,
    403,
  );
  await cmd(
    staff,
    "venue",
    { campus: 2, name: "TEST", fee: 0, capacity: 2, opens: 8, closes: 20 },
    403,
  );
  const p = await product({});
  const d = start(40).slice(0, 10);
  await cmd(staff, "shift", {
    coach: 3,
    starts: d + "T11:00",
    ends: d + "T13:00",
    weeks: 1,
  });
  await cmd(
    staff,
    "schedule",
    { product: p, coach: 3, venue: 1, starts: d + "T14:00" },
    409,
  );
  const s = await slot(p, 40);
  const o = await order(a, p, s);
  const catalog = async () =>
    (await (await fetch(root + "catalog")).json()).find((x) => x.id === p);
  assert.equal((await catalog()).price, 150);
  await cmd(admin, "price", { id: p, before: 150, price: 210, reason: "新季" });
  assert.equal((await catalog()).price, 210);
  await cmd(
    admin,
    "price",
    { id: p, before: 150, price: 230, reason: "重复" },
    409,
  );
  assert.equal(
    (await view(a.auth)).orders.find((x) => x.id === o.id).total,
    150,
  );
  await cmd(a.auth, "cancel", { id: o.id });
  await order(a, p, s, {}, 409);
});
test("revoking one identity does not log out the parent and exporting is scoped", async () => {
  await cmd(admin, "account", {
    role: "COACH",
    uid: a.uid,
    campus: 1,
    grade: "专业",
    specialty: "跳远",
    base: 0,
    rate: 80,
    premium: 0,
    commission: 3,
  });
  const otherRole = await login("junior" + run, "COACH");
  const id = (await order(a, pack, null, { expected: 1300 })).id;
  await cmd(otherRole, "cancel", { id }, 403);
  await cmd(admin, "toggle", { id: a.uid, target: "coach" });
  await call("dashboard", null, otherRole, 401);
  await cmd(admin, "toggle", { id: a.uid, target: "coach" });
  await call("dashboard", null, otherRole, 401);
  await cmd(a.auth, "cancel", { id });
  const file = await fetch(root + "export", { headers: finance });
  assert.equal(file.status, 200);
  assert.match(await file.text(), /PAY-/);
  assert.equal((await fetch(root + "export", { headers: a.auth })).status, 403);
});
test("pending refund blocks leave", async () => {
  const p = await product({ kind: "CLASS", units: 1 });
  const series = await slot(p, 52);
  const o = await order(a, p, series);
  await pay(a, o.id);
  const e = (await view(a.auth)).entries.find((x) => x.order_id === o.id);
  const r = await cmd(a.auth, "refund", { id: o.id, reason: "QA" });
  await cmd(a.auth, "leave", { id: e.id }, 409);
  await cmd(finance, "decide", { id: r.id, approve: 1 });
});
test("20 parallel buyers of one seat leave exactly one pending order", async () => {
  const s = await slot(one, 49);
  const children = await Promise.all(
    Array.from({ length: 20 }, (_, i) =>
      cmd(a.auth, "child", { name: "runner" + i, age: 10, goal: "体能" }),
    ),
  );
  const results = await Promise.all(
    children.map((c) => order(a, one, s, { child: c.id }, [200, 409])),
  );
  assert.equal(results.filter((x) => x.status === 200).length, 1);
  assert.equal(
    (await view(a.auth)).entries.filter(
      (x) => x.slot === s && x.state === "HOLD",
    ).length,
    1,
  );
  await cmd(a.auth, "cancel", { id: results.find((x) => x.id).id });
});

test("guardian consent, read scope and optimistic edits", async () => {
  const r = await cmd(a.auth, "record", {
    child: a.child,
    kind: "TRAIN",
    title: "个人练习",
    body: "打卡",
  });
  const g = await cmd(a.auth, "invite", {
    id: a.child,
    scope: "ALL",
    login: "other" + run,
  });
  assert.ok(!(await view(b.auth)).records.some((x) => x.id === r.id));
  await cmd(a.auth, "acceptInvite", { id: g.id }, 403);
  await cmd(b.auth, "acceptInvite", { id: g.id });
  const shared = await view(b.auth);
  assert.ok(shared.records.some((x) => x.id === r.id));
  assert.ok(shared.shared.some((x) => x.id === a.child && !x.contact));
  await cmd(
    b.auth,
    "record",
    { kind: "TRAIN", child: a.child, title: "x", body: "x" },
    403,
  );
  await cmd(a.auth, "unbind", { id: g.id });
  assert.ok(!(await view(b.auth)).records.some((x) => x.id === r.id));
  const change = {
    id: a.child,
    name: "QA小林",
    goal: "耐力",
    age: 13,
    revision: 0,
  };
  const edits = await Promise.all(
    [1, 2].map(() => cmd(a.auth, "editChild", change, [200, 409])),
  );
  assert.deepEqual(edits.map((x) => x.status).sort(), [200, 409]);
});
test("FIFO priority, released seat, time blocks and class rescheduling", async () => {
  const s = await slot(one, 60);
  const x = await order(a, one, s);
  const watch = await cmd(b.auth, "watch", { id: s, child: b.child });
  await cmd(a.auth, "cancel", { id: x.id });
  assert.equal(
    (await view(b.auth)).watches.find((x) => x.id === watch.id).state,
    "OFFER",
  );
  await order(a, one, s, {}, 409);
  const y = await order(b, one, s);
  await cmd(
    admin,
    "reschedule",
    { id: s, starts: start(61), reason: "下雨" },
    409,
  );
  await pay(b, y.id);
  await cmd(admin, "reschedule", { id: s, starts: start(61), reason: "下雨" });
  assert.ok(
    (await view(b.auth)).entries
      .find((x) => x.order_id === y.id)
      .starts.startsWith(start(61)),
  );
  const hold = {
    resource_id: "1",
    kind: "VENUE",
    starts: start(61),
    ends: start(62),
    reason: "维护",
  };
  await cmd(admin, "block", hold, 409);
  const block = await cmd(admin, "block", {
    ...hold,
    starts: start(63),
    ends: start(64),
  });
  await cmd(
    admin,
    "schedule",
    { coach: "3", venue: "1", product: one, starts: start(63) },
    409,
  );
  await cmd(admin, "unblock", { id: block.id });
  await slot(one, 63);
});
test("offline reject, independent payout and second person verification", async () => {
  const o = await order(a, one, await slot(one, 67));
  const proof = {
    id: o.id,
    amount: 150,
    proof: "QA-" + run,
    method: "TRANSFER",
  };
  await cmd(admin, "offline", proof);
  await cmd(finance, "rejectOffline", { id: o.id, reason: "凭证不清" });
  await cmd(admin, "offline", { ...proof, proof: "correct-" + run });
  await cmd(finance, "approveOffline", { id: o.id });
  const r = await cmd(a.auth, "refund", { id: o.id, reason: "QA" });
  const key = { id: r.id };
  await cmd(finance, "decide", { ...key, approve: 1 });
  assert.equal(
    (await view(a.auth)).refunds.find((x) => x.id === r.id).state,
    "PAYOUT",
  );
  await cmd(admin, "payout", { ...proof, ...key, amount: 151 }, 409);
  await cmd(admin, "payout", { ...proof, ...key });
  await cmd(admin, "verifyRefund", key, 403);
  await cmd(finance, "verifyRefund", key);
  const d = await view(a.auth);
  assert.equal(d.orders.find((x) => x.id === o.id).refunded, 150);
  assert.ok(!d.refunds.find((x) => x.id === r.id).proof);
});
test("offline channel, lost callback, duplicate settlement, anomaly and late refund", async () => {
  const purchase = () => order(a, pack, null, { expected: 1300 });
  const o = await purchase();
  await cmd(a.auth, "simulate", { id: o.id, scenario: "FAIL" });
  const success = await cmd(a.auth, "simulate", { id: o.id, scenario: "LOST" });
  await cmd(a.auth, "settle", { id: success.id }, 403);
  await cmd(a.auth, "pay", { id: o.id }, 409);
  const late = await purchase();
  const receipt = await cmd(a.auth, "simulate", {
    id: late.id,
    scenario: "DELAY",
  });
  await cmd(a.auth, "cancel", { id: late.id });
  await cmd(finance, "settle", { id: receipt.id });
  const error = await purchase();
  const mismatch = await cmd(a.auth, "simulate", {
    id: error.id,
    scenario: "MISMATCH",
  });
  await cmd(finance, "settle", { id: mismatch.id });
  const ledger = await view(finance);
  assert.equal(
    ledger.channels.find((x) => x.id === receipt.id).state,
    "REVERSED",
  );
  assert.ok(
    ledger.differences.some((x) => x.reference_id === "PAY-" + error.id),
  );
  await cmd(finance, "settle", {
    id: mismatch.id,
    reason: "核实金额异常，已冲回",
  });
  await cmd(a.auth, "cancel", { id: error.id });
  for (let i = 0; i < 23; i++) {
    if ((await view(a.auth)).passes.some((p) => p.origin === o.id)) break;
    await new Promise((r) => setTimeout(r, 1000));
  }
  assert.equal(
    (await view(a.auth)).passes.filter((p) => p.origin === o.id).length,
    1,
  );
  await Promise.all(
    [1, 2, 3].map(() => cmd(finance, "settle", { id: success.id })),
  );
  const d = await view(finance);
  assert.equal(d.cash.filter((c) => c.order_id === o.id).length, 1);
  assert.ok(!d.cash.some((c) => c.order_id === late.id));
});
test("grading bands, assignment privacy and once-only review, expense reversal", async () => {
  const spec = {
    region: run,
    season: 2026,
    title: "1000米",
    unit: "秒",
    target: 230,
    direction: "LOW",
    scale: "230=100,260=80,300=60",
  };
  await cmd(admin, "standard", { ...spec, scale: "220=60,300=90" }, 400);
  const standard = await cmd(admin, "standard", spec);
  const r = await cmd(admin, "record", {
    kind: "TEST",
    standard_id: standard.id,
    result: "252.12",
    child: a.child,
    body: "测试",
  });
  assert.equal(
    (await view(a.auth)).records.find((x) => x.id === r.id).points,
    80,
  );
  const task = await cmd(admin, "assign", {
    child: a.child,
    title: "练习",
    details: "自测",
    due: start(67),
  });
  const work = { id: task.id, body: "完成" };
  await cmd(b.auth, "submitTask", work, 403);
  await cmd(a.auth, "submitTask", work);
  await cmd(a.auth, "submitTask", work, 409);
  await cmd(admin, "commentTask", { id: task.id, feedback: "继续" });
  assert.equal(
    (await view(a.auth)).assignments.find((x) => x.id === task.id).state,
    "REVIEWED",
  );
  const exp = await cmd(finance, "expense", {
    period: date().slice(0, 7),
    amount: 90,
    memo: "球拍",
    category: "器材",
    campus: 1,
  });
  const reverse = () =>
    cmd(finance, "reverseExpense", { id: exp.id, reason: "退货" }, [200, 409]);
  const result = await Promise.all([reverse(), reverse()]);
  assert.deepEqual(result.map((x) => x.status).sort(), [200, 409]);
  assert.equal(
    (await view(finance)).lines.find((x) => x.source === "VOID-" + exp.id)
      .amount,
    -90,
  );
});
test("shared venue capacity, commute time and rate snapshots", async () => {
  const teachers = await Promise.all(
    [1, 2, 3].map(
      async (n) =>
        (
          await cmd(admin, "account", {
            role: "COACH",
            login: "train" + run + n,
            name: "教练",
            password,
            campus: 1,
            grade: "A",
            specialty: "体能",
            base: 0,
            rate: 12,
            pay_mode: "PERSON",
            buffer_minutes: 20,
            premium: 0,
            commission: 4,
          })
        ).id,
    ),
  );
  const venue = (
    await cmd(admin, "venue", {
      campus: 1,
      name: "共享" + run,
      opens: 0,
      closes: 24,
      capacity: 2,
      shared: 1,
      fee: 0,
    })
  ).id;
  const create = (coach) =>
    cmd(
      admin,
      "schedule",
      { product: one, coach, venue, starts: start(79) },
      [200, 409],
    );
  const results = await Promise.all(teachers.map(create));
  assert.deepEqual(results.map((x) => x.status).sort(), [200, 200, 409]);
  const coach = teachers[results.findIndex((x) => x.status === 200)];
  await cmd(
    admin,
    "schedule",
    {
      product: one,
      coach,
      venue: 1,
      starts: start(79).replace("12:00", "13:10"),
    },
    409,
  );
  const terms = {
    id: coach,
    base: 0,
    rate: 50,
    pay_mode: "PERCENT",
    commission: 5,
    buffer_minutes: 0,
    premium: 10,
    reason: "调薪",
    revision: 0,
  };
  await cmd(admin, "rates", terms);
  await cmd(admin, "rates", terms, 409);
  assert.ok(!(await view(a.auth)).slots.some((x) => x.pay_rate));
});
test("password rotation, disabling a whole account and new-customer voucher", async () => {
  const campaign = await cmd(admin, "campaign", {
    mode: "NEW",
    name: run,
    threshold: 30,
    discount: 12,
    remaining: 1,
    expires: start(55),
  });
  const u = await family("fresh");
  assert.ok(
    (await view(u.auth)).coupons.some((x) => x.campaign === campaign.id),
  );
  await call("password", { old: password, password: "Changed2026!" }, u.auth);
  await call("dashboard", null, u.auth, 401);
  const current = await call("login", {
    role: "STUDENT",
    login: "fresh" + run,
    password: "Changed2026!",
  });
  for (const enabled of [0, 1])
    await cmd(admin, "accountState", { id: u.uid, enabled, reason: "QA" });
  await call("dashboard", null, current, 401);
});

test("batch class, snapshot per student, partial class exit and proof of amount", async (t) => {
  if (Number(date().slice(11, 13)) === 23)
    return t.skip("15-minute lesson crosses local midnight");
  const site = await cmd(admin, "venue", {
    campus: 1,
    name: run + "批量",
    fee: 0,
    capacity: 2,
    opens: 0,
    closes: 24,
  });
  const teacher = await cmd(admin, "account", {
    role: "COACH",
    name: "课酬测试",
    login: "cash" + run,
    password,
    campus: 1,
    grade: "A",
    specialty: "体能",
    base: 0,
    rate: 20,
    pay_mode: "PERCENT",
    premium: 0,
    commission: 0,
  });
  const p = await product({
    kind: "CLASS",
    duration: 15,
    units: 3,
    price: "100.01",
  });
  const s = await slot(p, 0, {
    coach: teacher.id,
    venue: site.id,
    starts: date(8500),
  });
  const kid = (
    await cmd(a.auth, "child", { name: "第二学员", age: 14, goal: "班课" })
  ).id;
  const orders = await Promise.all(
    [{ ...a, child: kid }, b].map((u) =>
      order(u, p, s, { expected: "100.01" }),
    ),
  );
  await Promise.all(orders.map((o, i) => pay([a, b][i], o.id)));
  await cmd(admin, "rates", {
    id: teacher.id,
    revision: 0,
    pay_mode: "PERSON",
    base: 0,
    rate: 77,
    commission: 0,
    buffer_minutes: 0,
    premium: 0,
    reason: "新标准",
  });
  await cmd(coach, "checkinAll", { slot: s }, 403);
  await cmd(admin, "checkinAll", { slot: s });
  await new Promise((r) => setTimeout(r, 8800));
  await cmd(admin, "finishAll", { slot: s, feedback: "本节完成" });
  await cmd(admin, "finishAll", { slot: s, feedback: "重复" }, 409);
  const rows = (await view(finance)).lines.filter(
    (x) => x.coach === teacher.id,
  );
  assert.equal(rows.length, 2);
  assert.deepEqual(
    rows.map((x) => x.amount),
    [6.67, 6.67],
  );
  const args = { id: orders[0].id, reason: "剩余退班" };
  await call("refund-preview", args, b.auth, 403);
  const preview = await call("refund-preview", args, a.auth);
  assert.equal(preview.amount, 66.67);
  assert.equal(preview.attended, 1);
  await cmd(a.auth, "refund", { ...args, expected: 66.66 }, 409);
  const r = await cmd(a.auth, "refund", { ...args, expected: 66.67 });
  await cmd(finance, "decide", { id: r.id, approve: 1 });
  const d = await view(a.auth);
  assert.equal(d.orders.find((x) => x.id === args.id).state, "PARTIAL");
  assert.deepEqual(
    d.entries
      .filter((x) => x.order_id === args.id)
      .map((x) => x.state)
      .sort(),
    ["CANCEL", "CANCEL", "DONE"],
  );
  assert.equal(
    (await view(b.auth)).entries.filter(
      (x) => x.order_id === orders[1].id && x.state === "BOOKED",
    ).length,
    2,
  );
});
test("campaign pause, paid group cannot count paused refunds, ticket followup", async () => {
  const c = await cmd(admin, "campaign", {
    name: run,
    threshold: 80,
    discount: 20,
    remaining: 2,
    expires: start(90),
  });
  await cmd(admin, "pauseCampaign", { id: c.id, active: 0 });
  await cmd(a.auth, "claim", { id: c.id }, 404);
  await cmd(admin, "pauseCampaign", { id: c.id, active: 1 });
  await cmd(a.auth, "claim", { id: c.id });
  const p = await product({ kind: "GROUP" });
  const s = await slot(p, 80, { minimum: 2, deadline: start(79) });
  const oa = await order(a, p, s);
  await pay(a, oa.id);
  const r = await cmd(a.auth, "refund", { id: oa.id, reason: "拼课退订" });
  const ob = await order(b, p, s);
  await pay(b, ob.id);
  assert.equal(
    (await view(b.auth)).entries.find((x) => x.order_id === ob.id).state,
    "WAIT",
  );
  await cmd(a.auth, "withdrawRefund", { id: r.id });
  assert.equal(
    (await view(b.auth)).entries.find((x) => x.order_id === ob.id).state,
    "BOOKED",
  );
  const tick = await cmd(a.auth, "ticket", {
    category: "COMPLAINT",
    body: run,
  });
  await cmd(admin, "assignTicket", {
    id: tick.id,
    assignee: (await view(admin)).me.id,
  });
  await cmd(admin, "reply", { id: tick.id, reply: "已核实" });
  await cmd(admin, "closeTicket", { id: tick.id });
  await cmd(admin, "reply", { id: tick.id, reply: "越界" }, 404);
  assert.ok(!(await view(b.auth)).followups.some((x) => x.ticket === tick.id));
  assert.ok((await view(a.auth)).followups.some((x) => x.ticket === tick.id));
});
test("per-account login budget, malformed commands and oversize requests", async () => {
  const attempts = Array.from({ length: 14 }, () =>
    fetch(root + "login", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-Sport": "1" },
      body: JSON.stringify({ login: "none" + run, role: "STUDENT", password }),
    }),
  );
  const results = (await Promise.all(attempts)).map((x) => x.status);
  assert.ok(results.every((x) => x === 401 || x === 429));
  // A fixed-minute window can cross its boundary. Retry in a new bucket only in that case.
  if (!results.includes(429)) {
    for (let n = 0; n < 13; n++) {
      const r = await fetch(root + "login", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Sport": "1" },
        body: JSON.stringify({
          login: "none" + run,
          role: "STUDENT",
          password,
        }),
      });
      if (r.status === 429) {
        results.push(429);
        break;
      }
    }
  }
  assert.ok(results.includes(429));
  await cmd(a.auth, "ticket", { body: { invalid: true } }, 400);
  await cmd(a.auth, "ticket", { body: "z".repeat(70000) }, 413);
});

test("spreadsheet validation, rollback and replay across identical requests", async () => {
  const good = "junior" + run + "\t小星" + run + "\t11\t跳远";
  const bad = good + "\n" + good;
  const invalid = await call("roster-preview", { sheet: bad }, admin);
  assert.equal(invalid[0].status, "可导入");
  assert.match(invalid[1].status, /重复/);
  await cmd(admin, "importRoster", { sheet: bad }, 409);
  assert.ok(
    !(await view(a.auth)).children.some((c) => c.name === "小星" + run),
  );
  await call("roster-preview", { sheet: good }, a.auth, 403);
  const same = randomUUID();
  const imports = await Promise.all(
    [1, 2, 3].map(() => cmd(admin, "importRoster", { sheet: good }, 200, same)),
  );
  assert.equal(new Set(imports.map((x) => x.id)).size, 1);
  assert.equal(
    (await view(a.auth)).children.filter((c) => c.name === "小星" + run).length,
    1,
  );
  await cmd(admin, "importRoster", { sheet: good }, 409);
  for (const type of ["orders", "payroll"]) {
    const csv = await fetch(root + "export?type=" + type, { headers: admin });
    assert.equal(csv.status, 200);
    assert.match(await csv.text(), type === "orders" ? /订单号/ : /账单/);
  }
});
test("same request key race and nonce mismatch under contention", async () => {
  const s = await slot(one, 86);
  const id = randomUUID();
  const orders = await Promise.all(
    Array.from({ length: 18 }, () => order(a, one, s, {}, 200, id)),
  );
  assert.equal(new Set(orders.map((o) => o.id)).size, 1);
  await order(a, one, s, { expected: 120 }, 409, id);
  await cmd(a.auth, "cancel", { id: orders[0].id });
});

test("restricted finance policy, current role only, stale revisions and expired postings", async () => {
  const role = "FINANCE",
    reason = "月末",
    name = "reviewer" + run;
  await cmd(
    admin,
    "policy",
    { kind: role, rights: "account", name, reason },
    400,
  );
  const policy = await cmd(admin, "policy", {
    kind: role,
    rights: "tradeRead",
    name,
    reason,
  });
  await cmd(admin, "account", { uid: a.uid, role, policy: policy.id, reason });
  const session = await login("junior" + run, role);
  const dashboard = await view(session);
  assert.ok(
    Array.isArray(dashboard.orders) &&
      !dashboard.cash &&
      !dashboard.bills &&
      !dashboard.accounts &&
      !dashboard.lines,
  );
  assert.ok(dashboard.coaches.every((c) => c.base === undefined));
  await cmd(session, "decide", { id: 1, approve: 1 }, 403);
  assert.equal(
    (await fetch(root + "export?type=orders", { headers: session })).status,
    403,
  );
  const updated = {
    id: policy.id,
    kind: role,
    name,
    reason,
    rights: "tradeRead,ordersExport",
    revision: 0,
  };
  await cmd(admin, "policy", updated);
  await cmd(admin, "policy", updated, 409);
  await call("dashboard", null, session, 401);
  assert.equal((await view(a.auth)).me.id, a.uid);
  const session2 = await login("junior" + run, role);
  assert.equal(
    (await fetch(root + "export?type=orders", { headers: session2 })).status,
    200,
  );
  const staff = (await view(admin)).staff.find(
    (x) => x.uid === a.uid && x.kind === role,
  );
  const disable = {
    kind: role,
    reason,
    policy: policy.id,
    id: a.uid,
    revision: staff.revision,
    until: date(-30000),
  };
  await cmd(admin, "authorize", disable);
  await cmd(admin, "authorize", disable, 409);
  await call("dashboard", null, session2, 401);
  await call("login", { login: "junior" + run, role, password }, {}, 401);
  assert.equal((await view(a.auth)).me.id, a.uid);
});
test("delegated administration has no account management, grants or private contacts", async () => {
  const reason = "访客",
    role = "ADMIN",
    name = "visitor" + run;
  const policy = await cmd(admin, "policy", {
    kind: role,
    rights: "monitorRead,rosterRead",
    name,
    reason,
  });
  await cmd(admin, "account", { uid: b.uid, role }, 400);
  await cmd(admin, "account", { uid: b.uid, role, policy: policy.id, reason });
  const limited = await login("other" + run, role);
  const data = await view(limited);
  assert.ok(
    data.signals.length === 6 &&
      data.children &&
      !data.staff &&
      !data.catalog &&
      !data.accounts &&
      !data.audit &&
      !data.records &&
      !data.entries &&
      !data.orders,
  );
  await call("emergency", { id: a.child, reason: "EMERGENCY" }, limited, 403);
  for (const op of [
    "account",
    "authorize",
    "policy",
    "threshold",
    "toggle",
    "importRoster",
  ])
    await cmd(limited, op, {}, 403);
  await call("roster-preview", { sheet: "x" }, limited, 403);
  await cmd(
    admin,
    "authorize",
    { id: b.uid, kind: role, revision: 1, reason },
    400,
  );
});
test("scoped family consent, protected profile, separate photo permission, revocation and deletion", async () => {
  const profile = (await view(a.auth)).children.find((x) => x.id === a.child);
  const contact = "private-" + run,
    caution = "note-" + run;
  await cmd(a.auth, "editChild", {
    id: a.child,
    revision: profile.revision,
    name: "runner",
    age: 12,
    goal: "run",
    contact,
    caution,
  });
  assert.equal(
    (await view(admin)).children.find((x) => x.id === a.child).contact,
    "已保护",
  );
  assert.equal(
    (await view(a.auth)).children.find((x) => x.id === a.child).contact,
    contact,
  );
  assert.equal(
    (await call("emergency", { id: a.child, reason: "EMERGENCY" }, admin))
      .caution,
    caution,
  );
  await call("emergency", { id: a.child, reason: "EMERGENCY" }, finance, 403);
  const invite = async (scope, media = 0) => {
    const g = await cmd(a.auth, "invite", {
      login: "other" + run,
      id: a.child,
      scope,
      media,
      expires: date(60000),
    });
    await cmd(b.auth, "acceptInvite", { id: g.id });
    return g.id;
  };
  const record = async () =>
    (
      await cmd(a.auth, "record", {
        kind: "TRAIN",
        child: a.child,
        title: "记录",
        body: "自训",
      })
    ).id;
  const old = await record();
  let id = await invite("SUMMARY");
  assert.ok(!(await view(b.auth)).records.some((x) => x.child === a.child));
  await cmd(a.auth, "unbind", { id });
  id = await invite("NEW");
  const recent = await record();
  const url = root + "photos/" + recent;
  const form = new FormData();
  form.append(
    "file",
    new Blob(
      [
        Buffer.from(
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
          "base64",
        ),
      ],
      { type: "image/png" },
    ),
    "proof.png",
  );
  assert.equal(
    (
      await fetch(url, {
        method: "POST",
        body: form,
        headers: { ...a.auth, "X-Sport": "1" },
      })
    ).status,
    200,
  );
  const v = await view(b.auth);
  assert.ok(!v.records.some((x) => x.id === old));
  assert.equal(+v.records.find((x) => x.id === recent).has_photo, 0);
  const photo = () => fetch(url, { headers: b.auth });
  assert.equal((await photo()).status, 403);
  await cmd(a.auth, "unbind", { id });
  id = await invite("ALL", 1);
  assert.equal((await photo()).status, 200);
  await cmd(b.auth, "deletePhoto", { id: recent }, 403);
  await cmd(b.auth, "unbind", { id });
  assert.equal((await photo()).status, 403);
  assert.ok(
    (await view(a.auth)).consents.some(
      (x) => x.action === "unbind" && +x.allow_media === 1,
    ),
  );
  await cmd(a.auth, "deletePhoto", { id: recent });
  await cmd(
    b.auth,
    "mediaConsent",
    { id: a.child, blocked: 1, confirm: "runner" },
    403,
  );
  await cmd(
    a.auth,
    "mediaConsent",
    { id: a.child, blocked: 1, confirm: "wrong" },
    400,
  );
  await cmd(a.auth, "mediaConsent", {
    id: a.child,
    blocked: 1,
    confirm: "runner",
  });
  assert.equal(
    (
      await fetch(url, {
        method: "POST",
        body: form,
        headers: { ...a.auth, "X-Sport": "1" },
      })
    ).status,
    409,
  );
  await cmd(
    a.auth,
    "invite",
    { login: "other" + run, id: a.child, scope: "ALL", media: 1 },
    409,
  );
  await cmd(a.auth, "mediaConsent", { id: a.child, blocked: 0 });
  assert.equal((await fetch(url, { headers: a.auth })).status, 404);
  await cmd(
    a.auth,
    "invite",
    { login: "other" + run, id: a.child, scope: "SUMMARY", media: 1 },
    400,
  );
  await cmd(
    a.auth,
    "invite",
    { login: "other" + run, id: a.child, expires: date(-10000) },
    400,
  );
});
test("early bird household races, inventory rollback, cancellation and full refund", async () => {
  const other = (
    await cmd(a.auth, "child", { name: "sibling", age: 11, goal: "run" })
  ).id;
  const offer = await cmd(admin, "offer", {
    product: pack,
    name: "早鸟",
    starts: date(-60000),
    ends: date(3600000),
    capacity: 2,
    per_family: 1,
    price: 1111,
  });
  const opts = { offer_id: offer.id, expected: 1111 };
  const remaining = async () =>
    +(await view(admin)).offers.find((x) => x.id === offer.id).remaining;
  await order(a, pack, null, { ...opts, expected: 1000 }, 409);
  await order(a, pack, null, { ...opts, coupon: 1 }, 409);
  assert.equal(await remaining(), 2);
  const results = await Promise.all(
    [a, { ...a, child: other }].map((u) =>
      order(u, pack, null, opts, [200, 409]),
    ),
  );
  assert.deepEqual(results.map((x) => x.status).sort(), [200, 409]);
  assert.equal(await remaining(), 1);
  const first = results.find((x) => x.id);
  await cmd(a.auth, "cancel", { id: first.id });
  await cmd(a.auth, "cancel", { id: first.id }, 409);
  assert.equal(await remaining(), 2);
  const o = await order(a, pack, null, opts);
  await pay(a, o.id);
  const r = await cmd(a.auth, "refund", {
    id: o.id,
    units: 10,
    reason: "退订",
  });
  await cmd(finance, "decide", { id: r.id, approve: 1 });
  assert.equal(await remaining(), 2);
  await cmd(admin, "pauseOffer", { id: offer.id, active: 0, reason: "结束" });
  await order(b, pack, null, opts, 409);
});
test("pass venue allowance and grade, concurrent extensions, cumulative ceiling", async () => {
  const coach = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "allow" + run,
      name: "allow",
      password,
      campus: 2,
      grade: "B",
      specialty: "体能",
      base: 0,
      rate: 60,
      premium: 30,
      commission: 5,
    })
  ).id;
  const v = (
    await cmd(admin, "venue", {
      campus: 2,
      name: "allow" + run,
      fee: 30,
      capacity: 2,
      opens: 0,
      closes: 24,
    })
  ).id;
  const future = date(100 * 86400000).slice(0, 10) + "T12:00";
  const s = await slot(one, 1, { coach, venue: v, starts: future });
  const getCard = async (eligible_venues, eligible_grades) => {
    const id = await product({
      kind: "PACK",
      units: 3,
      valid_days: 365,
      eligible_venues,
      eligible_grades,
      venue_credit: 15,
    });
    const o = await order(a, id, null);
    await pay(a, o.id);
    return (await view(a.auth)).passes.find((x) => x.origin === o.id);
  };
  const wrong = await getCard("1", "B");
  await order(a, one, s, { pass_id: wrong.id, expected: 45 }, 409);
  const badGrade = await getCard(v, "专业");
  await order(a, one, s, { pass_id: badGrade.id, expected: 45 }, 409);
  const card = await getCard(v, "B");
  const o = await order(a, one, s, { pass_id: card.id, expected: 45 });
  assert.equal(
    (await view(a.auth)).orders.find((x) => x.id === o.id).venue_fee,
    15,
  );
  const request = { id: card.id, days: 75, reason: "休假" };
  await cmd(b.auth, "extend", request, 403);
  const rs = await Promise.all(
    [1, 2].map(() => cmd(a.auth, "extend", request, [200, 409])),
  );
  assert.deepEqual(rs.map((x) => x.status).sort(), [200, 409]);
  const decision = {
    id: rs.find((x) => x.id).id,
    reason: "批准",
    decision: "APPROVED",
  };
  await cmd(admin, "extendDecision", decision);
  await cmd(admin, "extendDecision", decision, 409);
  await cmd(a.auth, "extend", { ...request, days: 16 }, 409);
  const after = (await view(a.auth)).passes.find((x) => x.id === card.id);
  assert.equal(new Date(after.expires) - new Date(card.expires), 75 * 86400000);
});
test("chunked JSON body limit and monitoring token boundary", async () => {
  const payload = async function* () {
    yield '{"x":"';
    yield "a".repeat(65536);
    yield '"}';
  };
  const res = await fetch(root + "register", {
    method: "POST",
    duplex: "half",
    body: payload(),
    headers: { "Content-Type": "application/json", "X-Sport": "1" },
  });
  assert.equal(res.status, 413);
  const url = new URL("/actuator/prometheus", root);
  for (const headers of [{}, admin, { Authorization: "Bearer wrong" }])
    assert.ok([401, 403].includes((await fetch(url, { headers })).status));
  const { readFile } = await import("node:fs/promises");
  const token = await readFile(
    new URL("../../deploy/.secrets/local/sport.metrics.token", import.meta.url),
    "utf8",
  );
  const r = await fetch(url, { headers: { Authorization: "Bearer " + token } });
  assert.equal(r.status, 200);
  const metrics = await r.text();
  for (const name of [
    "sport_signal_value",
    "sport_signal_threshold",
    "sport_last_sample_seconds",
    "http_server_requests_seconds_bucket",
    "jvm_memory_used_bytes",
    "hikaricp_connections_active",
  ])
    assert.ok(metrics.includes(name), name);
  assert.ok(!metrics.includes(token) && !metrics.includes("junior" + run));
});

test("refund monitor opens one alert, acknowledges once and recovers", async () => {
  const orderId = (await order(a, pack, null, { expected: 1300 })).id;
  await pay(a, orderId);
  const refund = await cmd(a.auth, "refund", {
    id: orderId,
    units: 10,
    reason: "告警测试",
  });
  const metric = "refund_age";
  const signal = async () =>
    (await view(admin)).signals.find((x) => x.metric === metric);
  const before = await signal();
  const change = async (threshold) =>
    cmd(admin, "threshold", {
      metric,
      threshold,
      revision: (await signal()).revision,
      reason: "QA触发与恢复",
    });
  async function waitFor(active) {
    for (let i = 0; i < 20; i++) {
      const data = await signal();
      if (!!data.active_alert === active) return data.active_alert;
      await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    assert.fail("threshold scan timed out");
  }
  try {
    await change(10000000);
    await waitFor(false);
    await change(1);
    const id = await waitFor(true);
    await cmd(admin, "acknowledge", { id, reason: "跟进中" });
    await cmd(admin, "acknowledge", { id, reason: "重复" }, 409);
    await new Promise((resolve) => setTimeout(resolve, 11000));
    assert.equal((await signal()).active_alert, id);
    await change(10000000);
    await waitFor(false);
    const historical = (await view(admin)).alerts.find((x) => x.id === id);
    assert.equal(historical.state, "RESOLVED");
    assert.equal(historical.note, "跟进中");
  } finally {
    await change(before.threshold_value);
    await cmd(a.auth, "withdrawRefund", { id: refund.id });
  }
});

test("strict roster, coach grade, certification expiry and staff scheduling conflicts", async () => {
  const coach = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "strict" + run,
      name: "strict",
      password,
      campus: 2,
      grade: "Level3",
      specialty: "体能",
      base: 0,
      rate: 60,
      premium: 30,
      commission: 5,
    })
  ).id;
  const venue = (
    await cmd(admin, "venue", {
      campus: 2,
      name: "strict" + run,
      fee: 0,
      capacity: 2,
      opens: 0,
      closes: 24,
    })
  ).id;
  const p = await product({ eligible_grades: "Level3" });
  const day = start(160).slice(0, 10);
  const q = {
    id: coach,
    strict_shift: 1,
    qualified_until: day + "T15:00",
    revision: 0,
    reason: "复核",
  };
  await cmd(admin, "qualification", q);
  const plan = { product: p, venue, coach, starts: day + "T12:00" };
  await cmd(admin, "schedule", plan, 409);
  await cmd(admin, "shift", {
    coach,
    starts: day + "T10:00",
    ends: day + "T19:00",
    weeks: 1,
  });
  await cmd(admin, "schedule", { ...plan, starts: day + "T14:30" }, 409);
  await cmd(admin, "schedule", { ...plan, coach: "3" }, 409);
  const lesson = await cmd(admin, "schedule", plan);
  await cmd(admin, "substitute", { id: lesson.id, coach: 3 }, 409);
  await cmd(
    admin,
    "qualification",
    { ...q, revision: 1, qualified_until: day + "T12:10" },
    409,
  );
  await cmd(admin, "qualification", { ...q, revision: 1, strict_shift: 0 });
  await cmd(admin, "qualification", { ...q, revision: 1 }, 409);
});

test("account closure has identity checks, balances block and cancellation is reversible", async () => {
  const u = await family("stay");
  const confirm = "stay" + run;
  const body = { confirm, password };
  const preview = await call("closure", null, u.auth);
  assert.equal(preview.seconds, 5);
  assert.deepEqual(preview.blocking, []);
  await call("closure", { ...body, confirm: "wrong" }, u.auth, 400);
  await call("closure", { confirm, password: "NoMatch12345" }, u.auth, 403);
  const o = await order(u, pack, null, { expected: 1300 });
  await call("closure", body, u.auth, 409);
  await cmd(u.auth, "cancel", { id: o.id });
  const ticket = await cmd(u.auth, "request", {
    child: u.child,
    kind: "CUSTOM",
    detail: "等待绑定",
  });
  const invite = await cmd(u.auth, "invite", {
    id: u.child,
    login: "other" + run,
  });
  const r = await call("closure", body, u.auth);
  await call("dashboard", null, u.auth, 401);
  const current = await login(confirm, "STUDENT");
  await cmd(current, "child", { name: "late", goal: "x", age: 10 }, 409);
  await cmd(b.auth, "withdrawClosure", { id: r.id }, 403);
  await cmd(b.auth, "acceptInvite", { id: invite.id }, 409);
  await cmd(
    admin,
    "schedule",
    {
      coach: 3,
      product: one,
      request_id: ticket.id,
      venue: "",
      place: "pending",
      starts: start(143),
    },
    409,
  );
  await cmd(
    admin,
    "campaign",
    {
      name: "待核",
      target: u.uid,
      expires: start(144),
      remaining: 1,
      discount: 5,
      threshold: 50,
    },
    404,
  );
  await cmd(
    finance,
    "reviewClosure",
    { id: r.id, decision: "REJECT", code: "OTHER" },
    403,
  );
  await cmd(current, "withdrawClosure", { id: r.id });
  await call("dashboard", null, current, 401);
  const fresh = await login(confirm, "STUDENT");
  assert.equal((await view(fresh)).closure[0].state, "WITHDRAWN");
  await cmd(b.auth, "acceptInvite", { id: invite.id });
  await cmd(fresh, "withdraw", { id: ticket.id });
  const second = await call("closure", body, fresh);
  await cmd(admin, "reviewClosure", {
    id: second.id,
    decision: "REJECT",
    code: "IDENTITY",
  });
  const restored = await login(confirm, "STUDENT");
  assert.equal((await view(restored)).closure[0].decision, "IDENTITY");
  const staff = await family("staffClose");
  await cmd(admin, "account", { uid: staff.uid, role: "FINANCE" });
  await call(
    "closure",
    { confirm: "staffClose" + run, password },
    staff.auth,
    409,
  );
});
test("only one closure approval, revokes sharing, erases records and cannot be re-enabled", async () => {
  const u = await family("forget");
  const confirm = "forget" + run,
    body = { confirm, password };
  await cmd(u.auth, "editChild", {
    id: u.child,
    revision: 0,
    name: confirm,
    age: 14,
    goal: "private",
    contact: "contact" + run,
    caution: "caution" + run,
  });
  const record = await cmd(u.auth, "record", {
    child: u.child,
    title: confirm,
    kind: "TRAIN",
    body: confirm,
  });
  const g = await cmd(u.auth, "invite", {
    id: u.child,
    login: "other" + run,
    scope: "ALL",
    media: 1,
  });
  await cmd(b.auth, "acceptInvite", { id: g.id });
  assert.ok((await view(b.auth)).records.some((x) => x.id === record.id));
  const request = await call("closure", body, u.auth);
  const approval = {
    id: request.id,
    decision: "APPROVE",
    confirm: "注销并清除",
  };
  await cmd(admin, "reviewClosure", approval, 409);
  const pending = await login(confirm, "STUDENT");
  await new Promise((resolve) => setTimeout(resolve, 5400));
  await cmd(admin, "reviewClosure", { ...approval, confirm: "" }, 400);
  const responses = await Promise.all(
    [1, 2].map(() => cmd(admin, "reviewClosure", approval, [200, 409])),
  );
  assert.deepEqual(responses.map((r) => r.status).sort(), [200, 409]);
  await call("dashboard", null, pending, 401);
  await call("login", { login: confirm, password, role: "STUDENT" }, {}, 401);
  await cmd(
    admin,
    "accountState",
    { id: u.uid, enabled: 1, reason: "test" },
    409,
  );
  await cmd(admin, "account", { uid: u.uid, role: "FINANCE" }, 404);
  assert.ok(!(await view(b.auth)).shared.some((x) => x.id === u.child));
  const after = await view(admin);
  assert.ok(
    !after.records.some((x) => x.id === record.id) &&
      !after.accounts.some((x) => x.id === u.uid),
  );
  const next = await call("register", {
    login: confirm,
    password,
    name: "new",
  });
  assert.notEqual(next.id, u.uid);
  assert.equal(
    (await view(await login(confirm, "STUDENT"))).children.length,
    0,
  );
});
