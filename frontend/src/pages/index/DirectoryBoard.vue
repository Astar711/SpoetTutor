<script setup>
import { ref, computed, watch, onUnmounted } from "vue";
import TicketHistory from "./TicketHistory.vue";
import { request } from "../../api";
import { cards } from "../../catalog";
import { directories } from "../../directory";

const props = defineProps({ data: Object, tab: String });
const emit = defineEmits(["action", "expired"]);
const views = computed(() => directories[props.tab]);
const selected = ref(0),
  search = ref(""),
  rows = ref([]),
  next = ref(null),
  loading = ref(false),
  error = ref("");
const view = computed(() => views.value[selected.value]);
const entries = computed(() => {
  const source = { ...props.data };
  for (const [, key] of views.value) source[key] = [];
  source[view.value[1]] = rows.value;
  return cards(source, props.tab);
});

let generation = 0,
  timer;
async function readPage(cursor, token) {
  try {
    let path =
      view.value[2] + "?limit=20&q=" + encodeURIComponent(search.value.trim());
    if (cursor) path += "&cursor=" + encodeURIComponent(cursor);
    const result = await request(path);
    if (token !== generation) return;
    rows.value = cursor ? [...rows.value, ...result.items] : result.items;
    next.value = result.next;
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (token === generation) loading.value = false;
  }
}
function reload(delay = 0) {
  clearTimeout(timer);
  const token = ++generation;
  rows.value = [];
  next.value = null;
  loading.value = true;
  error.value = "";
  if (delay) timer = setTimeout(() => readPage(null, token), delay);
  else return readPage(null, token);
}
function more() {
  if (loading.value || !next.value) return;
  loading.value = true;
  error.value = "";
  return readPage(next.value, ++generation);
}
watch(search, () => reload(200), { flush: "sync" });
watch(selected, () => reload(), { immediate: true, flush: "sync" });
onUnmounted(() => {
  clearTimeout(timer);
  generation++;
});
function showReviewed(id) {
  if (props.tab !== "注销审核") return;
  selected.value = 1;
  search.value = "#" + id;
  return reload();
}
defineExpose({ reload, showReviewed });
</script>
<template>
  <view class="directory">
    <view class="buttons" v-if="views.length > 1">
      <button
        v-for="(item, i) in views"
        :key="item[1]"
        :class="selected === i ? 'primary' : 'light'"
        @click="selected = i"
      >
        {{ item[0] }}
      </button>
    </view>
    <input
      class="search"
      v-model="search"
      maxlength="64"
      :placeholder="tab === '监控' ? '搜索告警历史' : '搜索当前分类'"
    />
    <view class="grid">
      <view
        class="card"
        v-for="item in entries"
        :key="item.row.id || item.row.metric || 'keyVersion'"
      >
        <view class="line"
          ><text class="badge">{{ item.label }}</text
          ><text class="money">{{ item.amount }}</text></view
        >
        <view class="name">{{ item.title }}</view>
        <view class="description">{{ item.body }}</view>
        <TicketHistory
          v-if="tab === '客服' && item.row.reply"
          :ticket="item.row.id"
          @expired="emit('expired', $event)"
        />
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

    <view v-if="error" class="error">{{ error }}</view>
    <view v-if="loading" class="empty">查询中…</view>
    <button v-else-if="error" class="light" @click="next ? more() : reload()">
      重试
    </button>
    <button v-else-if="next" class="light" @click="more">加载更多</button>
    <view v-else-if="!entries.length" class="empty">{{
      search ? "没有匹配的记录" : "暂无记录"
    }}</view>
  </view>
</template>
