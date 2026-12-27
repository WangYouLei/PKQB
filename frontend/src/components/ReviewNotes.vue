<template>
  <section class="notes" @click.stop>
    <strong>错因与复盘</strong>
    <p v-if="error" role="alert">{{ error }} <button class="btn btn-sm" @click="load">重试</button></p>
    <template v-if="info">
      <div v-if="entries.length" class="attempts">
        <div v-for="entry in entries" :key="entry.item.sessionId">
          <span class="learn-small">{{ entry.label }} · {{ entry.item.submittedAt.slice(0, 16).replace('T', ' ') }} · {{ verdict(entry.item) }}</span>
          <p>{{ entry.item.answer || '已跳过' }}</p>
          <router-link class="learn-link" :to="{path:'/practice/' + paperId,query:{session:entry.item.sessionId,position:entry.item.position}}">
            回到原卷第 {{ entry.item.position }} 题
          </router-link>
          <GradeRecheck v-if="entry.item.verdict === 'INCORRECT' && entry.item.hintLevel < 3" :disabled="saving"
            :session-id="entry.item.sessionId" :position="entry.item.position" :corrected-version="entry.item.correctedVersion"
            @confirmed="version => confirmed(entry.item, version)" />
        </div>
      </div>
      <div class="fields">
        <select v-model="info.note.reason" class="form-select" aria-label="错因" @change="reasonChanged">
          <option v-for="[code, label] in reasons" :key="code" :value="code">{{ label }}</option>
        </select>
        <label><input type="checkbox" v-model="info.note.paused" :disabled="info.note.reason==='QUESTION'"> 暂停自动复习</label>
      </div>
      <textarea v-model="info.note.note" class="form-input" rows="2" aria-label="私人复盘笔记" maxlength="500" placeholder="下次遇到这类题，我会先检查……"></textarea>
      <div class="fields">
        <button class="btn btn-secondary btn-sm" :disabled="saving" @click="save">保存复盘</button>
        <span v-if="info.note.reason==='QUESTION'">修改错因后可恢复复习</span>
        <span v-else-if="saved" role="status">已保存</span>
      </div>
      <details v-if="info.history.length">
        <summary>近期复习记录（{{ info.history.length }}）</summary>
        <p v-for="h in info.history" :key="h.reviewedAt">
          {{ h.reviewedAt.slice(0,10) }} · {{ h.verdict === 'PENDING' ? '自评' : '' }}{{ h.correct ? '答对' : '答错' }} · {{ h.answer }}
        </p>
      </details>
    </template>
    <p v-else-if="!error">正在读取笔记…</p>
  </section>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { get, put } from '@/api/request'
import { dataOf } from '@/api/membership'
import type { Grade } from '@/api'
import GradeRecheck from './GradeRecheck.vue'

const props = defineProps<{ id:number; paperId:number }>()
const emit = defineEmits<{ changed: [] }>()
const reasons = [['UNSET','未标注'],['CONDITION','遗漏条件'],['CONCEPT','概念不清'],['CALCULATION','计算失误'],['QUESTION','原题有疑问'],['OTHER','其他']] as const
type Note = { reason: typeof reasons[number][0]; note:string; paused:boolean }
type Attempt = { sessionId:string; position:number; answer:string; submittedAt:string; hintLevel:number;
  verdict:Grade['verdict']; selfCorrect?:boolean|null; correctedVersion?:number|null }
type Detail = { note:Note; first?:Attempt|null; latest?:Attempt|null; history:{ reviewedAt:string; verdict:Grade['verdict']; correct:boolean; answer:string }[] }
const path = '/wrong-question/' + props.id + '/notebook'
const info = ref<Detail>()
const entries = computed(() => {
  const { first, latest } = info.value ?? {}
  if (!first) return []
  const rows = [{ label:'首次作答', item:first }]
  if (latest && latest.sessionId !== first.sessionId) rows.push({ label:'最近作答', item:latest })
  return rows
})
function verdict(item: Attempt) {
  if (item.hintLevel === 3) return '提前揭晓或跳过'
  const helped = item.hintLevel > 0 ? '提示后' : ''
  if (item.verdict === 'PENDING') return item.selfCorrect == null ? '待核对' : (item.selfCorrect ? '自评正确' : '自评有误')
  return helped + (item.verdict === 'CORRECT' ? '答对' : '答错')
}
const saved = ref(false)
const saving = ref(false)
const error = ref('')
function confirmed(item: Attempt, version: number) {
  item.correctedVersion = version
  if (info.value) info.value.note.paused = true
  emit('changed')
}
function reasonChanged() {
  if (info.value?.note.reason === 'QUESTION') info.value.note.paused = true
  saved.value = false
}
async function load() {
  error.value = ''
  try { info.value = await dataOf(get<Detail>(path)) }
  catch (e) { error.value = (e as Error)?.message || '加载失败' }
}
async function save() {
  if (!info.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    const note = await dataOf(put<Note>(path, info.value.note))
    info.value.note = note
    saved.value = true
    emit('changed')
  } catch (e) { error.value = (e as Error)?.message || '保存失败' }
  finally { saving.value = false }
}
onMounted(load)
</script>
<style scoped>
.attempts { display:grid; grid-template-columns:repeat(auto-fit, minmax(min(100%,220px),1fr)); gap:12px; }
.attempts > div { background:var(--bg-glass); border:1px solid var(--border-glass); border-radius:14px; padding:14px; }
.attempts p { margin:6px 0; white-space:pre-wrap; }
.notes { display:grid; gap:10px; margin:16px 0; overflow-wrap:anywhere; }
.fields { display:flex; align-items:center; gap:12px; flex-wrap:wrap; font-size:14px; }
select { width:auto; }
textarea { width:100%; resize:vertical; }
summary { cursor:pointer; }
</style>
