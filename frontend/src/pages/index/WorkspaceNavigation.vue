<script setup>
import { computed } from "vue";
import { roles } from "../../model";
import { navigation } from "../../navigation";
const props = defineProps({ me: Object, menu: Array, page: String });
const emit = defineEmits(["go", "security", "logout"]);
const groups = computed(() => navigation(props.menu, props.me.role));
</script>
<template>
  <view class="side">
    <view class="brand"><text class="mark">S</text> 体育家教</view>
    <view class="identity">{{ roles[me.role] }}　/　{{ me.name }}</view>
    <view class="nav">
      <view v-for="group in groups" :key="group.label" class="navgroup">
        <view v-if="group.label" class="navlabel">{{ group.label }}</view>
        <button
          class="navitem"
          v-for="tab in group.tabs"
          :key="tab"
          :class="{ current: page === tab }"
          :aria-current="page === tab ? 'page' : 'false'"
          @click="emit('go', tab)"
        >
          {{ tab }}
        </button>
      </view>
    </view>
    <view class="exit security" @click="emit('security')">修改密码</view>
    <view class="exit" @click="emit('logout')">退出登录</view>
  </view>
</template>
