import { kinds, roles, day } from "./model";
const option = (id, label) => ({ id, label });
const choices = (map) => Object.entries(map).map(([k, v]) => option(k, v));
const blank = option("", "不选择");
export const titles = {
  policy: "新建权限模板",
  offer: "新增早鸟价",
  child: "添加学员",
  importRoster: "批量导入学员",
  password: "修改密码并退出所有设备",
  assign: "布置训练",
  block: "休假或维护",
  standard: "配置评分标准",
  campus: "新增校区",
  venue: "添加场地",
  account: "开通身份",
  product: "发布课程",
  schedule: "安排课次",
  campaign: "新建优惠券",
  ticket: "联系客服",
  announce: "发布全站公告",
  request: "发起需求",
  record: "新增成长记录",
  bill: "生成月结单",
  adjust: "课酬调整",
  expense: "登记支出",
  order: "核对订单",
  assistant: "选课助手",
};
export function forms(d, op, v, row) {
  const list = (key, fn = (x) => x.name) =>
    (d[key] || []).map((x) => option(x.id, fn(x)));
  const fields = [];
  function add(key, title, options, initial = "") {
    fields.push({
      key,
      title,
      options,
      initial: initial || options?.[0]?.id || "",
    });
  }
  const kids = list("children", (x) => x.name + " · " + x.goal);
  const teachers = list("coaches");
  const products = list("products");
  const parents = (d.accounts || d.families || [])
    .filter((x) => x.roles?.includes("STUDENT"))
    .map((x) => option(x.id, x.name + " · " + (x.login || "#" + x.id)));
  const yes = choices({ 0: "否", 1: "是" });
  const campus = () => add("campus", "校区", list("campuses"));
  const price = (key, title, n = "0") => add(key, title, null, n);
  const child = () => add("child", "上课学员", kids);
  const time = "YYYY-MM-DD HH:mm";
  const modes = choices({
    LESSON: "按节",
    PERSON: "按人",
    PERCENT: "按履约金额百分比",
  });
  const methods = choices({ CASH: "现金", TRANSFER: "转账", QR: "扫码" });
  const field = (key, title) => add(key, title, null, String(row[key] ?? ""));
  function templatePicker(kind) {
    const options = (d.policies || [])
      .filter((p) => p.kind === kind)
      .map((p) => option(p.id, p.name));
    if (kind !== "ADMIN") options.unshift(option("", "该身份全部内置权限"));
    add("policy", "权限模板", options, row.policy_id || "");
    add("from", "任职开始 " + time + "（可空）", null, day(row.valid_from));
    add("until", "任职结束 " + time + "（可空）", null, day(row.valid_until));
    add("reason", "授权或变更原因");
  }
  if (op === "requestClosure") {
    add("confirm", "再次输入登录账号");
    add("password", "当前密码");
  } else if (op === "reviewClosure") {
    if (v.decision === "REJECT")
      add(
        "code",
        "原因",
        choices({
          IDENTITY: "身份待核实",
          DISPUTE: "存在争议",
          OTHER: "请联系客服",
        }),
      );
    else add("confirm", "此操作不可恢复，请输入「注销并清除」");
  } else if (op === "policy") {
    if (!row.id)
      add(
        "kind",
        "身份",
        choices({
          FINANCE: roles.FINANCE,
          CAMPUS: roles.CAMPUS,
          COACH: roles.COACH,
          ADMIN: "委派管理员",
        }),
      );
    field("name", "模板名称");
    add("rights", "只授予勾选的权限", null, row.rights_csv || "");
    add("reason", "设置原因");
  } else if (op === "authorize") templatePicker(row.kind);
  else if (op === "emergency")
    add(
      "reason",
      "查阅依据 · 每次均留痕",
      choices({ EMERGENCY: "紧急联系", GUARDIAN_REQUEST: "家长要求核对" }),
    );
  else if (op === "threshold") {
    price("threshold", "达到此数值时告警", String(row.threshold_value));
    add("reason", "变更原因");
  } else if (
    ["extend", "extendDecision", "acknowledge", "pauseOffer"].includes(op)
  ) {
    if (op === "extend") price("days", "申请天数 · 每张卡累计最多90天", "7");
    add("reason", op === "acknowledge" ? "处理说明" : "原因与依据");
  } else if (op === "offer") {
    add("product", "对应产品", products);
    add("name", "活动名称");
    price("price", "早鸟教学价（不含场地及溢价）", "100");
    price("capacity", "总名额", "10");
    price("per_family", "每户限购", "1");
    add("stackable", "允许再用优惠券", yes);
    add("starts", "开始 " + time);
    add("ends", "截止 " + time);
  } else if (op === "importRoster")
    add(
      "sheet",
      "从表格粘贴四列，不含表头 · 家庭账号、姓名、年龄、目标（最多 50 行）",
    );
  else if (op === "password") {
    add("old", "当前密码");
    add("password", "新密码，至少 10 位");
  } else if (op === "invite") {
    add("login", "另一位家长账号");
    add(
      "scope",
      "共享内容",
      choices({
        SUMMARY: "仅课程摘要",
        NEW: "确认后新增的成长记录",
        ALL: "包括历史成长记录",
      }),
    );
    if (v.scope !== "SUMMARY")
      add("media", "另行允许查看这些记录中的照片", yes);
    add("expires", "截止 " + time + "（可空，随时可解除）");
  } else if (op === "editChild") {
    for (const [k, t] of Object.entries({
      name: "姓名",
      age: "年龄",
      grade: "年级",
      foundation: "运动基础",
      goal: "训练目标",
      contact: "紧急联系方式",
      caution: "训练注意事项",
    }))
      if (d.me.role === "STUDENT" || !["contact", "caution"].includes(k))
        field(k, t);
    if (d.me.role === "STUDENT")
      add(
        "share_caution",
        "允许授课教练查看训练注意事项",
        yes,
        String(row.share_caution || 0),
      );
  } else if (
    [
      "accountState",
      "revoke",
      "rejectOffline",
      "clearReceipt",
      "hide",
      "reverseExpense",
      "retryJob",
      "retryEvent",
      "decide",
    ].includes(op)
  )
    add("reason", op === "decide" ? "审核说明（选填）" : "操作原因与依据");
  else if (op === "simulate")
    add(
      "scenario",
      "本地渠道场景",
      choices({
        DELAY: "延迟通知",
        LOST: "丢失通知，等待补查",
        FAIL: "支付失败",
        CANCEL: "放弃付款",
        MISMATCH: "模拟金额异常",
      }),
    );
  else if (op === "settle" && row.state === "EXCEPTION")
    add("reason", "金额异常冲回原因");
  else if (op === "payout") {
    add("method", "实际退款方式", methods);
    field("amount", "已退款金额");
    add("proof", "付款凭证编号");
  } else if (op === "watch") child();
  else if (op === "block") {
    add("kind", "类型", choices({ COACH: "教练休假", VENUE: "场地维护" }));
    add("resource_id", "资源", v.kind === "VENUE" ? list("venues") : teachers);
    add("starts", "开始 " + time);
    add("ends", "结束 " + time);
    add("reason", "原因");
  } else if (op === "reschedule") {
    add("starts", "新上课时间 " + time);
    add("reason", "改课原因，通知所有学员");
  } else if (op === "qualification") {
    add(
      "strict_shift",
      "每节课都必须位于已登记的排班内",
      yes,
      String(row.strict_shift || 0),
    );
    add(
      "qualified_until",
      "资质有效至 " + time + "（可空）",
      null,
      day(row.qualified_until),
    );
    add("reason", "资质核验和排班变更依据");
  } else if (op === "mediaConsent" && +v.blocked) {
    add("confirm", "清除该学员全部照片并禁止后续上传。请输入学员姓名确认");
  } else if (op === "rates") {
    add("pay_mode", "计费方式 · 新排课生效", modes, row.pay_mode);
    for (const [key, label] of Object.entries({
      base: "月底薪",
      rate: "课酬（元或百分比）",
      commission: "招生提成百分比",
      premium: "私教加价",
      buffer_minutes: "跨场地间隔分钟",
      credentials: "资质编号",
    }))
      field(key, label);
    add("reason", "调整依据");
  } else if (op === "standard") {
    add("region", "地区和适用人群");
    add("season", "年份", null, String(new Date().getFullYear()));
    add("title", "项目");
    add("unit", "单位");
    add(
      "direction",
      "优劣方向",
      choices({ LOW: "越低越好", HIGH: "越高越好" }),
    );
    add("target", "目标成绩");
    add("scale", "阈值=分数，例 230=100,260=80,300=60");
  } else if (op === "assign") {
    if (!v.slot) child();
    add("title", "任务标题");
    add("details", "训练内容与提交要求");
    add("due", "截止 " + time);
  } else if (op === "submitTask")
    add("body", "完成情况 · 提交后可在成长页附图");
  else if (op === "commentTask" || op === "finishAll")
    add(
      "feedback",
      op === "finishAll" ? "仅对已签到学员统一完课并反馈" : "点评",
    );
  else if (op === "assignTicket")
    add(
      "assignee",
      "平台负责人",
      (d.accounts || [])
        .filter((x) => x.roles?.includes("ADMIN") && +x.enabled)
        .map((x) => option(x.id, x.name)),
    );
  else if (op === "shift") {
    add("coach", "教练", teachers);
    add("starts", "开始 " + time);
    add("ends", "结束 " + time);
    price("weeks", "每周同一时段，共几周", "1");
  } else if (op === "price") {
    price("price", "调整后价格", String(row.price));
    add("reason", "调价原因");
  } else if (op === "child") {
    if (d.me.role === "ADMIN") add("parent", "绑定家庭", parents);
    add("name", "姓名");
    add("age", "年龄");
    add("goal", "训练目标");
    add("contact", "紧急联系方式（选填）");
    add("caution", "训练注意事项（选填）");
    if (d.me.role === "STUDENT")
      add("share_caution", "允许授课教练查看训练注意事项", yes);
  } else if (op === "campus") {
    add("name", "校区名");
    add("address", "地址");
  } else if (op === "venue") {
    campus();
    add("name", "场地名称");
    add("address", "场地详细地址");
    add("shared", "可共享容量", yes);
    price("capacity", "人数上限", "12");
    price("fee", "每节场地费");
    price("opens", "开放整点", "7");
    price("closes", "关闭整点", "22");
  } else if (op === "account") {
    add(
      "role",
      "身份",
      choices({
        COACH: roles.COACH,
        STUDENT: roles.STUDENT,
        CAMPUS: roles.CAMPUS,
        FINANCE: roles.FINANCE,
        ADMIN: "委派管理员",
      }),
    );
    add("uid", "为已有账号添加身份", [
      blank,
      ...list("accounts", (x) => x.name + " · " + (x.login || "#" + x.id)),
    ]);
    if (!v.uid) {
      add("login", "登录账号");
      add("password", "初始密码（至少 10 位）");
      add("name", "姓名");
    }
    if (["COACH", "CAMPUS"].includes(v.role)) campus();
    if (
      v.role === "ADMIN" ||
      (v.role !== "STUDENT" && d.policies?.some((p) => p.kind === v.role))
    ) {
      if (v.role !== "ADMIN") add("restricted", "开通时限制权限或期限", yes);
      if (v.role === "ADMIN" || +v.restricted) templatePicker(v.role);
    }
    if (v.role === "COACH") {
      add("grade", "教练等级");
      add("specialty", "资质与专项");
      price("base", "月薪（兼职填 0）");
      add("pay_mode", "计费方式", modes);
      price("rate", "课酬（元或百分比）");
      price("buffer_minutes", "跨场地间隔分钟");
      add("credentials", "资质编号");
      price("premium", "每次私教溢价");
      price("commission", "招生提成百分比");
    }
  } else if (op === "product") {
    add("kind", "形式", choices(kinds));
    add("name", "课程名称");
    add("sport", "运动项目（与适用卡一致）");
    add("eligible_grades", "限定教练等级（英文逗号分隔，留空不限）");
    price("price", "产品总价", "150");
    price("duration", "每节分钟", "60");
    if (["PACK", "CLASS"].includes(v.kind)) price("units", "总次数", "10");
    if (v.kind === "PACK") {
      add("coach", "指定教练（留空为通用卡）", [blank, ...teachers]);
      price("valid_days", "有效天数", "180");
      add("free_venue", "免场地费", yes);
      if (!+v.free_venue) price("venue_credit", "每次抵扣场地费 · 不结转");
      add("eligible_venues", "限定场地编号（英文逗号分隔，留空不限）");

      add("allow_partial", "允许部分退次", yes, "1");
    }
    if (v.kind === "CLASS") add("allow_partial", "允许中途退班", yes, "1");
    add("return_coupon", "全额退款时返券", yes, "1");
    price("cancel_hours", "开课前可取消小时数", "2");
    price("hold_minutes", "待支付保留分钟", "15");
  } else if (op === "schedule") {
    add(
      "product",
      "课程",
      d.products
        .filter((x) => x.kind !== "PACK" && +x.active)
        .map((x) => option(x.id, x.name)),
    );
    const p = d.products.find((x) => x.id === v.product);
    add("coach", "教练", teachers);
    add("venue", "场地", [...list("venues"), blank]);
    if (!v.venue) add("place", "已协商的自备场地地址");
    add("starts", "开课 " + time);
    if (p?.kind !== "SINGLE") price("capacity", "班级人数", "8");
    if (p?.kind === "CLASS") price("step", "两课相隔天数", "7");
    if (p?.kind === "GROUP") {
      price("minimum", "最低成团人数", "2");
      add("deadline", "截止 " + time);
    }
  } else if (op === "order") {
    child();
    const passes = (d.passes || []).filter(
      (x) =>
        x.child === v.child &&
        x.available > 0 &&
        x.sport === row.sport &&
        x.duration === row.duration &&
        (!x.coach || x.coach === row.coach) &&
        (!x.eligible_venues ||
          x.eligible_venues.split(",").includes(row.venue)) &&
        (!x.eligible_grades ||
          x.eligible_grades
            .split(",")
            .includes(d.coaches.find((c) => c.id === row.coach)?.grade)) &&
        x.expires > row.starts,
    );
    if (row.kind === "SINGLE")
      add("pass_id", "使用课时卡", [
        blank,
        ...passes.map((x) =>
          option(x.id, x.title + " · 余 " + x.available + " 次"),
        ),
      ]);
    const offers = (d.offers || []).filter(
      (x) =>
        x.product === v.product &&
        +x.active &&
        +x.remaining &&
        new Date(x.starts) <= new Date() &&
        new Date(x.ends) > new Date(),
    );
    if (!v.pass_id && offers.length)
      add("offer_id", "早鸟价", [
        option("", "按原价"),
        ...offers.map((o) =>
          option(
            o.id,
            o.name +
              " ¥" +
              o.price +
              " · 余 " +
              o.remaining +
              " · 限购 " +
              o.per_family,
          ),
        ),
      ]);
    if (v.offer_id && !+offers.find((x) => x.id === v.offer_id)?.stackable)
      return fields;
    const owner = (d.children || []).find((x) => x.id === v.child)?.parent;
    add("coupon", "优惠券", [
      blank,
      ...(d.coupons || [])
        .filter(
          (x) =>
            x.owner === owner &&
            x.state === "READY" &&
            (!x.campus || x.campus === row.campus) &&
            (!x.product || x.product === v.product) &&
            new Date(x.expires) > new Date(),
        )
        .map((x) =>
          option(
            x.id,
            x.name +
              " · 满 " +
              x.threshold +
              " 减 " +
              x.discount +
              (+x.percent ? "%" : " 元"),
          ),
        ),
    ]);
  } else if (op === "campaign") {
    add("name", "券名称");
    add(
      "mode",
      "发放方式",
      choices({ MANUAL: "手动发放或领取", NEW: "新家庭注册自动发放" }),
    );
    add("begins", "开始（可空） " + time);
    add("campus", "限定上课校区", [blank, ...list("campuses")]);
    price("threshold", "金额门槛");
    add("percent", "按百分比减免", yes);
    price("discount", "减免数值", "20");
    price("remaining", "发行数量", "20");
    add("expires", "到期 " + time);
    add("target", "限定家庭", [blank, ...parents]);
    add("product", "限定产品", [blank, ...products]);
  } else if (op === "claim" && d.me.role === "ADMIN")
    add("target", "发放家庭", parents);
  else if (op === "move" || op === "makeup") {
    const slots = d.slots.filter(
      (x) =>
        x.product === row.product &&
        x.id !== row.slot &&
        new Date(x.starts) > new Date() &&
        x.occupied < x.capacity &&
        (op === "makeup" || (row.coach === x.coach && row.venue === x.venue)),
    );
    add(
      "slot",
      "可选课次",
      slots.map((x) =>
        option(x.id, day(x.starts) + " " + x.teacher + " " + x.venue_name),
      ),
    );
  } else if (op === "request") {
    child();
    add(
      "kind",
      "需求类型",
      choices({ CUSTOM: "个性化 / 自备场地", GROUP: "我想拼课" }),
    );
    add("detail", "目标、时间、地点和预算");
  } else if (op === "assistant") {
    child();
    add("query", "描述目标，如体能、耐力或跳远");
  } else if (op === "refund") {
    const card = d.passes?.find((x) => x.origin === row.id);
    if (card)
      price(
        "units",
        "退课次数 · 可退 " + card.available,
        String(card.available),
      );
    add("reason", "退订原因");
  } else if (op === "offline") {
    price("amount", "实收金额", String(row.total));
    add("method", "实收方式", methods);
    add("proof", "收款凭证编号");
  } else if (op === "record") {
    child();
    add(
      "kind",
      "记录类型",
      choices(
        d.me.role === "STUDENT"
          ? { TRAIN: "训练打卡" }
          : { TEST: "测评", PLAN: "训练计划", REPORT: "成长报告" },
      ),
    );
    if (v.kind === "TEST")
      add("standard_id", "适用评分标准", [
        blank,
        ...list(
          "standards",
          (x) => x.title + " · " + x.region + " " + x.season + " / " + x.unit,
        ),
      ]);
    if (v.kind !== "TEST" || !v.standard_id) add("title", "项目或标题");
    if (v.kind === "TEST") {
      add("result", "实测成绩");
      if (!v.standard_id) add("unit", "单位");
    }
    add("body", "训练详情与建议");
  } else if (op === "review") {
    add(
      "score",
      "评分",
      choices({ 1: "1 星", 2: "2 星", 3: "3 星", 4: "4 星", 5: "5 星" }),
      "5",
    );
    add("review", "评价");
  } else if (op === "substitute") add("coach", "代课教练", teachers);
  else if (["finish", "absent"].includes(op))
    add("feedback", "课堂反馈或缺勤说明");
  else if (["ticket", "announce"].includes(op)) {
    if (op === "ticket")
      add(
        "category",
        "类型",
        choices({ QUESTION: "咨询", COMPLAINT: "投诉", SAFETY: "安全事件" }),
      );
    add("body", "内容");
  } else if (op === "reply") add("reply", "客服回复");
  else if (["bill", "adjust", "expense"].includes(op)) {
    if (op !== "expense") add("coach", "教练", teachers);
    else {
      add("campus", "费用校区（可留空）", [blank, ...list("campuses")]);
      add("expense_day", "支出日期 YYYY-MM-DD（默认今天）");
      add("category", "费用类别");
      add("proof", "凭证编号");
    }
    const now = new Date();
    if (op === "bill") now.setMonth(now.getMonth() - 1, 1);
    add(
      "period",
      "月份 YYYY-MM",
      null,
      now.getFullYear() + "-" + String(now.getMonth() + 1).padStart(2, "0"),
    );
    if (op !== "bill") {
      price("amount", "金额");
      add("memo", "用途、依据或凭证编号");
    }
    if (op === "adjust") add("negative", "扣减", yes);
  } else if (op === "confirmBill" || op === "payBill")
    add(
      "note",
      op === "confirmBill" ? "有异议请填写，留空表示认可" : "发放凭证号",
    );
  return fields;
}
titles.shift = "新增排班";
