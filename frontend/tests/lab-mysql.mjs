// Access only private test stacks created by deploy/lab.ps1.
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { spawn } from "node:child_process";
import { createInterface } from "node:readline";
import { setTimeout as wait } from "node:timers/promises";
import { fileURLToPath } from "node:url";

// One persistent mysql connection per session. A sentinel separates consecutive replies.
export function session(project) {
  assert.match(project, /^sporttutor-lab-[a-f0-9]{32}$/);
  const cli = spawn(
    "docker",
    [
      "compose",
      "-p",
      project,
      "-f",
      fileURLToPath(new URL("../../deploy/compose.yaml", import.meta.url)),
      "exec",
      "-T",
      "mysql",
      "sh",
      "-c",
      "MYSQL_PWD=$(cat /run/secrets/db_root) exec mysql -uroot --default-character-set=utf8mb4 --unbuffered --skip-reconnect --batch --raw --skip-column-names sporttutor",
    ],
    { windowsHide: true, stdio: ["pipe", "pipe", "inherit"] },
  );
  const lines = createInterface({ input: cli.stdout })[Symbol.asyncIterator]();
  async function sql(text) {
    const end = randomUUID();
    cli.stdin.write(text + ";\nselect '" + end + "';\n");
    const rows = [];
    const timer = setTimeout(() => cli.kill(), 12000);
    try {
      while (true) {
        const row = await lines.next();
        if (row.done) throw Error("Lab SQL session terminated before result");
        if (row.value === end) return rows.join("\n");
        rows.push(row.value);
      }
    } finally {
      clearTimeout(timer);
    }
  }
  return {
    sql,
    close() {
      cli.stdin.end();
    },
  };
}

export const waiters = (
  gateId,
  table,
) => `select count(distinct w.requesting_thread_id)
       from performance_schema.data_lock_waits w
       join performance_schema.threads t on t.thread_id=w.blocking_thread_id
       join performance_schema.data_locks l on l.engine_lock_id=w.requesting_engine_lock_id and l.engine=w.engine
       where t.processlist_id=${gateId} and l.object_schema='sporttutor' and l.object_name='${table}'`;
export async function until(predicate, reason, timeout = 6500) {
  const deadline = performance.now() + timeout;
  while (!(await predicate())) {
    if (performance.now() > deadline)
      throw Error("Timed out waiting for " + reason);
    await wait(25);
  }
}
