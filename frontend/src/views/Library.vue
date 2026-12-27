<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import MyFiles from './MyFiles.vue'
import ClassFiles from './ClassFiles.vue'
import DraftList from '@/components/DraftList.vue'
import PersonalBank from '@/components/PersonalBank.vue'

const route = useRoute()
const tabs = [{ id: 'mine', title: '我的资料' }, { id: 'class', title: '班级共享' }, { id: 'bank', title: '个人题库' }, { id: 'drafts', title: '校对草稿' }]
const scope = computed(() => tabs.find(t => t.id === route.query.scope)?.id || 'mine')
</script>

<template>
  <div class="learn-stack library">
    <div class="learn-pair">
      <h1>资料库</h1>
      <div class="learn-row">
        <router-link class="learn-link" to="/kb-upload">添加答疑资料</router-link>
        <router-link class="learn-btn primary" to="/rubric-upload">＋ 导入资料</router-link>
      </div>
    </div>
    <nav class="learn-switch" aria-label="资料来源">
      <router-link v-for="t in tabs" :key="t.id" :to="{ path:'/library', query: { scope: t.id } }" custom v-slot="{ href, navigate }">
        <a :aria-current="scope === t.id ? 'page' : undefined" :href="href" @click="navigate">{{ t.title }}</a>
      </router-link>
    </nav>
    <MyFiles v-if="scope === 'mine'"/>
    <ClassFiles v-else-if="scope === 'class'"/>
    <DraftList v-else-if="scope === 'drafts'"/>
    <PersonalBank v-else-if="scope === 'bank'"/>
  </div>
</template>

<style scoped>
.library :deep(.tab-switch) { gap: 6px; }
.library :deep(.tab-btn.active) { background: var(--accent-light); color: var(--accent); box-shadow: none; }

@media (max-width: 420px) {
  .library .learn-switch { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 2px; }
  .library .learn-switch a { font-size: 13px; padding: 10px 1px; }
}
</style>
