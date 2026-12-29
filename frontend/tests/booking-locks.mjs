// Real HTTP requests against two JVMs. All deterministic scheduling and fault injection stays in the lab.
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { session, until, waiters } from "./lab-mysql.mjs";

const project = process.env.SPORT_BOOKING_LAB;
assert.match(project, /^sporttutor-lab-[a-f0-9]{32}$/);
assert.equal(process.env.SERVER_PORT, "18085");
assert.equal(process.env.ST_DB_PORT, "13310");
const [mode, iterations] = process.argv.slice(2);
assert.ok(["before", "after"].includes(mode));
const before = mode === "before";
const gate = session(project),
  observer = session(project);
const sql = observer.sql;
const stamp = (day, hour = 10) =>
  "2088-08-" + String(day).padStart(2, "0") + "T" + hour + ":00";
const api = (actor, path, body, nonce = randomUUID()) =>
  fetch("http://127.0.0.1:" + actor.port + "/api/v1/" + path, {
    method: "POST",
    headers: {
      "X-Sport": "1",
      "Content-Type": "application/json",
      "Idempotency-Key": nonce,
      ...actor.auth,
    },
    body: JSON.stringify(body),
    redirect: "error",
    signal: AbortSignal.timeout(12000),
  });
async function login(port, login, role) {
  const response = await api({ port }, "login", {
    login,
    role,
    password: "Sprint2026!",
  });
  assert.equal(response.status, 200);
  const { token } = await response.json();
  return {
    port,
    auth: token
      ? { Authorization: "Bearer " + token }
      : { Cookie: response.headers.get("set-cookie").split(";")[0] },
  };
}
async function post(actor, path, body, nonce) {
  const res = await api(actor, path, body, nonce);
  const data = await res.json();
  if (res.status !== 200 && ![409, 503].includes(res.status))
    throw Error(path + " " + res.status + " " + data.message);
  return res.status;
}
const counter = (code) =>
  sql(
    "select coalesce(sum(sum_error_raised),0) from performance_schema.events_errors_summary_global_by_error where error_number=" +
      code,
  ).then(Number);
const check = async (q, value) => assert.equal(await sql(q), String(value), q);
const entry = (id) => "booking/entries/" + id;
let gateId, parent, admin;
const move = (id, slot, extra = {}, actor = parent, key) =>
  post(actor, entry(id) + "/move", { slot, source: id, ...extra }, key);
const shift = (id, starts, nonce) =>
  post(
    admin,
    "booking/slots/" + id + "/reschedule",
    { starts, reason: "lab-" + id },
    nonce,
  );
const cmd = (actor, name, body) => post(actor, "commands/" + name, body);
const refund = (id) => cmd(parent, "refund", { id, reason: "fixture" });
const countWait = (table) => sql(waiters(gateId, table)).then(Number);
async function blocked(table, n = 1) {
  await until(
    async () => (await countWait(table)) === n,
    "blocked " + table + " x" + n,
    3800,
  );
}
// Run a mutation only once the target statement has been observed waiting.
async function hold(table, id, arrange) {
  const pending = [];
  const start = (fn) => {
    const promise = fn();
    promise.catch(() => {});
    pending.push(promise);
  };
  await gate.sql(
    "start transaction; select id from " +
      table +
      " where id=" +
      id +
      " for update",
  );
  try {
    await arrange(start);
    await gate.sql("commit");
    return await Promise.all(pending);
  } catch (error) {
    await gate.sql("rollback");
    console.error(
      "Barrier failure",
      table,
      id,
      await Promise.allSettled(pending),
    );
    throw error;
  }
}
async function fixture() {
  const numbers = Array.from({ length: 52 }, (_, i) => i + 1);
  const slots = Array.from({ length: 22 }, (_, i) => i + 11);
  const classes = new Set([15, 16, 17, 18, 28, 29, 30, 31, 32]);
  const entries = [11, 13, 15, 16, 17, 19, 20, 22, 23, 24, 26, 28, 29];
  await sql(`set time_zone='+08:00';
 update resource_venue set capacity=100 where id=1;
 insert into member_child(id,parent,name,age) values ${numbers
   .slice(1)
   .map((n) => "(" + n + ",2,'lab" + n + "',12)")
   .join(",")};
 insert into booking_slot(id,product,series_id,coach,venue,campus,starts,ends,capacity,minimum)
 values ${slots.map((id) => "(" + [id, classes.has(id) ? 3 : 1, id, 3, 1, 1, "'" + stamp(id - 10) + "'", "'" + stamp(id - 10, 11) + "'", classes.has(id) ? 60 : 1, 1].join(",") + ")").join(",")};
 insert into trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state)
 values ${entries.map((id) => "(" + [id, "'lab" + id + "'", 2, id === 15 || id === 20 ? 2 : 1, classes.has(id) ? 3 : 1, "'lesson'", 150, 0, 0, 2, "'PAID'"].join(",") + ")").join(",")};
 insert into booking_entry(id,slot,child,order_id,state)
 select id,id,child,id,if(id in(15,28),'LEAVE','BOOKED') from trade_order;
 insert into trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state)
 values (80,'origin',2,1,2,'card',1300,0,0,2,'PAID');
 insert into trade_pass(id,origin,child,sport,duration,units,frozen,expires) values(80,80,1,'fixture',60,10,1,'2088-08-15 10:00');
 update booking_entry set pass_id=80 where id=24;
 insert into booking_watch(slot,child,owner,state,turn_no) values(13,3,2,'WAIT',1),(13,4,2,'WAIT',2);
 update booking_slot set starts=now()+interval 10 minute,ends=now()+interval 70 minute where id=26;
 update trade_order set cancel_hours=0 where id=26`);
}
async function collision() {
  const start = await counter(1213);
  // With the coach held, the old planner owns the slot. The new planner already owns the child and order too.
  const pivot = before ? "booking_slot" : "member_child";
  const statuses = await hold("resource_coach", 3, async (start) => {
    start(() => shift(11, stamp(1, 12)));
    await blocked("resource_coach");
    start(() => move(11, 12, before ? {} : { expectedStarts: stamp(1) }));
    const chain = `select count(*) from performance_schema.data_lock_waits a
      join performance_schema.threads t on t.thread_id=a.blocking_thread_id
      join performance_schema.data_lock_waits b on b.blocking_thread_id=a.requesting_thread_id
      join performance_schema.data_locks l on l.engine_lock_id=b.requesting_engine_lock_id and l.engine=b.engine
      where t.processlist_id=${gateId} and l.object_name='${pivot}'`;
    await until(
      async () => Number(await sql(chain)) > 0,
      "two successive lock waits on " + pivot,
      3800,
    );
  });
  const deadlocks = (await counter(1213)) - start;
  console.log(
    "TRACE coach <- reschedule <- move waiting for",
    pivot,
    "HTTP",
    statuses,
    "MySQL 1213 delta",
    deadlocks,
  );
  assert.equal(deadlocks, before ? 1 : 0);
  if (before) {
    const monitor = await sql("show engine innodb status");
    const cycle = monitor
      .split("LATEST DETECTED DEADLOCK")[1]
      ?.split("WE ROLL BACK")[0];
    assert.ok(cycle);
    const waiting = cycle
      .split("WAITING FOR THIS LOCK TO BE GRANTED:")
      .slice(1)
      .map((part) => part.match(/table .sporttutor.\.(.\w+.) /)?.[1]);
    console.log("TRACE InnoDB waiting tables", waiting);
    assert.deepEqual(waiting.sort(), ["`booking_slot`", "`trade_order`"]);
    assert.deepEqual([...statuses].sort(), [200, 503]);
  } else assert.deepEqual(statuses, [200, 409]);
  await check(
    "select slot from booking_entry where id=11",
    statuses[1] === 200 ? 12 : 11,
  );
  await check(
    "select hour(starts) from booking_slot where id=11",
    statuses[0] === 200 ? 12 : 10,
  );
  await check(
    "select count(*) from ops_audit where ref_id=11 and action in ('move','reschedule')",
    1,
  );
}
async function roster() {
  const statuses = await hold("booking_slot", 16, async (start) => {
    start(() => post(parent, entry(15) + "/makeup", { slot: 16, source: 15 }));
    await blocked("booking_slot");
    start(() => shift(16, stamp(6, 12)));
    await blocked("booking_slot", 2);
  });
  console.log("TRACE makeup joins pending class shift", statuses);
  assert.deepEqual(statuses, [200, before ? 200 : 409]);
  await check(
    "select count(*) from booking_entry where slot=16 and state='BOOKED'",
    2,
  );
  await check(
    "select hour(starts) from booking_slot where id=16",
    before ? 12 : 10,
  );
  if (!before) {
    await check("select count(*) from ops_event where body like '%lab-16%'", 0);
    await check(
      "select count(*) from ops_audit where action='reschedule' and ref_id=16",
      0,
    );
    assert.equal(await shift(16, stamp(6, 12)), 200);
  }
  await check("select count(*) from ops_event where body like '%lab-16%'", 3);
  await sql(
    "delimiter $$\ncreate trigger lab_notice before insert on ops_event for each row begin if new.recipient=3 and new.body like '%lab-16%' then signal sqlstate '45000' set message_text='notice failure'; end if; end$$\ndelimiter ;\nselect 1",
  );
  try {
    assert.equal(await shift(16, stamp(6, 14)), 503);
    await check("select hour(starts) from booking_slot where id=16", 12);
    await check("select count(*) from ops_event where body like '%lab-16%'", 3);
    await check(
      "select count(*) from ops_audit where action='reschedule' and ref_id=16",
      1,
    );
  } finally {
    await sql("drop trigger lab_notice");
  }
  console.log(
    "PASS coach notice failure rolls back class time and buyer notifications",
  );
}
async function faults() {
  const key = randomUUID();
  await sql(
    "delimiter $$\ncreate trigger lab_audit before insert on ops_audit for each row begin if new.action='move' then signal sqlstate '45000' set message_text='injected'; end if; end$$\ndelimiter ;\nselect 1",
  );
  try {
    assert.equal(await move(13, 14, {}, parent, key), 503);
    await check("select slot from booking_entry where id=13", 13);
    await check(
      "select count(*) from booking_watch where slot=13 and state='WAIT'",
      2,
    );
    await check(
      "select count(*) from ops_command where nonce='" + key + "'",
      0,
    );
  } finally {
    await sql("drop trigger lab_audit");
  }
  assert.equal(await move(13, 14, {}, parent, key), 200);
  assert.equal(await move(13, 14, {}, parent, key), 200);
  await check(
    "select group_concat(state order by turn_no) from booking_watch where slot=13",
    "OFFER,WAIT",
  );
  await check(
    "select count(*) from ops_audit where action='move' and ref_id=13",
    1,
  );
  console.log("PASS rollback including FIFO, idempotent retry");
  const timeouts = await counter(1205);
  await gate.sql(
    "start transaction; select id from booking_slot where id=18 for update",
  );
  try {
    assert.equal(await shift(18, stamp(8, 12)), 503);
  } finally {
    await gate.sql("rollback");
  }
  assert.equal((await counter(1205)) - timeouts, 1);
  await check("select hour(starts) from booking_slot where id=18", 10);
  assert.equal(await shift(18, stamp(8, 12)), 200);
  console.log("PASS MySQL 1205 timeout, no time change and fresh retry");
}

async function otherRaces() {
  const reverse = await hold("booking_slot", 19, async (start) => {
    start(() => move(19, 20));
    await blocked("booking_slot");
    start(() => move(20, 19, {}, admin));
    await blocked("booking_slot", 2);
  });
  assert.deepEqual(reverse, [409, 409]);
  await check(
    "select count(*) from booking_entry where id in (19,20) and id=slot",
    2,
  );
  const compete = await hold("member_child", 1, async (start) => {
    start(() => move(22, 21));
    await blocked("member_child");
    start(() => move(22, 27, {}, admin));
    await blocked("member_child", 2);
  });
  assert.deepEqual(compete, [200, 409]);
  await check("select slot from booking_entry where id=22", 21);
  console.log("PASS reverse moves, competing destinations");
  for (const [id, apply] of [
    [23, () => move(23, 12, {}, admin)],
    [28, () => post(admin, entry(28) + "/makeup", { slot: 29, source: 28 })],
    [29, () => post(admin, entry(29) + "/leave", {})],
  ]) {
    const pair = await hold("trade_order", id, async (start) => {
      start(() => refund(id));
      await blocked("trade_order");
      start(apply);
      await blocked("trade_order", 2);
    });
    assert.deepEqual(pair, [200, 409]);
    await check("select state from trade_order where id=" + id, "REFUNDING");
    await check(
      "select count(*) from booking_entry where order_id=" +
        id +
        " and id=slot and state='" +
        (id === 28 ? "LEAVE" : "BOOKED") +
        "'",
      1,
    );
  }
  const attendance = await hold("trade_order", 26, async (start) => {
    start(() => cmd(admin, "checkin", { id: 26 }));
    await blocked("trade_order");
    start(() => move(26, 27));
    await blocked("trade_order", 2);
  });
  assert.deepEqual(attendance, [200, 409]);
  await check("select state from booking_entry where id=26", "PRESENT");
  console.log(
    "PASS refund excludes move, makeup and leave; check-in excludes move",
  );
  assert.equal(await move(24, 25), 409);
  assert.equal(
    await cmd(parent, "extend", { id: 80, days: 2, reason: "lab" }),
    200,
  );
  const extension = await hold("trade_extension", 1, async (start) => {
    start(() =>
      cmd(admin, "extendDecision", {
        id: 1,
        decision: "APPROVED",
        reason: "lab",
      }),
    );
    await blocked("trade_extension");
    start(() => move(24, 25));
    await until(
      async () =>
        Number(
          await sql(
            "select count(*) from performance_schema.data_locks where object_name='member_child' and lock_status='WAITING'",
          ),
        ) === 1,
      "extension holding learner",
    );
  });
  assert.deepEqual(extension, [200, 200]);
  await check(
    "select concat(frozen,':',used,':',reserved) from trade_pass where id=80",
    "1:0:0",
  );
  console.log("PASS strict expiry, concurrent extension, same frozen unit");
}
async function sample() {
  const n = Number(iterations);
  if (!n) return;
  await sql(
    "update performance_schema.setup_consumers set enabled='YES' where name in ('events_statements_history_long','events_transactions_history_long','events_transactions_current','events_statements_current')",
  );
  console.log(
    "sample,phase,learners,iteration,http_ms,transaction_ms,sql_count",
  );
  const groups = new Map([
    [1, 30],
    [20, 31],
    [50, 32],
  ]);
  const samples = new Map();
  for (const [size, id] of groups) {
    samples.set(size, []);
    await sql(`insert into trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state)
    select ${id * 100}+id,concat('bench',${id * 100}+id),2,id,3,'class',560,0,0,2,'PAID' from member_child where id<=${size};
    insert into booking_entry(slot,child,order_id,state) select ${id},child,id,'BOOKED' from trade_order where id between ${id * 100 + 1} and ${id * 100 + size}`);
  }
  // Alternate sizes throughout warm-up and collection so a single size does not pay all JVM warm-up.
  for (let j = -8; j < n; j++) {
    for (const [size, id] of groups) {
      const nonce = randomUUID();
      const begin = performance.now();
      const status = await shift(id, stamp(id - 10, j % 2 ? 10 : 12), nonce);
      const elapsed = performance.now() - begin;
      assert.equal(status, 200);
      if (j < 0) continue;
      const measures =
        await sql(`select round(t.timer_wait/1e9,3),count(s.event_id)
    from performance_schema.events_statements_history_long c
    join performance_schema.events_transactions_history_long t on c.thread_id=t.thread_id and c.nesting_event_id=t.event_id
    join performance_schema.events_statements_history_long s on t.thread_id=s.thread_id and s.nesting_event_id=t.event_id
    where c.sql_text like 'select * from ops_command%${nonce}%' and t.state='COMMITTED'
    group by t.thread_id,t.event_id,t.timer_wait`);
      assert.match(measures, /^[0-9.]+\t[1-9]\d*$/);
      console.log(
        [
          "sample",
          mode,
          size,
          j,
          elapsed.toFixed(3),
          ...measures.split("\t"),
        ].join(","),
      );
      samples.get(size).push(elapsed);
    }
  }
  for (const [size, times] of samples) {
    times.sort((a, b) => a - b);
    console.log(
      "PASS timings",
      size,
      [0.5, 0.95, 0.99].map((p) => times[Math.ceil(n * p) - 1].toFixed(2)),
    );
  }
}
try {
  parent = await login(18085, "parent", "STUDENT");
  admin = await login(18086, "admin", "ADMIN");
  gateId = await gate.sql("select connection_id()");
  assert.match(gateId, /^\d+$/);
  const initial = await counter(1213);
  await fixture();
  await collision();
  await roster();
  if (!before) {
    // Replay the same interleaving with the legacy payload. Lock ordering alone prevents the cycle.
    const legacy = await hold("resource_coach", 3, async (start) => {
      start(() => shift(11, stamp(1, 14)));
      await blocked("resource_coach");
      start(() => move(11, 12));
      await until(
        async () =>
          Number(
            await sql(
              "select count(*) from performance_schema.data_locks where object_name='member_child' and lock_status='WAITING'",
            ),
          ) === 1,
        "legacy move waiting for learner",
      );
    });
    assert.deepEqual(legacy, [200, 200]);
    await check("select slot from booking_entry where id=11", 12);
    // Put this isolated actor back for the refund fixture.
    assert.equal(
      await move(11, 11, { source: 12, expectedStarts: stamp(2) }),
      200,
    );
    console.log("PASS legacy payload also serialized without a deadlock");
  }
  await otherRaces();
  await faults();
  await sample();
  assert.equal((await counter(1213)) - initial, before ? 1 : 0);
  console.log("PASS booking locks", mode);
} finally {
  gate.close();
  observer.close();
}
