<script setup>
import { ref, computed, onMounted, onUnmounted } from "vue";
import { can, day, yuan } from "../../model";
import { passPath, journalLabels, extensionLabels } from "../../passes";
import { request } from "../../api";

const props = defineProps({ data: Object });
const emit = defineEmits(["action", "expired"]);
const family = computed(() => props.data.me.role === "STUDENT");
const review = ref(false),
  draft = ref(""),
  state = ref(""),
  active = ref({});
const cards = ref([]),
  stack = ref([null]),
  next = ref(null);
const history = ref(null),
  error = ref(""),
  loading = ref(false);
const filters = computed(() =>
  review.value
    ? { "": "全部申请", ...extensionLabels }
    : {
        "": "全部课时卡",
        AVAILABLE: "有可用次数",
        FROZEN: "预约冻结",
        REFUNDING: "退款中",
        EXHAUSTED: "已用完或退完",
        EXPIRED: "已过期",
      },
);
const stateCodes = computed(() => Object.keys(filters.value));
const stateNames = computed(() => Object.values(filters.value));
let generation = 0;
function invalidate() {
  generation++;
  loading.value = false;
  error.value = "";
}
onUnmounted(invalidate);
async function load(path, apply) {
  const token = ++generation;
  loading.value = true;
  error.value = "";
  try {
    const result = await request(path);
    if (token === generation) apply(result);
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (token === generation) loading.value = false;
  }
}
function page(cursors, filters = active.value) {
  return load(
    passPath(
      review.value ? "extensions" : "",
      filters,
      cursors[cursors.length - 1],
    ),
    (result) => {
      cards.value = result.items;
      next.value = result.nextCursor;
      stack.value = cursors;
      active.value = filters;
    },
  );
}
function submit(e) {
  if (!review.value) draft.value = e.detail.value.q ?? draft.value;
  return page([null], {
    state: state.value,
    q: review.value ? "" : draft.value,
  });
}
function reset(applications = false) {
  invalidate();
  review.value = applications;
  state.value = "";
  draft.value = "";
  cards.value = [];
  next.value = null;
  stack.value = [null];
  active.value = {};
  return page([null]);
}
function ledger(card, cursors = [null]) {
  return load(
    passPath(card.id + "/journal", {}, cursors[cursors.length - 1]),
    (result) => {
      history.value = { card, stack: cursors, ...result };
    },
  );
}
function close() {
  invalidate();
  history.value = null;
}
function reload() {
  close();
  return page(stack.value);
}
function decide(row, approve) {
  emit("action", "extendDecision", row, approve ? "同意延期" : "驳回延期", {
    decision: approve ? "APPROVED" : "REJECTED",
  });
}
defineExpose({ reload });
onMounted(() => reset());
</script>
<template>
  <view class="pass-board">
    <view class="pass-tabs">
      <text class="pill" :class="{ selected: !review }" @click="reset(false)"
        >卡片与流水</text
      >
      <text class="pill" :class="{ selected: review }" @click="reset(true)"
        >延期申请</text
      >
    </view>
    <form @submit="submit">
      <view class="filters">
        <input
          v-if="!review"
          name="q"
          maxlength="80"
          v-model="draft"
          placeholder="卡号、订单号、课程或学员"
        />
        <picker
          :range="stateNames"
          :value="stateCodes.indexOf(state)"
          @change="state = stateCodes[$event.detail.value]"
        >
          <view class="status">{{ filters[state] }} ▾</view>
        </picker>
        <view class="buttons">
          <button class="primary" form-type="submit" :disabled="loading">
            查询
          </button>
          <button class="light" @click="reset(review)">重置</button>
        </view>
      </view>
    </form>
    <view v-if="error && !history" class="error">{{ error }}</view>
    <view v-if="loading && !history" class="sub">正在查询…</view>
    <view v-else-if="!error && !cards.length" class="empty">{{
      review ? "暂无匹配的延期申请" : "暂无匹配的课时卡"
    }}</view>
    <view class="grid" v-if="!review">
      <view class="card" v-for="card in cards" :key="card.id">
        <view class="line">
          <text class="badge">{{ card.student }} · #{{ card.id }}</text>
          <text class="money"
            >{{ card.expired ? "已过期 · " : "" }}余
            {{ card.available }} 次</text
          >
        </view>
        <view class="name">{{ card.title }}</view>
        <view class="sub"
          >{{ card.sport }} · {{ card.duration }} 分钟 ·
          {{ card.teacher || "不限指定教练" }}</view
        >
        <view class="description"
          >共 {{ card.units }} 次 · 已用 {{ card.used }} · 冻结
          {{ card.frozen }} · 待退 {{ card.reserved }} · 已退
          {{ card.returned }}</view
        >
        <view class="sub">有效期至 {{ day(card.expires) }}</view>
        <view class="sub"
          >{{
            card.freeVenue ? "免场地费" : "场地抵扣 " + yuan(card.venueCredit)
          }}{{
            card.eligibleGrades ? " · 等级 " + card.eligibleGrades : ""
          }}</view
        >
        <view class="sub" v-if="card.eligibleVenues"
          >适用场地编号 {{ card.eligibleVenues }}</view
        >
        <view class="sub">订单 {{ card.code }}</view>
        <view class="buttons foot">
          <button class="light" @click="ledger(card)">查看流水</button>
          <text v-if="card.pendingExtension" class="badge">延期审核中</text>
          <button
            v-else-if="
              family &&
              can(data, 'extend') &&
              card.used + card.returned < card.units &&
              !card.reserved
            "
            class="light"
            @click="emit('action', 'extend', card, '申请延期')"
          >
            申请延期
          </button>
        </view>
      </view>
    </view>
    <view class="grid" v-else>
      <view class="card" v-for="row in cards" :key="row.id">
        <view class="line"
          ><text class="badge">{{ extensionLabels[row.state] }}</text
          ><text class="money">{{ row.days }} 天</text></view
        >
        <view class="name">{{ row.title }} · #{{ row.pass_id }}</view>
        <view class="sub"
          >{{ row.student }} · {{ day(row.created_at) }} 申请</view
        >
        <view class="description">{{ row.reason }}</view>
        <view class="sub">原到期时间 {{ day(row.before_expiry) }}</view>
        <view class="sub" v-if="row.after_expiry"
          >新到期时间 {{ day(row.after_expiry) }}</view
        >
        <view v-if="row.decision_note" class="description">{{
          row.decision_note
        }}</view>
        <view
          class="buttons foot"
          v-if="
            !family && can(data, 'extendDecision') && row.state === 'REQUEST'
          "
        >
          <button class="primary" @click="decide(row, true)">同意延期</button>
          <button class="light" @click="decide(row, false)">驳回延期</button>
        </view>
      </view>
    </view>
    <view class="buttons pager" v-if="next || stack.length > 1">
      <button
        class="light"
        :disabled="loading || stack.length === 1"
        @click="page(stack.slice(0, -1))"
      >
        上一页
      </button>
      <text>第 {{ stack.length }} 页</text>
      <button
        class="light"
        :disabled="loading || !next"
        @click="page(stack.concat(next))"
      >
        下一页
      </button>
    </view>
    <view v-if="history" class="overlay" @click.self="close">
      <view class="panel">
        <view class="line"
          ><view class="name">课时流水 · #{{ history.card.id }}</view
          ><view class="close" @click="close">关闭</view></view
        >
        <view v-if="error" class="error">{{ error }}</view>
        <view v-if="!history.items.length" class="sub">暂无流水记录</view>
        <view v-for="entry in history.items" :key="entry.id" class="event">
          <view class="line"
            ><text
              >{{ journalLabels[entry.action] || entry.action }}
              {{ entry.units }} 次</text
            >
            <text class="badge">{{
              entry.availableAfter == null
                ? "无历史快照"
                : "变更后余 " + entry.availableAfter + " 次"
            }}</text></view
          >
          <view class="sub"
            >{{ day(entry.createdAt) }} · 订单 #{{ entry.orderId }}</view
          >
        </view>
        <view
          class="buttons pager"
          v-if="history.nextCursor || history.stack.length > 1"
        >
          <button
            class="light"
            :disabled="loading || history.stack.length === 1"
            @click="ledger(history.card, history.stack.slice(0, -1))"
          >
            上一页
          </button>
          <text>第 {{ history.stack.length }} 页</text>
          <button
            class="light"
            :disabled="loading || !history.nextCursor"
            @click="
              ledger(history.card, history.stack.concat(history.nextCursor))
            "
          >
            下一页
          </button>
        </view>
      </view>
    </view>
  </view>
</template>
<style scoped>
.pass-tabs,
.filters,
.pager {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.filters input,
.status {
  border: 1px solid #cadcd9;
  border-radius: 10px;
  background: #fff;
  padding: 0 12px;
  line-height: 42px;
  height: 42px;
  font-size: 14px;
}
.filters input {
  flex: 1 1 235px;
  min-width: 0;
}
.event {
  padding: 14px 0;
  border-bottom: 1px solid #e0e9e8;
}
.pager {
  justify-content: center;
  margin-top: 16px;
}
.card,
.event {
  overflow-wrap: anywhere;
}
</style>
