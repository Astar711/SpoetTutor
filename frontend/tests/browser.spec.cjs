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
async function login(page, role, login, waitForQuota = false) {
  await page.locator(".pill").filter({ hasText: role }).first().click();
  await page.locator(".access input").nth(0).fill(login);
  await page.locator(".access input").nth(1).fill("Sprint2026!");
  if (waitForQuota) {
    const response = page.waitForResponse(
      (r) =>
        r.url().endsWith("/api/v1/login") && r.request().method() === "POST",
    );
    await click(page, "登录");
    // The complete browser suite can exceed the shared 40 login/register requests per minute.
    // Retry only an explicit 429 in the next fixed window. Never retry a rejected credential.
    if ((await response).status() === 429) {
      await expect(page.locator(".error")).toContainText("请求过于频繁");
      await new Promise((resolve) =>
        setTimeout(resolve, 61000 - (Date.now() % 60000)),
      );
      await click(page, "登录");
    }
  } else await click(page, "登录");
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
  await expect(page.locator(".metrics")).toContainText("待核对");
  const checked = page.waitForResponse("**/finance/summary");
  await click(page, "核对全部流水");
  expect((await checked).ok()).toBeTruthy();
  await expect(page.locator(".metrics")).not.toContainText("待核对");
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

test("V17 手机端按完整订单号查询、核对卡余额并试算退款", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page, "学员家庭", "parent");
  await click(page, "课时包");
  await page
    .locator(".card")
    .filter({ hasText: "耐力进阶" })
    .getByText("购买")
    .first()
    .click();
  await expect(page.locator(".notice")).toContainText("1300.00");
  const created = page.waitForResponse(
    (r) =>
      r.url().endsWith("/api/v1/orders") && r.request().method() === "POST",
  );
  await click(page, "确认下单");
  const { id } = await (await created).json();
  const paidList = page.waitForResponse(
    (r) =>
      r.url().includes("/api/v1/orders?") &&
      r.request().method() === "GET" &&
      r.status() === 200,
  );
  await click(page, "模拟支付");
  await click(page, "确认");
  await expect(page.locator(".order-board .card").first()).toContainText(
    "已收款",
  );
  const code = (await (await paidList).json()).items.find(
    (o) => o.id === id,
  ).code;
  await page.locator(".order-board input").first().fill(code);
  await click(page, "查询");
  await expect(page.locator(".order-board .card")).toHaveCount(1);
  await click(page, "订单详情");
  await expect(page.locator(".panel")).toContainText(code);
  await expect(page.locator(".panel")).toContainText("可用 10 次");
  await click(page, "关闭");
  await click(page, "申请退款");
  await expect(page.locator(".panel")).toContainText("可退 10");
  await page.locator(".panel input").first().fill("5");
  await expect(page.locator(".panel input").first()).toHaveValue("5");
  await click(page, "试算退款");
  await expect(page.locator(".panel")).toContainText("650.00");
  await expect(page.getByText("提交退款申请", { exact: true })).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
});

test("V17 翻页沿用已生效的条件，重新查询与重置回到首屏", async ({ page }) => {
  const who = "pages" + Date.now();
  const headers = { "X-Sport": "1" };
  const post = async (path, data) => {
    const res = await page.request.post("/api/v1/" + path, {
      headers: {
        ...headers,
        "Idempotency-Key": require("node:crypto").randomUUID(),
      },
      data,
    });
    expect(res.status()).toEqual(200);
    return res.json();
  };
  const auth = { login: who, password: "Sprint2026!" };
  await post("register", { ...auth, name: who });
  const user = await post("login", { ...auth, role: "STUDENT" });
  headers.Authorization = "Bearer " + user.token;
  const child = await post("commands/child", {
    name: who,
    age: 12,
    goal: "游泳",
  });
  for (let i = 0; i < 21; i++)
    await post("orders", {
      product: "2",
      child: child.id,
      expected: "1300.00",
    });
  await login(page, "学员家庭", who);
  await click(page, "订单");
  const board = page.locator(".order-board");
  const cards = board.locator(".card");
  await expect(cards).toHaveCount(20);
  await board.locator("input").nth(1).fill("未提交的条件");
  await click(page, "下一页");
  await expect(cards).toHaveCount(1);
  await expect(board.locator(".page-nav")).toContainText("第 2 页");
  await click(page, "上一页");
  await expect(cards).toHaveCount(20);
  await click(page, "查询");
  await expect(board).toContainText("没有匹配的订单");
  await click(page, "重置");
  await expect(cards).toHaveCount(20);
  await click(page, "刷新");
  await expect(board.locator(".page-nav")).toContainText("第 1 页");
});

test("V18 家庭查找课程、候补确认、支付后改期，课表按实际时间刷新", async ({
  page,
  request,
}) => {
  const { tag, post, p, createSlot, family } = await passFixture(page, request);
  const first = await createSlot("2086-01-05T10:00");
  const second = await createSlot("2086-01-06T10:00");
  const current = await family(tag);
  const holder = await family("h" + tag);
  const pending = await post(
    page.request,
    "orders",
    { product: p.id, child: holder.child, slot: first.id, expected: 150 },
    holder.token,
  );
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page, "学员家庭", tag);
  const board = page.locator(".booking-board");
  await board.locator("input").first().fill(tag);
  await click(page, "查询");
  await expect(board.locator(".card")).toHaveCount(2);
  await click(page, "排队候补");
  await click(page, "确认");
  await expect(board).toContainText("排队中");
  await post(
    page.request,
    "orders/" + pending.id + "/cancel",
    {},
    holder.token,
  );
  await click(page, "刷新");
  await expect(board).toContainText("轮到你了");
  await click(page, "确认预约");
  await expect(page.locator(".panel")).toContainText("150.00");
  await click(page, "确认下单");
  await click(page, "模拟支付");
  await click(page, "确认");
  await expect(page.locator(".order-board")).toContainText("已收款");
  await click(page, "课表");
  await expect(board).toContainText("2086-01-05");
  await click(page, "改期");
  await expect(board.locator(".available")).toHaveCount(1);
  await board.locator(".available").first().click();
  await expect(page.locator(".panel")).toContainText("2086-01-06");
  const submitted = page.waitForRequest(
    (r) => r.url().endsWith("/move") && r.method() === "POST",
  );
  await click(page, "确认");
  expect((await submitted).postDataJSON().expectedStarts).toMatch(
    /^2086-01-05[T ]/,
  );
  await expect(board).toContainText("2086-01-06");
  const stored = await page.request.get(
    "/api/v1/booking/entries?child=" + current.child,
    { headers: { Authorization: "Bearer " + current.token } },
  );
  expect(stored.status()).toBe(200);
  expect((await stored.json()).items[0].slot).toBe(second.id);
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
});

async function passFixture(page, request) {
  const tag = "lesson" + Date.now();
  const password = "Sprint2026!";
  const post = async (client, path, data, token) => {
    const headers = {
      "X-Sport": "1",
      "Idempotency-Key": require("node:crypto").randomUUID(),
    };
    if (token) headers.Authorization = "Bearer " + token;
    const result = await client.post("/api/v1/" + path, { headers, data });
    expect(result.status(), path).toBe(200);
    return result.json();
  };
  await post(request, "login", { login: "admin", password, role: "ADMIN" });
  const setup = (op, body) => post(request, "commands/" + op, body);
  const p = await setup("product", {
    name: tag,
    sport: "体能",
    kind: "SINGLE",
    price: 150,
    duration: 60,
    hold_minutes: 10,
    cancel_hours: 1,
  });
  const coach = await setup("account", {
    login: "tc" + Date.now(),
    name: "测试教练",
    role: "COACH",
    password,
    campus: 1,
    grade: "A",
    specialty: "体能",
    base: 0,
    rate: 30,
    commission: 0,
    premium: 0,
  });
  const v = await setup("venue", {
    campus: 1,
    opens: 0,
    closes: 24,
    capacity: 2,
    fee: 0,
    name: tag,
  });
  const createSlot = (starts) =>
    post(request, "booking/slots", {
      product: p.id,
      coach: coach.id,
      venue: v.id,
      starts,
    });
  const family = async (name) => {
    await post(page.request, "register", { login: name, password, name });
    const auth = await post(page.request, "login", {
      role: "STUDENT",
      login: name,
      password,
    });
    const child = await post(
      page.request,
      "commands/child",
      { name, age: 13, goal: "羽毛球" },
      auth.token,
    );
    return { token: auth.token, child: child.id };
  };
  return { tag, post, p, createSlot, family };
}

test("V19 手机端查卡、查看流水、提交延期、选卡抵扣和预约冻结", async ({
  page,
  request,
}) => {
  const { tag, post, createSlot, family } = await passFixture(page, request);
  const student = await family(tag);
  await createSlot(
    new Date(Date.now() + 87 * 86400000).toISOString().slice(0, 10) + "T10:00",
  );
  const order = await post(
    page.request,
    "orders",
    { product: "2", child: student.child, expected: "1300" },
    student.token,
  );
  await post(
    page.request,
    "orders/" + order.id + "/payments",
    {},
    student.token,
  );
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page, "学员家庭", tag);
  await click(page, "课时卡");
  const board = page.locator(".pass-board");
  await expect(board.locator(".card")).toContainText("余 10 次");
  await board.locator("input").first().fill("不存在的课程");
  await click(page, "查询");
  await expect(board).toContainText("暂无匹配的课时卡");
  await click(page, "重置");
  await click(page, "查看流水");
  await expect(board.locator(".panel")).toContainText("购卡发放 10 次");
  await click(page, "关闭");
  await click(page, "申请延期");
  await page.locator(".panel input").last().fill("外出训练");
  await click(page, "确认");
  await expect(board).toContainText("延期审核中");
  await click(page, "延期申请");
  await expect(board).toContainText("外出训练");
  await click(page, "选课");
  const lessons = page.locator(".booking-board");
  await lessons.locator("input").first().fill(tag);
  await click(page, "查询");
  await expect(lessons.locator(".card")).toHaveCount(1);
  await click(page, "预约");
  await expect(page.locator(".panel")).toContainText("150.00");
  const selector = page.locator(".pass-selector");
  await selector.locator(".pick").click();
  await selector.locator(".choice").filter({ hasText: "余 10 次" }).click();
  await expect(page.locator(".panel .notice .name")).toContainText("¥0.00");
  await click(page, "确认下单");
  await expect(page.locator(".order-board")).toContainText("已收款");
  await click(page, "课时卡");
  await expect(board.locator(".card")).toContainText("冻结 1");
  await click(page, "查看流水");
  await expect(board.locator(".panel")).toContainText("变更后余 9 次");
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
});

test("V20 成长档案按标准测评并跨记录比较，任务页保留班级教学", async ({
  page,
}) => {
  await login(page, "平台管理", "admin");
  const tag = "耐力" + Date.now();
  const band = await page.request.post("/api/v1/teaching/standards", {
    headers: { "Idempotency-Key": "grade-" + Date.now(), "X-Sport": "1" },
    data: {
      title: tag,
      season: 2026,
      region: "校测",
      direction: "LOW",
      target: "210",
      unit: "秒",
      scale: "210=100,240=80",
    },
  });
  expect(band.ok()).toBeTruthy();
  await click(page, "成长");
  for (const result of ["225", "210"]) {
    await click(page, "新增成长记录");
    const panel = page.locator(".panel");
    const picker = panel.locator(".teaching").last();
    await picker
      .getByText("手动记录，不套用评分标准", { exact: false })
      .click();
    await picker.getByText(tag, { exact: false }).click();
    await panel
      .locator(".field")
      .filter({ hasText: "实测成绩" })
      .locator("input")
      .fill(result);
    await panel
      .locator(".field")
      .filter({ hasText: "训练详情与建议" })
      .locator("input")
      .fill("耐力测试");
    await click(page, "确认");
    await expect(panel).toHaveCount(0);
    await expect(page.locator(".teaching .card").first()).toContainText(
      result + " 秒",
    );
  }
  await page.locator(".teaching .query input").fill(tag);
  await page
    .locator(".teaching .buttons")
    .getByText("测评", { exact: true })
    .click();
  const results = page.locator(".teaching .card");
  await expect(results).toHaveCount(2);
  await expect(results.first()).toContainText("较上次变化 -15.00秒");
  await expect(results.first()).toContainText("已达标");
  await expect(results.last()).toContainText("距目标 15.00秒");
  await click(page, "任务");
  await expect(page.locator(".teaching")).toContainText("全部任务");
  await expect(
    page.getByText("班级教学", { exact: false }).first(),
  ).toBeVisible();
});

test("V21 教练核对明细和历史版本，财务登记发放", async ({ page }) => {
  test.setTimeout(110000);
  const who = "wage" + Date.now(),
    period = "2025-07";
  await login(page, "平台管理", "admin", true);
  const post = async (path, data) => {
    const response = await page.request.post("/api/v1/" + path, {
      data,
      headers: {
        "X-Sport": "1",
        "Idempotency-Key": require("node:crypto").randomUUID(),
      },
    });
    expect(response.ok()).toBeTruthy();
    return (await response.json()).id;
  };
  const coach = await post("commands/account", {
    role: "COACH",
    login: who,
    name: who,
    password: "Sprint2026!",
    campus: 1,
    grade: "A",
    specialty: "体能",
    base: 3000,
    rate: 80,
    premium: 0,
    commission: 0,
  });
  await post("finance/adjustments", {
    coach,
    period,
    amount: "80.25",
    memo: "跨校区补差",
  });
  await post("finance/bills", { coach, period });
  await click(page, "退出登录");
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page, "教练", who, true);
  await click(page, "结算");
  const row = page.locator(".finance .card").filter({ hasText: who }).first();
  await expect(row).toContainText("3080.25");
  await click(page, "账单详情");
  await click(page, "查看该版明细");
  await expect(page.locator(".finance .card").first()).toContainText(
    "跨校区补差",
  );
  await click(page, "返回处理历史");
  await click(page, "返回账单");
  await click(page, "核对");
  await click(page, "确认");
  await expect(row).toContainText("已核对");
  await expect(page.locator(".finance")).not.toContainText("登记发放");
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  await click(page, "退出登录");
  await page.setViewportSize({ width: 1366, height: 850 });
  await login(page, "财务", "finance", true);
  await click(page, "结算");
  await page.locator(".finance .keyword input").fill(who);
  await page.locator(".finance").getByText("查询", { exact: true }).click();
  await row.getByText("登记发放", { exact: true }).click();
  await page.locator(".panel input").fill("proof-" + who);
  await click(page, "确认");
  await expect(row).toContainText("已发放");
  await expect(row).not.toContainText("登记发放");
  await row.getByText("账单详情").click();
  await expect(page.locator(".finance .card")).toHaveCount(3);
  await expect(page.locator(".finance .card").first()).toContainText(
    "proof-" + who,
  );
});

test("V22–V26 资源状态、产品调价、营销与账号查询、工单历史", async ({
  page,
}) => {
  test.setTimeout(115000);
  await login(page, "平台管理", "admin", true);
  const name = "试点" + Date.now();
  const write = async (path, data) => {
    const response = await page.request.post("/api/v1/" + path, {
      headers: {
        "X-Sport": "1",
        "Idempotency-Key": require("crypto").randomUUID(),
      },
      data,
    });
    expect(response.status()).toBe(200);
    return (await response.json()).id;
  };
  await write("resources/venues", {
    campus: 1,
    name,
    fee: "0",
    opens: 0,
    closes: 24,
    capacity: 5,
  });
  await write("courses", {
    name,
    kind: "SINGLE",
    sport: "篮球",
    duration: 60,
    price: "120",
    cancel_hours: 1,
    hold_minutes: 10,
  });
  const id = await write("support/tickets", { body: name });
  await write("support/tickets/" + id + "/replies", {
    revision: 0,
    reply: "已受理",
  });
  await write("support/tickets/" + id + "/replies", {
    revision: 1,
    reply: "处理完成",
  });
  const board = page.locator(".directory");
  const card = board.locator(".card").filter({ hasText: name });
  const search = async (value) => board.locator(".search input").fill(value);
  await click(page, "场地");
  await click(page, "场地列表");
  await search(name);
  await card.getByText("停用", { exact: true }).click();
  await click(page, "确认");
  await expect(card).toContainText("已停用");
  await click(page, "课程");
  await search(name);
  await card.getByText("调价", { exact: true }).click();
  await page.locator(".panel input").first().fill("135");
  await page.locator(".panel input").last().fill("调价验证");
  await click(page, "确认");
  await expect(card).toContainText("135.00");
  await click(page, "优惠");
  await click(page, "优惠券");
  await expect(board.locator(".error")).toHaveCount(0);
  await click(page, "账号");
  await search("admin");
  await expect(board.locator(".card").first()).toContainText("admin");
  await click(page, "客服");
  await search(name);
  await expect(card).toContainText("处理完成");
  await card.getByText("回复历史").click();
  await expect(card.locator(".history")).toContainText("已受理");
  await card.getByText("关闭工单").click();
  await click(page, "确认");
  await expect(card).toContainText("已关闭");
});

test("V29 快速切页丢弃过期响应，首页不加载旧聚合接口", async ({ page }) => {
  test.setTimeout(110000);
  const reads = [];
  page.on("request", (request) => reads.push(request.url()));
  await login(page, "平台管理", "admin", true);
  const first = page.waitForRequest("**/workspace?section=ROSTER&paged=true");
  let resume;
  const gate = new Promise((resolve) => {
    resume = resolve;
  });
  await page.route("**/workspace?section=ROSTER&paged=true", async (route) => {
    const response = await route.fetch();
    await gate;
    await route.fulfill({ response });
  });
  await click(page, "学员");
  await first;
  await click(page, "订单");
  await expect(page.locator(".headline")).toHaveText("订单");
  const finished = page.waitForResponse(
    "**/workspace?section=ROSTER&paged=true",
  );
  resume();
  await finished;
  await click(page, "退款");
  await expect(page.locator(".headline")).toHaveText("退款");
  expect(reads.some((url) => url.includes("/dashboard"))).toBeFalsy();
  expect(reads.some((url) => url.includes("section=POLICIES"))).toBeFalsy();
});

test("V30 监控、投递与审计各自分页", async ({ page }) => {
  test.setTimeout(110000);
  await login(page, "平台管理", "admin", true);
  await click(page, "监控");
  await expect(page.locator(".directory")).toContainText("未投递消息数");
  await click(page, "投递");
  await click(page, "待发消息");
  await expect(page.locator(".headline")).toHaveText("投递");
  await click(page, "审计");
  const cards = page.locator(".directory .card");
  await expect(cards).toHaveCount(20);
  await click(page, "加载更多");
  await expect(cards).toHaveCount(40);
  await expect(page.locator(".error")).toHaveCount(0);
});

test("V29 列表刷新期间保留最后一次导航点击", async ({ page }) => {
  test.setTimeout(110000);
  await login(page, "平台管理", "admin", true);
  await click(page, "订单");
  const board = page.locator(".order-board");
  await expect(board.locator(".card").first()).toBeVisible();
  let release;
  const gate = new Promise((resolve) => {
    release = resolve;
  });
  const started = page.waitForRequest("**/orders?*");
  await page.route("**/orders?*", async (route) => {
    const response = await route.fetch();
    await gate;
    await route.fulfill({ response });
  });
  await click(page, "刷新");
  await started;
  await click(page, "场地");
  await click(page, "课表");
  release();
  await expect(page.locator(".headline")).toHaveText("课表");
  await expect(page.locator(".booking-board")).toBeVisible();
});
