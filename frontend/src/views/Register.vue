<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { apiRegister } from '@/api'
import AuthShell from '@/components/AuthShell.vue'
import { useToast } from '@/composables/useToast'
import type { RegisterRequest } from '@/types'

const router = useRouter()
const toast = useToast()
const form = reactive<RegisterRequest>({ username: '', password: '', studentNo: '', classId: null, className: '' })
const loading = ref(false)
const error = ref('')

async function register() {
  if (loading.value) return
  const className = form.className?.trim() || ''
  loading.value = true
  error.value = ''
  try {
    const result = await apiRegister({ ...form, username: form.username.trim(), studentNo: form.studentNo.trim(), className })
    if (result.code !== 200) throw new Error(result.message || '注册失败')
    toast.success(className ? '注册成功，入班申请待审核。可以先使用个人空间。' : '个人账号注册成功，请登录', 5000)
    await router.replace('/login')
  } catch (cause) {
    error.value = (cause as { message?: string })?.message || '注册失败，请检查网络后重试'
  } finally { loading.value = false }
}
</script>

<template>
  <AuthShell register :busy="loading" :error="error" @submit="register">
    <label>用户名
      <input v-model="form.username" class="learn-field" name="username" autocomplete="nickname"
        minlength="2" maxlength="64" placeholder="2 至 64 个字符" required />
    </label>
    <label>学号或个人编号
      <input v-model="form.studentNo" class="learn-field" name="studentNo" autocomplete="username"
        autocapitalize="none" pattern="[a-zA-Z0-9]{2,32}" minlength="2" maxlength="32"
        placeholder="2 至 32 位字母或数字" title="请使用 2 至 32 位字母或数字" required />
    </label>
    <label>密码
      <input v-model="form.password" class="learn-field" name="password" type="password" autocomplete="new-password"
        minlength="6" maxlength="64" placeholder="6 至 64 个字符" required />
    </label>
    <label>申请入班（选填）
      <input v-model="form.className" class="learn-field" name="className" maxlength="100" placeholder="填写老师提供的班级名称" />
      <small>审核通过后可查看班级资料。也可以注册后再申请。</small>
    </label>
  </AuthShell>
</template>
