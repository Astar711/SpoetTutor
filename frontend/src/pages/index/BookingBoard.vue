<script setup>
import { ref, computed, onMounted, onUnmounted } from "vue";
import { request } from "../../api";
import { bookingPath, initialFilters, watchAction } from "../../booking";
import { cards } from "../../catalog";
import { day, kinds, labels } from "../../model";

const props = defineProps({ data: Object, tab: String });
const emit = defineEmits(["action", "expired"]);
const overview = props.tab === "总览";
const lessons = ["选课", "排课"].includes(props.tab);
const classTasks = props.tab === "班级教学";
const resource = ref(
  { 课表: "entries", 候补: "watches", 排班: "shifts" }[props.tab] || "slots",
);
const draft = ref(initialFilters(props.tab));
const active = ref({ ...draft.value });
const rows = ref([]),
  cursors = ref([null]),
  next = ref(null);
const error = ref(""),
  loading = ref(false);
const packs = computed(() => active.value.kind === "PACK");
const windows = ["ALL", "UPCOMING", "PAST"];
const windowNames = ["全部日期", "近期与未结束", "已结束"];
const states =
  props.tab === "课表"
    ? [
        "",
        "BOOKED",
        "PRESENT",
        "DONE",
        "ABSENT",
        "LEAVE",
        "MOVED",
        "HOLD",
        "WAIT",
        "PAUSED",
        "CANCEL",
      ]
    : props.tab === "候补"
      ? ["", "WAIT", "OFFER", "BOOKED", "EXPIRED", "CANCEL"]
      : [];
const stateNames = states.map((k) =>
  props.tab === "候补"
    ? { WAIT: "排队中", OFFER: "轮到你了", BOOKED: "已预约" }[k] ||
      labels[k] ||
      "全部状态"
    : labels[k] || "全部状态",
);
const entries = computed(() => {
  const source = {
    ...props.data,
    slots: [],
    entries: [],
    watches: [],
    shifts: [],
    blocks: [],
    [resource.value]: rows.value,
  };
  if (classTasks) source.assignments = [];
  if (packs.value) {
    const keyword = active.value.q.toLowerCase().trim();
    source.packOptions = source.products.filter(
      (p) =>
        p.kind === "PACK" &&
        +p.active &&
        [p.name, p.sport, source.coaches.find((c) => c.id === p.coach)?.name]
          .join(" ")
          .toLowerCase()
          .includes(keyword),
    );
  }
  return cards(source, classTasks ? "任务" : props.tab);
});

// Invalidate any slow response after a filter reset, navigation or close.
let generation = 0;
onUnmounted(() => {
  generation++;
});
async function load(path, apply) {
  const id = ++generation;
  error.value = "";
  loading.value = true;
  try {
    const result = await request(path);
    if (id === generation) apply(result);
  } catch (e) {
    if (id !== generation) return;
    if ([401, 403].includes(e.status)) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (id === generation) loading.value = false;
  }
}
function fetchPage(stack, filter, endpoint = resource.value) {
  const update = (result) => {
    resource.value = endpoint;
    cursors.value = stack;
    rows.value = result.items;
    next.value = result.nextCursor;
    active.value = filter;
  };
  if (filter.kind === "PACK") {
    generation++;
    loading.value = false;
    error.value = "";
    update({ items: [], nextCursor: null });
    return;
  }
  const params = classTasks ? { ...filter, classesOnly: true } : filter;
  return load(
    bookingPath(endpoint, params, stack[stack.length - 1], overview ? 6 : 20),
    update,
  );
}
function submit(e) {
  draft.value = { ...draft.value, ...e.detail.value };
  fetchPage([null], { ...draft.value });
}
function reset(kind = "", endpoint = resource.value) {
  draft.value = { ...initialFilters(props.tab), kind };
  return fetchPage([null], { ...draft.value }, endpoint);
}
function previous() {
  fetchPage(cursors.value.slice(0, -1), active.value);
}
function following() {
  fetchPage([...cursors.value, next.value], active.value);
}
function reload() {
  return fetchPage(cursors.value, active.value);
}
defineExpose({ reload });
onMounted(() => reset());

const chooser = ref(null);
function pickPage(stack) {
  const c = chooser.value;
  return load(
    bookingPath(
      "entries/" + c.row.id + "/alternatives",
      {},
      stack[stack.length - 1],
      8,
    ),
    (result) => {
      chooser.value = { ...c, ...result, stack };
    },
  );
}
function dismiss() {
  generation++;
  loading.value = false;
  error.value = "";
  chooser.value = null;
}
function choose(slot) {
  const { row, action } = chooser.value;
  dismiss();
  emit("action", action.op, { ...row, targets: [slot] }, action.text, {
    slot: slot.id,
    source: row.slot,
  });
}
function act(row, action) {
  if (loading.value) return;
  if (action.op === "move" || action.op === "makeup") {
    chooser.value = { row, action, items: [], stack: [null] };
    return pickPage([null]);
  }
  if (action.op === "watchOrder") {
    const order = watchAction(row);
    return load("booking/watches/" + row.id + "/slot", (slot) => {
      emit("action", order.op, slot, order.text, {
        ...order.args,
        product: slot.product,
      });
    });
  }
  emit("action", action.op, row, action.text, action.args);
}
</script>

<template>
  <view class="booking-board">
    <view v-if="classTasks" class="name">班级教学</view>
    <view v-if="lessons" class="choices">
      <text class="pill" :class="{ selected: !active.kind }" @click="reset()"
        >全部课次</text
      >
      <text
        class="pill"
        v-for="(name, key) in kinds"
        :key="key"
        :class="{ selected: active.kind === key }"
        @click="reset(key)"
        >{{ name }}</text
      >
    </view>
    <view v-if="tab === '排班'" class="choices">
      <text
        class="pill"
        :class="{ selected: resource === 'shifts' }"
        @click="reset('', 'shifts')"
        >工作时段</text
      >
      <text
        class="pill"
        :class="{ selected: resource === 'blocks' }"
        @click="reset('', 'blocks')"
        >休假与维护</text
      >
    </view>
    <form v-if="!overview" @submit="submit">
      <view class="filters">
        <input
          name="q"
          v-model="draft.q"
          maxlength="60"
          :placeholder="
            packs
              ? '课程、项目或教练'
              : tab === '课表'
                ? '学员、课程、教练或场地'
                : tab === '候补'
                  ? '学员、课程或教练'
                  : tab === '排班'
                    ? '教练、场地或原因'
                    : '课程、教练或场地'
          "
        />
        <template v-if="!packs">
          <picker
            v-if="tab !== '选课'"
            :range="windowNames"
            :value="windows.indexOf(draft.window)"
            @change="draft.window = windows[$event.detail.value]"
          >
            <view class="criterion"
              >{{ windowNames[windows.indexOf(draft.window)] }} ▾</view
            >
          </picker>
          <picker
            v-if="states.length"
            :range="stateNames"
            :value="states.indexOf(draft.state)"
            @change="draft.state = states[$event.detail.value]"
          >
            <view class="criterion"
              >{{ stateNames[states.indexOf(draft.state)] }} ▾</view
            >
          </picker>
          <picker
            mode="date"
            :value="draft.from"
            @change="draft.from = $event.detail.value"
          >
            <view class="criterion">{{ draft.from || "起始日期" }} ▾</view>
          </picker>
          <picker
            mode="date"
            :value="draft.to"
            @change="draft.to = $event.detail.value"
          >
            <view class="criterion">{{ draft.to || "结束日期" }} ▾</view>
          </picker>
        </template>
        <view class="buttons">
          <button class="primary" form-type="submit" :disabled="loading">
            查询
          </button>
          <button class="light" @click="reset(active.kind)">重置</button>
        </view>
      </view>
    </form>
    <view v-if="error && !chooser" class="error">{{ error }}</view>
    <view v-if="loading && !chooser" class="sub">正在读取课表…</view>
    <view v-if="!entries.length && !loading && !error" class="empty">{{
      packs
        ? "没有匹配的课时包"
        : tab === "课表" && active.window === "UPCOMING"
          ? "暂无未结束的预约，可切换到全部日期查看历史课表"
          : "暂无匹配记录"
    }}</view>
    <view class="grid">
      <view v-for="item in entries" :key="item.row.id" class="card">
        <view class="line"
          ><text class="badge">{{ item.label }}</text
          ><text class="money">{{ item.amount }}</text></view
        >
        <view class="name">{{ item.title }}</view>
        <view class="description">{{ item.body }}</view>
        <view v-if="item.buttons.length" class="buttons foot">
          <button
            v-for="action in item.buttons"
            :key="action.text"
            class="light"
            :disabled="loading"
            @click="act(item.row, action)"
          >
            {{ action.text }}
          </button>
        </view>
      </view>
    </view>
    <view
      v-if="!overview && (next || cursors.length > 1)"
      class="buttons page-nav"
    >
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
    <view v-if="chooser" class="overlay" @click.self="dismiss">
      <view class="panel">
        <view class="line"
          ><view class="name">选择{{ chooser.action.text }}课次</view
          ><view class="close" @click="dismiss">关闭</view></view
        >
        <view class="sub"
          >{{ chooser.row.student }} · {{ chooser.row.name }} · 原定
          {{ day(chooser.row.starts) }}</view
        >
        <view v-if="error" class="error">{{ error }}</view>
        <view v-else-if="loading" class="sub">正在核对可选课次…</view>
        <view v-else-if="!chooser.items.length" class="empty">{{
          chooser.nextCursor
            ? "本批时段均有冲突，可继续查看下一页"
            : "暂时没有可选时段"
        }}</view>
        <button
          v-for="slot in chooser.items"
          :key="slot.id"
          class="light available"
          :disabled="loading"
          @click="choose(slot)"
        >
          {{ day(slot.starts) }} · {{ slot.teacher }} · {{ slot.venue_name }}
        </button>
        <view
          class="buttons page-nav"
          v-if="chooser.nextCursor || chooser.stack.length > 1"
        >
          <button
            class="light"
            :disabled="loading || chooser.stack.length === 1"
            @click="pickPage(chooser.stack.slice(0, -1))"
          >
            上一页
          </button>
          <button
            class="light"
            :disabled="loading || !chooser.nextCursor"
            @click="pickPage(chooser.stack.concat(chooser.nextCursor))"
          >
            下一页
          </button>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 10px;
  margin: 18px 0;
}
.filters input,
.criterion {
  background: white;
  border: 1px solid #d8e3dc;
  height: 44px;
  border-radius: 11px;
  padding: 10px;
  font-size: 14px;
  cursor: pointer;
}
.filters input {
  min-width: 0;
}
.page-nav {
  justify-content: center;
  margin: 20px 0;
}
.available {
  margin: 10px 0;
  width: 100%;
  height: auto;
  line-height: 1.5;
  padding: 12px;
  white-space: normal;
  text-align: left;
}
button[disabled] {
  opacity: 0.55;
}
.description {
  overflow-wrap: anywhere;
}
</style>
