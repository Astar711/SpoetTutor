// Offline diagnostic viewer smoke test, using the same headless Chrome as the product tests.
const { chromium, expect } = require("@playwright/test");
const { pathToFileURL } = require("node:url");
const { resolve } = require("node:path");

(async () => {
  const b = await chromium.launch({ channel: "chrome", headless: true });
  try {
    const p = await b.newPage();
    const errors = [];
    p.on("pageerror", (e) => errors.push(e.message));
    const file = resolve(__dirname, "../../docs/verification/performance/io161/index.html");
    await p.goto(pathToFileURL(file).href);
    await expect(p.locator("canvas")).toHaveCount(6);
    await expect(p.locator("#results tr")).toHaveCount(21);
    await expect(p.locator("#cards")).toContainText("整轮 P99");
    const summary = require("../../docs/verification/performance/io161/summary.json");
    for (const [i, name] of ["before", "after"].entries()) {
      const measurements = require(
        "../../docs/verification/performance/io161/" + name + "/layers.json",
      );
      await p.locator("#" + name).click();
      await expect(p.locator("#" + name)).toHaveAttribute(
        "aria-pressed",
        "true",
      );
      await expect(p.locator("#moment")).toContainText(
        measurements.peak.second.toLocaleString("zh-CN", {
          maximumFractionDigits: 2,
        }),
      );
      await expect(
        p
          .locator("#results tr")
          .filter({ hasText: "业务请求" })
          .locator("td")
          .nth(i + 1),
      ).toHaveText(summary.requests[i].toLocaleString("zh-CN"));
      await p.locator("#tail").click();
      await expect(p.locator("#v1")).not.toContainText("无采样");
      await p.locator("#tick").press("Home");
      await expect(p.locator("#tick")).toHaveValue("0");
      await p.locator("#c5").click();
      await expect(p.locator("#tick")).not.toHaveValue("0");
      await p.locator("#slow").click();
      await expect(p.locator("#v2")).toContainText(
        measurements.peak.commitMs.toLocaleString("zh-CN", {
          maximumFractionDigits: 2,
        }),
      );
    }
    await p.setViewportSize({ width: 390, height: 850 });
    await expect(p.locator("#c10")).toBeVisible();
    expect(
      await p.evaluate(() => document.body.scrollWidth <= innerWidth),
    ).toBe(true);
    expect(errors).toEqual([]);
    console.log(
      "PASS offline paired viewer, six time series, both runs, table, peak selectors, slider, mobile width",
    );
  } finally {
    await b.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
