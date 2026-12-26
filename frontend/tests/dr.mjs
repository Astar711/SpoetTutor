// A synthetic two-site fixture. Both origins are fixed and distinct from the development and QA services.
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
const stage = process.argv[2];
const origin =
  stage === "seed" || stage === "after-snapshot" || stage === "failback"
    ? "http://127.0.0.1:18085"
    : "http://127.0.0.1:18086";
const base = origin + "/api/v1/";
const password = "Sprint2026!";
async function call(path, data, auth = {}, status = 200) {
  const form = data instanceof FormData;
  const result = await fetch(base + path, {
    method: data ? "POST" : "GET",
    headers: {
      "X-Sport": "1",
      "Idempotency-Key": randomUUID(),
      ...(!form ? { "Content-Type": "application/json" } : {}),
      ...auth,
    },
    body: form ? data : data && JSON.stringify(data),
    signal: AbortSignal.timeout(15000),
  });
  assert.equal(
    result.status,
    status,
    stage + " " + path + " returned " + result.status,
  );
  if (status !== 200) return;
  if (path.startsWith("photos/") && !data)
    return Buffer.from(await result.arrayBuffer());
  const v = await result.json();
  if (path === "login")
    return v.token
      ? { Authorization: "Bearer " + v.token }
      : { Cookie: result.headers.get("set-cookie").split(";")[0] };
  return v;
}
const login = (login = "parent", role = "STUDENT") =>
  call("login", { login, role, password });
const family = await login();
const cmd = (op, data, auth = family) => call("commands/" + op, data, auth);
const dashboard = () => call("dashboard", null, family);
const state = await dashboard();
assert.ok(state.simulation);
const child = state.children.find((c) => c.id === "1");
if (stage === "seed") {
  assert.equal(child.revision, 0);
  await cmd("editChild", {
    id: 1,
    name: "容灾学员",
    age: 13,
    goal: "跑步",
    contact: "fixture-contact",
    caution: "fixture-note",
    revision: 0,
  });
  const r = await cmd("record", {
    kind: "TRAIN",
    child: 1,
    title: "before snapshot",
    body: "preflight",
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
    "fixture.png",
  );
  await call("photos/" + r.id, form, family);
  const req = await cmd("request", {
    child: 1,
    kind: "CUSTOM",
    detail: "练习",
  });
  const admin = await login("admin", "ADMIN");
  const day = new Date(Date.now() + 40 * 86400000).toISOString().slice(0, 10);
  await cmd(
    "schedule",
    {
      coach: 3,
      product: 1,
      request_id: req.id,
      venue: "",
      place: "fixture-venue",
      starts: day + "T12:00",
    },
    admin,
  );
  await call("register", { login: "erasefixture", password, name: "fixture" });
  const forget = await login("erasefixture");
  await cmd(
    "child",
    { name: "erase-me", contact: "forgetme", age: 10, goal: "demo" },
    forget,
  );
  console.log(
    "PASS synthetic data before snapshot, including private fields, venue and image",
  );
} else if (stage === "after-snapshot") {
  assert.equal(child.contact, "fixture-contact");
  const forget = await login("erasefixture");
  const request = await call(
    "closure",
    { confirm: "erasefixture", password },
    forget,
  );
  const order = await cmd("order", { product: 2, child: 1, expected: 1300 });
  await cmd("pay", { id: order.id });
  const admin = await login("admin", "ADMIN");
  await sleep(2400);
  await cmd(
    "reviewClosure",
    { id: request.id, decision: "APPROVE", confirm: "注销并清除" },
    admin,
  );
  console.log(
    "PASS order, cash, pass and account closure committed AFTER snapshot",
  );
} else if (["promoted", "rotated", "new-only", "failback"].includes(stage)) {
  assert.equal(
    child.contact,
    stage === "failback" ? "v2-written" : "fixture-contact",
  );
  assert.equal(child.caution, "fixture-note");
  assert.ok(state.slots.some((x) => x.place === "fixture-venue"));
  const r = state.records.find((x) => x.title === "before snapshot");
  const png = await call("photos/" + r.id, null, family);
  assert.equal(png.subarray(0, 8).toString("hex"), "89504e470d0a1a0a");
  assert.equal(state.passes.length, 1);
  assert.equal(
    state.orders.filter(
      (o) => o.state === "PAID" && o.id === state.passes[0].origin,
    ).length,
    1,
  );
  await call(
    "login",
    { login: "erasefixture", password, role: "STUDENT" },
    {},
    401,
  );
  const admin = await login("admin", "ADMIN");
  const data = await call("dashboard", null, admin);
  assert.equal(data.cash.length, 1);
  assert.equal(Number(data.cash[0].amount), 1300);
  assert.ok(data.closures.some((x) => x.state === "CLOSED"));
  assert.equal(data.keyVersion, stage === "promoted" ? 1 : 2);
  if (stage === "promoted") {
    await cmd("record", {
      kind: "TRAIN",
      child: 1,
      title: "promoted write",
      body: "persist",
    });
  } else assert.ok(state.records.some((x) => x.title === "promoted write"));
  if (stage === "failback") {
    await cmd("record", {
      kind: "TRAIN",
      child: 1,
      title: "failback write",
      body: "check",
    });
    assert.ok(
      (await dashboard()).records.some((x) => x.title === "failback write"),
    );
  }
  if (stage === "new-only") {
    await cmd("editChild", {
      id: 1,
      name: child.name,
      age: 13,
      goal: child.goal,
      contact: "v2-written",
      caution: "fixture-note",
      revision: child.revision,
    });
    assert.equal((await dashboard()).children[0].contact, "v2-written");
  }
  console.log(
    "PASS " +
      stage +
      " authenticated business data, no revived account, protected fields and image",
  );
} else throw Error("Unknown test stage");
