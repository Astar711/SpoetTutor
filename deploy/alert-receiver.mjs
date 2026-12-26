// Local-only fixture. Never record request bodies, credentials, labels or target addresses.
import http from "node:http";
import { readFileSync } from "node:fs";
import { timingSafeEqual } from "node:crypto";
const expected = Buffer.from(
  "Bearer " + readFileSync(process.argv[2], "utf8").trim(),
);
const seen = new Set();
let rejected = false;
http
  .createServer(async (req, res) => {
    const finish = (code) => {
      res.writeHead(code);
      res.end();
    };
    const token = Buffer.from(req.headers.authorization || "");
    if (req.method !== "POST" || req.url !== "/alerts") return finish(404);
    if (expected.length !== token.length || !timingSafeEqual(expected, token))
      return finish(401);
    try {
      let text = "";
      for await (const chunk of req) {
        text += chunk;
        if (text.length > 65536) return finish(413);
      }
      const batch = JSON.parse(text);
      for (const alert of batch.alerts) {
        if (
          alert.labels.alertname !== "SportTutorDown" ||
          alert.labels.job !== "sporttutor"
        )
          continue;
        if (!rejected && alert.status === "firing") {
          rejected = true;
          console.log("TEST_RETRY_503");
          return finish(503);
        }
        const id = alert.fingerprint + "-" + alert.startsAt;
        if (
          !alert.fingerprint ||
          !alert.startsAt ||
          !["resolved", "firing"].includes(alert.status)
        )
          return finish(400);
        if (alert.status === "resolved" && !seen.has(id + "-firing"))
          return finish(409);
        if (!seen.has(id + "-" + alert.status)) {
          seen.add(id + "-" + alert.status);
          console.log("ACCEPT_" + alert.status.toUpperCase());
        }
      }
      finish(204);
    } catch {
      finish(400);
    }
  })
  .listen(18087, "127.0.0.1", () => console.log("READY"));
