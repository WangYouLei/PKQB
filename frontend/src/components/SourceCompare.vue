<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue'
import { cropPage, downloadSource, previewPage, type Draft } from '@/api/drafts'
import { errorText } from '@/api/learning'
import { useUploadTask } from '@/composables/useUploadTask'
import type { QuestionItem, Region } from '@/types'
import QuestionMath from './QuestionMath.vue'

const props = defineProps<{ draft?: Draft; file?: File; original: QuestionItem; current: QuestionItem }>()
const emit = defineEmits<{ replace: [question: QuestionItem] }>()
const { run, progress, busy: parsing } = useUploadTask('PAPER', false)
const page = ref(props.current.origin?.page || 1)
const fullPage = () => ({ left: 0, top: 0, right: 1000, bottom: 1000 })
const region = ref<Region>({ ...(props.current.origin?.region || fullPage()) })
const preview = ref('')
const local = ref('')
const error = ref('')
const loading = ref(false)
const excerpt = ref('')
const suggestions = ref<QuestionItem[]>([])
const busy = computed(() => loading.value || parsing.value)
const pdf = computed(() => !!props.draft?.expiresAt && !!props.draft.sourceName?.toLowerCase().endsWith('.pdf'))
const overlay = computed(() => ({
  left: region.value.left / 10 + '%', top: region.value.top / 10 + '%',
  width: (region.value.right - region.value.left) / 10 + '%', height: (region.value.bottom - region.value.top) / 10 + '%'
}))
let seq = 0
let start: { x: number; y: number } | undefined
let retry: { key: string; id: string } | undefined
function release() {
  if (preview.value) URL.revokeObjectURL(preview.value)
  if (local.value) URL.revokeObjectURL(local.value)
  preview.value = local.value = ''
}
onScopeDispose(() => { seq++; release() })
watch([pdf, () => props.draft?.id, () => props.file], () => {
  seq++
  loading.value = false
  suggestions.value = []
  release()
  if (pdf.value) void showPage(true)
  else if (props.file?.type === 'application/pdf') local.value = URL.createObjectURL(props.file)
}, { immediate: true })
async function showPage(initial = false) {
  if (!props.draft || !pdf.value || busy.value || !Number.isInteger(page.value) || page.value < 1) return
  const request = ++seq
  error.value = ''
  release()
  loading.value = true
  if (!initial) region.value = fullPage()
  try {
    const blob = await previewPage(props.draft.id, page.value)
    if (request === seq) preview.value = URL.createObjectURL(blob)
  } catch (e) { if (request === seq) error.value = errorText(e) }
  finally { if (request === seq) loading.value = false }
}
function pos(event: PointerEvent) {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const unit = (n: number) => Math.min(1000, Math.max(0, Math.round(n * 1000)))
  return { x: unit((event.clientX - rect.left) / rect.width), y: unit((event.clientY - rect.top) / rect.height) }
}
function down(event: PointerEvent) {
  if (busy.value || !event.isPrimary) return
  suggestions.value = []
  const container = event.currentTarget as HTMLElement
  container.setPointerCapture(event.pointerId)
  start = pos(event)
}
function move(event: PointerEvent) {
  if (!start || !event.isPrimary) return
  const end = pos(event)
  region.value = { left: Math.min(start.x, end.x), top: Math.min(start.y, end.y),
    right: Math.max(start.x, end.x), bottom: Math.max(start.y, end.y) }
}
async function download() {
  if (!props.draft || busy.value) return
  loading.value = true
  try { await downloadSource(props.draft) }
  catch (e) { error.value = errorText(e) }
  finally { loading.value = false }
}
async function recognize(area: boolean) {
  if (busy.value || (!area && !excerpt.value.trim())) return
  if (area && (!preview.value || !pdf.value || !props.draft)) return
  if (area && (region.value.left >= region.value.right || region.value.top >= region.value.bottom)) {
    error.value = '请拖动框选题目，或选择整页。'
    return
  }
  if (!window.confirm('只将选区或粘贴的原文提交给解析模型，会消耗解析额度。继续吗？')) return
  const request = ++seq
  const number = page.value
  const box = { ...region.value }
  error.value = ''
  loading.value = true
  suggestions.value = []
  try {
    let status
    if (area && pdf.value && props.draft && preview.value) {
      const key = JSON.stringify([props.draft.id, number, box])
      if (retry?.key !== key) retry = { key, id: globalThis.crypto?.randomUUID?.() || Date.now() + '-' + Math.random().toString(36).slice(2) }
      const id = await cropPage(props.draft.id, number, box, retry.id)
      if (request !== seq) return
      retry = undefined
      status = await run({ taskId: id })
    } else if (!area) {
      const file = new File([excerpt.value], '本题原文.txt', { type: 'text/plain' })
      status = await run({ file, modelType: 1 })
    }
    if (request !== seq || !status) return
    if (status.status !== 'SUCCESS' || !status.result?.length) throw new Error(status.message || '没有识别出完整题目')
    suggestions.value = status.result.map(q => ({ ...q, origin: {
      locator: area ? '第 ' + number + ' 页 · 重新框选' : '局部文本重识别',
      page: area ? number : null, region: area ? box : null, originalAnswer: props.original.origin?.originalAnswer ?? props.original.answer, confirmed: false
    } }))
  } catch (e) { if (request === seq) error.value = errorText(e) }
  finally { if (request === seq) loading.value = false }
}
function resetPage() {
  release()
  suggestions.value = []
  region.value = fullPage()
}
</script>

<template>
  <div class="learn-stack compare">
    <div class="sides">
      <div v-for="(q, idx) in [original, current]" :key="idx">
        <h3>{{ idx ? '当前校对稿' : '首次提取' }}</h3>
        <p><QuestionMath :text="q.question" /></p>
        <p v-for="(option,i) in q.options" :key="i"><QuestionMath :text="option"/></p>
        <p class="learn-small">答案 · <QuestionMath :text="q.answer || '未提供'"/></p>
        <p class="learn-small" v-if="q.explanation"><QuestionMath :text="q.explanation"/></p>
      </div>
    </div>
    <div v-if="pdf" class="learn-stack">
      <div class="learn-row">
        <label>原件第 <input v-model.number="page" type="number" min="1" class="learn-field" :disabled="busy" @input="resetPage"/> 页</label>
        <button type="button" class="learn-link" :disabled="busy || !page" @click="showPage()">查看本页</button>
        <button type="button" class="learn-link" :disabled="busy" @click="region = fullPage(); suggestions = []">选择整页</button>
      </div>
      <template v-if="preview">
        <p class="learn-small">在原卷上拖动框选题目，确认范围后重新识别。默认标记来自模型定位，请对照页码。</p>
        <div class="paper-view">
          <div class="sheet" @pointerdown.prevent="down" @pointermove="move" @pointerup="start = undefined"
            @lostpointercapture="start = undefined" @pointercancel="start = undefined">
            <img :src="preview" alt="原卷页图，可拖动框选" draggable="false" />
            <div class="outline" :style="overlay"></div>
          </div>
        </div>
        <div class="learn-row">
          <button class="learn-btn" :disabled="busy" @click="recognize(true)">只重识别选区</button>
          <span class="learn-small">仅提交框内图像，按一次新解析任务计费。</span>
        </div>
      </template>
    </div>
    <template v-else-if="local">
      <iframe title="本地 PDF 原件预览" :src="local + '#page=' + page"></iframe>
      <p class="learn-small">当前只在浏览器预览。需要框选时，请先随私人草稿保存原件。</p>
    </template>
    <button v-if="draft?.expiresAt" class="learn-link" :disabled="busy" @click="download">下载本人留存的原件</button>
    <details>
      <summary>粘贴一段原文重新识别</summary>
      <textarea v-model="excerpt" class="learn-field" maxlength="10000" rows="4" aria-label="单题原文" placeholder="只粘贴要重新识别的题目，包含选项和原卷答案（如有）"></textarea>
      <button class="learn-btn" :disabled="busy || !excerpt.trim()" @click="recognize(false)">重识别这段文字</button>
    </details>
    <p v-if="busy" class="learn-small" role="status">{{ progress || '正在处理原件…' }}</p>
    <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
    <section v-for="(item,i) in suggestions" :key="i" class="learn-panel">
      <h3>重识别候选 {{ i+1 }}</h3>
      <p><QuestionMath :text="item.question"/></p>
      <p v-for="(o,j) in item.options" :key="j"><QuestionMath :text="o"/></p>
      <p>候选答案 · {{ item.answer || '无' }}</p>
      <button class="learn-link" @click="emit('replace', item)">替换当前题并重新核对</button>
    </section>
  </div>
</template>

<style scoped>
.compare { background: var(--bg-tertiary); border-radius: 14px; padding: 16px; margin-block: 14px; min-width: 0; }
.sides { display: grid; gap: 14px; grid-template-columns: repeat(2, minmax(0, 1fr)); font-size: 14px; overflow-wrap: anywhere; }
.sides > div { background: var(--surface); border-radius: 12px; padding: 15px; }
.sides h3 { margin-bottom: 10px; }
.paper-view { overflow: auto; max-height: 66vh; }
.sheet { position: relative; touch-action: none; user-select: none; cursor: crosshair; }
.sheet img { display: block; width: 100%; }
.outline { position: absolute; pointer-events: none; border: 2px solid #18805c; background: #64d69c2b; }
iframe { width: 100%; height: 55vh; border: 0; }
input { width: 82px; }
summary { cursor: pointer; color: var(--accent); }
textarea { margin: 10px 0; }
@media (max-width: 620px) { .sides { grid-template-columns: minmax(0, 1fr); } }
</style>
