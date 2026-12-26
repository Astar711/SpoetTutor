<script setup>
import { ref, onUnmounted } from "vue";
import { request } from "../../api";
import { day } from "../../model";
const props = defineProps({ ticket: String });
const emit = defineEmits(["expired"]);
const open = ref(false),
  rows = ref([]),
  next = ref(null),
  error = ref(""),
  loading = ref(false);
let active = true;
onUnmounted(() => {
  active = false;
});
async function read() {
  if (loading.value) return;
  open.value = true;
  error.value = "";
  loading.value = true;
  try {
    const page = await request(
      "support/tickets/" +
        encodeURIComponent(props.ticket) +
        "/replies?limit=10" +
        (next.value ? "&cursor=" + encodeURIComponent(next.value) : ""),
    );
    if (!active) return;
    rows.value.push(...page.items);
    next.value = page.next;
  } catch (e) {
    if (!active) return;
    if (e.status === 401) emit("expired", e);
    else error.value = e.message;
  } finally {
    loading.value = false;
  }
}
</script>
<template>
  <view class="history">
    <button
      class="light"
      v-if="!open"
      @click="rows.length ? (open = true) : read()"
    >
      回复历史
    </button>
    <template v-else>
      <view class="description" v-for="row in rows" :key="row.id"
        >{{ day(row.created_at) }} · {{ row.note }}</view
      >
      <view v-if="error" class="error">{{ error }}</view>
      <view v-if="!loading && !error && !rows.length" class="description"
        >暂无历史明细</view
      >
      <view class="buttons">
        <button
          v-if="error || next || loading"
          class="light"
          :disabled="loading"
          @click="read"
        >
          {{ loading ? "查询中…" : error ? "重试" : "更早回复" }}
        </button>
        <button class="light" @click="open = false">收起历史</button>
      </view>
    </template>
  </view>
</template>
