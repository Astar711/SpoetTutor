<script setup>
import SignInPanel from "./SignInPanel.vue";
import WorkspaceNavigation from "./WorkspaceNavigation.vue";
import ReportExport from "./ReportExport.vue";
import ChoiceSearch from "./ChoiceSearch.vue";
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
import { ref, computed, onMounted } from "vue";
import { roles, yuan, can } from "../../model";
import { forms, titles } from "../../forms";
import { cards, actions } from "../../catalog";
import { session, nonce, request, image, locked } from "../../api";

import { useOrderQuote } from "../../useOrderQuote";
import { useWorkspace } from "../../useWorkspace";

const { data, page, menu, clear, refresh, switching, navigate } =
  useWorkspace();
const busy = ref(false),
  message = ref(""),
  form = ref({}),
  dialog = ref(null);
const trial = ref(null);
const search = ref(""),
  suggestion = ref("");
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

let logoutPending = false;
let pendingTab = "";
function expired(e) {
  session();
  clear();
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
function choices(field) {
  if (
    field.key === "parent" ||
    (field.key === "target" && ["campaign", "claim"].includes(dialog.value.op))
  )
    return "workspace/parents?scope=active";
  if (dialog.value.op !== "order" || data.value.me.role !== "STUDENT")
    return "";
  const key = { offer_id: "offers", coupon: "coupons" }[field.key];
  const campus = dialog.value.row.campus;
  return key
    ? "promotions/choices/" +
        key +
        "?product=" +
        encodeURIComponent(form.value.product) +
        (campus ? "&campus=" + encodeURIComponent(campus) : "")
    : "";
}
function updateChoices(field, rows, append) {
  const name =
    { offer_id: "offers", coupon: "coupons" }[field.key] || "families";
  const previous = data.value[name] || [];
  const keep = append
    ? previous
    : previous.filter((row) => row.id === form.value[field.key]);
  const ids = new Set(keep.map((item) => item.id));
  data.value[name] = keep.concat(rows.filter((row) => !ids.has(row.id)));
}
const fields = computed(() =>
  dialog.value
    ? forms(data.value, dialog.value.op, form.value, dialog.value.row)
    : [],
);
const { quote, selection } = useOrderQuote(dialog, form, message, expired);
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
async function go(tab) {
  if (busy.value) {
    pendingTab = tab;
    return;
  }
  if (dialog.value) return;
  try {
    if (!(await navigate(tab))) return;
    search.value = "";
    message.value = "";
    suggestion.value = "";
    uni.pageScrollTo({ scrollTop: 0, duration: 0 });
  } catch (e) {
    if (e.status === 401) expired(e);
    else message.value = e.message;
  }
}
function close() {
  dialog.value = null;
  trial.value = null;
  form.value = {};
  message.value = "";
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
      clear();
      dialog.value = null;
      trial.value = null;
      form.value = {};
    }
    message.value = e.message;
  } finally {
    busy.value = false;
    // A click can arrive while a successful write is still refreshing the board.
    // Only the latest navigation matters. Never carry it into a different session.
    const next = pendingTab;
    pendingTab = "";
    if (logoutPending) {
      logoutPending = false;
      if (data.value.me) logout();
    } else if (next && data.value.me && !dialog.value) {
      await go(next);
    }
  }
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
function login(credentials, register) {
  run(async () => {
    session();
    if (register) await request("register", credentials);
    const result = await request("login", credentials);
    session(result.token);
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
    clear();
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
  if (page.value === "学员" && op === "record") data.value.children = [row];
  if (
    page.value === "需求" &&
    op === "schedule" &&
    !data.value.products.length
  ) {
    return run(async () => {
      const context = data.value;
      const result = await request("workspace?section=SCHEDULE");
      if (
        context !== data.value ||
        context.me.id !== result.me.id ||
        context.me.role !== result.me.role
      )
        return;
      Object.assign(context, result);
      if (!context.products.length) throw new Error("请先发布课程");
      open(op, row, title, args);
    });
  }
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
      clear();
      close();
      uni.showToast({ icon: "none", title: "已处理，请重新登录" });
      return;
    }
    if (op === "password") {
      await request("password", payload);
      session();
      clear();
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
    const target = {
      order: "订单",
      schedule: "排课",
      watch: "候补",
      submitTask: "成长",
      assign: "任务",
    }[op];
    if (target && target !== page.value) {
      search.value = "";
      suggestion.value = "";
      await refresh(target);
      uni.pageScrollTo({ scrollTop: 0, duration: 0 });
    } else if (op === "reviewClosure") {
      await directory.value?.showReviewed(payload.id);
    } else await refreshPage();
    if (op === "pay" && data.value.remoteChannel) {
      uni.showToast({ icon: "none", title: "已提交，请刷新订单确认收款" });
    } else uni.showToast({ icon: "success", title: "操作成功" });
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
    <SignInPanel
      v-if="!data.me"
      :busy="busy"
      :message="message"
      @submit="login"
      @wechat="wechat(false)"
    />
    <view v-else class="workspace">
      <WorkspaceNavigation
        :me="data.me"
        :menu="menu"
        :page="page"
        @go="go"
        @security="open('password')"
        @logout="logout"
      />
      <view v-if="switching" class="content empty">正在加载…</view>
      <view v-else class="content">
        <view class="top">
          <view
            ><view class="eyebrow"
              >SPORTTUTOR　 /　 {{ roles[data.me.role] }}</view
            ><view class="headline">{{ page }}</view></view
          >
          <view class="buttons">
            <!-- #ifdef H5 -->
            <ReportExport
              :key="page"
              :data="data"
              :page="page"
              @expired="expired"
              @error="message = $event"
            />
            <!-- #endif -->
            <button
              v-if="locked && page === '消息'"
              class="light"
              @click="wechat(true)"
            >
              绑定当前微信
            </button>
            <button class="light" :disabled="busy" @click="run(refreshPage)">
              刷新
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
            <ChoiceSearch
              v-if="choices(field)"
              :source="choices(field)"
              :label="field.title"
              @page="(rows, append) => updateChoices(field, rows, append)"
              @expired="expired"
            />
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
