<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { apiLogin } from '@/api'
import AuthShell from '@/components/AuthShell.vue'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const user = useUserStore()
const studentNo = ref('')
const password = ref('')
const loading = ref(false)
const error = ref('')

async function login() {
  if (loading.value) return
  error.value = ''
  loading.value = true
  try {
    const res = await apiLogin({ studentNo: studentNo.value.trim(), password: password.value })
    if (res.code !== 200 || !res.data?.token) throw new Error(res.message || '登录失败')
    user.setUser(res.data)
    await router.replace('/')
  } catch (cause) {
    error.value = (cause as { message?: string })?.message || '登录失败，请检查网络后重试'
  } finally { loading.value = false }
}
</script>

<template>
  <AuthShell :busy="loading" :error="error" @submit="login">
    <label>学号或个人编号
      <input v-model="studentNo" class="learn-field" name="studentNo" autocomplete="username"
        autocapitalize="none" placeholder="注册时填写的编号" required />
    </label>
    <label>密码
      <input v-model="password" class="learn-field" name="password" type="password"
        autocomplete="current-password" maxlength="128" placeholder="请输入密码" required />
    </label>
  </AuthShell>
</template>
