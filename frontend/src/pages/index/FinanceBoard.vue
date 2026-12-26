<script setup>
import { computed, onMounted, onUnmounted, ref } from "vue";
import { cards } from "../../catalog";
import { day, yuan } from "../../model";
import { request } from "../../api";
import { financePath } from "../../finance";

const props = defineProps({ data: Object, tab: String });
const emit = defineEmits(["action", "expired"]);
const payroll = props.tab === "结算",
  coach = props.data.me.role === "COACH";
const sections = payroll
  ? {
      bills: "月度账单",
      earnings: "收入明细",
      ...(coach ? {} : { rates: "费率历史" }),
    }
  : props.tab === "收支"
    ? {
        expenses: "日常支出",
        cash: "收退款流水",
        months: "月度净收款",
        earned: "履约分摊",
        reconciliation: "订单差异",
      }
    : {
        pending: "待处理",
        channels: "渠道记录",
        differences: "渠道差异",
        receipts: "线下复核",
      };
const states = {
  "": "全部状态",
  OPEN: "待核对",
  DISPUTED: "有异议",
  CONFIRMED: "已核对",
  PAID: "已发放",
};
const actions = {
  LEGACY: "历史账单",
  ISSUE: "首次出账",
  REISSUE: "异议后重算",
  DISPUTED: "提出异议",
  CONFIRMED: "确认金额",
  PAID: "登记发放",
};
const view = ref(Object.keys(sections)[0]),
  period = ref(""),
  q = ref(""),
  status = ref(""),
  teacher = ref("");
const teachers = [
  { id: "", name: "全部教练" },
  ...(props.data.coaches || []).map((c) => ({
    id: c.id,
    name: c.name + " · #" + c.id,
  })),
];
const selectedTeacher = computed(
  () => teachers.find((c) => c.id === teacher.value)?.name,
);
const stateNames = Object.values(states),
  stateKeys = Object.keys(states);
function teacherName(id) {
  return teachers.find((c) => c.id === id)?.name || "#" + id;
}
const monthAllowed = computed(
  () => !["differences", "reconciliation"].includes(view.value),
);
const textAllowed = computed(() => !["months", "earned"].includes(view.value));
const prompts = {
  expenses: "用途、类别或凭证",
  bills: "教练姓名或备注",
  rates: "调价原因",
  earnings: "明细来源或说明",
  cash: "交易号",
  channels: "交易号或标题",
  pending: "交易号或标题",
  differences: "交易号",
  reconciliation: "订单号",
  receipts: "订单编号或凭证",
};
const rows = ref([]),
  loading = ref(false),
  error = ref(""),
  next = ref(null),
  trail = ref([null]),
  active = ref({});
const detail = ref(null),
  revision = ref(null);
let generation = 0;
const timeline = computed(() => detail.value && revision.value === null);
const entries = computed(() => {
  if (timeline.value || view.value === "rates") return [];
  const source = {
    ...props.data,
    bills: [],
    lines: [],
    months: [],
    earned: [],
    reconciliation: [],
    cash: [],
    channels: [],
    differences: [],
    receipts: [],
    hideInvite: true,
  };
  const key =
    detail.value || ["earnings", "expenses"].includes(view.value)
      ? "lines"
      : view.value;
  source[key === "pending" ? "channels" : key] = rows.value;
  return cards(source, props.tab);
});
async function load(stack, filters = active.value) {
  const token = ++generation;
  active.value = filters;
  trail.value = stack;
  loading.value = true;
  rows.value = [];
  next.value = null;
  error.value = "";
  const history = timeline.value;
  const route = detail.value
    ? "bills/" + detail.value.id + (history ? "" : "/lines")
    : view.value;
  try {
    const data = await request(
      financePath(
        route,
        detail.value ? { revision: revision.value } : filters,
        stack[stack.length - 1],
      ),
    );
    if (token !== generation) return;
    if (history) detail.value = data.bill;
    const page = history ? data.events : data;
    rows.value = page.items;
    next.value = page.nextCursor;
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (token === generation) loading.value = false;
  }
}
function search() {
  return load([null], {
    period: monthAllowed.value ? period.value : "",
    q: textAllowed.value ? q.value : "",
    coach: teacher.value,
    state: view.value === "bills" ? status.value : "",
  });
}
function switchView(key) {
  view.value = key;
  period.value = q.value = status.value = teacher.value = "";
  return search();
}
let listStack = [null],
  historyStack = [null];
function showBill(bill) {
  listStack = trail.value;
  detail.value = bill;
  revision.value = null;
  load([null]);
}
function showLines(item) {
  historyStack = trail.value;
  revision.value = item.revision;
  load([null]);
}
function back() {
  if (timeline.value) {
    detail.value = null;
    return load(listStack);
  }
  revision.value = null;
  return load(historyStack);
}
function reload() {
  detail.value = null;
  revision.value = null;
  return load([null]);
}
onMounted(reload);
onUnmounted(() => generation++);
defineExpose({ reload });
</script>

<template>
  <view class="finance">
    <template v-if="!detail">
      <view class="notice" v-if="coach"
        >我的招生邀请码　{{ data.me.id }} ·
        新家庭注册时填写，首节完课后按成交金额计算提成</view
      >
      <view class="buttons">
        <button
          v-for="(title, key) in sections"
          :key="key"
          :class="key === view ? 'primary' : 'light'"
          @click="switchView(key)"
        >
          {{ title }}
        </button>
      </view>
      <view class="buttons filters">
        <picker
          v-if="payroll && !coach"
          :range="teachers"
          range-key="name"
          @change="teacher = teachers[$event.detail.value].id"
        >
          <view class="entry pick">{{ selectedTeacher }}　⌄</view>
        </picker>
        <picker
          v-if="view === 'bills'"
          :range="stateNames"
          @change="status = stateKeys[$event.detail.value]"
        >
          <view class="entry pick">{{ states[status] }}　⌄</view>
        </picker>
        <input
          v-if="monthAllowed"
          class="entry period"
          placeholder="月份 YYYY-MM"
          v-model="period"
          maxlength="7"
          @confirm="search"
        />
        <input
          v-if="textAllowed"
          class="entry keyword"
          :placeholder="prompts[view]"
          v-model="q"
          maxlength="80"
          @confirm="search"
        />
        <button class="light" @click="search">查询</button>
        <button class="light" @click="switchView(view)">重置</button>
      </view>
    </template>
    <view v-else class="buttons">
      <button class="light" @click="back">
        {{ timeline ? "返回账单" : "返回处理历史" }}
      </button>
      <text class="name"
        >{{ detail.teacher }} · {{ detail.period }} ·
        {{ timeline ? "处理历史" : "版本 " + revision + " 的收入明细" }}</text
      >
    </view>
    <view class="empty" v-if="loading">正在加载…</view>
    <view class="error" v-else-if="error"
      >{{ error }}<button class="light" @click="load(trail)">重试</button></view
    >
    <view v-else-if="!rows.length" class="empty">{{
      detail && !timeline ? "该版账单没有底薪以外的明细" : "没有匹配的记录"
    }}</view>
    <view v-else-if="timeline" class="grid">
      <view class="card" v-for="event in rows" :key="event.id">
        <view class="line"
          ><text class="badge">{{ actions[event.action] }}</text
          ><text class="money">{{ yuan(event.total) }}</text></view
        >
        <view class="name"
          >版本 {{ event.revision }} · 底薪 {{ yuan(event.base) }}</view
        >
        <view class="description"
          >{{ event.created_at ? day(event.created_at) : "旧记录未留时间"
          }}{{ event.operator_id ? " · 经办 #" + event.operator_id : "" }}</view
        >
        <view v-if="event.note" class="description">{{ event.note }}</view>
        <view class="buttons" v-if="event.line_through != null"
          ><button class="light" @click="showLines(event)">
            查看该版明细
          </button></view
        >
        <view class="sub" v-else>历史账单未保留明细范围</view>
      </view>
    </view>
    <view v-else-if="view === 'rates'" class="grid">
      <view v-for="rate in rows" :key="rate.id" class="card">
        <view class="badge">{{ day(rate.starts) }}</view>
        <view class="name"
          >{{ teacherName(rate.coach) }} · 底薪 {{ yuan(rate.base) }}</view
        >
        <view class="description"
          >{{
            rate.pay_mode === "PERCENT"
              ? rate.rate + "%"
              : (rate.pay_mode === "PERSON" ? "按人 " : "按节 ") +
                yuan(rate.rate)
          }}
          · 招生 {{ rate.commission }}%</view
        >
        <view class="sub">{{ rate.reason }}</view>
      </view>
    </view>
    <view v-else class="grid">
      <view
        class="card"
        v-for="item in entries"
        :key="
          view === 'differences'
            ? item.row.origin + '-' + item.row.id
            : item.row.id || item.row.period + '-' + item.row.campus
        "
      >
        <view class="line"
          ><text class="badge">{{ item.label }}</text
          ><text class="money">{{ item.amount }}</text></view
        >
        <view class="name">{{ item.title }}</view
        ><view class="description">{{ item.body }}</view>
        <view
          class="buttons foot"
          v-if="item.buttons.length || (view === 'bills' && !detail)"
        >
          <button
            class="light"
            v-if="view === 'bills' && !detail"
            @click="showBill(item.row)"
          >
            账单详情
          </button>
          <button
            class="light"
            v-for="action in item.buttons"
            :key="action.op"
            @click="
              emit('action', action.op, item.row, action.text, action.args)
            "
          >
            {{ action.text }}
          </button>
        </view>
      </view>
    </view>
    <view class="buttons" v-if="!loading && (next || trail.length > 1)">
      <button
        class="light"
        :disabled="trail.length === 1"
        @click="load(trail.slice(0, -1))"
      >
        上一页
      </button>
      <text class="sub">第 {{ trail.length }} 页</text>
      <button class="light" :disabled="!next" @click="load([...trail, next])">
        下一页
      </button>
    </view>
  </view>
</template>
<style scoped>
.finance .buttons {
  align-items: center;
  margin: 12px 0;
}
.period {
  width: 150px;
  max-width: 100%;
}
.keyword {
  flex: 1;
  min-width: 140px;
}
.filters picker {
  max-width: 100%;
}
</style>
