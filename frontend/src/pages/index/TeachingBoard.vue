<script setup>
import { computed, ref, onMounted, onUnmounted } from "vue";
import { request } from "../../api";
import { cards } from "../../catalog";
import { teachingPath } from "../../teaching";

const props = defineProps({ collection: String, data: Object, value: String });
const emit = defineEmits(["action", "expired", "pick"]);
const choosing = ["standards", "learners"].includes(props.collection);
const bands = props.collection === "standards";
const records = props.collection === "records";
const types = records
  ? {
      "": "全部记录",
      TEST: "测评",
      TRAIN: "训练打卡",
      PLAN: "训练计划",
      REPORT: "成长报告",
    }
  : { "": "全部任务", OPEN: "待提交", SUBMITTED: "待点评", REVIEWED: "已点评" };
const q = ref(""),
  type = ref(""),
  active = ref({}),
  rows = ref([]),
  next = ref(null),
  history = ref([null]),
  loading = ref(false),
  error = ref(""),
  expanded = ref(false),
  picked = ref(null);
const entries = computed(() =>
  choosing
    ? []
    : cards(
        { ...props.data, [props.collection]: rows.value },
        records ? "成长" : "任务",
      ),
);
const selected = computed(() => {
  if (!props.value) return bands ? "手动记录，不套用评分标准" : "请选择学员";
  const row =
    picked.value ||
    (props.data.children || []).find((x) => x.id === props.value);
  return row ? label(row) : "编号 " + props.value;
});
function label(row) {
  return bands
    ? row.title + " · " + row.region + " " + row.season + " / " + row.unit
    : row.name + " · #" + row.id;
}
let generation = 0;
onUnmounted(() => generation++);
async function load(stack, filters = active.value) {
  const token = ++generation;
  loading.value = true;
  error.value = "";
  rows.value = [];
  next.value = null;
  active.value = filters;
  history.value = stack;
  try {
    const data = await request(
      teachingPath(props.collection, filters, stack[stack.length - 1]),
    );
    if (token !== generation) return;
    rows.value = data.items;
    next.value = data.nextCursor;
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (token === generation) loading.value = false;
  }
}
function search(code) {
  type.value = code;
  return load([null], { q: q.value, type: code });
}
function select(row) {
  picked.value = row;
  emit("pick", row?.id || "");
  expanded.value = false;
}
function toggle() {
  expanded.value = !expanded.value;
  if (expanded.value) search("");
}
onMounted(() => {
  if (!choosing) load([null]);
});
defineExpose({ reload: () => load([null]) });
</script>
<template>
  <view class="teaching">
    <view v-if="choosing" class="entry pick" @click="toggle"
      >{{ selected }}　⌄</view
    >
    <view v-if="!choosing || expanded">
      <view class="buttons" v-if="!choosing">
        <button
          v-for="(name, code) in types"
          :key="code"
          :class="type === code ? 'primary' : 'light'"
          @click="search(code)"
        >
          {{ name }}
        </button>
      </view>
      <view class="buttons">
        <input
          class="entry query"
          maxlength="80"
          v-model="q"
          confirm-type="search"
          @confirm="search(type)"
          :placeholder="
            choosing
              ? bands
                ? '项目、地区或年份'
                : '搜索学员姓名'
              : '学员姓名或标题'
          "
        />
        <button class="light" @click="search(type)">查询</button>
        <button v-if="bands" class="light" @click="select(null)">
          手动记录
        </button>
      </view>
      <view v-if="loading" class="empty">正在查询…</view>
      <view v-else-if="error" class="error"
        >{{ error
        }}<button class="light" @click="load(history)">重试</button></view
      >
      <view v-else-if="!rows.length" class="empty">没有匹配的记录</view>
      <view v-else-if="choosing">
        <view
          v-for="row in rows"
          :key="row.id"
          class="entry pick"
          @click="select(row)"
          >{{ label(row) }}</view
        >
      </view>
      <template v-else>
        <view class="grid">
          <view class="card" v-for="item in entries" :key="item.row.id">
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
                @click="
                  emit('action', action.op, item.row, action.text, action.args)
                "
              >
                {{ action.text }}
              </button>
            </view>
          </view>
        </view>
      </template>
      <view class="buttons" v-if="!loading && (next || history.length > 1)">
        <button
          class="light"
          :disabled="history.length === 1"
          @click="load(history.slice(0, -1))"
        >
          上一页
        </button>
        <text class="sub">第 {{ history.length }} 页</text>
        <button
          class="light"
          :disabled="!next"
          @click="load([...history, next])"
        >
          下一页
        </button>
      </view>
    </view>
  </view>
</template>
<style scoped>
.teaching .buttons {
  margin: 12px 0;
  align-items: center;
}
.query {
  flex: 1;
  min-width: 135px;
}
.teaching .pick {
  height: auto;
  min-height: 42px;
  white-space: normal;
}
</style>
