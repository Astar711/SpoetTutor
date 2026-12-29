// HTTP exercises the real upload pipeline. Only the temporary database has a barrier and a fault trigger.
import assert from "node:assert/strict";
import { randomBytes, randomUUID } from "node:crypto";
import { spawn } from "node:child_process";
import { session as connect, waiters, until } from "./lab-mysql.mjs";
import { setTimeout as wait } from "node:timers/promises";

const project = process.env.SPORT_MEDIA_LAB;
const session = () => connect(project);
assert.match(project, /^sporttutor-lab-[a-f0-9]{32}$/);
assert.equal(process.env.SERVER_PORT, "18085");
assert.equal(process.env.ST_DB_PORT, "13310");
const phase = process.argv[2];
assert.ok(["seed", "legacy", "upgrade", "current"].includes(phase));
const root = "http://127.0.0.1:18085/api/v1/";
const password = "Sprint2026!";
const png = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);

async function request(path, auth, body) {
  const file = body instanceof FormData;
  return fetch(root + path, {
    method: body ? "POST" : "GET",
    headers: {
      "X-Sport": "1",
      "Idempotency-Key": randomUUID(),
      ...(!file && { "Content-Type": "application/json" }),
      ...auth,
    },
    body: file ? body : body && JSON.stringify(body),
    redirect: "error",
    signal: AbortSignal.timeout(15000),
  });
}
async function call(path, auth, body) {
  const res = await request(path, auth, body);
  const value = await res.json();
  assert.equal(res.status, 200, path + " " + (value.message ?? ""));
  if (path !== "login") return value;
  return value.token
    ? { Authorization: "Bearer " + value.token }
    : { Cookie: res.headers.get("set-cookie").split(";")[0] };
}
const login = (login, role) => call("login", {}, { login, role, password });
const cmd = (auth, op, body) => call("commands/" + op, auth, body);
const record = async (auth, child = "1") =>
  (
    await cmd(auth, "record", {
      child,
      kind: "TRAIN",
      title: "lab",
      body: "test",
    })
  ).id;
async function upload(actor, id) {
  const file = new FormData();
  file.append("file", new Blob([png], { type: "image/png" }), "training.png");
  const res = await request("photos/" + id, actor, file);
  await res.arrayBuffer();
  return res.status;
}

// The new process reads the old photo, then queues its guarded rewrite behind a real deletion.
async function deleteDuringRotation(gate, sql, gateId) {
  const username = "photofixture";
  await call("register", {}, { login: username, password, name: "fixture" });
  const parent = await login(username, "STUDENT");
  const child = (
    await cmd(parent, "child", { name: "fixture", age: 10, goal: "demo" })
  ).id;
  assert.match(child, /^\d+$/);
  // An empty profile has no separate data to rotate while deletion holds the learner lock.
  await sql(
    "update member_child set contact=null,caution=null where contact='' and caution='' and id=" +
      child,
  );
  const id = await record(parent, child);
  assert.match(id, /^\d+$/);
  assert.equal(await upload(parent, id), 200);
  const barrier = session();
  let worker, deletion;
  try {
    const keyId = await barrier.sql("select connection_id()");
    assert.match(keyId, /^\d+$/);
    await barrier.sql(
      "start transaction; select active_version from member_key_check where id=1 for update",
    );
    worker = spawn("java", ["-Xmx384m", "-jar", process.argv[3]], {
      env: {
        ...process.env,
        SERVER_PORT: "0",
        BIND_ADDRESS: "127.0.0.1",
        SPORT_PRIVACY_VERSION: "2",
        SPORT_PRIVACY_PREVIOUS: process.env.SPORT_PRIVACY_KEY,
        SPORT_PRIVACY_KEY: randomBytes(32).toString("hex"),
      },
      windowsHide: true,
      stdio: ["ignore", "ignore", "inherit"],
    });
    const exit = new Promise((resolve) => {
      worker.once("close", resolve);
      worker.once("error", resolve);
    });
    try {
      await until(
        async () => {
          if (worker.exitCode !== null)
            throw Error("Rotation worker exited before reaching the key lock");
          return Number(await sql(waiters(keyId, "member_key_check"))) > 0;
        },
        "rotation startup",
        60000,
      );
      await gate.sql(
        "start transaction; select id from teaching_record where id=" +
          id +
          " for update",
      );
      deletion = Promise.allSettled([cmd(parent, "deletePhoto", { id })]);
      await until(
        async () => Number(await sql(waiters(gateId, "teaching_record"))) === 1,
        "deletion waiting",
      );
      await barrier.sql("commit");
      await until(
        async () => Number(await sql(waiters(gateId, "teaching_record"))) === 2,
        "deletion and key rewrite waiting",
      );
      assert.equal(
        await sql("select active_version from member_key_check where id=1"),
        "2",
      );
      await gate.sql("commit");
      const [outcome] = await deletion;
      if (outcome.status === "rejected") throw outcome.reason;
      await until(
        async () =>
          (await sql(
            "select count(*) from member_key_check where active_version=2 and retiring_version is null",
          )) === "1",
        "rotation complete",
      );
      assert.equal(
        await sql(
          "select count(*) from teaching_record where photo is null and photo_revision=2 and protected_photo=1 and id=" +
            id,
        ),
        "1",
      );
      assert.equal((await request("photos/" + id, parent)).status, 404);
      console.log(
        "PASS real v2 key rewrite queued behind deletion, no photo restored",
      );
    } finally {
      if (worker.exitCode === null) worker.kill("SIGKILL");
      await exit;
    }
  } finally {
    barrier.close();
    await gate.sql("rollback");
    if (deletion) await deletion;
  }
}

const family = await login("parent", "STUDENT");
if (phase === "seed") {
  assert.equal(await record(family), "1");
  assert.equal(await upload(family, "1"), 200);
  console.log("PASS original photo seeded");
} else {
  await verify();
}

async function verify() {
  const gate = session(),
    observer = session();
  const sql = observer.sql;
  try {
    assert.equal(await sql("select count(*) from teaching_record"), "1");
    const gateId = await gate.sql("select connection_id()");
    assert.match(gateId, /^\d+$/);
    async function race(auth, id, change, count = 1) {
      await gate.sql(
        "start transaction; select active_version from member_key_check where id=1 for update",
      );
      const running = Promise.allSettled(
        Array.from({ length: count }, () => upload(auth, id)),
      );
      try {
        await until(
          async () =>
            Number(await sql(waiters(gateId, "member_key_check"))) === count,
          "upload waiting for the key lock",
        );
        await change();
        await gate.sql("commit");
      } catch (error) {
        await gate.sql("rollback");
        console.error("upload outcomes", await running);
        throw error;
      }
      return (await running)
        .map((r) => {
          if (r.status === "rejected") throw r.reason;
          return r.value;
        })
        .sort();
    }
    const consent = (blocked) =>
      cmd(family, "mediaConsent", { id: "1", blocked, confirm: "小林" });
    const remove = () => cmd(family, "deletePhoto", { id: "1" });
    const toggle = async () => {
      await consent(1);
      await consent(0);
    };
    if (phase === "legacy") {
      const present = () =>
        sql("select photo is not null from teaching_record where id=1");
      assert.deepEqual(await race(family, "1", remove), [200]);
      assert.equal(await present(), "1");
      console.log(
        "BASELINE deletion followed by old upload: 200 and photo present",
      );
      await remove();
      assert.equal(await present(), "0");
      assert.deepEqual(await race(family, "1", toggle), [200]);
      assert.equal(await present(), "1");
      console.log(
        "BASELINE off/on while empty followed by old upload: 200 and photo present",
      );
      return;
    }
    const admin = await login("admin", "ADMIN");
    const coach = await login("coach", "COACH");
    const stored = (id) =>
      sql(`select concat(photo_revision,':',photo is not null,':',
      (select count(*) from ops_audit where action='photoWrite' and ref_id=${id})) from teaching_record where id=${id}`);
    const original = phase === "upgrade" ? 0 : 1;
    const writes = phase === "upgrade" ? 3 : 1;
    assert.equal(await stored(1), original + ":1:" + writes);
    const read = await request("photos/1", family);
    assert.equal(read.status, 200);
    assert.match(read.headers.get("cache-control"), /no-store/);
    assert.ok(
      Buffer.from(await read.arrayBuffer())
        .subarray(0, 8)
        .equals(png.subarray(0, 8)),
    );
    console.log("PASS existing ciphertext readable", phase);

    assert.deepEqual(await race(family, "1", remove), [409]);
    assert.equal(await stored(1), original + 1 + ":0:" + writes);
    console.log("PASS delete fences old upload");
    assert.deepEqual(await race(family, "1", toggle), [409]);
    assert.equal(await stored(1), original + 1 + ":0:" + writes);
    console.log("PASS off/on fences old upload even without a stored photo");
    assert.equal(await upload(family, "1"), 200);
    assert.deepEqual(await race(family, "1", () => consent(1)), [409]);
    assert.equal(await stored(1), original + 3 + ":0:" + (writes + 1));
    await consent(0);
    assert.equal((await request("photos/1", family)).status, 404);
    console.log(
      "PASS disable clears existing photo and fences in-flight replacement",
    );

    const item = await record(admin);
    assert.match(item, /^\d+$/);
    assert.equal(await upload(admin, item), 200);
    assert.equal(await stored(item), "1:1:1");
    assert.deepEqual(await race(admin, item, async () => {}, 2), [200, 409]);
    assert.equal(await stored(item), "2:1:2");
    console.log(
      "PASS two replacements with same revision: one update and one audit",
    );
    const hash = () =>
      sql("select sha2(photo,256) from teaching_record where id=" + item);
    const before = await hash();
    await sql(
      "delimiter $$\ncreate trigger lab_fail_audit before insert on ops_audit for each row begin if new.action='photoWrite' then signal sqlstate '45000' set message_text='media lab rollback'; end if; end$$\ndelimiter ;\nselect 1",
    );
    try {
      assert.equal(await upload(admin, item), 503);
      assert.equal(await stored(item), "2:1:2");
      assert.equal(await hash(), before);
    } finally {
      await sql("drop trigger lab_fail_audit");
    }
    assert.equal(await upload(admin, item), 200);
    assert.equal(await stored(item), "3:1:3");
    console.log(
      "PASS audit failure rolled back ciphertext and revision, fresh retry succeeded",
    );

    try {
      assert.deepEqual(
        await race(admin, item, () =>
          gate.sql("update member_key_check set active_version=2 where id=1"),
        ),
        [503],
      );
      assert.equal(await stored(item), "3:1:3");
    } finally {
      await sql("update member_key_check set active_version=1 where id=1");
    }
    console.log("PASS stale key writer fenced");
    await sql(
      "insert into booking_entry(slot,child,order_id,state) values(1,1,1,'DONE')",
    );
    const lesson = await record(coach);
    assert.match(lesson, /^\d+$/);
    assert.deepEqual(
      await race(coach, lesson, () =>
        sql("update booking_entry set state='CANCELLED' where child=1"),
      ),
      [403],
    );
    assert.equal(await stored(lesson), "0:0:0");
    await sql("update booking_entry set state='DONE' where child=1");
    console.log("PASS coach lost teaching scope");
    await sql(
      "insert into member_policy(name,kind,rights_csv) values('lab-coach','COACH','teachingRead,photoWrite'); update member_role set policy_id=last_insert_id(),revision=revision+1 where uid=3 and kind='COACH'",
    );
    const delegated = await login("coach", "COACH");
    assert.deepEqual(
      await race(delegated, lesson, () =>
        sql(
          "update member_policy set rights_csv='teachingRead',revision=revision+1 where name='lab-coach'",
        ),
      ),
      [403],
    );
    assert.equal(await stored(lesson), "0:0:0");
    await sql(
      "update member_policy set rights_csv='teachingRead,photoWrite',revision=revision+1 where name='lab-coach'",
    );
    assert.equal(await upload(delegated, lesson), 200);
    assert.equal(await stored(lesson), "1:1:1");
    console.log(
      "PASS delegated writer rechecked after policy edit and accepted after new request",
    );

    assert.deepEqual(
      await race(delegated, lesson, () =>
        sql(
          "update member_role set granted=0,revision=revision+1 where uid=3 and kind='COACH'",
        ),
      ),
      [403],
    );
    assert.equal(await stored(lesson), "1:1:1");
    console.log("PASS role revoked after preflight");

    let closure;
    assert.deepEqual(
      await race(admin, item, async () => {
        closure = await call("closure", family, {
          confirm: "parent",
          password,
        });
      }),
      [409],
    );
    assert.equal(await stored(item), "3:1:3");
    await wait(2200);
    await cmd(admin, "reviewClosure", {
      id: closure.id,
      decision: "APPROVE",
      confirm: "注销并清除",
    });
    assert.equal(
      await sql("select count(*) from teaching_record where child=1"),
      "0",
    );
    console.log(
      "PASS closure blocks in-flight upload and erases learner records",
    );
    await deleteDuringRotation(gate, sql, gateId);
  } finally {
    gate.close();
    observer.close();
  }
}
