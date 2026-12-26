<script setup>
import { ref, onUnmounted, watch } from "vue";
import { request } from "../../api";
import { passPath } from "../../passes";
import { day } from "../../model";

const props = defineProps({ child: String, slot: String, value: String });
const emit = defineEmits(["pick", "expired"]);
const cards = ref([]),
  next = ref(null),
  stack = ref([null]),
  selected = ref(null);
const loading = ref(false),
  error = ref(""),
  expanded = ref(false);
let generation = 0;
async function load(cursors) {
  const token = ++generation;
  loading.value = true;
  error.value = "";
  try {
    const path = passPath(
      "",
      { child: props.child, slot: props.slot },
      cursors[cursors.length - 1],
      5,
    );
    const result = await request(path);
    if (token !== generation) return;
    cards.value = result.items;
    next.value = result.nextCursor;
    stack.value = cursors;
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    if (token === generation) loading.value = false;
  }
}
function pick(card) {
  selected.value = card;
  expanded.value = false;
  emit("pick", card?.id || "");
}
watch(
  () => [props.child, props.slot],
  () => {
    generation++;
    error.value = "";
    loading.value = false;
    cards.value = [];
    stack.value = [null];
    next.value = null;
    selected.value = null;
    expanded.value = false;
    if (props.child && props.slot) load([null]);
  },
  { immediate: true, flush: "sync" },
);
onUnmounted(() => {
  generation++;
});
</script>
<template>
  <view class="pass-selector">
    <view class="entry pick" @click="expanded = !expanded">
      {{
        value && selected
          ? selected.title + " #" + selected.id
          : "不使用课时卡"
      }}　⌄
    </view>
    <view v-if="loading" class="sub">正在查找适用课时卡…</view>
    <view v-else-if="error" class="error"
      >{{ error }}<text class="pill" @click="load(stack)">重试</text></view
    >
    <view v-else-if="!cards.length && child" class="sub"
      >该学员暂无适用于本节课的卡</view
    >
    <view v-else-if="!expanded && cards.length" class="sub"
      >有适用课时卡，点开可选择抵扣</view
    >
    <view v-if="expanded" class="options">
      <view class="choice" @click="pick(null)">不使用课时卡</view>
      <view
        class="choice"
        :class="{ chosen: value === card.id }"
        v-for="card in cards"
        :key="card.id"
        @click="pick(card)"
      >
        <view>{{ card.title }} #{{ card.id }}</view>
        <view class="sub"
          >余 {{ card.available }} 次 · {{ day(card.expires) }} 到期</view
        >
      </view>
      <view v-if="next || stack.length > 1" class="buttons">
        <button
          class="light"
          :disabled="loading || stack.length === 1"
          @click="load(stack.slice(0, -1))"
        >
          上一页
        </button>
        <button
          class="light"
          :disabled="loading || !next"
          @click="load(stack.concat(next))"
        >
          下一页
        </button>
      </view>
    </view>
  </view>
</template>
<style scoped>
.options {
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid #cadcd9;
  background: #fff;
}
.choice {
  padding: 10px 0;
  cursor: pointer;
  border-bottom: 1px solid #e0e9e8;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.choice:last-child {
  border-bottom: none;
}
.chosen {
  color: #087362;
  font-weight: 600;
}
</style>
