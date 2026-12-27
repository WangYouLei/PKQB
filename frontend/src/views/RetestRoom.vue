<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue'
import { errorText } from '@/api/learning'
import { openRetest, retestHint, submitRetest, type RetestView, type RetestAnswer } from '@/api/retests'
import { submissionId } from '@/utils/submissionId'

const props = defineProps<{ id: string }>()
const view = ref<RetestView>()
const selection = ref('')
const pending = ref<RetestAnswer>()
const busy = ref(false)
const error = ref('')
const solution = computed(() => view.value?.solution)
const optionKey = (i: number) => String.fromCharCode(65 + i)
let seq = 0
onScopeDispose(() => { seq++ })

async function update(action: () => Promise<RetestView>) {
  const local = ++seq
  busy.value = true
  error.value = ''
  try {
    const current = await action()
    if (local !== seq || current.entry.id !== props.id) return
    view.value = current
    if (current.solution) selection.value = current.solution.selection ?? ''
    pending.value = undefined
  } catch (e) {
    if (local !== seq) return
    error.value = errorText(e)
    if ((e as { code?: number }).code === 409) pending.value = undefined
  } finally { if (local === seq) busy.value = false }
}
function load() { return update(() => openRetest(props.id)) }
watch(() => props.id, () => {
  view.value = pending.value = undefined
  selection.value = ''
  void load()
}, { immediate: true })

function help(level: number) {
  const current = view.value
  if (!current || busy.value || pending.value || current.solution) return
  if (level === 3 && !window.confirm('查看答案会结束这次复测，不计入独立作答。继续吗？')) return
  void update(() => retestHint(props.id, current.revision, level))
}
function submit() {
  const current = view.value
  if (!current || busy.value || current.solution || !selection.value) return
  const input = pending.value ?? { revision: current.revision, answer: selection.value, attemptId: submissionId() }
  pending.value = input
  void update(() => submitRetest(props.id, input))
}
</script>

<template>
  <div class="learn-stack retest">
    <router-link class="learn-link" to="/today">← 今日学习</router-link>
    <p v-if="busy" class="learn-small" role="status">正在同步复测进度…</p>
    <div v-if="error" class="learn-error learn-stack" role="alert">
      <p>{{ error }}</p>
      <p v-if="pending">暂时没有收到提交确认。可以重试同一份答案，或重新读取进度。</p>
      <button class="learn-link" @click="load" :disabled="busy">重新读取进度</button>
    </div>
    <template v-if="view">
      <div class="learn-pair">
        <div><span class="learn-kicker">同类题复测 · 单选</span><h1>{{ view.entry.topic }}</h1></div>
        <span class="learn-small">{{ view.entry.start }} 至 {{ view.entry.end }}</span>
      </div>
      <section class="learn-panel learn-stack">
        <h2>{{ view.text }}</h2>
        <p class="learn-small" v-if="!solution">提交前可以改选。第一次提交会记录结果，使用提示后将单独统计。</p>
        <div class="learn-stack options" role="group" aria-label="选择一项">
          <button v-for="(option, i) in view.options" :key="i" class="choice"
            :class="{selected:selection === optionKey(i), correct:solution?.answer === optionKey(i)}"
            :disabled="busy || !!pending || !!solution" :aria-pressed="selection === optionKey(i)" @click="selection = optionKey(i)">
            <b>{{ optionKey(i) }}</b><span>{{ option }}</span>
            <span class="learn-small" v-if="solution?.answer === optionKey(i)">正确答案</span>
            <span class="learn-small" v-else-if="selection === optionKey(i)">你的选择</span>
          </button>
        </div>
        <p v-for="(text, i) in view.hints" :key="i" class="learn-notice">提示 {{ i + 1 }} · {{ text }}</p>
        <div v-if="!solution" class="learn-pair">
          <div class="learn-row">
            <button v-if="view.hints.length < 2" class="learn-link" :disabled="busy || !!pending"
              @click="help(view.hints.length + 1)">{{ view.hints.length ? '再看一步' : '给我一点提示' }}</button>
            <button class="learn-link" :disabled="busy || !!pending" @click="help(3)">直接揭晓</button>
          </div>
          <button class="learn-btn primary" :disabled="busy || !selection" @click="submit">{{ pending ? '重试提交' : '提交复测答案' }}</button>
        </div>
        <div v-else class="learn-stack" role="status">
          <h3 v-if="!solution.verdict">已提前揭晓，不计入独立作答</h3>
          <h3 v-else>{{ view.hints.length ? '提示后' : '独立' }}{{ solution.verdict === 'CORRECT' ? '答对' : '作答有误' }}</h3>
          <p>{{ solution.explanation }}</p>
          <div class="learn-row">
            <router-link class="learn-btn primary" to="/today">回到今日学习</router-link>
            <router-link class="learn-link" to="/wrong-question">复习原错题 →</router-link>
          </div>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.retest { max-width: 820px; margin-inline: auto; }
h2 { line-height: 1.75; }
.options { gap: 10px; }
.choice { display: flex; gap: 16px; align-items: center; border: 1px solid var(--edge); background: var(--surface);
  border-radius: 14px; text-align: left; font: inherit; color: inherit; padding: 14px 18px; }
.choice:enabled { cursor: pointer; }
.choice .learn-small { margin-left: auto; }
.choice:enabled:hover, .choice.selected { border-color: var(--accent); }
.choice.selected { box-shadow: inset 0 0 0 1px var(--accent); }
.choice.correct { color: var(--accent); background: var(--accent-light); }
</style>
