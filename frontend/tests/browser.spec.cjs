const { test, expect } = require("@playwright/test");
const errors = [];
test.beforeEach(async ({ page }) => {
  errors.length = 0;
  page.on("pageerror", (e) => errors.push(e.message));
  await page.goto("/");
});
test.afterEach(() => expect(errors).toEqual([]));
async function click(page, text) {
  await page.getByText(text, { exact: true }).first().click();
}
async function login(page, role, login) {
  await page.locator(".pill").filter({ hasText: role }).first().click();
  await page.locator(".access input").nth(0).fill(login);
  await page.locator(".access input").nth(1).fill("Sprint2026!");
  await click(page, "登录");
  await expect(page.locator(".identity")).toContainText(role);
}
test("学员手机选课、试算、下单、支付、查看卡和退出", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.screenshot({ path: "reports/login.png" });
  await login(page, "学员家庭", "parent");
  await expect(page.locator(".card").first()).toBeVisible();
  await page.screenshot({ path: "reports/mobile.png" });
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  await click(page, "课时包");
  await page
    .locator(".card")
    .filter({ hasText: "耐力进阶" })
    .getByText("购买")
    .first()
    .click();
  await expect(page.locator(".notice")).toContainText("1300.00");
  await click(page, "确认下单");
  await click(page, "模拟支付");
  await click(page, "确认");
  await expect(page.locator(".card").first()).toContainText("已收款");
  await click(page, "课时卡");
  await expect(page.locator(".card").first()).toContainText("余 10 次");
  await click(page, "退出登录");
  await expect(page.locator(".access input").nth(0)).toBeVisible();
});
test("管理后台全部菜单，添加校区和搜索", async ({ page }) => {
  await login(page, "平台管理", "admin");
  await page.screenshot({ path: "reports/admin.png" });
  for (const item of await page.locator(".navitem").all()) {
    const name = await item.innerText();
    await item.click();
    await expect(page.locator(".headline")).toHaveText(name);
  }
  await click(page, "场地");
  await click(page, "新增校区");
  const name = "东湖" + Date.now();
  await page.locator(".panel input").first().fill(name);
  await page.locator(".panel input").last().fill("湖心路 10 号");
  await click(page, "确认");
  await expect(page.locator(".panel")).toHaveCount(0);
  await page.locator(".search input").fill(name);
  await expect(page.locator(".card")).toHaveCount(1);
});
test("教练移动端权限和成长页面", async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  await login(page, "教练", "coach");
  await expect(page.locator(".nav")).not.toContainText("收支");
  await click(page, "成长");
  await click(page, "新增成长记录");
  await expect(page.locator(".panel")).toContainText("测评");
  await click(page, "关闭");
  await click(page, "结算");
  await expect(page.locator(".content")).toContainText("邀请码");
});
test("财务对账与登录失败分支", async ({ page }) => {
  await page.locator(".access input").nth(0).fill("invalid");
  await page.locator(".access input").nth(1).fill("invalid");
  await click(page, "登录");
  await expect(page.locator(".error")).toBeVisible();
  await login(page, "财务", "finance");
  await expect(page.locator(".content")).toContainText("对账差异");
  await expect(page.locator(".nav")).not.toContainText("学员");
});

test("连续改填账号密码后立即提交，财务身份用最后一组值", async ({ page }) => {
  // One browser task deterministically exercises the H5 throttled v-model window.
  const result = page.waitForResponse(
    (r) => r.url().endsWith("/api/v1/login") && r.request().method() === "POST",
  );
  await page.locator(".access").evaluate((root) => {
    root.querySelector(".pill:last-child").click();
    const inputs = root.querySelectorAll("input");
    for (const pair of [
      ["invalid", "invalid"],
      ["finance", "Sprint2026!"],
    ]) {
      pair.forEach((text, i) => {
        inputs[i].value = text;
        inputs[i].dispatchEvent(new Event("input", { bubbles: true }));
      });
    }
    root.querySelector(".primary").click();
  });
  expect((await result).status()).toBe(200);
  await expect(page.locator(".identity")).toContainText("财务");
  await expect(page.locator(".content")).toContainText("对账差异");
});

test("学生提交训练与后台点评，跨角色核对结果", async ({ page }) => {
  const who = "student" + Date.now();
  const password = "Browser-QA-2026";
  const headers = { "X-Sport": "1" };
  const student = await page.request.post("/api/v1/register", {
    headers,
    data: { login: who, name: who, password },
  });
  expect(student.ok()).toBeTruthy();
  const auth = await (
    await page.request.post("/api/v1/login", {
      headers,
      data: { login: who, role: "STUDENT", password },
    })
  ).json();
  const child = await page.request.post("/api/v1/commands/child", {
    headers: {
      ...headers,
      Authorization: "Bearer " + auth.token,
      "Idempotency-Key": "child-" + who,
    },
    data: { name: who, age: 12, goal: "跳高" },
  });
  const id = (await child.json()).id;
  await login(page, "平台管理", "admin");
  const assign = await page.request.post("/api/v1/commands/assign", {
    headers: { ...headers, "Idempotency-Key": "task-" + who },
    data: {
      child: id,
      title: who,
      details: "完成训练",
      due: "2099-10-10T10:00",
    },
  });
  expect(assign.ok()).toBeTruthy();
  await click(page, "退出登录");
  await page.setViewportSize({ width: 390, height: 844 });
  await page.locator(".pill").filter({ hasText: "学员家庭" }).first().click();
  await page.locator(".access input").nth(0).fill(who);
  await page.locator(".access input").nth(1).fill(password);
  await click(page, "登录");
  await click(page, "任务");
  await click(page, "提交打卡");
  await page.locator(".panel input").fill("练习了三组");
  await click(page, "确认");
  await expect(page.locator(".card").first()).toContainText("练习了三组");
  await click(page, "退出登录");
  await page.setViewportSize({ width: 1366, height: 850 });
  await login(page, "平台管理", "admin");
  await click(page, "任务");
  const task = page.locator(".card").filter({ hasText: who }).first();
  await task.getByText("点评", { exact: true }).click();
  await page.locator(".panel input").fill("下次复测");
  await click(page, "确认");
  await expect(task).toContainText("已点评");
  await page.screenshot({ path: "reports/tasks.png" });
});
test("费用更正保留原记录，刷新后冲销不可重复", async ({ page }) => {
  await login(page, "财务", "finance");
  await click(page, "登记支出");
  const ref = "racket" + Date.now();
  await page.locator(".panel input").nth(-2).fill("36.50");
  await page.locator(".panel input").last().fill(ref);
  await click(page, "确认");
  const line = page.locator(".card").filter({ hasText: ref }).first();
  await line.getByText("冲销支出").click();
  await page.locator(".panel input").fill("费用录错");
  await click(page, "确认");
  await expect(line).toContainText("已冲销");
  await expect(line).not.toContainText("冲销支出");
  await click(page, "对账");
  await expect(page.locator(".headline")).toHaveText("对账");
});

test("学员粘贴预检，重复行不提交", async ({ page }) => {
  await login(page, "平台管理", "admin");
  await click(page, "学员");
  await click(page, "批量导入学员");
  const value = "parent\t佐" + Date.now() + "\t13\t篮球";
  const area = page.locator(".panel textarea").first();
  await area.fill(value + "\n" + value);
  await click(page, "预检");
  await expect(page.locator(".notice")).toContainText("姓名重复");
  await area.fill(value);
  // Wait for the textarea update to invalidate the previous (mixed) preview.
  await expect(page.locator(".panel .notice")).toHaveCount(0);
  await click(page, "预检");
  await expect(page.locator(".notice")).toContainText("可导入");
  await click(page, "确认整批导入");
  await expect(page.locator(".panel")).toHaveCount(0);
});

test("新建只读模板、委派财务登录和菜单裁剪", async ({ page }) => {
  await login(page, "平台管理", "admin");
  await click(page, "权限");
  await click(page, "新建权限模板");
  const template = "limited" + Date.now();
  await page.locator(".panel input").first().fill(template);
  await page
    .locator(".panel .rights")
    .getByText("订单与退款", { exact: true })
    .click();
  await page.locator(".panel input").last().fill("验收只读");
  await click(page, "确认");
  await expect(page.locator(".panel")).toHaveCount(0);
  const me = await (await page.request.get("/api/v1/dashboard")).json();
  const policy = me.policies.find((x) => x.name === template);
  expect(policy.rights_csv).toEqual("tradeRead");
  const created = await page.request.post("/api/v1/commands/account", {
    headers: { "X-Sport": "1", "Idempotency-Key": template },
    data: {
      login: template,
      name: template,
      password: "Sprint2026!",
      role: "FINANCE",
      policy: policy.id,
      reason: "测试",
    },
  });
  expect(created.ok()).toBeTruthy();
  await click(page, "监控");
  await expect(page.locator(".content")).toContainText("未投递消息数");
  await page.screenshot({ path: "reports/monitor.png" });
  await click(page, "退出登录");
  await login(page, "财务", template);
  await expect(page.locator(".nav")).not.toContainText("收支");
  await click(page, "订单");
  await expect(page.locator(".content")).not.toContainText("导出订单");
  await click(page, "退款");
  await expect(page.locator(".content")).not.toContainText("确认退款");
});
test("家庭共享缺省为摘要，后台材料显式查阅", async ({ page }) => {
  await login(page, "学员家庭", "parent");
  await click(page, "家庭");
  await click(page, "邀请家长");
  await expect(page.locator(".panel")).toContainText("仅课程摘要");
  await expect(page.locator(".panel")).not.toContainText(
    "允许查看这些记录中的照片",
  );
  await click(page, "关闭");
  await click(page, "退出登录");
  await login(page, "平台管理", "admin");
  await click(page, "学员");
  await click(page, "查阅紧急资料");
  await click(page, "确认");
  await expect(page.locator(".panel")).toContainText("阅毕关闭");
  await click(page, "阅毕关闭");
  await expect(page.locator(".panel")).toHaveCount(0);
});

test("家庭注销前检查、重新登录和撤回", async ({ page }) => {
  const who = "cancel" + Date.now();
  const r = await page.request.post("/api/v1/register", {
    headers: { "X-Sport": "1" },
    data: { login: who, password: "Sprint2026!", name: who },
  });
  expect(r.ok()).toBeTruthy();
  await login(page, "学员家庭", who);
  await click(page, "隐私");
  await click(page, "注销前检查");
  await click(page, "检查未完事项");
  const panel = page.locator(".panel");
  await expect(panel).toContainText("交易及必要审计保留");
  await panel.locator("input").first().fill(who);
  await panel.locator("input").last().fill("Sprint2026!");
  await click(page, "确认申请注销");
  await expect(page.locator(".access")).toBeVisible();
  await login(page, "学员家庭", who);
  await expect(page.locator(".headline")).toHaveText("隐私");
  await click(page, "撤回注销");
  await click(page, "确认");
  await expect(page.locator(".access")).toBeVisible();
  await login(page, "学员家庭", who);
  await click(page, "隐私");
  await expect(page.locator(".content")).toContainText("已撤回");
});

test("主管理员确认注销，需要显式输入确认语，结果可追溯", async ({ page }) => {
  const who = "approve" + Date.now(),
    headers = { "X-Sport": "1" },
    password = "Sprint2026!";
  const sign = await page.request.post("/api/v1/register", {
    headers,
    data: { login: who, password, name: who },
  });
  expect(sign.ok()).toBeTruthy();
  const session = await page.request.post("/api/v1/login", {
    headers,
    data: { login: who, password, role: "STUDENT" },
  });
  const token = (await session.json()).token;
  const pending = await page.request.post("/api/v1/closure", {
    headers: { ...headers, Authorization: "Bearer " + token },
    data: { confirm: who, password },
  });
  expect(pending.ok()).toBeTruthy();
  const id = (await pending.json()).id;
  await login(page, "平台管理", "admin");
  await click(page, "注销审核");
  const row = page
    .locator(".card")
    .filter({ has: page.getByText(new RegExp("申请 #" + id + "$")) });
  await expect(row).toHaveCount(1);
  await expect(async () => {
    if (!(await row.innerText()).includes("复核并注销"))
      await page.getByText("刷新", { exact: true }).first().click();
    await expect(row).toContainText("复核并注销", { timeout: 1000 });
  }).toPass({ timeout: 16000, intervals: [1200] });
  await row.getByText("复核并注销").click();
  const panel = page.locator(".panel");
  await expect(panel).toContainText("此操作不可恢复");
  await panel.locator("input").fill("注销并清除");
  await panel.getByText("确认", { exact: true }).click();
  await expect(row).toContainText("已注销");
  await expect(row).not.toContainText("复核并注销");
  await click(page, "监控");
  await expect(page.locator(".grid")).toContainText("密钥版本 v");
});
