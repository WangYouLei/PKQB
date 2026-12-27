<script setup lang="ts">
import { ref, watch } from 'vue'
import { get } from '@/api/request'
import { dataOf } from '@/api/membership'
import { errorText } from '@/api/learning'

type Pending = { sessionId: string; rubricId: number; title: string; position: number; submittedAt: string }
const props = defineProps<{ paperId?: number }>()
const items = ref<Pending[]>([])
const busy = ref(false)
const error = ref('')
const more = ref(false)
let sequence = 0
let page = 0

async function load(reset = false) {
  const seq = ++sequence
  if (reset) { items.value = []; page = 0; more.value = false }
  busy.value = true
  error.value = ''
  try {
    const list = await dataOf(get<Pending[]>('/wrong-question/pending', { rubricId: props.paperId, page: page + 1 }))
    if (seq !== sequence) return
    const merged = new Map([...items.value, ...list].map(item => [item.sessionId + '-' + item.position, item]))
    items.value = [...merged.values()]
    more.value = list.length === 20
    page++
  } catch (e) { if (seq === sequence) error.value = errorText(e) }
  finally { if (seq === sequence) busy.value = false }
}
watch(() => props.paperId, () => load(true), { immediate: true })
</script>

<template>
  <section class="learn-panel learn-stack">
    <h3>尚未自评</h3>
    <p class="learn-small">这些作答还没有明确判定。打开后可对照同版参考答案和自己的解题过程，自评不会计入独立答对。</p>
    <p v-if="!busy && !items.length && !error" class="learn-notice">没有待自评的题目。</p>
    <div v-for="item in items" :key="item.sessionId + '-' + item.position" class="learn-pair">
      <div><strong>{{ item.title }} · 第 {{ item.position }} 题</strong>
        <p class="learn-small">{{ item.submittedAt.slice(0, 16).replace('T', ' ') }} 提交</p>
      </div>
      <router-link class="learn-btn" :to="{ path:'/practice/' + item.rubricId, query:{ session:item.sessionId, position:item.position } }">去核对</router-link>
    </div>
    <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
    <p v-if="busy" class="learn-small" role="status">正在查询…</p>
    <button v-else-if="more || error" class="learn-link" @click="load()">{{ error ? '重试' : '加载更多' }}</button>
  </section>
</template>
