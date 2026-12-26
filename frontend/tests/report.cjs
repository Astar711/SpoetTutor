// Run offline after deploy/compare-profile.mjs. No QA server is needed.
const { chromium, expect } = require("@playwright/test");
const { pathToFileURL } = require("node:url");
const { resolve } = require("node:path");
(async () => {
  const b = await chromium.launch({ channel: "chrome", headless: true });
  try {
    const p = await b.newPage();
    const errors = [];
    p.on("pageerror", (e) => errors.push(e.message));
    for (const file of ["持续压测对比.html", "持续压测最终复验.html"]) {
      await p.goto(
        pathToFileURL(resolve(__dirname, "../../docs/verification/performance/", file)).href,
      );
      await expect(p.locator("#chart rect")).toHaveCount(31);
      await expect(p.locator("#moment")).toHaveText("第 9 分钟");
      for (let i = 0; i < 10; i++) {
        await p.locator("#metric").selectOption(String(i));
        await expect(p.locator("#chart rect")).toHaveCount(31);
        if (i === 9) await expect(p.locator("#axis")).toContainText("COMMIT");
        if (i === 5) await expect(p.locator("#axis")).toContainText("待发消息");
      }
      await p.locator("#minute").press("End");
      await expect(p.locator("#moment")).toHaveText("第 15 分钟");
      await p.locator("#metric").selectOption("0");
      await p.locator("#chart").click({ position: { x: 97, y: 70 } });
      await expect(p.locator("#moment")).toHaveText("第 1 分钟");
      await p.setViewportSize({ width: 390, height: 844 });
      expect(
        await p.evaluate(() => document.body.scrollWidth <= innerWidth),
      ).toEqual(true);
      expect(errors).toEqual([]);
      console.log(
        "PASS interactive comparison 15 minutes, ten metrics, timeline, chart click, mobile width",
        file,
      );
      await p.setViewportSize({ width: 1280, height: 720 });
    }
  } finally {
    await b.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
