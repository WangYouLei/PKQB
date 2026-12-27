<template>
  <router-view />
  <ToastContainer />
  <GlobalLoading />
</template>

<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'
import { useUserStore } from '@/stores/user'
import { clearPracticeCache } from '@/utils/session'
import ToastContainer from '@/components/ToastContainer.vue'
import GlobalLoading from '@/components/GlobalLoading.vue'

const userStore = useUserStore()

userStore.loadFromStorage()

// 其他标签页切换账号时重建页面，释放上一用户的草稿、会话和事件订阅。
function syncSession(event: StorageEvent) {
  if (event.storageArea !== localStorage || (event.key !== 'token' && event.key !== null)) return
  if ((localStorage.getItem('token') || '') !== userStore.token) {
    clearPracticeCache(userStore.userId)
    window.location.reload()
  }
}

onUnmounted(() => window.removeEventListener('storage', syncSession))
onMounted(() => {
  window.addEventListener('storage', syncSession)
  const savedTheme = localStorage.getItem('theme')
  if (savedTheme !== 'dark') {
    document.documentElement.classList.add('light')
  }
})
</script>
