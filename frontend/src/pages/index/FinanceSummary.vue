<script setup>
import { computed, onMounted, onUnmounted, ref } from "vue";
import { yuan } from "../../model";
import { request } from "../../api";
defineProps({ showLiability: Boolean });
const emit = defineEmits(["expired"]);
const summary = ref(null),
  error = ref("");
const metrics = computed(() => {
  const s = summary.value;
  return [
    ["净收款", s ? yuan(s.totals.net) : "—"],
    ["日常支出", s ? yuan(s.totals.costs) : "—"],
    ["待退审核", s ? s.totals.pending : "—"],
    [
      "对账差异",
      s?.channelDifferences == null
        ? "待核对"
        : s.orderDifferences + s.channelDifferences,
    ],
  ];
});
let generation = 0;
async function reload(full = false) {
  const token = ++generation;
  error.value = "";
  if (full !== true) summary.value = null;
  try {
    const data = await request(
      full === true ? "finance/summary" : "finance/overview",
    );
    if (token === generation) summary.value = data;
  } catch (e) {
    if (token !== generation) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  }
}
onMounted(reload);
onUnmounted(() => generation++);
defineExpose({ reload });
</script>
<template>
  <view>
    <view class="metrics">
      <view class="metric" v-for="metric in metrics" :key="metric[0]"
        ><view class="sub">{{ metric[0] }}</view
        >{{ metric[1] }}</view
      >
    </view>
    <button v-if="summary" class="light" @click="reload(true)">
      核对全部流水
    </button>
    <view class="sub" v-if="showLiability && summary">
      未消费权益 {{ yuan(summary.liability.outstanding) }}　可用
      {{ summary.liability.available }} 次 · 冻结
      {{ summary.liability.frozen }} 次 · 待退
      {{ summary.liability.reserved }} 次
    </view>
    <view v-if="error" class="error"
      >{{ error
      }}<button class="light" @click="reload">重新加载汇总</button></view
    >
  </view>
</template>
