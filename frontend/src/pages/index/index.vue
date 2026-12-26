<script setup>
import DirectoryBoard from "./DirectoryBoard.vue";
import { directories, directoryCommand } from "../../directory";

import FinanceBoard from "./FinanceBoard.vue";
import FinanceSummary from "./FinanceSummary.vue";
import { financeCommand } from "../../finance";
import TeachingBoard from "./TeachingBoard.vue";
import { teachingCommand } from "../../teaching";
import PassBoard from "./PassBoard.vue";
import PassSelector from "./PassSelector.vue";
import { passCommand } from "../../passes";
import { tradeCommand } from "../../orders";
import OrderBoard from "./OrderBoard.vue";
import BookingBoard from "./BookingBoard.vue";
import { bookingCommand } from "../../booking";
import { ref, computed, onMounted, watch } from "vue";
import { roles, menus, yuan, can, visible } from "../../model";
import { forms, titles } from "../../forms";
import { cards, actions } from "../../catalog";
import { session, nonce, request, image, locked } from "../../api";

const data = ref({}),
  page = ref(""),
  busy = ref(false),
  message = ref(""),
  form = ref({}),
  dialog = ref(null);
const trial = ref(null);
const search = ref(""),
  register = ref(false),
  suggestion = ref("");
const auth = ref({
  role: locked || "STUDENT",
  login: "",
  password: "",
  name: "",
  inviter: "",
});
const menu = computed(
  () =>
    menus[data.value.me?.role]
      ?.split(" ")
      .filter((name) => visible(data.value, name)) || [],
);
const directory = ref(null);
const board = ref(null);
const finances = ref(null);
const overview = ref(null);
const passBoard = ref(null);
const calendar = ref(null);
const teachingBoard = ref(null);
const bookingPage = computed(() =>
  ["选课", "排课", "课表", "排班", "候补", "总览"].includes(page.value),
);
const classTasks = computed(
  () =>
    page.value === "任务" &&
    ["ADMIN", "COACH"].includes(data.value.me?.role) &&
    can(data.value, "scheduleRead"),
);
const tradePage = computed(() => ["订单", "退款"].includes(page.value));
let dashboardDirty = false;
let logoutPending = false;
function expired(e) {
  session();
  data.value = {};
  page.value = "";
  close();
  message.value = e.message;
}
const entries = computed(() =>
  cards(data.value, page.value).filter((x) =>
    [x.title, x.body, x.label]
      .join(" ")
      .toLowerCase()
      .includes(search.value.trim().toLowerCase()),
  ),
);
const tools = computed(() =>
  actions(page.value, data.value.me?.role).filter((op) => can(data.value, op)),
);
const fields = computed(() =>
  dialog.value
    ? forms(data.value, dialog.value.op, form.value, dialog.value.row)
    : [],
);
const quote = ref(null);
const selection = computed(() => {
  if (dialog.value?.op !== "order") return null;
  const v = form.value;
  return Object.fromEntries(
    ["child", "product", "slot", "pass_id", "coupon", "offer_id"]
      .filter((key) => v[key])
      .map((key) => [key, String(v[key])]),
  );
});
watch(
  selection,
  (input, previous, onCleanup) => {
    quote.value = null;
    if (!input) return;
    message.value = "";
    let current = true;
    const timer = setTimeout(async () => {
      try {
        const result = await request("orders/quotes", input);
        if (current) quote.value = result;
      } catch (e) {
        if (!current) return;
        if (e.status === 401) expired(e);
        else message.value = e.message;
      }
    }, 120);
    onCleanup(() => {
      current = false;
      clearTimeout(timer);
    });
  },
  { flush: "sync" },
);
const submitLabel = computed(() => {
  const op = dialog.value?.op;
  if (op === "requestClosure")
    return !trial.value
      ? "检查未完事项"
      : trial.value.blocking.length
        ? "关闭"
        : "确认申请注销";
  if (op === "importRoster")
    return trial.value?.ready && trial.value.sheet === form.value.sheet
      ? "确认整批导入"
      : "预检";
  if (op === "emergency" && trial.value) return "阅毕关闭";
  if (op === "refund")
    return trial.value && trial.value.input === form.value.units
      ? "提交退款申请"
      : "试算退款";
  return op === "order" ? "确认下单" : "确认";
});
function go(tab) {
  page.value = tab;
  if (dashboardDirty && !tradePage.value) run(refresh);
  search.value = "";
  message.value = "";
  suggestion.value = "";
  uni.pageScrollTo({ scrollTop: 0, duration: 0 });
}
function close() {
  dialog.value = null;
  trial.value = null;
  form.value = {};
  message.value = "";
}
function exportCash(type = "cash") {
  // #ifdef H5
  window.location.assign("/api/v1/export?type=" + type);
  // #endif
}
function wechat(binding) {
  run(async () => {
    const { code } = await uni.login({ provider: "weixin" });
    if (binding) {
      await request("bind", { code });
      uni.showToast({ title: "已绑定" });
    } else {
      const result = await request("login", { role: locked, code });
      session(result.token);
      await refresh();
    }
  });
}
async function run(fn) {
  if (busy.value) return;
  message.value = "";
  busy.value = true;
  try {
    await fn();
  } catch (e) {
    if (e.status === 401) {
      session();
      data.value = {};
      dialog.value = null;
      trial.value = null;
      form.value = {};
    }
    message.value = e.message;
  } finally {
    busy.value = false;
    // A refresh can overlap the first tap on logout. Process it after the in-flight call.
    if (logoutPending) {
      logoutPending = false;
      if (data.value.me) logout();
    }
  }
}
async function refresh() {
  const d = await request(
    "dashboard?includeTrade=false&includeBooking=false&includePasses=false&includeTeaching=false&includeFinance=false&includeResources=false&includeMarketing=false&includeSupport=false",
  );
  dashboardDirty = false;
  if (locked && d.me.role !== locked) {
    session();
    throw new Error("请使用对应身份登录");
  }
  data.value = d;
  if (d.closure?.[0]?.state === "REQUEST" && !page.value) go("隐私");
  if (!menu.value.includes(page.value)) go(menu.value[0]);
}
async function refreshPage() {
  if (finances.value)
    return Promise.all([finances.value.reload(), overview.value?.reload()]);
  if (tradePage.value) return board.value?.reload();
  if (page.value === "课时卡") return passBoard.value?.reload();
  await refresh();
  await Promise.all([
    calendar.value?.reload(),
    directory.value?.reload(),
    teachingBoard.value?.reload(),
    overview.value?.reload(),
  ]);
}
function login(values) {
  // uni-app H5 throttles v-model input. Use the synchronous form snapshot on submit.
  const credentials = { ...auth.value, ...values };
  run(async () => {
    session();
    if (register.value) await request("register", credentials);
    const result = await request("login", credentials);
    session(result.token);
    auth.value.password = "";
    register.value = false;
    page.value = "";
    await refresh();
  });
}
function logout() {
  if (busy.value) {
    logoutPending = true;
    return;
  }
  run(async () => {
    await request("logout", {});
    session();
    data.value = {};
    page.value = "";
    auth.value.login = "";
  });
}
function defaults() {
  for (let i = 0; i < 3; i++)
    for (const field of fields.value)
      if (form.value[field.key] === undefined)
        form.value[field.key] = field.initial;
}
function toggleRight(key) {
  const rights = new Set((form.value.rights || "").split(",").filter(Boolean));
  if (rights.has(key)) rights.delete(key);
  else rights.add(key);
  form.value.rights = [...rights].join(",");
}
function choosePass(id) {
  form.value.pass_id = id;
  delete form.value.offer_id;
  delete form.value.coupon;
  defaults();
}
function select(field, e) {
  form.value[field.key] = field.options[e.detail.value].id;
  if (field.key === "role" || field.key === "restricted") {
    for (const k of ["policy", "from", "until", "reason"]) delete form.value[k];
  }
  if (field.key === "kind" && dialog.value.op === "policy")
    form.value.rights = "";
  if (field.key === "free_venue") form.value.venue_credit = "0";
  if (field.key === "scope") form.value.media = "0";
  if (field.key === "pass_id" || field.key === "child")
    delete form.value.offer_id;
  if (["offer_id", "pass_id"].includes(field.key)) delete form.value.coupon;
  if (field.key === "child") {
    delete form.value.pass_id;
    delete form.value.coupon;
  }
  if (field.key === "kind") {
    delete form.value.resource_id;
    if (dialog.value.op === "record") delete form.value.standard_id;
  }
  defaults();
}
function open(op, row = {}, title = "", args = {}) {
  if (["photo", "upload"].includes(op)) {
    image(row.id, op === "upload");
    return;
  }
  trial.value = null;
  form.value = { id: row.id, ...args };
  dialog.value = { op, row, title: title || titles[op], key: nonce() };
  message.value = "";
  defaults();
}
function save() {
  run(async () => {
    const { op, key } = dialog.value;
    const payload = { ...form.value };
    if (op === "requestClosure" || op === "withdrawClosure") {
      if (op === "requestClosure" && trial.value?.blocking?.length) {
        close();
        return;
      }
      if (op === "requestClosure" && !trial.value) {
        trial.value = await request("closure");
        return;
      }
      if (op === "requestClosure") {
        if (trial.value.blocking.length)
          throw new Error("请处理以上事项后重新检查");
        await request("closure", payload);
      } else await request("commands/withdrawClosure", payload, key);
      session();
      data.value = {};
      close();
      page.value = "";
      uni.showToast({ icon: "none", title: "已处理，请重新登录" });
      return;
    }
    if (op === "password") {
      await request("password", payload);
      session();
      data.value = {};
      close();
      form.value = {};
      uni.showToast({ title: "请重新登录" });
      return;
    }
    if (op === "emergency") {
      if (trial.value) {
        close();
        return;
      }
      trial.value = await request("emergency", payload);
      return;
    }
    if (op === "assistant") {
      const reply = await request("assistant", payload);
      suggestion.value = reply.answer;
      close();
      return;
    }
    if (op === "importRoster") {
      if (!trial.value || trial.value.sheet !== payload.sheet) {
        const rows = await request("roster-preview", payload);
        trial.value = {
          sheet: payload.sheet,
          rows,
          ready: rows.every((r) => r.status === "可导入"),
        };
        return;
      }
      if (!trial.value.ready) throw new Error("请修复错误行再提交");
    }
    if (op === "refund") {
      if (!trial.value || trial.value.input !== payload.units) {
        trial.value = {
          ...(await request("orders/" + payload.id + "/refund-preview", {
            units: payload.units,
          })),
          input: payload.units,
        };
        return;
      }
      payload.expected = trial.value.amount;
    }
    if (op === "order") {
      if (!quote.value) throw new Error("请等待报价");
      await request(
        "orders",
        { ...selection.value, expected: Number(quote.value.total).toFixed(2) },
        key,
      );
    } else {
      const [path, body] =
        directoryCommand(op, payload) ||
        financeCommand(op, payload) ||
        teachingCommand(op, payload) ||
        passCommand(op, payload) ||
        bookingCommand(op, payload) ||
        tradeCommand(op, payload);
      await request(path, body, key);
    }
    close();
    if (op === "order") go("订单");
    if (op === "schedule") go("排课");
    if (op === "watch") go("候补");
    if (op === "submitTask") go("成长");
    if (op === "assign") go("任务");
    if (tradePage.value) {
      dashboardDirty = true;
      if (op !== "order") await board.value?.reload();
    } else await refreshPage();
    uni.showToast({ icon: "success", title: "操作成功" });
  });
}
function chosen(field) {
  return (
    field.options.find((x) => x.id === form.value[field.key])?.label ||
    "暂无可选项"
  );
}
onMounted(() =>
  run(async () => {
    try {
      await refresh();
    } catch (e) {
      if (e.status !== 401) throw e;
      session();
    }
  }),
);
</script>
<template>
  <view class="shell">
    <view v-if="!data.me" class="signin">
      <view class="cover">
        <view class="brand"><text class="mark">S</text> SPORTTUTOR</view>
        <view class="motto">练好每一步<text class="accent">.</text></view>
        <view class="tag">体育家教　 /　 专项训练与成长记录</view>
        <view class="track"></view><view class="track inner"></view
        ><view class="ball"></view>
      </view>
      <view class="access">
        <view class="eyebrow">SPORTTUTOR　 /　 体育家教</view>
        <view class="headline">{{
          register ? "注册家庭账号" : "欢迎回来"
        }}</view>
        <view v-if="!locked && !register" class="choices">
          <text
            v-for="(title, key) in roles"
            :key="key"
            class="pill"
            :class="{ selected: auth.role === key }"
            @click="auth.role = key"
            >{{ title }}</text
          >
        </view>
        <view v-else class="sub">{{ roles[auth.role] }}</view>
        <form @submit="login($event.detail.value)">
          <input
            class="entry"
            name="login"
            v-model="auth.login"
            @blur="auth.login = $event.detail.value"
            placeholder="登录账号"
          />
          <input
            class="entry"
            name="password"
            v-model="auth.password"
            password
            placeholder="密码（至少 10 位）"
            @confirm="login({ password: $event.detail.value })"
          />
          <input
            v-if="register"
            class="entry"
            name="name"
            v-model="auth.name"
            placeholder="家长姓名"
          />
          <input
            v-if="register"
            class="entry"
            name="inviter"
            v-model="auth.inviter"
            placeholder="教练邀请码（选填）"
          />
          <view class="error" v-if="message">{{ message }}</view>
          <button class="primary full" :disabled="busy" form-type="submit">
            {{ register ? "注册并登录" : "登录" }}
          </button>
        </form>
        <button
          v-if="locked && !register"
          class="light full"
          @click="wechat(false)"
        >
          微信登录
        </button>
        <view
          v-if="auth.role === 'STUDENT'"
          class="link"
          @click="register = !register"
          >{{ register ? "返回登录" : "首次使用？创建家庭账号" }}</view
        >
      </view>
    </view>
    <view v-else class="workspace">
      <view class="side">
        <view class="brand"><text class="mark">S</text> 体育家教</view>
        <view class="identity"
          >{{ roles[data.me.role] }}　/　{{ data.me.name }}</view
        >
        <view class="nav">
          <view
            class="navitem"
            v-for="tab in menu"
            :key="tab"
            :class="{ current: page === tab }"
            @click="go(tab)"
            >{{ tab }}</view
          >
        </view>
        <view class="exit security" @click="open('password')">修改密码</view>
        <view class="exit" @click="logout">退出登录</view>
      </view>
      <view class="content">
        <view class="top">
          <view
            ><view class="eyebrow"
              >SPORTTUTOR　 /　 {{ roles[data.me.role] }}</view
            ><view class="headline">{{ page }}</view></view
          >
          <view class="buttons">
            <button
              v-if="locked && page === '消息'"
              class="light"
              @click="wechat(true)"
            >
              绑定当前微信
            </button>
            <button
              class="light"
              v-if="page === '排课' && can(data, 'scheduleExport')"
              @click="exportCash('schedule')"
            >
              导出课表
            </button>
            <button
              class="light"
              v-if="
                page === '结算' &&
                can(data, 'payrollExport') &&
                data.me.role !== 'COACH'
              "
              @click="exportCash('payroll')"
            >
              导出月结单
            </button>
            <button
              class="light"
              v-if="
                page === '订单' &&
                can(data, 'ordersExport') &&
                data.me.role !== 'STUDENT'
              "
              @click="exportCash('orders')"
            >
              导出订单
            </button>
            <button class="light" @click="run(refreshPage)">刷新</button>
            <button
              class="light"
              v-if="page === '收支' && can(data, 'cashExport')"
              @click="exportCash('cash')"
            >
              导出流水
            </button>
            <button
              class="primary"
              v-for="op in tools"
              :key="op"
              @click="open(op)"
            >
              {{ titles[op] }}
            </button>
          </view>
        </view>
        <view v-if="page === '选课' || page === '总览'" class="banner">
          <view class="eyebrow">SPORTTUTOR　/　TRAINING</view>
          <view class="bannerText">{{
            page === "选课" ? "下一课，练什么？" : "近期训练安排"
          }}</view>
          <view class="tag">{{
            page === "选课"
              ? "先选目标，再为孩子确认时间和费用"
              : "近期课表与场地使用情况"
          }}</view>
          <view class="track"></view><view class="track inner"></view
          ><view class="ball"></view>
        </view>
        <FinanceSummary
          v-if="
            (page === '总览' || page === '收支') && can(data, 'financeRead')
          "
          ref="overview"
          :key="'summary-' + page"
          :show-liability="page === '收支'"
          @expired="expired"
        />
        <view v-if="suggestion" class="notice">{{ suggestion }}</view>
        <view v-if="message && !dialog" class="error">{{ message }}</view>
        <BookingBoard
          v-if="bookingPage"
          :key="page"
          ref="calendar"
          :tab="page"
          :data="data"
          @action="open"
          @expired="expired"
        />
        <DirectoryBoard
          v-else-if="directories[page]"
          ref="directory"
          :key="page"
          :data="data"
          :tab="page"
          @action="open"
          @expired="expired"
        />
        <FinanceBoard
          v-else-if="['结算', '收支', '对账'].includes(page)"
          ref="finances"
          :key="page"
          :data="data"
          :tab="page"
          @action="open"
          @expired="expired"
        />
        <PassBoard
          v-else-if="page === '课时卡'"
          ref="passBoard"
          :data="data"
          @action="open"
          @expired="expired"
        />
        <OrderBoard
          v-else-if="tradePage"
          :key="page"
          ref="board"
          :tab="page"
          :data="data"
          @action="open"
          @expired="expired"
        />
        <template v-else-if="page === '成长' || page === '任务'">
          <TeachingBoard
            :key="page"
            ref="teachingBoard"
            :collection="page === '成长' ? 'records' : 'assignments'"
            :data="data"
            @action="open"
            @expired="expired"
          />
          <BookingBoard
            v-if="classTasks"
            ref="calendar"
            tab="班级教学"
            :data="data"
            @action="open"
            @expired="expired"
          />
        </template>
        <template v-else>
          <input
            class="search"
            v-model="search"
            placeholder="搜索名称、日期、教练或场地"
          />

          <view class="grid">
            <view class="card" v-for="(item, index) in entries" :key="index">
              <view class="line"
                ><text class="badge">{{ item.label }}</text
                ><text class="money">{{ item.amount }}</text></view
              >
              <view class="name">{{ item.title }}</view>
              <view class="description">{{ item.body }}</view>
              <view v-if="item.buttons.length" class="buttons foot">
                <button
                  class="light"
                  v-for="action in item.buttons"
                  :key="action.text"
                  @click="open(action.op, item.row, action.text, action.args)"
                >
                  {{ action.text }}
                </button>
              </view>
            </view>
          </view>
          <view v-if="!entries.length" class="empty">{{
            search ? "没有匹配的记录" : "暂无记录"
          }}</view>
        </template>
      </view>
      <view v-if="dialog" class="overlay" @click.self="close">
        <view class="panel">
          <view class="line"
            ><view class="name">{{ dialog.title }}</view
            ><view class="close" @click="close">关闭</view></view
          >
          <view class="sub">{{
            dialog.row.name || dialog.row.title || dialog.row.student || ""
          }}</view>
          <view
            v-if="
              ['bill', 'confirmBill', 'payBill'].includes(dialog.op) &&
              dialog.row.period
            "
            class="notice"
          >
            {{ dialog.row.teacher }} · {{ dialog.row.period }} · 第
            {{ dialog.row.revision }} 版 · {{ yuan(dialog.row.total) }}
            <view v-if="dialog.op === 'bill'"
              >重算会纳入新调整，保留原底薪，并交给教练重新核对。</view
            >
            <view v-if="dialog.op === 'payBill'"
              >仅登记已完成的线下发放，请核对金额和凭证。</view
            >
          </view>
          <view v-if="dialog.op === 'requestClosure'" class="notice">
            <view v-if="!trial"
              >先检查未完业务。提交申请会退出全部设备，冷静期内可登录撤回，审核通过后资料无法恢复。</view
            >
            <view v-else-if="trial.blocking.length">{{
              trial.blocking.join(" · ")
            }}</view>
            <view v-else
              >涉及 {{ trial.children }} 名学员。冷静期
              {{
                trial.seconds >= 86400
                  ? trial.seconds / 86400 + " 天"
                  : trial.seconds + " 秒"
              }}。复核后删除联系人、照片、成长记录并解除共享，交易及必要审计保留。</view
            >
          </view>
          <view
            v-for="field in dialog.op === 'requestClosure' &&
            (!trial || trial.blocking.length)
              ? []
              : fields"
            :key="field.key"
            class="field"
          >
            <view class="caption">{{ field.title }}</view>
            <view class="rights" v-if="field.key === 'rights'">
              <text
                class="pill"
                v-for="(label, k) in data.catalog[form.kind]"
                :key="k"
                :class="{
                  selected: (form.rights || '').split(',').includes(k),
                }"
                @click="toggleRight(k)"
                >{{ label }}</text
              >
            </view>
            <TeachingBoard
              v-else-if="
                field.key === 'standard_id' ||
                (field.key === 'child' &&
                  ['record', 'assign'].includes(dialog.op))
              "
              :collection="
                field.key === 'standard_id' ? 'standards' : 'learners'
              "
              :value="form[field.key]"
              :data="data"
              @pick="form[field.key] = $event"
              @expired="expired"
            />
            <PassSelector
              v-else-if="field.key === 'pass_id'"
              :child="form.child"
              :slot="form.slot"
              :value="form.pass_id"
              @pick="choosePass"
              @expired="expired"
            />
            <picker
              v-else-if="field.options"
              :range="field.options"
              range-key="label"
              @change="select(field, $event)"
            >
              <view class="entry pick">{{ chosen(field) }}　⌄</view>
            </picker>
            <textarea
              v-else-if="field.key === 'sheet'"
              style="height: 140px; width: 100%; border: 1px solid #d5dfde"
              :maxlength="16000"
              v-model="form.sheet"
            />
            <input
              v-else
              class="entry"
              :password="field.key === 'password' || field.key === 'old'"
              :maxlength="480"
              v-model="form[field.key]"
              :placeholder="field.title"
            />
          </view>
          <view
            v-if="trial && trial.rows && trial.sheet === form.sheet"
            class="notice"
            ><view v-for="r in trial.rows" :key="r.line"
              >{{ r.line }}　{{ r.name }}　{{ r.status }}</view
            ></view
          >
          <view
            v-if="dialog.op === 'refund' && trial && trial.input === form.units"
            class="notice"
            >预计退款 {{ yuan(trial.amount) }}　{{
              trial.units
                ? "退卡 " + trial.units + " 次"
                : trial.attended
                  ? "保留已核销 " + trial.attended + " 节，取消全部剩余课次"
                  : "取消本次预约"
            }}。审批和资金核实后生效。</view
          >
          <view v-if="dialog.op === 'emergency' && trial" class="notice"
            >联系方式　{{ trial.contact || "未填"
            }}<view>注意事项　{{ trial.caution || "未填" }}</view></view
          >
          <view v-if="quote" class="notice"
            >教学或升级 ¥{{ Number(quote.lesson).toFixed(2) }}　场地 ¥{{
              Number(quote.fee).toFixed(2)
            }}　优惠 ¥{{ Number(quote.discount).toFixed(2)
            }}<view class="name"
              >应付 ¥{{ Number(quote.total).toFixed(2) }}</view
            >提前
            {{ dialog.row.cancel_hours }} 小时退改，已成团请联系客服。</view
          >
          <view v-else-if="!fields.length" class="notice"
            >确认{{ dialog.title }}？{{
              dialog.row.total != null ? yuan(dialog.row.total) : ""
            }}</view
          >
          <view class="error" v-if="message">{{ message }}</view>
          <button
            class="primary full"
            :disabled="busy || (dialog.op === 'order' && !quote)"
            @click="save"
          >
            {{ submitLabel }}
          </button>
        </view>
      </view>
    </view>
  </view>
</template>
