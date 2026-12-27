<template>
  <section v-if="items.length || error || linkedTask" class="card task-list" aria-label="近期上传任务">
    <header>
      <strong>近期任务</strong>
      <span>完成后保留 2 小时</span>
      <button class="btn btn-sm btn-ghost" :disabled="refreshing" @click="emit('refresh')">刷新</button>
    </header>
    <p v-if="error" role="status">{{ error }}</p>
    <button v-if="linkedTask && !items.some(t => t.taskId === linkedTask)" class="btn btn-sm btn-secondary"
            :disabled="busy" @click="emit('resume', linkedTask)">查看通知中的任务</button>
    <ul v-if="items.length">
      <li v-for="task in ordered" :key="task.taskId" :class="{ linked: task.taskId === linkedTask }">
        <div>
          <strong>{{ task.fileName }}</strong>
          <small>{{ task.createTime.replace('T', ' ').slice(5, 16) }} · {{ task.message }}</small>
        </div>
        <button class="btn btn-sm btn-secondary" :disabled="busy" @click="emit('resume', task.taskId)">
          {{ task.status === 'RUNNING' ? '查看进度' : task.status === 'SUCCESS' ? '查看结果' : '查看原因' }}
        </button>
      </li>
    </ul>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import type { RecentUpload } from '@/api'

const props = defineProps<{ items: RecentUpload[]; error: string; busy: boolean; refreshing: boolean }>()
const emit = defineEmits<{ refresh: []; resume: [taskId: string] }>()
const route = useRoute()
const linkedTask = computed(() => {
  const value = route.query.task
  return typeof value === 'string' && /^[\da-f-]{36}$/i.test(value) ? value : ''
})
const ordered = computed(() => linkedTask.value
  ? [...props.items].sort((a, b) => Number(b.taskId === linkedTask.value) - Number(a.taskId === linkedTask.value))
  : props.items)
</script>

<style scoped>
.task-list { margin-bottom: 20px; padding: 16px 20px; }
header, li { display: flex; align-items: center; gap: 12px; }
header span, small, p { font-size: 13px; color: var(--text-muted); }
header button, li button { margin-left: auto; flex-shrink: 0; }
ul { list-style: none; margin: 8px 0 0; padding: 0; max-height: 215px; overflow-y: auto; }
li { border-top: 1px solid var(--border-glass); padding: 10px 4px; }
li div { min-width: 0; overflow-wrap: anywhere; }
li strong { font-size: 14px; }
small { display: block; margin-top: 4px; }
.linked { background: var(--accent-light); }
</style>
