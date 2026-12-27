<script setup lang="ts">
import { onScopeDispose, ref, watch } from 'vue'
import { apiSolve } from '@/api'
import { dataOf } from '@/api/membership'
import { adoptSolution, errorText } from '@/api/learning'
import type { QuestionItem } from '@/types'

const props = defineProps<{ question: QuestionItem; issues: string[]; comparing: boolean }>()
const emit = defineEmits<{ compare: []; revert: [] }>()
const busy = ref(false)
const knowledge = ref(false)
const warning = ref('')
let receipt: string | null | undefined
const error = ref('')
let controller: AbortController | undefined

/** 一旦题面、题型或选项变化，旧建议不再适用。保留首次提取文本供撤销。 */
watch(() => [props.question.question, props.question.questionType, ...props.question.options,
  ...(props.question.resources ?? []).map(r => r.url)], (now, before) => {
  if (JSON.stringify(now) === JSON.stringify(before)) return
  controller?.abort()
  receipt = undefined
  warning.value = ''
  if (props.question.origin) {
    props.question.origin.suggestedAnswer = null
    props.question.origin.confirmed = false
  }
}, { flush: 'sync' })
watch(() => props.question.answer, () => {
  if (props.question.origin) props.question.origin.confirmed = false
}, { flush: 'sync' })
onScopeDispose(() => controller?.abort())
async function suggest() {
  const scope = knowledge.value ? '题干、文字选项及匹配的资料片段' : '题干和文字选项'
  if (busy.value || !window.confirm('将当前' + scope + '发给解题模型，平台模型消耗一次' +
    (knowledge.value ? '资料答疑' : '聊天') + '额度。继续吗？')) return
  controller = new AbortController()
  const q = props.question
  const signal = controller.signal
  error.value = ''
  warning.value = ''
  busy.value = true
  try {
    const result = await dataOf(apiSolve({ questionText: q.question, questionType: q.questionType, options: q.options, useKnowledge: knowledge.value }, signal))
    if (signal.aborted || props.question !== q || !q.origin) return
    receipt = undefined
    if (result.status !== 'SUGGESTION') {
      q.origin.suggestedAnswer = null
      warning.value = ['模型结果需要人工核验', result.answer, ...(result.checks || [])].filter(Boolean).join(' · ')
      return
    }
    if (!result.answer?.trim()) throw new Error('未获得可核对的答案，请对照原文。')
    receipt = result.receipt
    q.origin.suggestedAnswer = result.answer
    if (result.answer.trim() !== q.answer.trim()) q.origin.confirmed = false
  } catch (cause) { if (!signal.aborted) error.value = errorText(cause) }
  finally { busy.value = false }
}
function adopt() {
  const q = props.question
  if (!q.origin?.suggestedAnswer) return
  q.answer = q.origin.suggestedAnswer
  q.origin.confirmed = false
  if (receipt) {
    void adoptSolution(receipt).catch(() => { /* 统计不可用仍保留本次编辑。 */ })
    receipt = undefined
  }
}
</script>

<template>
  <div class="proof">
    <div class="learn-row">
      <span class="learn-small">{{ question.origin?.locator || '未标注位置' }}</span>
      <button class="learn-link" @click="emit('compare')">{{ comparing ? '收起对照' : '对照原文' }}</button>
      <button class="learn-link" @click="emit('revert')">恢复首次提取</button>
      <label class="learn-row" v-if="!question.resources?.length">
        <input type="checkbox" v-model="knowledge" :disabled="busy" />允许检索可见资料
      </label>
      <span class="learn-small" v-if="question.resources?.length">含图题请对照原图核验</span>
      <button v-else class="learn-link" :disabled="busy || !question.question.trim()" @click="suggest">
        {{ busy ? '正在求解…' : '单题 AI 建议' }}
      </button>
    </div>
    <div v-if="issues.length" class="flags">
      <p v-for="issue in issues" :key="issue">{{ issue }}</p>
    </div>
    <div v-if="question.origin?.suggestedAnswer" class="learn-notice">
      AI 建议 · {{ question.origin.suggestedAnswer }}
      <button v-if="question.origin.suggestedAnswer !== question.answer" class="learn-link" @click="adopt">采用到校对稿</button>
    </div>
    <p v-if="warning" class="learn-notice" role="status">{{ warning }}</p>
    <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
    <label class="learn-row" v-if="question.origin">
      <input type="checkbox" v-model="question.origin.confirmed" :disabled="!question.answer?.trim()" />
      我已核对答案，允许按题型判分
    </label>
    <p class="learn-small" v-if="!question.origin?.confirmed">暂按自评处理。未确认的候选答案不会成为标准答案。</p>
  </div>
</template>

<style scoped>
.proof { display: grid; gap: 9px; margin-bottom: 16px; font-size: 14px; }
.flags { color: var(--warm); border-inline-start: 3px solid currentColor; padding-inline-start: 12px; }
input { width: 17px; height: 17px; accent-color: var(--jade); }
</style>
