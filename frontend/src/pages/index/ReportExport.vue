<script setup>
import { ref, computed, onUnmounted } from "vue";
import { can } from "../../model";
import { base, headers } from "../../api";
const reports = {
  排课: ["schedule", "课表"],
  结算: ["payroll", "月结单"],
  订单: ["orders", "订单"],
  收支: ["cash", "流水"],
};
const props = defineProps({ data: Object, page: String });
const emit = defineEmits(["expired", "error"]);
const report = computed(() => {
  const item = reports[props.page];
  if (!item || !can(props.data, item[0] + "Export")) return null;
  if (["STUDENT", "COACH"].includes(props.data.me.role)) return null;
  return item;
});
const next = ref(""),
  busy = ref(false);
let controller;
onUnmounted(() => controller?.abort());
async function download(before = "") {
  // #ifdef H5
  if (busy.value || !report.value) return;
  const [type] = report.value;
  busy.value = true;
  controller = new AbortController();
  emit("error", "");
  const timeout = setTimeout(() => controller.abort("timeout"), 30000);
  try {
    const result = await fetch(
      base +
        "export?type=" +
        type +
        (before ? "&before=" + encodeURIComponent(before) : ""),
      {
        headers: headers(),
        credentials: "same-origin",
        signal: controller.signal,
      },
    );
    if (result.status === 401) return emit("expired", new Error("请重新登录"));
    if (!result.ok)
      throw new Error(
        result.status === 429 ? "导出频繁，请稍后继续" : "导出失败，请重试",
      );
    const blob = await result.blob();
    if (controller.signal.aborted) return;
    const link = document.createElement("a");
    link.href = URL.createObjectURL(blob);
    link.download = "sporttutor-" + type + "-" + (before || "first") + ".csv";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 30000);
    next.value = result.headers.get("X-Next-Before") || "";
  } catch (error) {
    if (controller.signal.reason === "timeout")
      emit("error", "导出超时，请重试本批");
    else if (!controller.signal.aborted) emit("error", error.message);
  } finally {
    clearTimeout(timeout);
    busy.value = false;
  }
  // #endif
}
</script>
<template>
  <view class="buttons" v-if="report">
    <button class="light" :disabled="busy" @click="download()">
      {{ busy ? "正在导出…" : "导出" + report[1] }}
    </button>
    <button class="light" v-if="next" :disabled="busy" @click="download(next)">
      继续导出下一批
    </button>
  </view>
</template>
