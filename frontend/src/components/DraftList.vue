<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { deleteDraft, deleteSource, downloadSource, getDrafts, type Draft } from '@/api/drafts'
import { errorText } from '@/api/learning'

const items = ref<Draft[]>([])
const busy = ref(false)
const error = ref('')

async function run(task?: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (task) await task()
    items.value = await getDrafts()
  } catch (e) { error.value = errorText(e) }
  finally { busy.value = false }
}
function remove(d: Draft, source: boolean) {
  if (!window.confirm(source ? '立即删除原件？校对后的题目和草稿会保留。' : '删除这份草稿和留存原件？已发布的试卷不受影响。')) return
  void run(() => source ? deleteSource(d) : deleteDraft(d))
}
onMounted(() => run())
</script>

<template>
  <section class="learn-panel learn-stack">
    <div class="learn-pair"><h2>校对草稿</h2><button class="learn-link" @click="run()" :disabled="busy">刷新</button></div>
    <p class="learn-small">草稿仅本人可见。原件只在你选择留存后保存 30 天，删除原件不会删除题目。</p>
    <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
    <p v-if="!items.length && !busy && !error" class="learn-empty">解析完成后选择“保存私人草稿”，就能跨设备继续校对。</p>
    <div class="learn-line" v-for="d in items" :key="d.id">
      <div>
        <h3>{{ d.title }}</h3>
        <p class="learn-small">{{ d.sourceName || '未记录原文件名' }} · 更新于 {{ d.updatedAt.slice(0,16).replace('T', ' ') }}</p>
        <p class="learn-small">{{ d.expiresAt ? '原件保留至 ' + d.expiresAt.slice(0,16).replace('T',' ') : '未留存可访问的原件' }}</p>
      </div>
      <div class="learn-row">
        <router-link class="learn-btn" :to="{ path:'/rubric-upload', query:{ draft:d.id } }">继续校对</router-link>
        <template v-if="d.expiresAt">
          <button class="learn-link" :disabled="busy" @click="run(() => downloadSource(d))">下载原件</button>
          <button class="learn-link danger" :disabled="busy" @click="remove(d, true)">删除原件</button>
        </template>
        <button class="learn-link danger" :disabled="busy" @click="remove(d, false)">删除草稿</button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.learn-line { flex-wrap: wrap; }
</style>
