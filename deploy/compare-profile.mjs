// Generate a portable offline viewer. Only aggregate measurements enter the page.
import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { pathToFileURL } from "node:url";
const dir = process.argv[3]
  ? pathToFileURL(resolve(process.argv[3]) + "/")
  : new URL("../docs/verification/performance/", import.meta.url);
function series(name) {
  const read = (file) =>
    JSON.parse(readFileSync(new URL(name + "/" + file, dir), "utf8"));
  const load = read("load.json"),
    db = read("sql-check.json"),
    m = read("analysis.json");
  const stage = load.stages[0];
  assert.equal(db.orders, db.paid + db.closed);
  assert.equal(db.net, 1300 * db.paid);
  assert.equal(stage.pool.size, 12);
  assert.equal(stage.requests, db.orders * 4);
  assert.equal(load.invariants.checked, db.orders);
  assert.equal(load.invariants.issued, db.paid);
  assert.equal(db.paid, db.cash);
  assert.equal(db.paid, db.passes);
  assert.equal(db.mismatch + load.invariants.violations, 0);
  assert.equal(
    stage.requests,
    stage.windows.reduce((s, w) => s + w.requests, 0),
  );
  assert.equal(m.windows.length, stage.windows.length);
  assert.ok(m.windows.every((w) => Number.isFinite(w.commitAvgMs)));
  assert.match(load.binary, /^[a-f0-9]{64}$/i);
  assert.match(load.driver, /^[a-f0-9]{64}$/i);
  return {
    diagnostic: m.diagnostic,
    name,
    driver: load.driver,
    profile: load.profile,
    binary: load.binary,
    db,
    summary: {
      ...m.total,
      rps: stage.rps,
      p95: stage.p95,
      p99: stage.p99,
      requests: stage.requests,
      errors: stage.errors,
    },
    rows: m.windows,
  };
}
const run = process.argv[2] ?? "tuned";
assert.ok(["tuned", "final"].includes(run));
const data = ["baseline", run].map(series);
assert.equal(data[0].driver, data[1].driver);
assert.deepEqual(data[0].profile, data[1].profile);
assert.notEqual(data[0].binary, data[1].binary);
assert.equal(data[0].summary.samples > 0 && data[1].summary.samples > 0, true);
const metricList = [
  ["p95", "请求 P95", "ms"],
  ["p99", "请求 P99", "ms"],
  ["meanAcquireMs", "平均借连接等待", "ms"],
  ["meanHoldMs", "平均持有连接", "ms"],
  ["peakPending", "连接排队峰值", "个"],
  ["pendingEvents", "待发消息", "条"],
  ["dbRowWaits", "数据库行锁等待", "次"],
  ["safeMaxMs", "最长安全点暂停", "ms"],
  ["requests", "请求数", "次"],
  ["commitAvgMs", "MySQL 平均 COMMIT", "ms"],
];
const n = (v) => v.toLocaleString("zh-CN", { maximumFractionDigits: 3 });
function summary(key, title, suffix) {
  return (
    "<div><span>" +
    title +
    "</span><strong>" +
    n(data[1].summary[key]) +
    " <small>" +
    suffix +
    "</small></strong><em>基线 " +
    n(data[0].summary[key]) +
    "</em></div>"
  );
}
function draw() {
  const $ = (id) => document.getElementById(id);
  const values = (arr, key) => arr.map((w) => w[key]);
  const count = data[0].rows.length;
  function update() {
    const [key, title, unit] = metricList[+$("metric").value];
    const high = Math.max(1, ...data.flatMap((x) => values(x.rows, key)));
    const digits = Math.pow(10, Math.floor(Math.log10(high)) - 1);
    const cap = Math.ceil(high / digits / 4) * digits * 4;
    const step = 1000 / count;
    let s = "";
    for (let i = 0; i <= 4; i++) {
      let y = 306 - i * 70;
      s +=
        '<path stroke="#dbe3eb" d="M84 ' +
        y +
        'h1000"/><text x="74" y="' +
        (y + 5) +
        '" text-anchor="end">' +
        n((cap * i) / 4) +
        "</text>";
    }
    let a = +$("minute").value - 1;
    for (let i = 0; i < count; i++) {
      let x = 84 + step * (i + 0.5);
      if (i === a)
        s +=
          '<rect x="' +
          (x - step * 0.47) +
          '" y="20" width="' +
          step * 0.94 +
          '" height="300" fill="#192d4e" opacity=".06"/>';
      data.forEach((d, k) => {
        let v = d.rows[i][key],
          h = (280 * v) / cap;
        s +=
          '<rect rx="2" fill="' +
          (k ? "#037970" : "#a94f24") +
          '" x="' +
          (x + (k ? 1 : -step * 0.32)) +
          '" y="' +
          (306 - h) +
          '" width="' +
          step * 0.3 +
          '" height="' +
          Math.max(1, h) +
          '"><title>第 ' +
          (i + 1) +
          " 分钟 · " +
          (k ? "优化后" : "基线") +
          " " +
          n(v) +
          " " +
          unit +
          "</title></rect>";
      });
      s +=
        '<text x="' +
        x +
        '" y="342" text-anchor="middle">' +
        (i + 1) +
        "</text>";
    }
    $("chart").innerHTML = s;
    $("axis").textContent = title + " · " + unit;
    $("moment").textContent = "第 " + (a + 1) + " 分钟";
    $("details").innerHTML = metricList
      .map(
        ([k, label, u]) =>
          "<tr><td>" +
          label +
          " <small>" +
          u +
          "</small></td>" +
          data.map((d) => "<td>" + n(d.rows[a][k]) + "</td>").join("") +
          "</tr>",
      )
      .join("");
  }
  $("metric").onchange = update;
  $("minute").oninput = update;
  $("chart").onclick = (e) => {
    const box = $("chart").getBoundingClientRect();
    $("minute").value = Math.max(
      1,
      Math.min(
        count,
        1 +
          Math.floor(
            ((((e.clientX - box.left) / box.width) * 1100 - 84) * count) / 1000,
          ),
      ),
    );
    update();
  };
  update();
}
const page = `<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>SportTutor 持续压测对比</title>
<style>
body{font:16px/1.55 system-ui,sans-serif;background:#f3f6f9;color:#192d4e;margin:0}main{max-width:1080px;margin:auto;padding:32px 4%}p,small,em{color:#4e657d}header{font-weight:700;letter-spacing:1px;color:#037970}h1{margin:6px 0;font-size:clamp(24px,4vw,35px)}section,.cards>div{background:white;padding:20px;border:1px solid #dbe3eb;border-radius:14px}.cards{display:grid;grid-template-columns:repeat(4,1fr);gap:12px;margin:20px 0}.cards strong{font-size:26px;display:block;color:#037970}em,small{font-size:14px;font-style:normal}.bar{display:flex;flex-wrap:wrap;align-items:center;gap:16px}.bar b{margin-right:auto}select,button{font:inherit;border:1px solid #a5b6c8;border-radius:7px;background:white;color:inherit;padding:6px}svg{width:100%;cursor:pointer}text{font-size:17px;fill:#425d75}table{width:100%;border-collapse:collapse}td,th{text-align:right;font-variant-numeric:tabular-nums;padding:7px;border-bottom:1px solid #dbe3eb}td:first-child,th:first-child{text-align:left}input{width:min(500px,65%);accent-color:#037970}summary{cursor:pointer}details{margin-top:16px;overflow-wrap:anywhere}@media(max-width:760px){.cards{grid-template-columns:1fr 1fr}section,.cards>div{padding:11px}text{font-size:24px}td,th{font-size:14px}main{padding:16px 3%}}
</style><main><header>SPORTTUTOR　 /　V16 → V16.1</header><h1>${run === "final" ? "交付包独立复验" : "后端优化首次复测"}</h1>
<p>${data[0].profile.stages[0]} 个家庭 · 每轮 ${data[0].rows.length} 分钟 · 每步等待 ${data[0].profile.thinkMs} ms · HikariCP 12 个连接 · 同机分时运行</p>
<div class="cards">${summary("rps", "平均吞吐", "次/秒")}${summary("p95", "整轮 P95", "ms")}${summary("p99", "整轮 P99", "ms")}${summary("meanAcquireMs", "平均借连接等待", "ms")}</div>
<section><div class="bar"><b id="axis"></b><span style="color:#a94f24">■ V16 基线</span><span style="color:#037970">■ 优化后</span><select id="metric" aria-label="展示指标">${metricList.map((m, i) => '<option value="' + i + '">' + m[1] + "</option>").join("")}</select></div>
<svg id="chart" viewBox="0 0 1100 360" role="img" aria-label="逐分钟对比，使用下方滑块查看数值"></svg>
<label class="bar"><strong id="moment"></strong><input id="minute" type="range" aria-label="查看分钟" min="1" max="${data[0].rows.length}" value="${1 + data[0].rows.findIndex((w) => w.p95 === Math.max(...data[0].rows.map((r) => r.p95)))}"></label>
<table><thead><tr><th>当前窗口</th><th>V16 基线</th><th>优化后</th></tr></thead><tbody id="details"></tbody></table></section>
<p>点击柱形或拖动滑块查看同一分钟。请求按开始时间归组。连接池约每 2 秒采样，数据库状态约每 10 秒采样，窗口边界取邻近快照。待发消息取窗口末最近一次业务采样。各分钟独立计分位数，整轮分位数按全部请求计算。</p>
<section><b>提交最慢的十秒窗口</b>
${data
  .map((x, i) => {
    const v = x.diagnostic.slowestCommitWindow;
    return (
      "<p>" +
      (i ? "优化后" : "基线") +
      "第 " +
      Math.round(v.from) +
      " 至 " +
      Math.round(v.to) +
      " 秒，平均 COMMIT " +
      n(v.commitAvgMs) +
      " ms，平均持有连接 " +
      n(v.holdMs) +
      " ms，平均等待 " +
      n(v.acquireMs) +
      " ms，峰值 " +
      v.pendingMax +
      " 人排队。</p>"
    );
  })
  .join("")}
<p>提交变慢时，事务占用连接更久。两轮提交最慢的时段不同，按分钟对齐便于比较负载进程，不能逐分钟推算优化收益。</p>
<b>尖峰窗口</b>${data.map((x, i) => "<p>" + (i ? "优化后" : "基线") + "有 " + x.diagnostic.secondsOver1s + " 个按请求开始时间分组的秒窗口 P95 超过 1 秒。分钟 P95 超过 1 秒的窗口为 " + (x.diagnostic.minutesOver1s.join("、") || "无") + "。</p>").join("")}<b>核账结果</b>${data.map((x, i) => "<p>" + (i ? "优化后" : "基线") + "共 " + n(x.summary.requests) + " 次请求，错误 " + x.summary.errors + " 次。检查 " + n(x.db.orders) + " 笔订单，支付 " + n(x.db.paid) + " 笔，关闭 " + n(x.db.closed) + " 笔，差异 " + x.db.mismatch + " 笔。</p>").join("")}
<details><summary>构建与压测驱动 SHA-256</summary><p>基线　${data[0].binary}</p><p>优化后　${data[1].binary}</p><p>相同驱动　${data[0].driver}</p></details></section>
<p>本地闭环模拟支付。单轮对比不能确定生产容量，也无法单独量化各项改动的贡献。</p></main>
<script>const data=${JSON.stringify(data)},metricList=${JSON.stringify(metricList)},n=${n.toString()};(${draw.toString()})();</script></html>`;
writeFileSync(
  new URL(run === "final" ? "持续压测最终复验.html" : "持续压测对比.html", dir),
  page,
);
