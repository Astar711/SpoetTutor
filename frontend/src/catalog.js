import { day, yuan, kinds, labels, can } from "./model.js";
export function actions(tab, role) {
  const menus = {
    家庭: "child",
    权限: "policy",
    场地: role === "ADMIN" ? "campus venue" : "venue",
    课程: "product",
    排课: "schedule",
    客服: "ticket",
    账号: "account",
    学员: role === "ADMIN" ? "child importRoster" : "",
    教练: "account",
    成长: role === "ADMIN" ? "record standard" : "record",
    任务: role === "STUDENT" ? "" : "assign",
    选课: "assistant",
    需求: role === "STUDENT" ? "request" : "",
    优惠: role === "ADMIN" ? "campaign offer" : "",
    消息: role === "ADMIN" ? "announce" : "",
    结算: role === "COACH" ? "" : "bill adjust",
    收支: "expense",
  };
  if (tab === "排班" && role !== "COACH") return ["shift", "block"];
  return (menus[tab] || "").split(" ").filter(Boolean);
}
export function cards(d, tab) {
  if (!d.me) return [];
  const role = d.me.role,
    admin = role === "ADMIN",
    family = role === "STUDENT",
    finance = role === "FINANCE",
    coach = role === "COACH";
  const teacher = (id) => d.coaches.find((x) => x.id === id)?.name || "通用";
  const campus = (id) => d.campuses.find((x) => x.id === id)?.name || "";
  const items = [];
  function add(row, label, title, body, amount, ...buttons) {
    items.push({
      row,
      label,
      title,
      body,
      amount,
      buttons: buttons
        .filter((b) => b && can(d, b[0]))
        .map(([op, text, args]) => ({ op, text, args: args || {} })),
    });
  }
  const toggle = (row, target) =>
    admin && [
      "toggle",
      +row.active ? "停用" : "启用",
      { target, revision: row.revision, active: 1 - Number(row.active) },
    ];
  const today = new Date();
  function offerLabel(id) {
    const o = d.offers?.find(
      (x) =>
        x.product === id &&
        +x.active &&
        +x.remaining &&
        new Date(x.starts) <= today &&
        new Date(x.ends) > today,
    );
    return o ? "\n早鸟教学价 " + yuan(o.price) + " · 下单时选择" : "";
  }
  if (tab === "选课" || tab === "排课") {
    for (const s of d.slots || []) {
      const p =
        s.units != null ? s : d.products.find((x) => x.id === s.product);
      const root = s.id === s.series_id;
      if (family && (!root || !p || new Date(s.starts) <= today)) continue;
      const offered = { ...s, units: p?.units, cancel_hours: p?.cancel_hours };
      const fee =
        +s.fee * (p?.units || 1) + (s.kind === "SINGLE" ? +s.premium : 0);
      const available =
        +s.occupied < s.capacity && new Date(s.starts) > today && root;
      const extra =
        s.kind === "CLASS"
          ? " · 共 " + p?.units + " 节"
          : s.kind === "GROUP"
            ? " · " + s.minimum + " 人成团 · " + day(s.deadline) + " 截止"
            : "";
      add(
        offered,
        kinds[s.kind],
        s.name,
        day(s.starts) +
          " · " +
          s.duration +
          " 分钟" +
          extra +
          "\n" +
          s.teacher +
          " · " +
          campus(s.campus) +
          " / " +
          (s.venue_name || s.place) +
          "\n已约 " +
          s.occupied +
          " / " +
          s.capacity +
          (fee ? " · 含附加费 " + yuan(fee) : "") +
          offerLabel(s.product),
        yuan(+s.price + fee),
        available &&
          (family || admin) && [
            "order",
            family ? "预约" : "代下单",
            { product: s.product, slot: s.id },
          ],
        family &&
          !available &&
          s.kind === "SINGLE" &&
          !s.request_id && ["watch", "排队候补"],
        !family && ["substitute", "代课"],
        admin &&
          !d.permissions &&
          s.kind === "SINGLE" &&
          !s.request_id &&
          !+s.occupied &&
          new Date(s.starts) > today && [
            "stopSlot",
            "停开课次",
            { starts: s.starts },
          ],
        !family && ["reschedule", "整节改期"],
      );
    }
    for (const p of (d.packOptions || []).filter(
      (x) => x.kind === "PACK" && +x.active,
    )) {
      add(
        p,
        "课时包",
        p.name,
        (p.teacher || teacher(p.coach)) +
          " · " +
          p.units +
          " 次 × " +
          p.duration +
          " 分钟\n" +
          p.valid_days +
          " 天有效 · " +
          (+p.free_venue
            ? "免场地费"
            : +p.venue_credit
              ? "每节抵场地费 " + yuan(p.venue_credit)
              : "按场地计费") +
          (p.eligible_venues
            ? " · 场地 " +
              p.eligible_venues
                .split(",")
                .map((id) => d.venues.find((v) => v.id === id)?.name || id)
                .join("、")
            : "") +
          (p.eligible_grades ? " · 限 " + p.eligible_grades : "") +
          offerLabel(p.id),
        yuan(p.price),
        (family || admin) && [
          "order",
          family ? "购买" : "代下单",
          { product: p.id },
        ],
      );
    }
  } else if (tab === "家庭" || tab === "学员")
    for (const x of d.children)
      add(
        x,
        "学员 " + x.id,
        x.name + " · " + x.age + " 岁",
        x.goal + "\n" + [x.caution, x.contact].filter(Boolean).join(" · "),
        "",
        ["record", "记录成长", { child: x.id }],
        !coach && ["editChild", "编辑档案", { revision: x.revision }],
        family && ["invite", "邀请家长"],
        family && [
          "mediaConsent",
          +x.media_blocked ? "恢复影像上传" : "停用影像并清除照片",
          { blocked: +x.media_blocked ? 0 : 1, revision: x.revision },
        ],
        admin && !d.permissions && ["emergency", "查阅紧急资料"],
      );
  else if (tab === "课表")
    for (const x of d.entries || []) {
      const booked = x.state === "BOOKED",
        fixed = x.kind === "CLASS",
        staff = admin || coach;
      add(
        x,
        labels[x.state],
        x.name + " · " + x.student,
        day(x.starts) +
          " · " +
          x.teacher +
          " / " +
          x.location +
          "\n" +
          (x.feedback || "") +
          (x.review ? "\n" + x.score + " 星 · " + x.review : ""),
        "",
        admin &&
          !d.permissions &&
          ["PRESENT", "ABSENT"].includes(x.state) && [
            "correctAttendance",
            x.state === "PRESENT" ? "撤销签到" : "更正为完课",
            { expected: x.state, revision: x.attendance_revision },
          ],
        staff && booked && ["checkin", "签到"],
        staff && booked && ["absent", "缺勤"],
        staff && x.state === "PRESENT" && ["finish", "完课"],
        family && booked && fixed && !x.makeup && ["leave", "请假"],
        family && x.state === "LEAVE" && ["makeup", "补课"],
        family && booked && x.kind === "SINGLE" && ["move", "改期"],
        family && x.state === "DONE" && !x.score && ["review", "评价"],
        family && booked && x.makeup && ["cancelMakeup", "取消补课"],
        admin &&
          x.score &&
          (!+x.published ? ["publish", "审核公开"] : ["hide", "撤下评价"]),
      );
    }
  else if (tab === "订单")
    for (const x of d.orders) {
      const pending = x.state === "PENDING";
      const state = x.channelState ?? x.channel_state;
      // During rolling upgrades an older server only supplies channel_state.
      const checking =
        x.paymentBlocked ??
        ["CAPTURED", "EXCEPTION", "REMOTE_WAIT"].includes(state);
      const message =
        x.channelMessage ||
        (state === "EXCEPTION" ? "支付结果待核查" : labels[state]);
      add(
        x,
        labels[x.state],
        x.title + " · " + x.student,
        day(x.created_at) +
          " · 订单 " +
          x.code +
          "\n场地 " +
          yuan(x.venue_fee) +
          " · 优惠 " +
          yuan(x.discount) +
          " · 已退 " +
          yuan(x.refunded) +
          (pending ? "\n支付截止 " + day(x.expires) : "") +
          (x.proof ? "\n凭证 " + x.proof : "") +
          (x.review_reason ? "\n复核说明 " + x.review_reason : "") +
          (pending && message
            ? "\n模拟支付 · " +
              message +
              (checking ? "，请勿重复付款，稍后刷新" : "")
            : "") +
          (+x.needs_check ? "\n逾期收款待核查" : ""),
        yuan(x.total),
        pending &&
          !checking &&
          family &&
          d.simulation && [
            "pay",
            d.remoteChannel ? "独立渠道模拟支付" : "模拟支付",
          ],
        pending &&
          !checking &&
          family &&
          !d.remoteChannel &&
          d.simulation && ["simulate", "模拟异常或延迟"],
        x.state === "REVIEW" && finance && ["rejectOffline", "驳回凭证"],
        +x.needs_check && finance && ["clearReceipt", "登记核查结果"],
        pending && !finance && ["cancel", "取消订单"],
        pending && !checking && admin && ["offline", "线下收款"],
        x.state === "REVIEW" && finance && ["approveOffline", "复核入账"],
        x.state === "PAID" && !finance && ["refund", "申请退款"],
      );
    }
  else if (tab === "退款")
    for (const x of d.refunds)
      add(
        x,
        labels[x.state],
        x.title + " · " + x.student,
        x.reason +
          (x.attended ? " · 已核销 " + x.attended + " 节" : "") +
          " · 订单 #" +
          x.code +
          " · " +
          day(x.created_at) +
          (x.proof ? "\n退款凭证 " + x.proof : "") +
          (x.decision_note ? "\n" + x.decision_note : ""),
        yuan(x.amount),
        x.state === "REQUEST" && family && ["withdrawRefund", "撤回申请"],
        !family && x.state === "PAYOUT" && ["payout", "登记已退凭证"],
        !family &&
          x.state === "VERIFY" &&
          x.payout_by !== d.me.id && ["verifyRefund", "核实已退款"],
        !family &&
          x.state === "REQUEST" && ["decide", "确认退款", { approve: 1 }],
        !family && x.state === "REQUEST" && ["decide", "驳回", { approve: 0 }],
      );
  else if (tab === "场地") {
    for (const x of d.campuses) add(x, "校区", x.name, x.address);
    for (const x of d.venues)
      add(
        x,
        (+x.active ? "开放" : "已停用") + " #" + x.id,
        x.name,
        campus(x.campus) +
          " · " +
          x.opens +
          " 至 " +
          x.closes +
          " 时 · 容量 " +
          x.capacity +
          (+x.shared ? " · 共享" : " · 独占") +
          " " +
          (x.address || ""),
        yuan(x.fee),
        toggle(x, "venue"),
      );
  } else if (tab === "教练")
    for (const x of d.coaches)
      add(
        x,
        +x.active ? x.grade : "已停用",
        x.name,
        x.specialty +
          " · " +
          campus(x.campus) +
          "\n底薪 " +
          yuan(x.base) +
          " · 课酬 " +
          labels[x.pay_mode] +
          (x.pay_mode === "PERCENT" ? x.rate + "%" : yuan(x.rate)) +
          " · 提成 " +
          x.commission +
          "%" +
          (+x.strict_shift ? " · 严格排班" : "") +
          (x.qualified_until ? " · 资质有效至 " + day(x.qualified_until) : ""),
        "加价 " + yuan(x.premium),
        toggle(x, "coach"),
        ["rates", "费率与通勤", { revision: x.revision }],
        ["qualification", "资质与排班", { revision: x.revision }],
      );
  else if (tab === "课程")
    for (const x of d.products)
      add(
        x,
        +x.active ? kinds[x.kind] : "已下架",
        x.name,
        x.sport +
          " · " +
          x.units +
          " × " +
          x.duration +
          " 分钟 · 保留 " +
          x.hold_minutes +
          " 分钟 · 提前 " +
          x.cancel_hours +
          " 小时取消",
        yuan(x.price),
        toggle(x, "product"),
        ["price", "调价", { before: x.price, revision: x.revision }],
      );
  else if (tab === "排班")
    for (const x of d.shifts || [])
      add(
        x,
        "工作时段",
        teacher(x.coach),
        day(x.starts) + " 至 " + day(x.ends),
      );
  else if (tab === "口碑")
    for (const x of d.reviews)
      add(x, "已完课", x.name, x.review, x.score + " 星");
  else if (tab === "账号")
    for (const x of d.accounts)
      add(
        x,
        "#" + x.id,
        x.name,
        x.login +
          " · " +
          (x.roles || "")
            .split(",")
            .map((k) => labels[k])
            .join(" / "),
        +x.enabled ? "可用" : "已禁用",
        x.id !== d.me.id && [
          "accountState",
          +x.enabled ? "禁用账号" : "恢复账号",
          { enabled: 1 - Number(x.enabled), revision: x.revision },
        ],
        x.id !== d.me.id && [
          "revoke",
          "退出所有设备",
          { revision: x.revision },
        ],
      );
  else if (tab === "成长")
    for (const x of d.records) {
      const previous = x.previous_result != null;
      const spec = x.standard_id && x.target != null ? x : null;
      const gap = spec
        ? Math.max(
            0,
            (x.result - spec.target) * (spec.direction === "LOW" ? 1 : -1),
          )
        : 0;
      const delta = previous ? (x.result - x.previous_result).toFixed(2) : null;
      add(
        x,
        labels[x.kind],
        x.student + " · " + x.title,
        day(x.created_at) +
          " · " +
          x.writer +
          "\n" +
          x.body +
          (spec
            ? "\n" +
              spec.region +
              " " +
              spec.season +
              " · " +
              (x.points == null ? "未匹配分值" : x.points + " 分") +
              " · " +
              (gap ? "距目标 " + gap.toFixed(2) + x.unit : "已达标")
            : "") +
          (previous
            ? "\n较上次变化 " + (delta > 0 ? "+" : "") + delta + x.unit
            : ""),
        x.unit ? x.result + " " + x.unit : "",
        +x.has_photo && ["photo", "查看图片"],
        +x.has_photo &&
          family &&
          (d.children || []).some((c) => c.id === x.child) && [
            "deletePhoto",
            "删除照片",
          ],
        x.author === d.me.id && ["upload", "附图"],
      );
    }
  else if (tab === "需求")
    for (const x of d.requests)
      add(
        x,
        labels[x.state],
        x.student + " · " + labels[x.kind],
        x.detail,
        "",
        x.state === "OPEN" &&
          (family
            ? ["withdraw", "撤回"]
            : ["schedule", "匹配排课", { request_id: x.id }]),
      );
  else if (tab === "优惠") {
    for (const x of d.campaigns)
      add(
        x,
        "剩 " + x.remaining + " 张",
        x.name,
        "满 " + yuan(x.threshold) + " · " + day(x.expires) + " 到期",
        +x.percent ? "减 " + x.discount + "%" : yuan(x.discount),
        admin && [
          "pauseCampaign",
          +x.active ? "暂停发放" : "恢复发放",
          { active: 1 - Number(x.active), revision: x.revision },
        ],
        x.mode === "MANUAL" &&
          +x.active &&
          +x.remaining > 0 &&
          (admin ||
            (!+x.claimed && !d.coupons.some((t) => t.campaign === x.id))) && [
            "claim",
            admin ? "定向发放" : "领取",
          ],
      );
    for (const x of d.coupons)
      add(
        x,
        labels[x.state],
        x.name,
        "家庭 #" + x.owner + " · " + day(x.expires) + " 到期",
      );
  } else if (tab === "结算") {
    if (coach && !d.hideInvite)
      add(
        {},
        "推荐报名",
        "我的招生邀请码",
        "新家庭注册时填写邀请码，首节完课后按成交金额计算提成",
        d.me.id,
      );
    for (const x of d.bills)
      add(
        x,
        x.state === "PAID" ? "已发放" : labels[x.state],
        x.period + " · " + (x.teacher || teacher(x.coach)),
        "底薪 " +
          yuan(x.base) +
          " · 版本 " +
          x.revision +
          (x.note ? " · " + x.note : ""),
        yuan(x.total),
        x.state === "OPEN" &&
          coach && ["confirmBill", "核对", { revision: x.revision }],
        x.state === "DISPUTED" &&
          !coach && [
            "bill",
            "重算账单",
            { coach: x.coach, period: x.period, revision: x.revision },
          ],
        x.state === "CONFIRMED" &&
          !coach && ["payBill", "登记发放", { revision: x.revision }],
      );
    for (const x of (d.lines || []).filter((x) => x.coach))
      add(
        x,
        x.period,
        x.memo,
        teacher(x.coach) +
          " · " +
          x.source +
          (x.campus ? " · " + campus(x.campus) : "") +
          (x.rate == null
            ? ""
            : "\n" +
              (x.pay_mode === "REVERSAL"
                ? "退后基数 " + yuan(x.basis) + " · 原比例 " + x.rate + "%"
                : x.pay_mode === "PERCENT"
                  ? "基数 " + yuan(x.basis) + " × " + x.rate + "%"
                  : (x.pay_mode === "PERSON" ? "按人 " : "按节 ") +
                    yuan(x.rate))),
        yuan(x.amount),
      );
  } else if (tab === "收支") {
    for (const x of d.months)
      add(
        x,
        "月度净收款",
        x.period,
        "实收 " + yuan(x.received) + " · 退款 " + yuan(x.returned),
        yuan(x.net),
      );
    for (const x of d.reconciliation)
      add(
        x,
        "差异",
        x.code,
        "应收 " + yuan(x.expected),
        x.actual == null ? "未入账" : yuan(x.actual),
      );
    for (const x of (d.lines || []).filter((x) => !x.coach))
      add(
        x,
        x.category || "支出",
        x.memo,
        x.period +
          " · " +
          (campus(x.campus) || "平台") +
          " " +
          (x.proof || "") +
          (x.reversed_by ? " · 已冲销" : ""),
        yuan(x.amount),
        !x.reversed_by &&
          x.source.startsWith("COST-") && ["reverseExpense", "冲销支出"],
      );
    for (const x of d.cash)
      add(x, x.channel, x.reference_id, day(x.created_at), yuan(x.amount));
  } else if (tab === "消息")
    for (const x of d.notices)
      add(
        x,
        day(x.created_at),
        x.body,
        +x.seen ? "已读" : "未读",
        "",
        !+x.seen && ["seen", "标记已读"],
      );
  else if (tab === "客服")
    for (const x of d.tickets)
      add(
        x,
        labels[x.state] +
          " · " +
          { QUESTION: "咨询", COMPLAINT: "投诉", SAFETY: "安全事件" }[
            x.category
          ],
        x.body,
        day(x.created_at) +
          " · " +
          ((d.followups || [])
            .filter((f) => f.ticket === x.id)
            .map((f) => f.note)
            .join("\n") ||
            x.reply ||
            "待回复"),
        "",
        admin &&
          x.state !== "CLOSED" && [
            "assignTicket",
            "分派",
            { revision: x.revision },
          ],
        admin &&
          x.state !== "CLOSED" && ["reply", "回复", { revision: x.revision }],
        admin &&
          x.state === "REPLIED" && [
            "closeTicket",
            "关闭工单",
            { revision: x.revision },
          ],
      );
  else if (tab === "审计")
    for (const x of d.audit)
      add(
        x,
        labels[x.kind],
        x.action + " · #" + x.uid,
        day(x.created_at) + " · " + x.trace + " · " + (x.reason || ""),
      );
  else if (tab === "总览") {
    for (const x of (d.slots || [])
      .filter((x) => new Date(x.ends) > today)
      .slice(0, 6))
      add(
        x,
        day(x.starts),
        x.name,
        x.teacher + " · " + (x.venue_name || x.place),
        x.occupied + " / " + x.capacity,
      );
  }
  if (tab === "家庭") {
    for (const x of d.guardians)
      add(
        x,
        labels[x.state],
        x.other_name,
        (x.student || "待确认") +
          " · " +
          { SUMMARY: "仅课程摘要", NEW: "确认后新增记录", ALL: "包括历史记录" }[
            x.share_scope
          ] +
          (+x.allow_media ? " · 含照片" : " · 无照片") +
          " · " +
          (day(x.expires) || "可随时撤回"),
        "",
        x.state === "INVITED" &&
          d.me.id === x.guardian && [
            "acceptInvite",
            "确认共享",
            { revision: x.revision },
          ],
        ["unbind", "解除或拒绝", { revision: x.revision }],
      );
    for (const x of d.consents)
      add(
        x,
        "授权记录",
        {
          invite: "发出邀请",
          acceptInvite: "确认共享",
          unbind: "解除授权",
          mediaBlock: "停用影像",
          mediaResume: "恢复影像上传",
        }[x.action],
        "学员 #" +
          x.child +
          " · " +
          day(x.created_at) +
          (+x.allow_media ? " · 含照片" : " · 无照片"),
      );
    for (const x of d.shared)
      add(
        x,
        "只读共享",
        x.name,
        x.goal + " · 下次课 " + (day(x.upcoming) || "未安排"),
        x.completed + " 节已完成",
      );
  }
  if (tab === "候补")
    for (const x of d.watches || [])
      add(
        x,
        { WAIT: "排队中", OFFER: "轮到你了" }[x.state] || labels[x.state],
        x.student + " · " + x.name,
        day(x.starts) + (x.expires ? " · 截止 " + day(x.expires) : ""),
        "",
        x.state === "OFFER" && ["watchOrder", "确认预约"],
        ["WAIT", "OFFER"].includes(x.state) && ["unwatch", "放弃候补"],
      );
  if (tab === "排班")
    for (const x of d.blocks || [])
      add(
        x,
        x.kind === "COACH" ? "休假" : "维护",
        x.kind === "COACH"
          ? teacher(x.resource_id)
          : d.venues.find((v) => v.id === x.resource_id)?.name,
        day(x.starts) + " 至 " + day(x.ends) + " · " + x.reason,
        "",
        !coach && ["unblock", "解除时段限制"],
      );
  if (tab === "任务") {
    for (const x of d.assignments)
      add(
        x,
        labels[x.state],
        x.student + " · " + x.title,
        "截止 " +
          day(x.due) +
          "\n" +
          x.details +
          (x.answer ? "\n打卡 · " + x.answer : "") +
          (x.feedback ? "\n点评 · " + x.feedback : ""),
        x.state === "OPEN" && new Date(x.due) < today ? "逾期可补交" : "",
        family && x.state === "OPEN" && ["submitTask", "提交打卡"],
        !family && x.state === "SUBMITTED" && ["commentTask", "点评"],
      );
    if (!family)
      for (const s of (d.slots || []).filter(
        (s) => +s.occupied && s.kind !== "SINGLE",
      ))
        add(
          s,
          "班级教学",
          s.name,
          day(s.starts) + " · " + s.teacher,
          "",
          ["assign", "全班布置", { slot: s.id }],
          ["checkinAll", "全班签到", { slot: s.id }],
          ["finishAll", "批量完课", { slot: s.id }],
        );
  }
  if (tab === "统计")
    for (const x of d.utilization)
      add(
        x,
        x.period,
        campus(x.campus),
        x.lessons + " 节 · " + x.occupied + " / " + x.seats + " 人次",
        Math.round((x.occupied * 100) / x.seats) + "%",
      );
  if (tab === "投递")
    for (const x of d.incidents)
      add(
        x,
        "后台任务异常",
        x.job + " #" + x.ref_id,
        x.last_error + " · " + day(x.retry_at),
        x.attempts + " 次",
        ["retryJob", "恢复扫描", { revision: x.revision }],
      );
  if (tab === "投递")
    for (const x of d.outbox)
      add(
        x,
        +x.attempts >= 6 ? "待人工介入" : "等待发送",
        "消息 #" + x.id,
        (x.last_error || "待投递") + " · " + day(x.retry_at),
        x.attempts + " 次",
        +x.retryable && ["retryEvent", "重新投递", { revision: x.revision }],
      );
  if (tab === "对账") {
    for (const x of d.differences)
      add(
        x,
        {
          CASH_ONLY: "缺渠道回执",
          CHANNEL_ONLY: "缺平台流水",
          STATE: "状态异常",
          EXCEPTION: "待核查",
          ORDER: "订单不匹配",
          AMOUNT: "金额不匹配",
        }[x.reason] || "渠道差异",
        x.reference_id,
        "订单 #" +
          x.order_id +
          " · 本地 " +
          (x.actual == null ? "未入账" : yuan(x.actual)),
        x.amount == null ? "渠道无记录" : yuan(x.amount),
      );
    for (const x of d.channels)
      add(
        x,
        labels[x.state],
        x.title + " · " + x.reference_id,
        day(x.created_at) + " · " + x.scenario + " " + (x.resolution || ""),
        yuan(x.amount),
        x.state === "CAPTURED" && ["settle", "主动补查"],
        x.state === "EXCEPTION" && ["settle", "核实并冲回"],
      );
    for (const x of d.receipts)
      add(
        x,
        "线下复核",
        "订单 #" + x.order_id,
        x.action + " · " + x.proof + " " + (x.note || ""),
        "经办 #" + x.operator_id,
      );
  }
  if (tab === "收支") {
    const l = d.liability;
    if (l)
      add(
        {},
        "未核销课时",
        "未消费权益金额",
        "可用 " + l.available + " · 冻结 " + l.frozen + " · 待退 " + l.reserved,
        yuan(l.outstanding),
      );
    for (const x of d.earned)
      add(
        x,
        "履约分摊",
        x.period + " · " + campus(x.campus),
        x.fulfilled + " 人次 · 含缺勤 " + yuan(x.absence),
        yuan(x.served),
      );
  }
  if (tab === "权限") {
    for (const x of d.policies)
      add(
        x,
        "模板 · " + x.kind,
        x.name,
        x.rights_csv
          .split(",")
          .map((k) => d.catalog[x.kind][k])
          .join("、"),
        "版本 " + x.revision,
        ["policy", "编辑模板", { kind: x.kind, revision: x.revision }],
      );
    for (const x of d.staff)
      add(
        x,
        "任职 · " + x.kind,
        x.name + " / " + x.login,
        (x.policy_name || "身份全部内置权限") +
          "\n" +
          (day(x.valid_from) || "即刻") +
          " 至 " +
          (day(x.valid_until) || "长期"),
        +x.granted ? "已启用" : "已停用",
        (x.kind !== "ADMIN" || x.policy_id) &&
          x.uid !== d.me.id && [
            "authorize",
            "调整授权",
            { id: x.uid, kind: x.kind, revision: x.revision },
          ],
      );
    for (const x of d.policyLog)
      add(
        x,
        "变更历史 · " + x.kind,
        x.reason,
        "模板 " +
          (x.policy_id || "内置") +
          " · " +
          (x.subject ? "任职 #" + x.subject : "模板变更") +
          " · " +
          day(x.created_at) +
          "\n" +
          x.snapshot,
        "经办 #" + x.operator_id,
      );
  }
  if (tab === "隐私") {
    const recent = d.closure?.[0];
    if (recent?.state === "REQUEST")
      add(
        recent,
        "申请处理中",
        "注销申请 #" + recent.id,
        "最早复核时间 " +
          day(recent.eligible_at) +
          "。复核完成前可撤回，申请期间暂停业务操作。",
        "",
        ["withdrawClosure", "撤回注销"],
      );
    else {
      add(
        {},
        "账号与资料",
        "注销家庭账号",
        "将影响全家 " +
          (d.childCount ?? d.children.length) +
          " 名学员。提交前请先处理未完成的预约、退款与课时。经复核后清除家庭资料、照片及成长记录，交易、凭证与必要审计保留，无法找回。",
        "",
        ["requestClosure", "注销前检查"],
      );
      if (recent)
        add(
          recent,
          "最近申请",
          recent.state === "WITHDRAWN" ? "已撤回" : "未通过复核",
          day(recent.requested_at) +
            " · " +
            (recent.state === "WITHDRAWN"
              ? "申请由本人撤回"
              : {
                  DISPUTE: "存在争议",
                  IDENTITY: "身份待核实",
                  OTHER: "请联系客服",
                }[recent.decision]),
        );
    }
  }
  if (tab === "注销审核")
    for (const x of d.closures || []) {
      const pending = x.state === "REQUEST";
      add(
        x,
        {
          REQUEST: +x.ready ? "待复核" : "冷静期",
          REJECT: "已驳回",
          WITHDRAWN: "已撤回",
          CLOSED: "已注销",
        }[x.state],
        "家庭 #" + x.uid + " · 申请 #" + x.id,
        "提交 " +
          day(x.requested_at) +
          "\n最早可复核 " +
          day(x.eligible_at) +
          (x.completed_at ? " · 已处理 " + day(x.completed_at) : ""),
        "",
        pending &&
          +x.ready && ["reviewClosure", "复核并注销", { decision: "APPROVE" }],
        pending && ["reviewClosure", "驳回申请", { decision: "REJECT" }],
      );
    }
  if (tab === "监控") {
    if (d.keyVersion)
      add(
        {},
        "数据保护",
        "密钥版本 v" + d.keyVersion,
        d.keyHistory?.length
          ? "最近轮换 " + day(d.keyHistory[0].completed_at)
          : "尚无轮换记录",
      );
    for (const x of d.signals)
      add(
        x,
        x.active_alert ? "告警中" : "采样",
        x.title,
        "阈值 " + x.threshold_value + " · " + (day(x.sampled_at) || "待采样"),
        String(x.observed ?? "—"),
        ["threshold", "调整阈值", { metric: x.metric, revision: x.revision }],
      );
    for (const x of d.alerts)
      add(
        x,
        { OPEN: "待跟进", ACK: "已确认", RESOLVED: "已恢复" }[x.state],
        x.title + " · #" + x.id,
        day(x.opened_at) +
          " · 触发值 " +
          x.observed +
          " / " +
          x.threshold_value +
          "\n" +
          (x.note || "") +
          (x.resolved_at ? " · 恢复于 " + day(x.resolved_at) : ""),
        "",
        x.state === "OPEN" && ["acknowledge", "确认跟进"],
      );
  }
  if (tab === "优惠")
    for (const x of d.offers || [])
      add(
        x,
        +x.active ? "早鸟价" : "暂停",
        x.name + " · " + x.title,
        day(x.starts) +
          " 至 " +
          day(x.ends) +
          "\n余 " +
          x.remaining +
          " / " +
          x.capacity +
          " · 每户限购 " +
          x.per_family +
          (+x.stackable ? " · 可叠券" : " · 不叠券"),
        yuan(x.price),
        admin &&
          new Date(x.ends) > today && [
            "pauseOffer",
            +x.active ? "暂停早鸟" : "恢复早鸟",
            { active: 1 - Number(x.active), revision: x.revision },
          ],
      );
  return items;
}
