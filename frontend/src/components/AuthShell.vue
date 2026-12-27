<script setup lang="ts">
import StudySketch from './StudySketch.vue'

defineProps<{ register?: boolean; busy: boolean; error: string }>()
defineEmits<{ submit: [] }>()
</script>

<template>
  <main class="study-shell access">
    <section class="access-panel">
      <div class="cover">
        <div class="logo"><img src="/pkqb.svg" alt="" />PKQB</div>
        <StudySketch />
        <div class="intro">
          <p class="headline">从自己的试卷开始。</p>
          <p>换台设备接着答，记下错因，过几天再用一道新题试试。</p>
        </div>
      </div>
      <section class="fields" aria-labelledby="access-title">
        <h1 id="access-title">{{ register ? '创建个人账号' : '欢迎回来' }}</h1>
        <p class="learn-small">{{ register ? '不加入班级也可以练习，资料默认仅自己可见。' : '登录后继续上次的练习。' }}</p>
        <form :aria-busy="busy" @submit.prevent="$emit('submit')">
          <fieldset :disabled="busy"><slot /></fieldset>
          <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
          <button type="submit" class="learn-btn primary" :disabled="busy">
            {{ register ? (busy ? '正在注册…' : '创建账号') : (busy ? '正在登录…' : '登录') }}
            <span aria-hidden="true" v-if="!busy">→</span>
          </button>
        </form>
        <p class="switch learn-small">
          {{ register ? '已有账号？' : '第一次使用？' }}
          <router-link v-if="!busy" class="learn-link" :to="register ? '/login' : '/register'">
            {{ register ? '返回登录' : '创建个人账号' }}
          </router-link>
        </p>
      </section>
    </section>
  </main>
</template>

<style scoped>
.access { display: grid; place-items: center; padding: clamp(16px, 4vw, 56px); min-height: 100dvh; }
.access-panel {
  display: grid; grid-template-columns: 1fr 1.05fr; width: min(970px, 100%); min-width: 0;
  border-radius: 26px; overflow: hidden; background: var(--surface); border: 1px solid var(--edge);
  box-shadow: var(--card-shadow);
}
.cover, .fields { min-width: 0; padding: clamp(32px, 4.2vw, 60px); }
.cover { display: flex; flex-direction: column; justify-content: space-between; background: var(--tint); gap: 32px; }
.logo { display: flex; align-items: center; gap: 9px; font-size: 22px; font-weight: 800; letter-spacing: -.5px; }
.logo img { width: 38px; }
.sketch { width: 100%; color: var(--accent); }
.intro { color: var(--text-secondary); font-size: 15px; line-height: 1.85; text-wrap: pretty; }
.headline { font-size: clamp(22px, 2.3vw, 30px); font-weight: 700; color: var(--text-primary); margin-bottom: 6px; }
.fields { align-self: center; }
h1 { font-size: 27px; margin-bottom: 6px; }
.fields > .learn-small { font-size: 14px; }
form, fieldset { display: grid; grid-template-columns: minmax(0, 1fr); gap: 18px; min-width: 0; }
form { margin: 28px 0 20px; }
fieldset { border: 0; padding: 0; }
.fields :deep(label) { display: grid; gap: 6px; font-size: 14px; font-weight: 600; }
.fields :deep(input) { width: 100%; font-weight: 400; font-size: 16px; border-color: var(--edge); background: var(--bg-primary); }
.fields :deep(small) { color: var(--text-secondary); font-size: 12px; font-weight: 400; }
button.learn-btn { font-size: 16px; min-height: 48px; margin-top: 6px; gap: 14px; }
.switch { text-align: center; }
@media (max-width: 760px) {
  .access-panel { grid-template-columns: minmax(0, 1fr); max-width: 460px; border-radius: 20px; }
  .cover { padding: 18px 24px; flex-direction: row; align-items: center; gap: 8px; }
  .sketch { width: 96px; }
  .intro { display: none; }
  .fields { padding: 24px clamp(18px, 6vw, 36px); }
  h1 { font-size: 24px; }
  form { margin: 20px 0; }
  form, fieldset { gap: 14px; }
}
</style>
