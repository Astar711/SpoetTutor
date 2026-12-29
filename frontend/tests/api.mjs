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
// Reserve a minute for fixture setup in addition to the full 15-minute lesson.
const lessonCrossesMidnight = () =>
  date().slice(0, 10) !== date(16 * 60000).slice(0, 10);
// The legacy list truncates at 600 rows. Find a free block even on a well-used QA volume.
let baseDays = 200;
for (; baseDays < 50000; baseDays += 165) {
  const from = date(baseDays * 86400000).slice(0, 10);
  const to = date((baseDays + 164) * 86400000).slice(0, 10);
  const probe = await call(
    "booking/slots?limit=1&from=" + from + "&to=" + to,
    null,
    admin,
  );
  if (!probe.items.length) break;
}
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
  const endpoint = "booking/slots?q=QA" + run + "&limit=100";
  assert.ok(
    !(await call(endpoint, null, b.auth)).items.some((x) => x.id === s),
  );
  const mine = (await call(endpoint, null, a.auth)).items.find(
    (x) => x.id === s,
  );
  assert.ok(
    mine?.place && !("protected_place" in mine) && !("requester" in mine),
  );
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
  const late = lessonCrossesMidnight();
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
test("V21 finance views, read boundaries, expense reversal and keyset history", async () => {
  const slim = await call("dashboard?includeFinance=false", null, finance);
  for (const field of [
    "cash",
    "lines",
    "bills",
    "rates",
    "totals",
    "months",
    "channels",
    "pending",
    "differences",
    "earned",
    "liability",
    "receipts",
    "reconciliation",
  ])
    assert.ok(!(field in slim));
  const path = "finance/";
  const summary = await call(path + "summary", null, finance);
  assert.equal(typeof summary.totals.net, "number");
  assert.ok(summary.orderDifferences >= 0 && summary.channelDifferences >= 0);
  for (const name of [
    "expenses",
    "cash",
    "months",
    "earned",
    "rates",
    "channels",
    "pending",
    "differences",
    "reconciliation",
    "receipts",
    "earnings",
    "bills",
  ]) {
    const first = await call(path + name + "?limit=1", null, finance);
    assert.ok(Array.isArray(first.items) && first.items.length <= 1);
    if (first.nextCursor) {
      const second = await call(
        path + name + "?limit=1&cursor=" + first.nextCursor,
        null,
        finance,
      );
      assert.notDeepEqual(first.items, second.items);
    }
    await call(path + name, null, a.auth, 403);
    if (!["earnings", "bills"].includes(name))
      await call(path + name, null, coach, 403);
  }
  for (const invalid of [
    "bills?period=2026-13",
    "bills?limit=101",
    "expenses?cursor=0",
    "earned?cursor=2026-01_x",
    "cash?coach=1",
    "earnings?state=PAID",
  ])
    await call(path + invalid, null, finance, 400);
  await call(path + "summary", null, coach, 403);
  const month = date().slice(0, 7),
    memo = "equipment%_" + run;
  const expense = {
    period: month,
    amount: "38.25",
    memo,
    category: "器材",
    campus: "1",
  };
  const key = randomUUID();
  const first = await call(path + "expenses", expense, finance, 200, key);
  assert.equal((await cmd(finance, "expense", expense, 200, key)).id, first.id);
  await call(path + "expenses", { ...expense, amount: "1" }, finance, 409, key);
  await call(path + "expenses", { ...expense, amount: "0" }, finance, 400);
  await call(
    path + "expenses",
    { ...expense, expense_day: "2099-01-31" },
    finance,
    400,
  );
  const reverse = path + "expenses/" + first.id + "/reversal";
  const reversal = await call(reverse, { reason: memo }, finance);
  await call(reverse, { reason: memo }, finance, 409);
  await call(
    path + "expenses/" + reversal.id + "/reversal",
    { reason: "再次冲销" },
    finance,
    409,
  );
  const query =
    path +
    "expenses?limit=1&period=" +
    month +
    "&q=" +
    encodeURIComponent(memo);
  const page = await call(query, null, admin);
  assert.equal(page.items[0].id, reversal.id);
  assert.equal(page.items[0].amount, -38.25);
  const before = await call(query + "&cursor=" + page.nextCursor, null, admin);
  assert.equal(before.items[0].reversed_by, reversal.id);
  assert.equal(before.items[0].amount, 38.25);
  assert.equal(before.nextCursor, null);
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
  const detail = "finance/bills/" + bill.id;
  await call(detail, null, coach, 404);
  await call(detail + "/lines", null, coach, 404);
  await call("finance/bills?coach=" + id, null, coach, 403);
  await call(detail + "/review", { revision: 1 }, coach, 403);
  await call("finance/bills", { coach: id, period }, admin, 409);
  await call(
    "finance/adjustments",
    { coach: id, period, amount: "1", memo: "封账" },
    admin,
    409,
  );
  assert.equal((await call(detail, null, staff)).bill.revision, 1);
  await cmd(staff, "confirmBill", { id: bill.id, note: "补差" });
  await cmd(finance, "adjust", {
    coach: id,
    period,
    amount: 100,
    memo: "补差",
  });
  const rebuilt = await call(
    "finance/bills",
    { coach: id, period, revision: 2 },
    finance,
  );
  assert.equal(rebuilt.id, bill.id);
  assert.equal(
    (await call(detail + "/lines?revision=1", null, staff)).items.length,
    0,
  );
  const snapshot = await call(detail + "/lines?revision=3", null, staff);
  assert.equal(snapshot.items.length, 1);
  assert.equal(snapshot.items[0].amount, 100);
  assert.ok(snapshot.items[0].operator_id);
  await call(detail + "/review", { revision: 1 }, staff, 409);
  await call(detail + "/review", {}, staff, 400);
  await call(detail + "/payment", { revision: 3, note: "未核对" }, admin, 409);
  assert.equal((await view(staff)).bills[0].total, 4100);
  await call(detail + "/review", { revision: 3 }, staff);
  const payKey = randomUUID(),
    payment = { revision: "4", note: "QA" };
  await call(detail + "/payment", payment, finance, 200, payKey);
  await cmd(finance, "payBill", { id: bill.id, ...payment }, 200, payKey);
  const final = await call(detail + "?limit=3", null, staff);
  assert.equal(final.bill.state, "PAID");
  assert.deepEqual(
    final.events.items.map((x) => x.action),
    ["PAID", "CONFIRMED", "REISSUE"],
  );
  const earlier = (
    await call(
      detail + "?limit=3&cursor=" + final.events.nextCursor,
      null,
      staff,
    )
  ).events;
  assert.deepEqual(
    earlier.items.map((x) => x.state),
    ["DISPUTED", "OPEN"],
  );
  assert.equal(earlier.items[0].note, "补差");
  assert.equal(earlier.items[0].total, 4000);
  await call(
    "finance/adjustments",
    { coach: id, period, amount: "10", memo: "已付" },
    admin,
    409,
  );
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
  await call("resources/venues?campus=2", null, staff, 403);
  assert.ok(
    (await call("resources/venues", null, staff)).items.every(
      (v) => String(v.campus) === "1",
    ),
  );
  await call("resources/coaches", null, staff, 403);
  assert.deepEqual(
    (await call("resources/campuses", null, staff)).items.map((x) => x.id),
    ["1"],
  );
  for (const endpoint of ["slots", "entries", "shifts", "blocks"]) {
    assert.deepEqual(
      (await call("booking/" + endpoint + "?campus=2", null, staff)).items,
      [],
    );
  }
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
// Compare each representation independently. Legacy null and typed "" are intentional.
async function checkOrderChannel(
  id,
  legacy,
  state,
  reason = null,
  auth = a.auth,
) {
  const snapshot = (await view(auth)).orders.find((row) => row.id === id);
  const page = await call("orders?orderId=" + id, null, auth);
  const detail = await call("orders/" + id, null, auth);
  assert.equal(page.items.length, 1);
  assert.deepEqual(page.items[0], detail.order);
  assert.equal(snapshot.channel_state, legacy);
  assert.equal(detail.order.channel_state, legacy ?? "");
  for (const row of [snapshot, detail.order]) {
    assert.equal(row.channelState, state);
    assert.equal(row.paymentBlocked, reason !== null);
    assert.equal(row.blockReason, reason);
    assert.equal(row.channelMessage, detail.order.channelMessage);
    if (reason) assert.ok(row.channelMessage);
    assert.ok(
      !("pay_task" in row || "last_receipt" in row || "open_receipt" in row),
    );
  }
  return snapshot;
}

test("V40 P1 | channel compatibility, actor scope and payment guards", async () => {
  const { id } = await order(a, pack, null, { expected: 1300 });
  const old = await checkOrderChannel(id, null, null);
  assert.equal(old.buyer, a.uid);
  assert.ok(!("proof" in old || "offline_by" in old));
  for (const auth of [admin, finance]) {
    const staff = await checkOrderChannel(id, null, null, null, auth);
    assert.ok("proof" in staff && "offline_by" in staff);
  }
  assert.ok(!(await view(b.auth)).orders.some((x) => x.id === id));
  assert.equal(
    (await call("orders?orderId=" + id, null, b.auth)).items.length,
    0,
  );
  await call("orders/" + id, null, b.auth, 404);
  assert.ok(!("orders" in (await view(coach))));
  await call("orders", null, coach, 403);
  const path = "orders/" + id;
  await call(path + "/simulations", { scenario: "FAIL" }, a.auth);
  await checkOrderChannel(id, "FAIL", "FAIL");
  const receipt = await call(
    path + "/simulations",
    { scenario: "MISMATCH" },
    a.auth,
  );
  await cmd(finance, "settle", { id: receipt.id });
  await checkOrderChannel(id, "EXCEPTION", "EXCEPTION", "PAYMENT_REVIEW");
  await call(path + "/simulations", { scenario: "FAIL" }, a.auth, 409);
  await call(path + "/payments", {}, a.auth, 409);
  await call(
    path + "/receipts",
    { amount: 1300, proof: "pending", method: "CASH" },
    admin,
    409,
  );
  await cmd(finance, "settle", { id: receipt.id, reason: "核查后冲回" });
  await checkOrderChannel(id, "REVERSED", "REVERSED");
  await call(path + "/cancel", {}, a.auth);
});

test("offline channel, lost callback, duplicate settlement, anomaly and late refund", async () => {
  const purchase = () => order(a, pack, null, { expected: 1300 });
  const o = await purchase();
  await cmd(a.auth, "simulate", { id: o.id, scenario: "FAIL" });
  const success = await cmd(a.auth, "simulate", { id: o.id, scenario: "LOST" });
  await checkOrderChannel(o.id, "CAPTURED", "CAPTURED", "PAYMENT_CONFIRMING");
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
test("V20 teaching API, record scopes, cursor stability and compatible command keys", async () => {
  const base = "teaching/";
  const slim = await call("dashboard?includeTeaching=false", null, admin);
  for (const k of ["records", "assignments", "standards"])
    assert.ok(!(k in slim));
  for (const path of ["records", "assignments", "standards", "learners"])
    await call(base + path, null, finance, 403);
  for (const path of [
    "records?limit=101",
    "records?child=-1",
    "assignments?state=BAD",
    "standards?cursor=0",
  ])
    await call(base + path, null, admin, 400);
  const title = "耐力" + run;
  const descriptor = {
    title,
    region: run,
    season: "2026",
    unit: "秒",
    direction: "LOW",
    target: "220",
    scale: "220=100,260=80",
  };
  const band = await call(base + "standards", descriptor, admin);
  const old = await call(
    base + "standards",
    { ...descriptor, season: "2025" },
    admin,
  );
  const first = await call(base + "standards?limit=1&q=" + run, null, admin);
  assert.equal(first.items[0].id, band.id);
  assert.equal(
    (
      await call(
        base + "standards?limit=1&q=" + run + "&cursor=" + first.nextCursor,
        null,
        admin,
      )
    ).items[0].id,
    old.id,
  );
  const measure = {
    child: a.child,
    kind: "TEST",
    body: "复测",
    result: "240",
    standard_id: band.id,
  };
  await call(base + "records", measure, b.auth, 403);
  await call(base + "records", measure, a.auth, 403);
  const key = randomUUID();
  const original = await call(base + "records", measure, admin, 200, key);
  assert.equal((await cmd(admin, "record", measure, 200, key)).id, original.id);
  await call(base + "records", { ...measure, result: "230" }, admin, 409, key);
  await call(
    base + "records",
    { ...measure, standard_id: old.id, result: "210" },
    admin,
  );
  const latest = await call(
    base + "records",
    { ...measure, result: "220" },
    admin,
  );
  const path =
    base + "records?kind=TEST&limit=1&child=" + a.child + "&q=" + run;
  const page = await call(path, null, a.auth);
  assert.equal(page.items[0].id, latest.id);
  assert.equal(page.items[0].previous_result, 240);
  assert.equal(page.items[0].points, 100);
  assert.ok(!("photo" in page.items[0]));
  const next = await call(path + "&cursor=" + page.nextCursor, null, a.auth);
  assert.equal(next.items[0].previous_result, null);
  await call(base + "records/" + latest.id, null, b.auth, 404);
  assert.equal((await call(path, null, b.auth)).items.length, 0);
  const roster = [];
  let cursor = null;
  do {
    const result = await call(
      base + "learners?limit=8" + (cursor ? "&cursor=" + cursor : ""),
      null,
      a.auth,
    );
    roster.push(...result.items.map((x) => x.id));
    if (result.nextCursor)
      assert.ok(!cursor || BigInt(result.nextCursor) < BigInt(cursor));
    cursor = result.nextCursor;
  } while (cursor);
  assert.equal(roster.filter((id) => id === a.child).length, 1);
  assert.ok(!roster.includes(b.child));
  const task = await call(
    base + "learners/" + a.child + "/assignments",
    { title, details: "两组练习", due: "2099-01-01T10:00" },
    admin,
  );
  const detail = base + "assignments/" + task.id;
  await call(detail, null, b.auth, 404);
  await call(detail + "/submit", { body: "越权" }, b.auth, 403);
  const attempts = await Promise.all(
    [1, 2].map((n) =>
      call(detail + "/submit", { body: "训练" + n }, a.auth, [200, 409]),
    ),
  );
  assert.deepEqual(attempts.map((x) => x.status).sort(), [200, 409]);
  assert.equal(
    (await call(detail, null, a.auth)).submission,
    attempts.find((x) => x.status === 200).id,
  );
  await call(detail + "/comment", { feedback: "复测" }, admin);
  await call(detail + "/comment", { feedback: "重复" }, admin, 409);
  assert.equal(
    (
      await call(
        base + "assignments?state=REVIEWED&child=" + a.child + "&q=" + run,
        null,
        admin,
      )
    ).items[0].id,
    task.id,
  );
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
  if (lessonCrossesMidnight())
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
  const assigned = {
    title: "全班" + run,
    details: "训练",
    due: "2099-01-01T10:00",
  };
  await call("teaching/slots/" + s + "/assignments", assigned, admin);
  assert.equal(
    (await call("teaching/assignments?q=" + assigned.title, null, admin)).items
      .length,
    2,
  );
  const batchKey = randomUUID();
  const batch = await call(
    "teaching/slots/" + s + "/checkin",
    {},
    admin,
    200,
    batchKey,
  );
  assert.equal(
    (await cmd(admin, "checkinAll", { slot: s }, 200, batchKey)).id,
    batch.id,
  );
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
  for (const view of ["bills", "expenses", "summary", "rates", "earnings"])
    await call("finance/" + view, null, session, 403);
  await call("finance/bills", { coach: "3", period: "2025-11" }, session, 403);
  await cmd(session, "decide", { id: 1, approve: 1 }, 403);
  assert.ok((await call("orders?limit=1", null, session)).items.length);
  await call("booking/entries", null, session, 403);
  await call("refunds/1/decision", { approve: true }, session, 403);
  assert.equal(
    (await fetch(root + "export?type=orders", { headers: session })).status,
    403,
  );
  const updated = {
    id: policy.id,
    kind: role,
    name,
    reason,
    rights: "tradeRead,ordersExport,financeRead",
    revision: 0,
  };
  await cmd(admin, "policy", updated);
  await cmd(admin, "policy", updated, 409);
  await call("dashboard", null, session, 401);
  assert.equal((await view(a.auth)).me.id, a.uid);
  const session2 = await login("junior" + run, role);
  const limited = await view(session2);
  assert.ok(
    limited.cash &&
      !limited.bills &&
      !limited.rates &&
      limited.lines.every((row) => row.coach == null),
  );
  await call("finance/expenses", null, session2);
  await call("finance/summary", null, session2);
  for (const path of ["bills", "earnings", "rates"])
    await call("finance/" + path, null, session2, 403);
  await call(
    "finance/expenses",
    { period: "2025-10", amount: "1", memo: "禁止写入" },
    session2,
    403,
  );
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
  await call("operations/audit", null, limited, 403);
  await call("workspace?section=ACCOUNT", null, limited, 403);
  const monitor = await call("workspace?section=MONITOR", null, limited);
  assert.ok(!monitor.keyHistory && !monitor.alerts);
  for (const row of (await call("operations/alerts", null, limited)).items)
    assert.ok(!("note" in row));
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
  const measure = (result) =>
    call(
      "teaching/records",
      {
        child: a.child,
        kind: "TEST",
        title: "共享测评" + run,
        body: "实测",
        result,
        unit: "米",
      },
      admin,
    );
  const hidden = await measure("21");
  id = await invite("NEW");
  const current = await measure("25");
  const detail = "teaching/records/" + current.id;
  await call("teaching/records/" + hidden.id, null, b.auth, 404);
  assert.equal((await call(detail, null, b.auth)).previous_result, null);
  assert.equal((await call(detail, null, a.auth)).previous_result, 21);
  assert.equal(
    (await view(b.auth)).records.find((x) => x.id === current.id)
      .previous_result,
    null,
  );
  assert.equal(
    (await call("teaching/assignments?child=" + a.child, null, b.auth)).items
      .length,
    0,
  );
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
  assert.equal((await call(detail, null, b.auth)).previous_result, 21);
  assert.equal(
    +(await call("teaching/records/" + recent, null, b.auth)).has_photo,
    1,
  );
  assert.equal((await photo()).status, 200);
  await cmd(b.auth, "deletePhoto", { id: recent }, 403);
  await cmd(b.auth, "unbind", { id });
  await call(detail, null, b.auth, 404);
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
  const select = { child: a.child, product: pack, offer_id: offer.id };
  for (let i = 0; i < 2; i++) {
    const quote = await call("orders/quotes", select, a.auth);
    assert.equal(quote.total, 1111);
    assert.equal(await remaining(), 2);
  }
  await call("orders", { ...select, expected: 1000 }, a.auth, 409);
  assert.equal(await remaining(), 2);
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
    const alerts = await call("operations/alerts?q=refund_age", null, admin);
    assert.ok(alerts.items.some((x) => x.id === id && x.state === "OPEN"));
    await call(
      "operations/alerts/" + id + "/acknowledge",
      { reason: "跟进中" },
      admin,
    );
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

test("V17 | typed order contract, read scope, idempotency, preview and filtering", async () => {
  const p = await product({
    kind: "PACK",
    units: 10,
    price: 1300,
    valid_days: 1800,
  });
  const input = { child: a.child, product: p };
  const quote = await call("orders/quotes", input, a.auth);
  assert.equal(quote.total, 1300);
  await call("orders/quotes", input, b.auth, 403);
  await call("orders/quotes", input, finance, 403);
  await call("orders", input, a.auth, 400);
  await call("orders", { ...input, expected: "1.00" }, a.auth, 409);
  const key = randomUUID();
  const form = { ...input, expected: "1300.00" };
  const [first, second] = await Promise.all(
    [1, 2].map(() => call("orders", form, a.auth, 200, key)),
  );
  assert.equal(first.id, second.id);
  assert.equal(typeof first.id, "string");
  assert.equal((await cmd(a.auth, "order", form, 200, key)).id, first.id);
  await call("orders", { ...form, expected: "1000.00" }, a.auth, 409, key);
  const path = "orders/" + first.id;
  await call("orders/no-id", null, a.auth, 400);
  await call(path, null, b.auth, 404);
  await call(path, null, coach, 403);
  await call("orders", null, {}, 401);
  for (const query of [
    "limit=0",
    "limit=101",
    "before=-1",
    "before=no",
    "from=2026-02-31",
    "from=2026-04-01&to=2026-03-01",
    "state=XX",
  ])
    await call("orders?" + query, null, a.auth, 400);
  const own = await call(path, null, a.auth);
  assert.equal(own.order.review, null);
  const code = own.order.code;
  assert.equal(
    (await call("orders?code=" + code, null, b.auth)).items.length,
    0,
  );
  assert.equal(
    (
      await call(
        "orders?code=" +
          code +
          "&student=" +
          encodeURIComponent(own.order.student),
        null,
        finance,
      )
    ).items[0].id,
    first.id,
  );
  assert.equal(
    (await call("orders?code=" + code + "&student=unknown", null, finance))
      .items.length,
    0,
  );
  const page = await call("orders?limit=1", null, a.auth);
  assert.equal(page.nextCursor, page.items[0].id);
  const another = await call("orders", form, a.auth);
  const next = await call(
    "orders?limit=1&before=" + page.nextCursor,
    null,
    a.auth,
  );
  assert.ok(BigInt(next.items[0].id) < BigInt(page.nextCursor));
  await call("orders/" + another.id + "/cancel", {}, a.auth);
  await Promise.all([1, 2].map(() => call(path + "/payments", {}, a.auth)));
  const paid = await call(path, null, a.auth);
  assert.equal(paid.card.available, 10);
  assert.equal(paid.payment.amount, 1300);
  await call(path + "/refund-preview", { units: 1.5 }, a.auth, 400);
  assert.equal(
    (await call(path + "/refund-preview", { units: 5 }, a.auth)).amount,
    650,
  );
  await call(
    path + "/refunds",
    { units: 5, reason: "核对", expected: 1 },
    a.auth,
    409,
  );
  assert.equal((await call(path, null, a.auth)).card.reserved, 0);
  const r = await call(
    path + "/refunds",
    { units: 5, reason: "核对", expected: 650 },
    a.auth,
  );
  assert.equal((await call(path, null, a.auth)).card.reserved, 5);
  assert.equal(
    (await call("refunds?code=" + code, null, b.auth)).items.length,
    0,
  );
  const rs = await call(
    "refunds?orderId=" + first.id + "&state=REQUEST",
    null,
    a.auth,
  );
  assert.equal(rs.items[0].id, r.id);
  assert.equal(rs.items[0].payout, null);
  await call("refunds/" + r.id + "/decision", { approve: true }, finance);
  const end = await call(path, null, a.auth);
  assert.equal(end.order.refunded, 650);
  assert.equal(end.card.available, 5);
  assert.equal(end.refunds.items[0].state, "DONE");
  assert.equal(end.order.state, "PAID");
  const lean = await call("dashboard?includeTrade=false", null, a.auth);
  assert.ok(!("orders" in lean) && !("refunds" in lean));
});

test("V17 | concurrent typed cancellation and payment are mutually exclusive", async () => {
  const { id } = await call(
    "orders",
    { product: pack, child: b.child, expected: 1300 },
    b.auth,
  );
  const path = "orders/" + id;
  const outcomes = await Promise.all(
    ["payments", "cancel"].map((op) =>
      call(path + "/" + op, {}, b.auth, [200, 409]),
    ),
  );
  assert.deepEqual(outcomes.map((x) => x.status).sort(), [200, 409]);
  const detail = await call(path, null, b.auth);
  assert.equal(!!detail.card, detail.order.state === "PAID");
  assert.equal(!!detail.payment, !!detail.card);
});

test("V17 | receipt correction, refund withdrawal, rejection and dual control", async () => {
  const { id } = await call(
    "orders",
    { product: pack, child: b.child, expected: 1300 },
    b.auth,
  );
  const path = "orders/" + id;
  const receipt = { proof: "cash-" + run, amount: 1300, method: "CASH" };
  await call(path + "/simulations", { scenario: "FAIL" }, b.auth);
  await call(path + "/receipts", receipt, admin);
  await call(path + "/receipts/approve", {}, admin, 403);
  await call(path + "/receipts/reject", { reason: "模糊" }, finance);
  await call(path + "/receipts", { ...receipt, proof: "ok-" + run }, admin);
  await call(path + "/receipts/approve", {}, finance);
  const read = () => call(path, null, b.auth);
  assert.equal((await read()).order.review, null);
  const apply = async () =>
    "refunds/" +
    (
      await call(
        path + "/refunds",
        { units: 10, reason: "退课", expected: 1300 },
        b.auth,
      )
    ).id;
  const first = await apply();
  await call(first + "/withdraw", {}, b.auth);
  assert.equal((await read()).card.reserved, 0);
  const second = await apply();
  await call(
    second + "/decision",
    { approve: false, reason: "待核对" },
    finance,
  );
  assert.equal((await read()).card.available, 10);
  const third = await apply();
  await call(third + "/decision", { approve: true }, finance);
  assert.equal((await read()).refunds.items[0].state, "PAYOUT");
  await call(third + "/payout", { ...receipt, amount: 1299 }, admin, 409);
  await call(third + "/payout", receipt, admin);
  await call(third + "/verify", {}, admin, 403);
  await call(third + "/verify", {}, finance);
  const final = await read();
  assert.deepEqual(
    final.refunds.items.map((r) => r.state),
    ["DONE", "REJECTED", "WITHDRAWN"],
  );
  assert.ok(final.refunds.items.every((r) => r.payout === null));
  assert.equal(final.order.refunded, 1300);
  assert.equal(final.card.available, 0);
});

test("V18 | scoped lists, strict dates, compound cursors, timetable and legacy replay", async () => {
  for (const k of ["slots", "entries", "watches", "shifts", "blocks"]) {
    const d = await call(
      "dashboard?includeBooking=false&includeTrade=false",
      null,
      admin,
    );
    assert.ok(!(k in d));
    await call("booking/" + k, null, finance, 403);
  }
  await call("booking/slots", null, {}, 401);
  await call("booking/shifts", null, a.auth, 403);
  await call("booking/watches", null, coach, 403);
  await call("booking/slots?classesOnly=true", null, a.auth, 403);
  for (const q of [
    "limit=0",
    "limit=101",
    "from=2030-02-30",
    "from=2031-01-01&to=2030-01-01",
    "cursor=x",
    "cursor=2030-02-31T00:00~9",
    "window=no",
    "kind=DROP",
    "coach=-9",
  ])
    await call("booking/slots?" + q, null, admin, 400);
  const p = await product({ kind: "CLASS", units: 2, price: 300 });
  const day = start(107).slice(0, 10);
  const plan = {
    product: p,
    coach: "3",
    venue: "1",
    starts: start(107),
    step: "1",
    capacity: "4",
  };
  const key = randomUUID();
  const id = (await call("booking/slots", plan, admin, 200, key)).id;
  assert.equal((await cmd(admin, "schedule", plan, 200, key)).id, id);
  await call("booking/slots", { ...plan, step: "2" }, admin, 409, key);
  const q = "from=" + day + "&to=" + day + "&kind=CLASS&q=QA" + run;
  const scheduled = await call("booking/slots?" + q, null, a.auth);
  assert.equal(scheduled.items.length, 1);
  assert.equal(scheduled.items[0].id, id);
  assert.equal(scheduled.items[0].pay_rate, undefined);
  for (const u of [a, b]) {
    const o = await order(u, p, id, { expected: 300 });
    await pay(u, o.id);
  }
  const path = "booking/entries?limit=1&" + q;
  const first = await call(path, null, coach);
  assert.ok(first.nextCursor);
  const second = await call(
    path + "&cursor=" + encodeURIComponent(first.nextCursor),
    null,
    coach,
  );
  assert.equal(second.items[0].starts, first.items[0].starts);
  assert.ok(BigInt(second.items[0].id) < BigInt(first.items[0].id));
  assert.equal(second.nextCursor, null);
  const own = await call(path, null, a.auth);
  assert.equal(own.items[0].child, a.child);
  assert.equal(own.nextCursor, null);
  assert.equal(
    (await call(path + "&child=" + a.child, null, b.auth)).items.length,
    0,
  );
  assert.equal(
    (await call("booking/entries?coach=999999", null, coach)).items.length,
    0,
  );
  const e = "booking/entries/" + own.items[0].id;
  await call(e + "/alternatives", null, b.auth, 404);
  await call(e + "/leave", {}, b.auth, 403);
  await call(e + "/leave", {}, a.auth);
  const other = await slot(p, 109, { capacity: 4 });
  const candidates = (await call(e + "/alternatives", null, a.auth)).items;
  assert.ok(candidates.some((s) => s.id === other));
  await call(
    e + "/makeup",
    { slot: other, source: id, expectedStarts: "2080-01-01T00:00" },
    a.auth,
    409,
  );
  const replacement = await call(
    e + "/makeup",
    { slot: other, source: id },
    a.auth,
  );
  await call(e + "/makeup", { slot: other, source: id }, a.auth, 409);
  await call(
    "booking/entries/" + replacement.id + "/cancel-makeup",
    {},
    a.auth,
  );
  assert.equal((await call(path, null, a.auth)).items[0].state, "LEAVE");
});
test("V18 | waitlist rejoin goes to tail, failed checkout preserves invitation, move promotes", async () => {
  const s = await slot(one, 112),
    target = await slot(one, 113);
  const c = await family("fifo");
  const hold = await order(a, one, s);
  const queue = async (u) =>
    (await call("booking/slots/" + s + "/watches", { child: u.child }, u.auth))
      .id;
  const withdraw = (id) => "booking/watches/" + id + "/cancel";
  const state = async (u, id) =>
    (await call("booking/watches?child=" + u.child, null, u.auth)).items.find(
      (x) => x.id === id,
    )?.state;
  const old = await queue(b);
  const fresh = await queue(c);
  await call(withdraw(old), {}, c.auth, 404);
  await call(withdraw(old), {}, b.auth);
  assert.equal(await queue(b), old);
  await call("orders/" + hold.id + "/cancel", {}, a.auth);
  assert.equal(await state(c, fresh), "OFFER");
  const invite = "booking/watches/" + fresh + "/slot";
  assert.equal((await call(invite, null, c.auth)).id, s);
  await call(invite, null, b.auth, 404);
  assert.equal(await state(b, old), "WAIT");
  const select = { slot: s, product: one };
  await call("orders/quotes", { ...select, child: b.child }, b.auth, 409);
  await call("orders/quotes", { ...select, child: c.child }, c.auth);
  await call(
    "orders",
    { ...select, child: c.child, expected: 100 },
    c.auth,
    409,
  );
  assert.equal(await state(c, fresh), "OFFER");
  const purchase = await order(c, one, s);
  await pay(c, purchase.id);
  await call(invite, null, c.auth, 404);
  const e = (await call("booking/entries?child=" + c.child, null, c.auth))
    .items[0];
  const path = "booking/entries/" + e.id;
  assert.ok(
    (await call(path + "/alternatives", null, c.auth)).items.some(
      (v) => v.id === target,
    ),
  );
  await call(
    path + "/move",
    { source: s, slot: target, expectedStarts: "2080-01-01T00:00" },
    c.auth,
    409,
  );
  await call(
    path + "/move",
    { source: s, slot: target, expectedStarts: "bad" },
    c.auth,
    400,
  );
  await call(
    path + "/move",
    { source: s, slot: target, expectedStarts: e.starts },
    c.auth,
  );
  await call(path + "/move", { source: s, slot: s }, c.auth, 409);
  assert.equal(await state(b, old), "OFFER");
  await call(withdraw(old), {}, b.auth);
  assert.equal(await state(b, old), "CANCEL");
});
test("V18 | a venue closure and a lesson cannot both claim the interval", async () => {
  const venue = (
    await cmd(admin, "venue", {
      name: run,
      capacity: 4,
      campus: 1,
      opens: 0,
      closes: 24,
      fee: 0,
    })
  ).id;
  const day = start(115).slice(0, 10);
  const starts = day + "T12:00",
    ends = day + "T13:00";
  const window = "?from=" + day + "&to=" + day;
  await call(
    "booking/shifts",
    { coach: "3", starts, ends: day + "T16:00", weeks: 1 },
    admin,
  );
  assert.ok(
    (await call("booking/shifts" + window, null, coach)).items.some(
      (x) => x.coach === "3",
    ),
  );
  const plan = { product: one, coach: "3", venue, starts };
  const block = {
    kind: "VENUE",
    resource_id: venue,
    starts,
    ends,
    reason: "QA " + run,
  };
  const race = await Promise.all([
    call("booking/slots", plan, admin, [200, 409]),
    call("booking/blocks", block, admin, [200, 409]),
  ]);
  assert.deepEqual(race.map((r) => r.status).sort(), [200, 409]);
  const slots = await call("booking/slots" + window, null, admin);
  const blocks = await call("booking/blocks" + window, null, admin);
  assert.equal(
    slots.items.filter((x) => x.venue === venue).length +
      blocks.items.filter((x) => x.resource_id === venue).length,
    1,
  );
  if (race[1].id)
    await call("booking/blocks/" + race[1].id + "/cancel", {}, admin);
  const id = race[0].id || (await call("booking/slots", plan, admin)).id;
  await call(
    "booking/slots/" + id + "/reschedule",
    { starts: ends, reason: "顺延" },
    admin,
  );
  await call("booking/slots", plan, admin);
  await call("booking/slots", plan, admin, 409);
});

async function issueCard(owner, productId = pack, expected = 1300) {
  const o = await order(owner, productId, null, { expected });
  await pay(owner, o.id);
  const { card } = await call("orders/" + o.id, null, owner.auth);
  return call("passes/" + card.id, null, owner.auth);
}
const journal = async (owner, id) =>
  (await call("passes/" + id + "/journal", null, owner.auth)).items;

test("V19 | card scope, cursor and slim dashboard never expose a different family", async () => {
  const first = await issueCard(b);
  const second = await issueCard(b);
  const slim = await call(
    "dashboard?includeTrade=false&includeBooking=false&includePasses=false",
    null,
    b.auth,
  );
  assert.ok(!("passes" in slim || "extensions" in slim));
  for (const auth of [coach, finance]) await call("passes", null, auth, 403);
  for (const suffix of ["", "/journal"])
    await call("passes/" + first.id + suffix, null, a.auth, 404);
  assert.deepEqual(
    (await call("passes?child=" + b.child, null, a.auth)).items,
    [],
  );
  for (const query of [
    "limit=101",
    "cursor=-1",
    "state=UNKNOWN",
    "slot=1",
    "child=0",
  ])
    await call("passes?" + query, null, b.auth, 400);
  const page = await call("passes?limit=1&state=AVAILABLE", null, b.auth);
  assert.equal(page.items[0].id, second.id);
  assert.equal(page.nextCursor, second.id);
  assert.equal(
    (
      await call(
        "passes?limit=1&state=AVAILABLE&cursor=" + page.nextCursor,
        null,
        b.auth,
      )
    ).items[0].id,
    first.id,
  );
  assert.equal(
    (await call("passes?q=" + first.code, null, b.auth)).items[0].id,
    first.id,
  );
  assert.deepEqual(
    (await journal(b, first.id)).map((x) => [
      x.action,
      x.availableAfter,
      x.operationId,
    ]),
    [["ISSUE", 10, first.origin]],
  );
});

test("V19 | new and legacy extension commands replay once, approvals serialize", async () => {
  const card = await issueCard(a);
  const path = "passes/" + card.id + "/extensions";
  const input = { days: "7", reason: "假期" };
  await call(path, input, b.auth, 403);
  await call(path, { ...input, days: 0 }, a.auth, 400);
  const key = randomUUID();
  const request = await call(path, input, a.auth, 200, key);
  assert.equal(
    (await cmd(a.auth, "extend", { id: card.id, ...input }, 200, key)).id,
    request.id,
  );
  await call(path, { ...input, days: 8 }, a.auth, 409, key);
  assert.equal(
    (await call("passes/" + card.id, null, a.auth)).pendingExtension,
    true,
  );
  const pending = "passes/extensions?state=REQUEST&passId=" + card.id;
  assert.equal((await call(pending, null, admin)).items.length, 1);
  assert.deepEqual((await call(pending, null, b.auth)).items, []);
  const decide = "passes/extensions/" + request.id + "/decision";
  const approval = { decision: "APPROVED", reason: "通过" };
  await call(decide, approval, a.auth, 403);
  const decisions = await Promise.all(
    [1, 2].map(() => call(decide, approval, admin, [200, 409])),
  );
  assert.deepEqual(decisions.map((x) => x.status).sort(), [200, 409]);
  const fresh = await call("passes/" + card.id, null, a.auth);
  assert.equal(fresh.pendingExtension, false);
  assert.equal(
    Date.parse(fresh.expires + "Z") - Date.parse(card.expires + "Z"),
    7 * 86400000,
  );
  await call(path, { ...input, days: 84 }, a.auth, 409);
});

test("V19 | separate partial refunds link to their own events, withdrawal restores availability", async () => {
  const p = await issueCard(a);
  const refund = (units) =>
    cmd(a.auth, "refund", { id: p.origin, reason: "调整", units });
  const first = await refund(2);
  assert.equal((await call("passes/" + p.id, null, a.auth)).available, 8);
  await cmd(a.auth, "withdrawRefund", { id: first.id });
  const second = await refund(2);
  await cmd(finance, "decide", { id: second.id, approve: 1 });
  const third = await refund(3);
  await cmd(finance, "decide", { id: third.id, approve: 1 });
  const log = await journal(a, p.id);
  assert.deepEqual(
    log.map((e) => [e.action, e.availableAfter, e.operationId]),
    [
      ["RETURN", 5, third.id],
      ["RESERVE", 5, third.id],
      ["RETURN", 8, second.id],
      ["RESERVE", 8, second.id],
      ["RESTORE", 10, first.id],
      ["RESERVE", 8, first.id],
      ["ISSUE", 10, p.origin],
    ],
  );
  const next = "passes/" + p.id + "/journal?limit=2";
  const r = await call(next, null, a.auth);
  assert.deepEqual(
    (await call(next + "&cursor=" + r.nextCursor, null, a.auth)).items,
    log.slice(2, 4),
  );
  const final = await call("passes/" + p.id, null, a.auth);
  assert.deepEqual(
    [final.returned, final.reserved, final.available],
    [5, 0, 5],
  );
});

test("V19 | race the last unit, lost quote rolls back, release restores eligibility", async () => {
  const packId = await product({
    kind: "PACK",
    units: 1,
    valid_days: 180,
    free_venue: 1,
    price: 100,
  });
  const c = await issueCard(a, packId, 100);
  const coachId = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "card" + run,
      name: "卡教练",
      password,
      campus: 1,
      grade: "A",
      specialty: "体能",
      rate: 35,
      base: 0,
      commission: 0,
      premium: 15,
    })
  ).id;
  const venue = (
    await cmd(admin, "venue", {
      name: "card" + run,
      campus: 1,
      opens: 0,
      closes: 24,
      capacity: 1,
      fee: 30,
    })
  ).id;
  const target = await slot(one, 0, {
    coach: coachId,
    venue,
    starts: date(105 * 86400000).slice(0, 10) + "T13:00",
  });
  const path = "passes?child=" + a.child + "&slot=" + target;
  const isEligible = async () =>
    (await call(path, null, a.auth)).items.some((x) => x.id === c.id);
  assert.equal(await isEligible(), true);
  assert.deepEqual((await call(path, null, b.auth)).items, []);
  const data = { child: a.child, product: one, slot: target, pass_id: c.id };
  await call("orders/quotes", data, a.auth);
  await call("orders", { ...data, expected: 99 }, a.auth, 409);
  assert.equal((await journal(a, c.id)).length, 1);
  const [hold, refund] = await Promise.all([
    call("orders", { ...data, expected: 15 }, a.auth, [200, 409]),
    cmd(
      a.auth,
      "refund",
      { id: c.origin, units: 1, reason: "退次" },
      [200, 409],
    ),
  ]);
  assert.deepEqual([hold.status, refund.status].sort(), [200, 409]);
  assert.equal(await isEligible(), false);
  if (refund.id) await cmd(a.auth, "withdrawRefund", { id: refund.id });
  const orderId =
    hold.id || (await call("orders", { ...data, expected: 15 }, a.auth)).id;
  await cmd(a.auth, "cancel", { id: orderId });
  assert.equal(await isEligible(), true);
  assert.deepEqual(
    (await journal(a, c.id))
      .slice(0, 2)
      .map((e) => [e.action, e.availableAfter, e.orderId]),
    [
      ["UNFREEZE", 1, orderId],
      ["FREEZE", 0, orderId],
    ],
  );
});

test("V22 scoped resource directory, versioned state and schedule protection", async () => {
  const site = (
    await call(
      "resources/campuses",
      { name: "分馆" + run, address: "1号" },
      admin,
    )
  ).id;
  const create = async (n) =>
    (
      await call(
        "resources/venues",
        {
          name: "馆" + run + n,
          campus: site,
          opens: 0,
          closes: 24,
          fee: "0",
          capacity: 4,
          shared: "1",
        },
        admin,
      )
    ).id;
  const first = await create(1),
    second = await create(2);
  const url = "resources/venues?limit=1&campus=" + site + "&q=" + run;
  const page = await call(url, null, admin);
  assert.equal(page.items[0].id, second);
  assert.equal(
    (await call(url + "&cursor=" + page.next, null, admin)).items[0].id,
    first,
  );
  await call("resources/coaches", null, coach, 403);
  await call("resources/venues", null, a.auth, 403);
  await call("resources/venues?limit=51", null, admin, 400);
  const minimal = await call("dashboard?includeResources=false", null, admin);
  assert.ok(
    minimal.coaches.every((c) => !("credentials" in c) && !("rate" in c)),
  );
  const state = "resources/venues/" + first + "/status";
  const off = { active: "0", revision: "0" },
    key = randomUUID();
  await call(state, off, admin, 200, key);
  await cmd(admin, "toggle", { ...off, id: first, target: "venue" }, 200, key);
  await call(state, { active: 1, revision: 1 }, admin);
  await call(state, off, admin, 409);
  await call(state, { active: 0 }, admin, 400);
  const uid = (
    await cmd(admin, "account", {
      role: "COACH",
      login: "rr" + run,
      name: "小田" + run,
      password,
      campus: site,
      grade: "A",
      specialty: "跳高",
      rate: 10,
      base: 0,
      premium: 0,
      commission: 0,
    })
  ).id;
  const productId = await product({});
  for (const [venue, time] of [
    [first, "10:00"],
    [second, "11:15"],
  ])
    await cmd(admin, "schedule", {
      product: productId,
      coach: uid,
      venue,
      starts: start(77).replace("12:00", time),
    });
  await call(state, { active: 0, revision: 2 }, admin, 409);
  const path = "resources/coaches/" + uid;
  const terms = {
    base: "0",
    rate: "15",
    pay_mode: "LESSON",
    premium: "0",
    commission: "0",
    reason: "通勤",
    revision: 0,
  };
  await call(path + "/rates", { ...terms, buffer_minutes: 16 }, admin, 409);
  await call(path + "/rates", { ...terms, buffer_minutes: 15 }, admin);
  await call(
    path + "/qualification",
    { revision: 1, strict_shift: "1", reason: "复核" },
    admin,
    409,
  );
  const c = (await call("resources/coaches?q=" + run, null, admin)).items.find(
    (x) => x.id === uid,
  );
  assert.equal(c.revision, 1);
  assert.equal(c.buffer_minutes, 15);
});

test("V23 course price ABA, product visibility and cache invalidation", async () => {
  const body = {
    kind: "SINGLE",
    name: "教研" + run,
    sport: "篮球",
    price: "80",
    duration: 45,
    cancel_hours: 2,
    hold_minutes: 15,
  };
  const id = (await call("courses", body, admin)).id;
  const url = "courses/" + id;
  const price = (before, price, revision, status = 200) =>
    call(
      url + "/price",
      { before, price, revision, reason: "换季" },
      admin,
      status,
    );
  assert.ok(Object.values(await call("catalog")).some((x) => x?.id === id));
  await price("80", "90", 0);
  await price("90", "80", 1);
  await price("80", "95", 0, 409);
  await call(url + "/status", { active: 0, revision: 0 }, admin, 409);
  await call(url + "/status", { active: 0, revision: 2 }, admin);
  const item = (await call("courses?q=" + run, null, admin)).items.find(
    (x) => x.id === id,
  );
  assert.equal(item.revision, 3);
  assert.equal(item.active, 0);
  assert.equal(item.price, 80);
  assert.ok(!Object.values(await call("catalog")).some((x) => x?.id === id));
  await call("courses", null, a.auth, 403);
  await call(
    "courses",
    {
      ...body,
      kind: "PACK",
      free_venue: "1",
      venue_credit: "1",
      units: 2,
      valid_days: 90,
    },
    admin,
    400,
  );
  await cmd(
    admin,
    "toggle",
    { target: "product", id: "9223372036854775807" },
    404,
  );
});

test("V24 coupon uniqueness rolls stock back, scoped claims and stale controls", async () => {
  const { id } = await call(
    "promotions/campaigns",
    {
      name: "球场" + run,
      discount: "5",
      threshold: "30",
      remaining: 2,
      expires: start(76),
      target: a.uid,
    },
    admin,
  );
  const path = "promotions/campaigns/" + id;
  const query = "promotions/campaigns?q=" + run;
  assert.ok(!(await call(query, null, b.auth)).items.some((x) => x.id === id));
  await call(path + "/claim", { target: a.uid }, b.auth, 403);
  const key = randomUUID();
  const r = await call(path + "/claim", {}, a.auth, 200, key);
  assert.equal((await call(path + "/claim", {}, a.auth, 200, key)).id, r.id);
  await call(path + "/claim", {}, a.auth, 409);
  const record = (await call(query, null, a.auth)).items.find(
    (x) => x.id === id,
  );
  assert.equal(record.remaining, 1);
  assert.ok(+record.claimed);
  assert.ok(
    (await call("promotions/coupons?q=" + run, null, a.auth)).items.some(
      (x) => x.id === r.id,
    ),
  );
  assert.ok(
    !(await call("promotions/coupons?q=" + run, null, b.auth)).items.some(
      (x) => x.id === r.id,
    ),
  );
  await call(path + "/status", { revision: 0, active: 0 }, admin);
  await call(path + "/status", { revision: 1, active: 1 }, admin);
  await call(path + "/status", { revision: 0, active: 0 }, admin, 409);
  await call("promotions/offers", null, finance, 403);
  const offer = await call(
    "promotions/offers",
    {
      name: run,
      product: await product({}),
      price: "50",
      starts: date(-3600000),
      ends: start(70),
      capacity: 10,
      per_family: 1,
    },
    admin,
  );
  await call(
    "promotions/offers/" + offer.id + "/status",
    { revision: 0, active: 0, reason: "暂停" },
    admin,
  );
  assert.ok(
    !(await call("promotions/offers?q=" + run, null, a.auth)).items.some(
      (x) => x.id === offer.id,
    ),
  );
});

test("V25 account provisioning rollback, revision and scoped session revocation", async () => {
  const name = "revoke25" + run;
  const profile = {
    role: "COACH",
    login: name,
    name,
    password,
    campus: 1,
    grade: "教练",
    specialty: "排球",
    base: "0",
    rate: "30",
    premium: "0",
    commission: "101",
  };
  await call("staff/appointments", profile, admin, 400);
  const search = async () =>
    (await call("staff/accounts?q=" + name, null, admin)).items;
  assert.equal((await search()).length, 0);
  const { id } = await call(
    "staff/appointments",
    { ...profile, commission: "5" },
    admin,
  );
  assert.equal((await search())[0].id, id);
  await call("staff/accounts", null, finance, 403);
  const account = "staff/accounts/" + id;
  const session = await login(name, "COACH");
  const reason = "权限测试";
  await call(account + "/status", { enabled: 0, revision: 0, reason }, admin);
  await call(account + "/status", { enabled: 1, revision: 1, reason }, admin);
  await call("dashboard", null, session, 401);
  await call(
    account + "/status",
    { enabled: 0, revision: 0, reason },
    admin,
    409,
  );
  const current = await login(name, "COACH");
  await call(account + "/revoke", { revision: 2, reason }, admin);
  await call("dashboard", null, current, 401);
  const rootId = (await view(admin)).me.id;
  await call(
    "staff/accounts/" + rootId + "/revoke",
    { revision: 0, reason },
    admin,
    403,
  );
  const kind = "COACH";
  const policy = await call(
    "staff/policies",
    { name, kind, rights: "scheduleRead", reason },
    admin,
  );
  await call(
    account + "/grant",
    { kind, policy: policy.id, revision: 0, reason },
    admin,
  );
  const limited = await login(name, "COACH");
  await call("staff/accounts", null, limited, 403);
  await call(
    "staff/policies/" + policy.id,
    { name, kind, rights: "scheduleRead,rosterRead", reason, revision: 0 },
    admin,
  );
  await call("dashboard", null, limited, 401);
});

test("V26 scoped support history, stale replies, closure and notice receipts", async () => {
  const { id } = await call(
    "support/tickets",
    { category: "QUESTION", body: "工单" + run },
    a.auth,
  );
  const url = "support/tickets/" + id;
  await call(url + "/close", { revision: 0 }, admin, 409);
  await call(url + "/assignment", { assignee: b.uid, revision: 0 }, admin, 404);
  await call(
    url + "/assignment",
    { assignee: (await view(admin)).me.id, revision: 0 },
    admin,
  );
  const post = (n, status = 200) =>
    call(url + "/replies", { reply: "回复" + n, revision: n }, admin, status);
  await post(1);
  await post(1, 409);
  await post(2);
  await call(url + "/replies", null, b.auth, 404);
  await call(url + "/replies", { reply: "越权", revision: 3 }, a.auth, 403);
  const first = await call(url + "/replies?limit=1", null, a.auth);
  assert.equal(first.items[0].note, "回复2");
  const previous = await call(
    url + "/replies?limit=1&cursor=" + first.next,
    null,
    a.auth,
  );
  assert.equal(previous.items[0].note, "回复1");
  assert.ok(!previous.next);
  await call(url + "/close", { revision: 3 }, admin);
  await post(4, 404);
  const find = async (auth) =>
    (await call("support/tickets?q=" + run, null, auth)).items.find(
      (x) => x.id === id,
    );
  assert.equal((await find(a.auth)).state, "CLOSED");
  assert.ok(!(await find(b.auth)));
  await call("support/notices", { body: "全站" + run }, admin);
  const notices = async (auth) =>
    (await call("support/notices?q=" + run, null, auth)).items.find(
      (x) => x.body === "全站" + run,
    );
  let notice;
  for (let i = 0; i < 40 && !notice; i++) {
    notice = await notices(a.auth);
    if (!notice) await new Promise((r) => setTimeout(r, 250));
  }
  assert.ok(notice);
  await call("support/notices/" + notice.id + "/seen", {}, a.auth);
  assert.ok(+(await notices(a.auth)).seen);
  assert.ok(!+(await notices(b.auth)).seen);
});

test("V27 a renewed invitation cannot be accepted through a stale page", async () => {
  const child = (
    await call(
      "families/children",
      { name: "隐私", age: 12, goal: "跳远", contact: "私密" },
      a.auth,
    )
  ).id;
  const url = "families/children/" + child;
  const invitation = { login: "other" + run, scope: "SUMMARY" };
  const grant = (await call(url + "/invitations", invitation, a.auth)).id;
  const path = "families/grants/" + grant;
  const current = async () =>
    (await view(b.auth)).guardians.find((g) => g.id === grant);
  const stale = (await current()).revision;
  await call(path + "/revoke", { revision: stale }, a.auth);
  assert.equal(
    (await call(url + "/invitations", { ...invitation, scope: "ALL" }, a.auth))
      .id,
    grant,
  );
  await call(path + "/accept", { revision: stale }, b.auth, 409);
  assert.equal((await current()).state, "INVITED");
  await call(
    path + "/accept",
    { revision: (await current()).revision },
    b.auth,
  );
  await call(
    url + "/media",
    { revision: 0, blocked: 1, confirm: "隐私" },
    a.auth,
  );
  await call(url + "/media", { revision: 0, blocked: 0 }, a.auth, 409);
  await call(
    path + "/revoke",
    { revision: (await current()).revision },
    a.auth,
  );
  assert.ok(!(await view(b.auth)).shared.some((c) => c.id === child));
});

test("V29 page context is scoped and excludes unrelated collections", async () => {
  const workspace = (auth, section, status) =>
    call("workspace?section=" + section, null, auth, status);
  const boot = await workspace(admin, "SESSION");
  assert.deepEqual(Object.keys(boot).sort(), ["me", "simulation", "status"]);
  await workspace(a.auth, "MONITOR", 403);
  await workspace(coach, "POLICIES", 403);
  await workspace(finance, "ROSTER", 403);
  await workspace(admin, "UNKNOWN", 400);
  const enrollment = await workspace(a.auth, "ENROLLMENT");
  assert.ok(enrollment.children.some((x) => x.id === a.child));
  assert.equal(
    enrollment.children.some((x) => x.id === b.child),
    false,
  );
  for (const x of enrollment.children)
    assert.deepEqual(Object.keys(x).sort(), ["goal", "id", "name", "parent"]);
  for (const key of [
    "contacts",
    "shared",
    "guardians",
    "orders",
    "consents",
    "audit",
    "tickets",
  ])
    assert.equal(key in enrollment, false);
  const policy = await workspace(admin, "POLICIES");
  assert.ok(policy.catalog);
  assert.equal("accounts" in policy, false);
  const account = await workspace(admin, "ACCOUNT");
  assert.ok(account.accounts.length);
  assert.equal("policyLog" in account, false);
});

test("V30 operations pagination, least privilege and optimistic retry contract", async () => {
  for (const view of ["outbox", "incidents", "audit", "alerts"]) {
    const path = "operations/" + view;
    await call(path, null, finance, 403);
    await call(path, null, a.auth, 403);
    await call(path + "?limit=51", null, admin, 400);
    const page = await call(path + "?limit=2", null, admin);
    assert.ok(page.items.length <= 2);
    for (const row of page.items) {
      assert.ok(!("body" in row) && !("lease" in row) && !("recipient" in row));
    }
    if (view === "audit") {
      assert.ok(page.next);
      const more = await call(
        path + "?cursor=" + page.next + "&limit=2",
        null,
        admin,
      );
      assert.ok(
        more.items.length &&
          more.items.every((x) => BigInt(x.id) < BigInt(page.next)),
      );
    }
  }
  const dashboard = await call("workspace?section=MONITOR", null, admin);
  assert.equal(dashboard.signals.length, 6);
  assert.ok(!dashboard.alerts && !dashboard.outbox && !dashboard.audit);
  for (const view of ["incidents", "outbox"]) {
    const route = "operations/" + view + "/999999999999/retry";
    await call(route, { reason: "无版本" }, admin, 400);
    await call(route, { reason: "无记录", revision: 1 }, admin, 409);
    await call(route, { reason: "不允许", revision: 1 }, coach, 403);
  }
});

test("V31 scoped paging, fixed projections and order candidates", async () => {
  const family = await login("parent", "STUDENT");
  for (const path of [
    "workspace/roster",
    "workspace/parents",
    "workspace/pending",
    "workspace/closures",
  ])
    await call(path, null, family, 403);
  await call("workspace/roster?cursor=-1", null, admin, 400);
  await call("workspace/requests?limit=51", null, admin, 400);
  const compact = await call(
    "workspace?section=ENROLLMENT&paged=true",
    null,
    family,
  );
  assert.ok(!compact.products && !compact.venues);
  await call("promotions/choices/offers?product=1", null, admin, 403);
  const choices = await call(
    "promotions/choices/coupons?product=1",
    null,
    family,
  );
  assert.ok(
    choices.items.every(
      (x) => x.owner === compact.me.id && x.state === "READY",
    ),
  );
  const packs = await call("courses/packs?limit=1", null, family);
  assert.ok(packs.items.every((x) => x.kind === "PACK" && +x.active));
});

test("V32 statement inputs are scoped and comparison never posts money", async () => {
  const path = "finance/statements/mock/compare";
  const payment = { reference: "PAY-77", orderId: 77, amount: 30 };
  const refund = { reference: "REF-82", orderId: 77, amount: -30 };
  const body = {
    from: "2001-01-01T00:00:00",
    until: "2001-01-02T00:00:00",
    entries: [payment, refund],
  };
  await call(path, body, coach, 403);
  await call(path, { ...body, entries: [payment, payment] }, finance, 400);
  await call(
    path,
    { ...body, entries: [{ ...refund, amount: 1 }] },
    finance,
    400,
  );
  await call(path, { ...body, until: "2001-01-02T00:00:01" }, finance, 400);
  const a = await call(path, body, finance);
  const b = await call(path, body, finance);
  assert.equal(a.recorded, 0);
  assert.deepEqual(
    a.differences.map((row) => row.reason),
    ["CHANNEL_ONLY", "CHANNEL_ONLY"],
  );
  assert.deepEqual(a, b);
  await call("finance/differences?cursor=1_2", null, finance, 400);
});

test("V33 explicit bearer scheme, privacy headers and root-only retention preview", async () => {
  const headers = { ...coach, Authorization: coach.Authorization.slice(7) };
  await call("workspace", null, headers, 401);
  await call("operations/retention", null, finance, 403);
  const retention = await call("operations/retention", null, admin);
  assert.equal(retention.enabled, false);
  assert.ok(retention.nextBatch <= 100);
  const result = await fetch(root + "workspace", { headers: coach });
  assert.equal(result.headers.get("referrer-policy"), "no-referrer");
  assert.ok(result.headers.get("cache-control").includes("no-store"));
});

test("V34 shared catalog fill, committed reprice and bounded contention for one seat", async () => {
  const p = await product({ name: "并发课" + run });
  async function crowd(expected) {
    const statuses = await Promise.all(
      Array.from({ length: 16 }, async () => {
        const r = await fetch(root + "catalog");
        assert.equal(r.status, 200);
        const row = (await r.json()).find((x) => x.id === p);
        assert.equal(row.price, expected);
        assert.ok(!("occupied" in row));
        return r.status;
      }),
    );
    assert.equal(statuses.length, 16);
  }
  await crowd(150);
  await cmd(admin, "price", {
    id: p,
    before: 150,
    price: 175,
    reason: "并发改价",
  });
  await crowd(175);
  const s = await slot(p, 139);
  const raced = await Promise.all(
    Array.from({ length: 12 }, (_, i) =>
      order(i % 2 ? a : b, p, s, { expected: 175 }, [200, 409]),
    ),
  );
  assert.equal(raced.filter((x) => x.status === 200).length, 1);
  const winner = raced.findIndex((x) => x.id);
  await cmd(winner % 2 ? a.auth : b.auth, "cancel", { id: raced[winner].id });
  const light = await call("finance/overview", null, finance);
  const full = await call("finance/summary", null, finance);
  assert.deepEqual(light.totals, full.totals);
  assert.deepEqual(light.liability, full.liability);
  assert.ok(!("channelDifferences" in light));
});

test("V35 occupied, stale and empty slot closure, replay and visibility", async () => {
  const p = await product({});
  const s = await slot(p, 138);
  const path = "booking/slots/" + s + "/stop";
  const data = { starts: start(138), reason: "气象预警" };
  await call(path, data, coach, 403);
  await call(path, { ...data, starts: start(137) }, admin, 409);
  const hold = await order(a, p, s);
  await call(path, data, admin, 409);
  await cmd(a.auth, "cancel", { id: hold.id });
  const key = randomUUID();
  await call(path, data, admin, 200, key);
  await call(path, data, admin, 200, key);
  await call(path, data, admin, 409);
  await order(b, p, s, {}, 409);
});
