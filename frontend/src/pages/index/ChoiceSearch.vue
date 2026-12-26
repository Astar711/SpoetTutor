<script setup>
import { ref, watch, onUnmounted } from "vue";
import { request } from "../../api";

const props = defineProps({ source: String, label: String });
const emit = defineEmits(["page", "expired"]);
const search = ref(""),
  next = ref(""),
  error = ref(""),
  loading = ref(false);
let generation = 0,
  timer;
async function load(cursor, token) {
  loading.value = true;
  error.value = "";
  try {
    const result = await request(
      props.source +
        "&limit=20&q=" +
        encodeURIComponent(search.value.trim()) +
        (cursor ? "&cursor=" + encodeURIComponent(cursor) : ""),
    );
    if (token !== generation) return;
    next.value = result.next;
    emit("page", result.items, !!cursor);
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (token === generation) loading.value = false;
  }
}
function more() {
  load(next.value, ++generation);
}
watch(
  [() => props.source, search],
  () => {
    clearTimeout(timer);
    const token = ++generation;
    next.value = "";
    loading.value = true;
    timer = setTimeout(() => load("", token), search.value ? 250 : 0);
  },
  { immediate: true, flush: "sync" },
);
onUnmounted(() => {
  generation++;
  clearTimeout(timer);
});
</script>
<template>
  <view>
    <input
      v-model="search"
      class="search"
      maxlength="64"
      :placeholder="'搜索' + label + '，支持 #编号'"
    />
    <view v-if="loading" class="sub">查询中…</view>
    <button v-else-if="error || next" class="light" @click="more">
      {{ error ? error + " · 重试" : "加载更多" }}
    </button>
  </view>
</template>
