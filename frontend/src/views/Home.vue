<template>
  <div class="study-shell" @keydown.esc="account?.removeAttribute('open')">
    <header class="mast">
      <div class="mast-inner">
        <router-link class="wordmark" to="/" aria-label="PKQB 首页">
          <img src="/pkqb.svg" alt="" />
          PKQB
        </router-link>
        <nav aria-label="学习导航" class="primary-links">
          <router-link to="/today" :class="{ chosen: $route.path.startsWith('/practice/') || $route.path.startsWith('/retest/') || $route.path === '/teaching' }">今日学习</router-link>
          <router-link to="/wrong-question">错题本</router-link>
          <router-link to="/library" :class="{ chosen: $route.path.endsWith('-upload') }">资料库</router-link>
        </nav>
        <div class="tools">
          <router-link class="ask" to="/ai-chat" :class="{ chosen: $route.path === '/rag-chat' }">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="m10 3 2.7 6.3L19 12l-6.3 2.7L10 21l-2.7-6.3L1 12l6.3-2.7Z M19 1v6m-3-3h6"/></svg>
            AI 答疑
          </router-link>
          <NotificationCenter />
          <button class="theme-swap" @click="setTheme(!isLightMode)" :aria-label="isLightMode ? '使用深色模式' : '使用浅色模式'">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
              <path v-if="isLightMode" d="M21 13A9 9 0 0 1 11 3a9 9 0 1 0 10 10Z"/>
              <g v-else><circle cx="12" cy="12" r="4"/><path d="M12 1v4m0 14v4M1 12h4m14 0h4M4 4l3 3m10 10 3 3M4 20l3-3M17 7l3-3"/></g>
            </svg>
          </button>
          <details ref="account" class="profile">
            <summary aria-label="账户与设置">
              <img v-if="userStore.avatarUrl" :src="userStore.avatarUrl" alt="" />
              <span v-else>{{ userStore.username?.slice(0, 1) || '我' }}</span>
            </summary>
            <div class="profile-list" @click="account?.removeAttribute('open')">
              <strong>{{ userStore.username }}</strong>
              <small>{{ userStore.className || '个人空间' }}</small>
              <router-link to="/settings">账户与设置</router-link>
              <button @click="showFeedbackModal = true">意见反馈</button>
              <button @click="handleLogout">退出登录</button>
            </div>
          </details>
        </div>
      </div>
    </header>
    <main class="study-content" @click="account?.removeAttribute('open')">
      <nav class="learn-switch" aria-label="答疑方式" v-if="['/ai-chat', '/rag-chat'].includes($route.path)">
        <router-link to="/ai-chat">自由对话</router-link>
        <router-link to="/rag-chat">查阅资料</router-link>
        <router-link to="/kb-upload">添加资料</router-link>
      </nav>
      <router-view v-slot="{ Component }">
        <KeepAlive include="RubricUpload">
          <component :is="Component" />
        </KeepAlive>
      </router-view>
    </main>

    <!-- 意见反馈模态框 -->
    <div class="feedback-modal-overlay" v-if="showFeedbackModal" @click="showFeedbackModal = false">
      <div class="feedback-modal" @click.stop>
        <button class="modal-close-btn" @click="showFeedbackModal = false">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <line x1="18" y1="6" x2="6" y2="18"/>
            <line x1="6" y1="6" x2="18" y2="18"/>
          </svg>
        </button>
        <div class="modal-header">
          <h3>意见反馈</h3>
          <p>扫描下方二维码添加微信进行意见反馈</p>
        </div>
        <div class="modal-body">
          <div class="qrcode-container">
            <img src="/20260216200513_24_63.png" alt="微信二维码" class="qrcode-image" />
          </div>
          <p class="feedback-tip">请添加微信好友后进行反馈</p>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import { useUserStore } from '@/stores/user'
import { useNotifications } from '@/composables/useNotifications'
import NotificationCenter from '@/components/NotificationCenter.vue'

const userStore = useUserStore()
const { connect: connectNotifications, disconnect: disconnectNotifications } = useNotifications()
const isLightMode = ref(localStorage.getItem('theme') !== 'dark')
const account = ref<HTMLDetailsElement>()
const showFeedbackModal = ref(false)

onMounted(() => {
  if (userStore.isLoggedIn) connectNotifications()
})

onUnmounted(disconnectNotifications)

function setTheme(light: boolean) {
  isLightMode.value = light
  localStorage.setItem('theme', light ? 'light' : 'dark')
  if (light) {
    document.documentElement.classList.add('light')
  } else {
    document.documentElement.classList.remove('light')
  }
}

async function handleLogout() {
  await userStore.logout()
  window.location.href = '/login'
}
</script>

<style scoped>
.mast { border-bottom: 1px solid var(--edge); background: var(--surface); }
.mast-inner, .wordmark, .primary-links, .tools, .ask, .theme-swap { display: flex; align-items: center; }
.mast-inner { width: min(1232px, 94%); min-height: 76px; margin: auto; gap: clamp(24px, 6vw, 80px); }
.mast a { text-decoration: none; color: var(--text-secondary); }
a.wordmark { color: var(--text-primary); font-size: 21px; font-weight: 800; letter-spacing: -.7px; gap: 10px; }
.wordmark img { width: 36px; }
.primary-links { align-self: stretch; gap: clamp(20px, 3.2vw, 48px); }
.primary-links a { position: relative; display: grid; place-items: center; align-self: stretch; font-size: 15px; font-weight: 600; }
.mast a:is(:hover, .router-link-active, .chosen) { color: var(--accent); }
.primary-links :is(.router-link-active, .chosen)::after { content: ''; position: absolute; height: 3px; background: var(--accent); bottom: -1px; inset-inline: 0; border-radius: 4px; }
.tools { margin-left: auto; gap: 14px; }
.ask { font-weight: 600; gap: 7px; font-size: 14px; }
.ask svg, .theme-swap svg { width: 20px; }
.theme-swap { padding: 5px; background: none; border: 0; cursor: pointer; color: var(--text-secondary); }
.profile { position: relative; }
.profile summary { width: 36px; height: 36px; border-radius: 50%; background: var(--accent-light); color: var(--accent); font-weight: 700; display: grid; place-items: center; list-style: none; cursor: pointer; }
.profile summary::-webkit-details-marker { display: none; }
.profile img { width: 36px; height: 36px; object-fit: cover; border-radius: 50%; }
.profile-list { position: absolute; z-index: 150; top: calc(100% + 12px); right: 0; width: 200px; padding: 14px; border: 1px solid var(--edge); border-radius: 16px; display: grid; background: var(--surface); box-shadow: var(--card-shadow); overflow-wrap: anywhere; }
.profile-list :is(a, button) { padding: 9px; color: var(--text-primary); text-align: left; font-size: 14px; background: none; border: 0; border-radius: 9px; cursor: pointer; }
.profile-list :is(a, button):hover { background: var(--accent-light); }
.profile-list strong, .profile-list small { padding-inline: 9px; }
.profile-list small { margin-bottom: 9px; color: var(--text-secondary); }
@media (max-width: 770px) {
  .mast-inner { flex-wrap: wrap; gap: 0; padding-top: 10px; }
  .primary-links { order: 3; width: 100%; justify-content: space-around; height: 48px; }
  .tools { gap: 8px; }
  .wordmark img { width: 31px; }
  a.wordmark { gap: 5px; font-size: 18px; }
}
@media (max-width: 380px) {
  .ask svg { display: none; }
  .tools { gap: 4px; }
}

.feedback-modal-overlay {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.6);
  backdrop-filter: blur(8px);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 1000;
  animation: fadeIn 0.3s ease;
}

@keyframes fadeIn {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

.feedback-modal {
  background: var(--bg-glass);
  border: 1px solid var(--border-glass);
  border-radius: 20px;
  padding: 32px;
  max-width: 400px;
  width: 90%;
  position: relative;
  animation: slideUp 0.3s ease;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.3);
}

@keyframes slideUp {
  from {
    opacity: 0;
    transform: translateY(20px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.modal-close-btn {
  position: absolute;
  top: 16px;
  right: 16px;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  border: 1px solid var(--border-glass);
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all 0.3s ease;
}

.modal-close-btn svg {
  width: 16px;
  height: 16px;
}

.modal-close-btn:hover {
  background: var(--error-light);
  border-color: var(--error);
  color: var(--error);
}

.modal-header {
  text-align: center;
  margin-bottom: 24px;
}

.modal-header h3 {
  font-size: 24px;
  font-weight: 700;
  color: var(--text-primary);
  margin: 0 0 8px 0;
}

.modal-header p {
  font-size: 14px;
  color: var(--text-secondary);
  margin: 0;
}

.modal-body {
  display: flex;
  flex-direction: column;
  align-items: center;
}

.qrcode-container {
  background: #fff;
  padding: 16px;
  border-radius: 16px;
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.1);
  margin-bottom: 16px;
}

.qrcode-image {
  width: 220px;
  height: 220px;
  object-fit: contain;
  display: block;
}

.feedback-tip {
  font-size: 13px;
  color: var(--text-muted);
  margin: 0;
  padding: 8px 16px;
  background: rgba(99, 102, 241, 0.1);
  border-radius: 8px;
  border: 1px solid rgba(99, 102, 241, 0.2);
}
</style>
