<script setup>
import { ref } from "vue";
import { roles } from "../../model";
import { locked } from "../../api";
defineProps({ busy: Boolean, message: String });
const emit = defineEmits(["submit", "wechat"]);
const register = ref(false);
const auth = ref({
  role: locked || "STUDENT",
  login: "",
  password: "",
  name: "",
  inviter: "",
});

// Read the form snapshot too: H5 may deliver v-model changes after submit.
function login(values) {
  emit("submit", { ...auth.value, ...values }, register.value);
}
</script>
<template>
  <view class="signin">
    <view class="cover">
      <view class="brand"><text class="mark">S</text> SPORTTUTOR</view>
      <view class="motto">练好每一步<text class="accent">.</text></view>
      <view class="tag">体育家教　 /　 专项训练与成长记录</view>
      <view class="track"></view><view class="track inner"></view
      ><view class="ball"></view>
    </view>
    <view class="access">
      <view class="eyebrow">SPORTTUTOR　 /　 体育家教</view>
      <view class="headline">{{ register ? "注册家庭账号" : "欢迎回来" }}</view>
      <view v-if="!locked && !register" class="choices">
        <text
          v-for="(title, key) in roles"
          :key="key"
          class="pill"
          :class="{ selected: auth.role === key }"
          @click="auth.role = key"
          >{{ title }}</text
        >
      </view>
      <view v-else class="sub">{{ roles[auth.role] }}</view>
      <form @submit="login($event.detail.value)">
        <input
          class="entry"
          name="login"
          v-model="auth.login"
          @blur="auth.login = $event.detail.value"
          placeholder="登录账号"
        />
        <input
          class="entry"
          name="password"
          v-model="auth.password"
          password
          placeholder="密码（至少 10 位）"
          @confirm="login({ password: $event.detail.value })"
        />
        <input
          v-if="register"
          class="entry"
          name="name"
          v-model="auth.name"
          placeholder="家长姓名"
        />
        <input
          v-if="register"
          class="entry"
          name="inviter"
          v-model="auth.inviter"
          placeholder="教练邀请码（选填）"
        />
        <view class="error" v-if="message">{{ message }}</view>
        <button class="primary full" :disabled="busy" form-type="submit">
          {{ register ? "注册并登录" : "登录" }}
        </button>
      </form>
      <button
        v-if="locked && !register"
        class="light full"
        @click="emit('wechat')"
      >
        微信登录
      </button>
      <view
        v-if="auth.role === 'STUDENT'"
        class="link"
        @click="register = !register"
        >{{ register ? "返回登录" : "首次使用？创建家庭账号" }}</view
      >
    </view>
  </view>
</template>
