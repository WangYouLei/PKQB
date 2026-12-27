<script setup lang="ts">
import { computed, onMounted, onUnmounted, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { usePractice } from '@/composables/usePractice'
import PracticeQuestion from '@/components/PracticeQuestion.vue'
import StudyAssist from '@/components/StudyAssist.vue'
import GradeRecheck from '@/components/GradeRecheck.vue'
import type { Mark } from '@/api/learning'

const route = useRoute()
const router = useRouter()
const store = useUserStore()
const { view, answer, error, loading, pending, conflict, compared, locked, busy, moving, message,
  open, change, go, submit, retry, assess, sync, resolve, restart, beforeLeave } = usePractice(store.userId ?? 0)
const marks = computed(() => new Map(view.value?.marks.map(m => [m.position, m])))
const current = computed(() => marks.value.get(view.value?.position ?? 0))
const next = computed(() => {
  const s = view.value
  if (!s) return
  for (let offset = 1; offset < s.total; offset++) {
    const i = (s.position - 1 + offset) % s.total + 1
    if (!marks.value.has(i)) return i
  }
})
const correctedCount = computed(() => view.value?.marks.filter(m => m.correctedVersion != null).length ?? 0)
const stats = computed(() => {
  const counts = view.value?.counts
  if (!counts) return []
  return [['独立答对', counts.independent], ['提示后答对', counts.assisted], [correctedCount.value ? '原判错误' : '答错', counts.wrong],
    ['需自评', counts.pending], ['提前看答案或跳过', counts.revealed]]
})
const canMove = computed(() => !busy.value && !conflict.value && !pending.value?.attempt)
const selfCount = computed(() => view.value?.marks.filter(m => m.selfCorrect != null).length ?? 0)
function status(m?: Mark) {
  if (!m) return '未提交'
  if (m.correctedVersion != null) return '已更正'
  if (m.hintLevel === 3) return '已揭晓'
  if (m.verdict === 'PENDING') return m.selfCorrect == null ? '待核对' : '已自评'
  if (m.verdict === 'INCORRECT') return '答错'
  return m.hintLevel ? '提示后答对' : '独立答对'
}

function str(input: unknown) { return typeof input === 'string' ? input : undefined }
async function load() {
  if (!route.params.rubricId) return
  const rubricId = Number(route.params.rubricId)
  const sessionId = str(route.query.session)
  const assignmentId = str(route.query.assignment)
  const position = Number(str(route.query.position))
  const routeKey = route.fullPath
  const same = !!sessionId && view.value?.id === sessionId && view.value.rubricId === rubricId
  if (!same) await open({ rubricId, sessionId, assignmentId })
  if (!view.value || route.fullPath !== routeKey) return
  if (sessionId && !pending.value && !conflict.value && Number.isInteger(position) && position > 0 &&
    position <= view.value.total && position !== view.value.position && view.value.marks.some(m => m.position === position)) {
    await go(position)
  }
  if (route.fullPath === routeKey && (!sessionId || route.query.position)) await pin()
}
async function pin() {
  if (!view.value || !route.params.rubricId) return
  await router.replace({ path: '/practice/' + view.value.rubricId, query: { session: view.value.id,
    assignment: view.value.assignmentId || undefined } })
}
async function repeat() {
  if (view.value?.state === 'ACTIVE' && !window.confirm('保留本轮记录，结束当前进度并从最新试卷重新开始？')) return
  if (await restart()) await pin()
}
function corrected(version: number) {
  if (current.value) current.value.correctedVersion = version
}
function hint(level: number) {
  if (!view.value || locked.value) return
  if (level === 3 && !window.confirm('提前查看后，本题将不计入独立答对。确定查看吗？')) return
  void go(view.value.position, level)
}
function skip() {
  if (window.confirm('跳过后会显示参考答案，本轮不能再提交这道题。确定跳过吗？')) void submit(true)
}
function online() {
  if (pending.value && !conflict.value && !busy.value) void retry()
}
function warn(event: BeforeUnloadEvent) {
  if (pending.value || moving.value) { event.preventDefault(); event.returnValue = true }
}
onMounted(() => {
  window.addEventListener('online', online)
  window.addEventListener('beforeunload', warn)
})
onUnmounted(() => {
  window.removeEventListener('online', online)
  window.removeEventListener('beforeunload', warn)
})
onBeforeRouteLeave(beforeLeave)
onBeforeRouteUpdate(to => {
  if (!view.value || to.query.session !== view.value.id || Number(to.params.rubricId) !== view.value.rubricId) return beforeLeave()
})
watch(() => route.fullPath, load, { immediate: true })
</script>

<template>
  <div class="learn-stack room">
    <div class="learn-pair">
      <router-link class="learn-link" to="/today">← 今日学习</router-link>
      <span v-if="view" class="learn-small" role="status">{{ message }}</span>
    </div>
    <p v-if="loading" class="learn-notice">正在打开练习…</p>
    <div class="learn-error learn-stack" v-if="error" role="alert">
      <p>{{ error }}</p>
      <div v-if="pending && conflict" class="unsynced">本地第 {{ pending.position }} 题的输入 · {{ pending.answer || '空白' }}</div>
      <div class="learn-row">
        <button v-if="!view" class="learn-link" @click="load">重新打开</button>
        <template v-else-if="compared && pending">
          <button class="learn-btn" @click="resolve(false)">使用已同步进度</button>
          <button v-if="!view.grade && !view.readOnly && view.state === 'ACTIVE' && view.position === pending.position"
            class="learn-btn" @click="resolve(true)">改用本地答案</button>
        </template>
        <button v-else-if="conflict" class="learn-btn" :disabled="busy" @click="sync">读取最新进度</button>
        <button v-else class="learn-btn" :disabled="busy" @click="retry">{{ pending?.attempt ? '重试提交' : '重试同步' }}</button>
      </div>
    </div>
    <template v-if="view">
      <div>
        <div class="learn-kicker">{{ view.assignmentId ? '班级作业' : view.own ? '我的试卷' : '班级共享' }} · 版本 {{ view.paperVersion }}</div>
        <h1>{{ view.title }}</h1>
      </div>
      <div v-if="view.readOnly" class="learn-notice">{{ view.assignmentId ? '作业已截止' : '练习已归档' }}，仍可回顾已提交的题目。</div>
      <div v-if="view.latestVersion !== view.paperVersion" class="learn-notice learn-pair">
        原卷已更新，本轮保留开始时的内容。
        <button v-if="!view.assignmentId && view.state === 'ACTIVE'" class="learn-link" :disabled="busy || !!pending" @click="repeat">改做新版</button>
      </div>
      <section class="learn-panel learn-stack" v-if="view.state === 'FINISHED'" aria-label="练习小结">
        <div class="learn-pair">
          <h2>本轮已完成</h2>
          <button v-if="!view.assignmentId" class="learn-link" :disabled="busy" @click="repeat">再练一轮 →</button>
        </div>
        <div class="summary">
          <div v-for="item in stats" :key="item[0]"><strong>{{ item[1] }}</strong><span class="learn-small">{{ item[0] }}</span></div>
        </div>
        <p v-if="correctedCount" class="learn-small">原判错误中有 {{ correctedCount }} 题已更正，以上保留首次判定。</p>
      <p v-if="view.counts.pending" class="learn-small">需自评的题目中，已核对 {{ selfCount }} 题。自评单独记录。</p>
      </section>
      <div class="learn-split">
        <div class="learn-stack work-column">
          <section class="learn-panel learn-stack">
            <div class="learn-pair">
              <span class="learn-small">已提交 {{ view.marks.length }} / {{ view.total }} 题</span>
              <span class="learn-kicker">独立答对 {{ view.counts.independent }} 题</span>
            </div>
            <div class="learn-bar"><i :style="{width: view.marks.length / view.total * 100 + '%'}"/></div>
            <PracticeQuestion :view="view" :answer="answer" :locked="!!locked" @change="change"/>
            <GradeRecheck v-if="current?.verdict === 'INCORRECT' && current.hintLevel < 3 && view.latestVersion > view.paperVersion"
            :key="view.id + ':' + view.position" :disabled="busy" :session-id="view.id" :position="view.position"
            :corrected-version="current.correctedVersion" @confirmed="corrected" @denied="sync" />
            <div v-if="view.grade?.verdict === 'PENDING' && view.hintLevel < 3" class="learn-row">
              <template v-if="current?.selfCorrect == null && !view.readOnly">
                <strong>核对后自评</strong>
                <button class="learn-btn" :disabled="busy" @click="assess(true)">我答对了</button>
                <button class="learn-btn" :disabled="busy" @click="assess(false)">有错误，加入错题</button>
              </template>
              <p v-else-if="current?.selfCorrect != null" class="learn-small">自评{{ current.selfCorrect ? '正确' : '有错误，已加入错题本' }}</p>
            </div>
            <div class="learn-pair controls">
              <button class="learn-link" :disabled="!canMove || view.position <= 1" @click="go(view.position - 1)">上一题</button>
              <div v-if="!view.grade && !view.readOnly" class="learn-row">
                <button class="learn-link" :disabled="locked" @click="skip">跳过</button>
                <button class="learn-btn primary" :disabled="locked || !answer.trim()" @click="submit()">提交答案</button>
              </div>
              <button v-else-if="next && !view.readOnly" class="learn-btn primary" :disabled="!canMove" @click="go(next)">下一道未答题 →</button>
              <button v-else-if="view.position < view.total" class="learn-btn" :disabled="!canMove" @click="go(view.position + 1)">下一题</button>
              <router-link v-else class="learn-btn" :to="{path:'/wrong-question', query:{paper:view.rubricId}}">查看错题</router-link>
            </div>
          </section>
          <details class="learn-panel" open>
            <summary>答题卡</summary>
            <div class="numbers">
              <button v-for="i in view.total" :key="i" :disabled="!canMove || view.position === i"
                :class="marks.get(i)?.correctedVersion != null ? 'corrected' : marks.get(i)?.verdict" :aria-current="view.position === i ? 'step' : undefined"
                :title="status(marks.get(i))" :aria-label="'第 ' + i + ' 题，' + status(marks.get(i))" @click="go(i)">{{ i }}<small v-if="marks.get(i)?.correctedVersion != null"> 更正</small></button>
            </div>
            <p class="learn-small">点击题号可以暂时跳到其他题，未交的答案会保留。</p>
          </details>
        </div>
        <StudyAssist :key="view.id + ':' + view.position" :view="view" :busy="busy || !!pending?.attempt || conflict" @hint="hint"/>
      </div>
    </template>
  </div>
</template>

<style scoped>
@media (max-width: 840px) {
  .work-column { display: contents; }
  .work-column > details { order: 1; }
}
.room h1 { margin-top: 6px; font-size: clamp(22px, 3vw, 29px); }
.controls { border-top: 1px solid var(--edge); padding-top: 20px; }
.controls .learn-row { gap: 22px; }
.numbers { display: flex; gap: 9px; flex-wrap: wrap; margin: 18px 0 12px; max-height: 228px; overflow-y: auto; padding: 3px; }
.numbers button { border-radius: 9px; cursor: pointer; border: 1px solid var(--edge); color: inherit; background: var(--surface); min-width: 36px; height: 36px; font-weight: 600; }
.numbers button:disabled { opacity: 1; }
.numbers button[aria-current] { outline: 2px solid var(--accent); outline-offset: 1px; }
.numbers .CORRECT { background: var(--accent-light); color: var(--accent); }
.numbers .INCORRECT { background: var(--error-light); color: var(--rose); }
.numbers .corrected { background: var(--bg-tertiary); color: var(--text-primary); padding: 0 9px; }
.numbers .PENDING { color: var(--warm); background: var(--bg-tertiary); }
.room summary { font-weight: 650; cursor: pointer; }
.summary { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 16px; }
.summary strong { display: block; color: var(--accent); font-size: 28px; }
.unsynced { white-space: pre-wrap; max-height: 180px; overflow-y: auto; color: var(--text-primary); }
</style>
