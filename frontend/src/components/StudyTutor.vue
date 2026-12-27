<script setup lang="ts">
import { onScopeDispose, ref } from 'vue'
import { useRouter } from 'vue-router'
import type { SolutionReference, SolutionResponse } from '@/api'
import { adoptSolution, errorText, type Session } from '@/api/learning'
import { explain, openReference, variant } from '@/api/tutor'
import { saveDraft } from '@/api/drafts'
import { cleanQuestion } from '@/utils/proofreading'
import type { QuestionItem } from '@/types'
import QuestionMath from './QuestionMath.vue'

const props = defineProps<{ view: Session }>()
const router = useRouter()
const knowledge = ref(false)
const verify = ref(false)
const busy = ref('')
const message = ref('')
const result = ref<SolutionResponse>()
const candidate = ref<QuestionItem>()
const saved = ref('')
const adopted = ref(false)
const cited = ref(false)
const controller = new AbortController()
const signal = controller.signal
onScopeDispose(() => controller.abort())

async function run(label: string, action: () => Promise<void>) {
  if (busy.value || signal.aborted) return
  busy.value = label
  message.value = ''
  try { await action() }
  catch (cause) { if (!signal.aborted) message.value = errorText(cause) }
  finally { busy.value = '' }
}
function solve() {
  return run('正在分析作答…', async () => {
    const include = knowledge.value
    result.value = await explain(props.view, include, verify.value, signal)
    adopted.value = false
    cited.value = include
  })
}
function adopt() {
  return run('正在记录采纳…', async () => {
    const item = result.value
    if (!item?.receipt || item.status !== 'SUGGESTION' || adopted.value) return
    await adoptSolution(item.receipt)
    adopted.value = true
  })
}
function inspect(source: SolutionReference) {
  return run('正在读取原件…', () => openReference(source, signal))
}
function generate() {
  return run('正在出题…', async () => {
    candidate.value = await variant(props.view, signal)
    saved.value = ''
  })
}
function proofread() {
  return run('正在保存…', async () => {
    if (!candidate.value) return
    if (!saved.value) {
      const q = cleanQuestion(candidate.value)
      const detail = await saveDraft({ title: '同类练习 · ' + (q.topic || '随堂练习'), revision: 0, sourceName: '',
        items: [{ original: q, current: q }] })
      saved.value = detail.draft.id
    }
    if (!signal.aborted) await router.push({ path: '/rubric-upload', query: { draft: saved.value } })
  })
}
</script>

<template>
  <section class="learn-panel learn-stack study-tutor">
    <h2>题内答疑</h2>
    <p v-if="view.prompt.resources.length" class="learn-small">本题有配图。文字模型无法核对图中条件，请对照题图和原解答。</p>
    <template v-else>
      <p class="learn-small">仅发送本题、文字选项和你的作答，不会带上其他聊天记录。AI 建议不改变判分。</p>
      <label><input v-model="knowledge" type="checkbox" :disabled="!!busy" />允许发送匹配的资料片段</label>
      <label><input v-model="verify" type="checkbox" :disabled="!!busy" />另做一次独立复核</label>
      <p class="learn-small">使用平台模型时，本次讲解消耗 {{ verify ? '最多 2' : '1' }} 次{{ knowledge ? '资料答疑' : '聊天' }}额度。</p>
      <button class="learn-btn" :disabled="!!busy" @click="solve">{{ result ? '重新讲解' : '讲解我的作答' }}</button>
      <div v-if="result" class="learn-stack response">
        <strong v-if="result.status !== 'SUGGESTION'" class="learn-error">
          {{ result.status === 'CONFLICT' ? '解答有冲突，请人工核验' : '未能完整核验' }}
        </strong>
        <p v-for="check in result.checks" :key="check" class="learn-notice">{{ check }}</p>
        <p v-if="result.diagnosis">可能错因 · {{ result.diagnosis }}</p>
        <p v-if="result.answer">建议答案 · <QuestionMath :text="result.answer" /></p>
        <p v-if="result.explanation"><QuestionMath :text="result.explanation" /></p>
        <ol v-if="result.steps?.length">
          <li v-for="(step, index) in result.steps" :key="index"><QuestionMath :text="step" /></li>
        </ol>
        <p v-if="result.covered?.length">已涉及 · {{ result.covered.join('、') }}</p>
        <p v-if="result.missing?.length">可补充 · {{ result.missing.join('、') }}</p>
        <details v-if="result.verification">
          <summary>独立复核{{ result.verification.status === 'SUGGESTION' ? '' : ' · 需核验' }}</summary>
          <p><QuestionMath :text="result.verification.answer" /></p>
          <p><QuestionMath :text="result.verification.explanation" /></p>
        </details>
        <p v-if="cited && !result.references?.length" class="learn-small">未找到可引用原文。</p>
        <article v-for="source in result.references" :key="source.number">
          <strong>[{{ source.number }}] {{ source.source }}</strong>
          <p class="learn-small">{{ source.page ? '第 ' + source.page + ' 页' : source.chunk != null ? '片段 ' + source.chunk : '资料原文' }}</p>
          <blockquote>{{ source.text }}</blockquote>
          <button class="learn-link" :disabled="!!busy" @click="inspect(source)">查看同版原文</button>
        </article>
        <template v-if="result.receipt && result.status === 'SUGGESTION'">
          <p v-if="adopted" role="status" class="learn-kicker">已采纳这次讲解，不改变原卷答案和判分。</p>
          <button v-else class="learn-btn" :disabled="!!busy" @click="adopt">采纳这次讲解</button>
        </template>
      </div>
      <div class="learn-line"></div>
      <p class="learn-small">只用原题生成同类题。平台模型消耗 1 次聊天额度，生成后需自行校对。</p>
      <button class="learn-btn" :disabled="!!busy" @click="generate">{{ candidate ? '换一道同类题' : '生成同类题' }}</button>
      <template v-if="candidate">
        <p><QuestionMath :text="candidate.question" /></p>
        <ol v-if="candidate.options?.length" type="A">
          <li v-for="(option, i) in candidate.options" :key="i"><QuestionMath :text="option" /></li>
        </ol>
        <button class="learn-link" :disabled="!!busy" @click="proofread">{{ saved ? '继续校对' : '保存为私人草稿并校对' }}</button>
      </template>
      <p v-if="busy" role="status" class="learn-small">{{ busy }}</p>
      <p v-if="message" class="learn-error" role="alert">{{ message }}</p>
    </template>
  </section>
</template>

<style scoped>
.study-tutor { font-size: 14px; overflow-wrap: anywhere; line-height: 1.65; }
label { display: flex; align-items: center; gap: 7px; cursor: pointer; }
input { flex: none; width: 16px; height: 16px; accent-color: var(--jade); }
summary { cursor: pointer; }
ol { margin: 0; padding-left: 1.4em; }
blockquote { margin: 6px 0; padding-left: 12px; white-space: pre-line; border-left: 2px solid var(--jade); }
.response { white-space: pre-line; }
</style>
