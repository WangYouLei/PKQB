<template>
  <div class="settings-card">
    <div class="card-header">
      <div class="header-icon">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/>
          <circle cx="12" cy="7" r="4"/>
        </svg>
      </div>
      <div class="header-content">
        <h2>个人信息</h2>
        <p>修改您的用户名和密码</p>
      </div>
    </div>

    <div class="card-body">
      <div class="form-section">
        <label class="input-label">用户名</label>
        <div class="input-group">
          <input
            type="text"
            v-model="usernameInput"
            placeholder="请输入新用户名"
            class="form-input"
            maxlength="20"
          />
          <button class="btn btn-primary btn-sm" @click="handleUpdateUsername" :disabled="savingUsername || !usernameInput.trim()">
            {{ savingUsername ? '保存中...' : '修改' }}
          </button>
        </div>
        <p class="input-hint">用户名长度2-20个字符</p>
      </div>

      <div class="form-section">
        <label class="input-label">修改密码</label>
        <div class="password-form">
          <input
            :type="showOldPassword ? 'text' : 'password'"
            v-model="oldPasswordInput"
            placeholder="请输入原密码"
            maxlength="128"
            autocomplete="current-password"
            class="form-input"
          />
          <div class="input-group">
            <input
              :type="showNewPassword ? 'text' : 'password'"
              v-model="newPasswordInput"
              placeholder="请输入新密码"
              autocomplete="new-password"
              class="form-input"
              maxlength="128"
            />
            <button class="toggle-visibility-btn" @click="showNewPassword = !showNewPassword">
              <svg v-if="showNewPassword" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/>
                <line x1="1" y1="1" x2="23" y2="23"/>
              </svg>
              <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/>
                <circle cx="12" cy="12" r="3"/>
              </svg>
            </button>
          </div>
          <button class="btn btn-primary" @click="handleUpdatePassword" :disabled="savingPassword || !oldPasswordInput || !newPasswordInput">
            <svg v-if="savingPassword" class="spinner" viewBox="0 0 24 24">
              <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
            </svg>
            {{ savingPassword ? '修改中...' : '修改密码' }}
          </button>
        </div>
        <p class="input-hint">新密码长度至少6个字符</p>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { apiUpdateUsername, apiUpdatePassword } from '@/api'

const userStore = useUserStore()
const router = useRouter()
const usernameInput = ref('')
const savingUsername = ref(false)
const oldPasswordInput = ref('')
const newPasswordInput = ref('')
const showOldPassword = ref(false)
const showNewPassword = ref(false)
const savingPassword = ref(false)

async function handleUpdateUsername() {
  if (savingUsername.value || !usernameInput.value.trim()) return

  const username = usernameInput.value.trim()
  if (username.length < 2 || username.length > 20) {
    alert('用户名长度应在2-20个字符之间')
    return
  }

  savingUsername.value = true
  try {
    const res = await apiUpdateUsername(username)
    if (res.code === 200) {
      userStore.updateUsername(username)
      alert('用户名修改成功！')
      usernameInput.value = ''
    } else {
      alert(res.message || '修改失败')
    }
  } catch (error: unknown) {
    alert((error as Error).message || '修改失败')
  } finally {
    savingUsername.value = false
  }
}

async function handleUpdatePassword() {
  if (savingPassword.value || !oldPasswordInput.value || !newPasswordInput.value) return

  if (newPasswordInput.value.length < 6) {
    alert('新密码长度不能少于6个字符')
    return
  }

  savingPassword.value = true
  try {
    const res = await apiUpdatePassword(oldPasswordInput.value, newPasswordInput.value)
    if (res.code === 200) {
      oldPasswordInput.value = ''
      newPasswordInput.value = ''
      await userStore.logout()
      alert('密码修改成功，请使用新密码重新登录。')
      await router.replace('/login')
    } else {
      alert(res.message || '修改失败')
    }
  } catch (error: unknown) {
    alert((error as Error).message || '修改失败')
  } finally {
    savingPassword.value = false
    showOldPassword.value = false
    showNewPassword.value = false
  }
}
</script>

<style scoped>
.form-section {
  margin-bottom: 24px;
}

.form-section:last-child {
  margin-bottom: 0;
}

.password-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

</style>
