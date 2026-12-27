<script setup>
import { ref, computed, onMounted, onUnmounted } from "vue";
import { request } from "../../api";
import { labels, day, yuan } from "../../model";
import { cards } from "../../catalog";
import { listPath, flatten } from "../../orders";

const props = defineProps({ data: Object, tab: String });
const emit = defineEmits(["action", "expired"]);
const refunds = computed(() => props.tab === "退款");
const states = computed(() =>
  refunds.value
    ? [
        "",
        "REQUEST",
        "SENDING",
        "PAYOUT",
        "VERIFY",
        "DONE",
        "REJECTED",
        "WITHDRAWN",
      ]
    : [
        "",
        "PENDING",
        "REVIEW",
        "PAID",
        "REFUNDING",
        "REFUNDED",
        "PARTIAL",
        "CLOSED",
      ],
);
const stateNames = computed(() =>
  states.value.map((k) => labels[k] || "全部状态"),
);
const empty = () => ({ code: "", student: "", state: "", from: "", to: "" });
const draft = ref(empty()),
  active = ref(empty()),
  rows = ref([]),
  next = ref(null);
const loading = ref(false),
  error = ref(""),
  detail = ref(null);
const cursors = ref([null]);
const entries = computed(() =>
  cards(
    {
      ...props.data,
      [refunds.value ? "refunds" : "orders"]: rows.value,
    },
    props.tab,
  ),
);
// Late responses must not overwrite a reset, page switch or different session.
let version = 0;
onUnmounted(() => {
  version++;
});
async function load(path, apply) {
  const id = ++version;
  loading.value = true;
  error.value = "";
  detail.value = null;
  try {
    const result = await request(path);
    if (version === id) apply(result);
  } catch (e) {
    if (version !== id) return;
    if ([401, 403].includes(e.status)) {
      rows.value = [];
      emit("expired", e);
    }
    error.value = e.message;
  } finally {
    if (version === id) loading.value = false;
  }
}
function fetchPage(stack, filter) {
  return load(
    listPath(refunds.value, filter, stack[stack.length - 1]),
    (result) => {
      rows.value = result.items.map(flatten);
      next.value = result.nextCursor;
      active.value = filter;
      cursors.value = stack;
    },
  );
}
function search(e) {
  // Read the actual submit snapshot including the last throttled keystroke.
  draft.value = { ...draft.value, ...e.detail.value };
  fetchPage([null], { ...draft.value });
}
function reset() {
  draft.value = empty();
  fetchPage([null], empty());
}
function reload() {
  return fetchPage(cursors.value, active.value);
}
function previous() {
  fetchPage(cursors.value.slice(0, -1), active.value);
}
function following() {
  fetchPage([...cursors.value, next.value], active.value);
}
defineExpose({ reload });
onMounted(reset);

function inspect(row, action) {
  return load("orders/" + (row.order_id || row.id), (value) => {
    if (action) {
      emit(
        "action",
        action.op,
        { ...flatten(value.order), card: value.card },
        action.text,
        action.args,
      );
    } else detail.value = value;
  });
}
function act(row, action) {
  if (loading.value) return;
  if (action.op === "refund") return inspect(row, action);
  emit("action", action.op, row, action.text, action.args);
}
</script>
<template>
  <view class="order-board">
    <form @submit="search">
      <view class="order-filters">
        <input
          name="code"
          v-model="draft.code"
          maxlength="40"
          placeholder="完整订单号"
        />
        <input
          name="student"
          v-model="draft.student"
          maxlength="40"
          placeholder="学员全名"
        />
        <picker
          :range="stateNames"
          :value="states.indexOf(draft.state)"
          @change="draft.state = states[$event.detail.value]"
        >
          <view class="criterion"
            >{{ labels[draft.state] || "全部状态" }} ▾</view
          >
        </picker>
        <picker
          mode="date"
          :value="draft.from"
          @change="draft.from = $event.detail.value"
        >
          <view class="criterion">{{ draft.from || "开始日期" }} ▾</view>
        </picker>
        <picker
          mode="date"
          :value="draft.to"
          @change="draft.to = $event.detail.value"
        >
          <view class="criterion">{{ draft.to || "结束日期" }} ▾</view>
        </picker>
        <view class="buttons">
          <button class="primary" form-type="submit" :disabled="loading">
            查询
          </button>
          <button class="light" @click="reset">重置</button>
        </view>
      </view>
    </form>
    <view v-if="error" class="error">{{ error }}</view>
    <view v-if="loading" class="sub">正在读取{{ tab }}…</view>
    <view v-else-if="!entries.length && !error" class="empty"
      >没有匹配的{{ tab }}</view
    >
    <view class="grid">
      <view class="card" v-for="item in entries" :key="item.row.id">
        <view class="line"
          ><text class="badge">{{ item.label }}</text
          ><text class="money">{{ item.amount }}</text></view
        >
        <view class="name">{{ item.title }}</view>
        <view class="description">{{ item.body }}</view>
        <view class="buttons foot"
          ><button class="light" @click="inspect(item.row)">订单详情</button>
          <button
            class="light"
            v-for="action in item.buttons"
            :key="action.text"
            @click="act(item.row, action)"
          >
            {{ action.text }}
          </button>
        </view>
      </view>
    </view>

    <view v-if="next || cursors.length > 1" class="buttons page-nav">
      <button
        class="light"
        :disabled="loading || cursors.length === 1"
        @click="previous"
      >
        上一页
      </button>
      <text>第 {{ cursors.length }} 页</text>
      <button class="light" :disabled="loading || !next" @click="following">
        下一页
      </button>
    </view>
    <view class="overlay" v-if="detail" @click.self="detail = null">
      <view class="panel">
        <view class="line"
          ><view class="name">订单详情</view
          ><view class="close" @click="detail = null">关闭</view></view
        >
        <view class="sub">{{ detail.order.code }}</view>
        <view class="name"
          >{{ detail.order.student }} · {{ detail.order.title }}</view
        >
        <view class="description"
          >{{ day(detail.order.created_at) }} ·
          {{ labels[detail.order.state] }}</view
        >
        <view class="notice"
          >订单 {{ yuan(detail.order.total) }}　已退
          {{ yuan(detail.order.refunded) }}</view
        >
        <view v-if="detail.payment"
          >收款 {{ yuan(detail.payment.amount) }} ·
          {{ detail.payment.channel }} ·
          {{ day(detail.payment.createdAt) }}</view
        >
        <view v-if="detail.card" class="notice">
          课时卡共 {{ detail.card.units }} 次，可用
          {{ detail.card.available }} 次
          <view
            >已用 {{ detail.card.used }} · 已预约 {{ detail.card.frozen }} ·
            待退 {{ detail.card.reserved }} · 已退
            {{ detail.card.returned }}</view
          >
        </view>
        <view class="name">退款记录</view>
        <view v-for="r in detail.refunds.items" :key="r.id" class="description">
          {{ day(r.created_at) }} · {{ labels[r.state] }} · {{ yuan(r.amount) }}
        </view>
        <view v-if="!detail.refunds.items.length" class="sub">暂无退款</view>
        <view v-if="detail.refunds.nextCursor" class="sub"
          >仅显示最近 10 条，请在退款页按完整订单号查询全部记录。</view
        >
      </view>
    </view>
  </view>
</template>
<style scoped>
.order-filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 10px;
  margin: 20px 0;
}
.order-filters input,
.criterion {
  background: white;
  border: 1px solid #d8e3dc;
  height: 44px;
  border-radius: 11px;
  padding: 10px;
  font-size: 14px;
  cursor: pointer;
}
.order-board .description,
.order-board .sub {
  overflow-wrap: anywhere;
  word-break: break-all;
}
.page-nav {
  justify-content: center;
  margin: 20px 0;
}
button[disabled] {
  opacity: 0.55;
}
</style>
