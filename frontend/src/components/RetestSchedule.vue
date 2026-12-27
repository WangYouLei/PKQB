<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { errorText } from '@/api/learning'
import { visitRetests, type RetestSummary } from '@/api/retests'

const schedule = ref<RetestSummary>()
const stats = computed(() => schedule.value?.stats)
const issue = ref('')
const loading = ref(false)
async function load() {
  if (loading.value) return
  loading.value = true
  issue.value = ''
  try { schedule.value = await visitRetests() }
  catch (e) { issue.value = errorText(e, '暂时无法读取复测') }
  finally { loading.value = false }
}
onMounted(load)
</script>

<template>
  <div v-if="issue" class="learn-notice learn-pair" role="status">
    同类题复测暂时不可用。其他练习不受影响。
    <button class="learn-link" :title="issue" @click="load">重试</button>
  </div>
  <section v-else-if="schedule && stats && (schedule.due.length || schedule.upcoming.length || stats.eligible)"
    class="learn-panel retests">
    <div class="learn-pair">
      <h2>同类题复测</h2>
      <span v-if="schedule.due.length" class="learn-tag">{{ schedule.due.length }} 题可做</span>
    </div>
    <p class="learn-small">首次答错后第 3 至 7 天，换个情境再试一次。每个知识点只看第一次提交。</p>
    <router-link v-for="item in schedule.due" :key="item.id" class="learn-line" :to="'/retest/' + item.id">
      <div><h3>{{ item.topic }}</h3><p class="learn-small">{{ item.end }} 截止</p></div>
      <strong class="learn-kicker">{{ item.started ? '继续复测' : '独立试一题' }} →</strong>
    </router-link>
    <div class="learn-line" v-for="item in schedule.upcoming" :key="item.id">
      <strong>{{ item.topic }}</strong><span class="learn-small">{{ item.start }} 开放</span>
    </div>
    <details v-if="stats.eligible">
      <summary>查看复测记录 · 独立作答 {{ stats.independent }} 次</summary>
      <p class="learn-small">已满 3 天的 {{ stats.eligible }} 个知识点中，{{ stats.covered }} 个有合格新题，
        已打开 {{ stats.opened }} 题，提交 {{ stats.submitted }} 题。</p>
      <p v-if="stats.independent">独立答对 {{ stats.correct }} / {{ stats.independent }} 题</p>
      <p v-else class="learn-small">还没有独立作答的样本。</p>
      <p class="learn-small">提示后提交 {{ stats.assisted }} 题 · 直接揭晓 {{ stats.revealed }} 题</p>
      <p class="learn-small" v-if="stats.closed">已结束的 {{ stats.closed }} 次有题复测中，{{ stats.absent }} 次未在开放期间返回今日学习或复测页。</p>
      <router-link v-for="item in schedule.recent" :key="item.id" class="learn-line" :to="'/retest/' + item.id">
        <span>{{ item.topic }}</span><strong class="learn-kicker">回顾 →</strong>
      </router-link>
    </details>
  </section>
</template>

<style scoped>
.retests > p, details, details p { margin-top: 10px; }
summary { cursor: pointer; color: var(--accent); font-size: 14px; font-weight: 600; }
</style>
