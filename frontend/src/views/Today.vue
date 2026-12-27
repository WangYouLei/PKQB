<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import RetestSchedule from '@/components/RetestSchedule.vue'
import StudySketch from '@/components/StudySketch.vue'
import { readToday, sample, errorText, type Today, type Recent } from '@/api/learning'
import { useUserStore } from '@/stores/user'

const store = useUserStore()
const router = useRouter()
const data = ref<Today>()
const busy = ref(false)
const error = ref('')
const current = computed(() => data.value?.active[0])
const available = computed(() => data.value?.papers.filter(p => !data.value?.active.some(s => s.rubricId === p.id)) ?? [])
const task = computed(() => data.value?.tasks.find(t => !t.finished && !t.task.ended))
const dateLabel = computed(() => {
  if (!data.value) return ''
  const [year, month, day] = data.value.today.split('-').map(Number)
  return new Date(year, month - 1, day).toLocaleDateString('zh-CN', { month: 'long', day: 'numeric', weekday: 'long' })
})
const resume = (s: Recent) => ({ path: '/practice/' + s.rubricId, query: { session: s.id } })
const homework = (item: Today['tasks'][number]) => ({
  path: '/practice/' + item.task.rubricId, query: { assignment: item.task.id, session: item.sessionId || undefined }
})
const lead = computed(() => {
  if (current.value) {
    const s = current.value
    return { title: s.title, label: '上次练到第 ' + s.position + ' 题', detail: '已完成 ' + s.submitted + ' / ' + s.total + ' 题',
      action: '继续练习', to: resume(s) }
  }
  if (data.value?.due) return {
    title: '今天有 ' + data.value.due + ' 道错题到期', label: '间隔复习',
    detail: '先试着独立作答，再核对上次的思路。', action: '开始复习', to: '/wrong-question?tab=review'
  }
  if (task.value) return {
    title: task.value.task.title, label: '班级作业', detail: task.value.task.dueDate + ' 截止',
    action: task.value.submitted ? '继续作业' : '开始作业', to: homework(task.value)
  }
  const paper = available.value[0]
  if (paper) return { title: paper.title, label: '从最近的试卷开始', detail: (paper.own ? '我的试卷' : '班级共享') + ' · 共 ' + paper.total + ' 题',
    action: '开始练习', to: '/practice/' + paper.id }
  return { title: '从三道概率题开始', label: '体验练习', detail: '不需要上传文件，也不消耗 AI 额度。随时离开，下次接着做。', action: '试做 3 题', to: undefined }
})

async function load() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { data.value = await readToday() }
  catch (e) { error.value = errorText(e, '暂时无法获取学习进度') }
  finally { busy.value = false }
}
async function begin() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await router.push(lead.value.to ?? ('/practice/' + (await sample()).rubricId)) }
  catch (e) { error.value = errorText(e) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <div class="learn-stack today">
    <div class="learn-pair">
      <div>
        <div class="learn-small day">{{ dateLabel }}<template v-if="data"> · {{ data.member.className || '个人空间' }}</template></div>
        <h1>你好，{{ store.username || '同学' }}</h1>
      </div>
      <div class="learn-row">
        <router-link v-if="data?.member.teacher" class="learn-btn" to="/teaching">班级教学</router-link>
        <router-link class="learn-btn" to="/rubric-upload"><span aria-hidden="true">＋</span> 导入资料</router-link>
      </div>
    </div>
    <div v-if="error" role="alert" class="learn-error learn-pair">
      {{ error }} <button class="learn-link" @click="load">重新加载</button>
    </div>
    <p v-if="!data && busy" class="learn-notice" role="status">正在读取学习进度…</p>
    <template v-if="data">
      <section class="lead">
        <div class="lead-copy">
          <span class="learn-kicker">{{ lead.label }}</span>
          <h2>{{ lead.title }}</h2>
          <div class="learn-small">{{ lead.detail }}</div>
          <div v-if="current" class="learn-bar"><i :style="{ width: current.submitted / current.total * 100 + '%' }"/></div>
          <div class="learn-row hero-actions">
            <button class="learn-btn primary" :disabled="busy" @click="begin">{{ lead.action }} <span aria-hidden="true">→</span></button>
            <router-link v-if="current && data.due" class="learn-link" to="/wrong-question?tab=review">复习 {{ data.due }} 道错题</router-link>
            <router-link v-else class="learn-link" to="/library">挑选试卷</router-link>
          </div>
        </div>
        <StudySketch />
      </section>
      <div class="learn-split">
        <div class="learn-stack">
          <section v-if="data.tasks.length" class="learn-panel">
            <h2>班级作业</h2>
            <div class="learn-line" v-for="item in data.tasks" :key="item.task.id">
              <div><h3>{{ item.task.title }}</h3>
                <p class="learn-small">{{ item.submitted }} / {{ item.task.total }} 题 · {{ item.task.dueDate }} 截止</p>
              </div>
              <router-link v-if="item.sessionId || !item.task.ended" class="learn-link fixed" :to="homework(item)">
                {{ item.finished || item.task.ended ? '回顾' : item.sessionId ? '继续' : '开始' }}
              </router-link>
              <span v-else class="learn-small fixed">已截止</span>
            </div>
          </section>
          <section class="learn-panel" v-if="data.active.length > 1">
            <h2>其他进行中的练习</h2>
            <router-link class="learn-line" v-for="item in data.active.slice(1)" :key="item.id" :to="resume(item)">
              <div><h3>{{ item.title }}</h3><p class="learn-small">已完成 {{ item.submitted }} / {{ item.total }} 题</p></div>
              <strong class="learn-kicker">继续 →</strong>
            </router-link>
          </section>
          <section class="learn-panel">
            <div class="learn-pair"><h2>最近的试卷</h2><router-link class="learn-link" to="/library">全部试卷 →</router-link></div>
            <router-link class="learn-line" v-for="paper in data.papers" :key="paper.id" :to="'/practice/' + paper.id">
              <div class="paper">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true"><path d="M5 2h10l5 5v15H5zM14 2v6h6M8 12h9M8 16h6"/></svg>
                <div><h3>{{ paper.title }}</h3><p class="learn-small">{{ paper.own ? '我的试卷' : '班级共享' }} · {{ paper.total }} 题</p></div>
              </div>
              <strong class="learn-kicker">练习 →</strong>
            </router-link>
            <div v-if="!data.papers.length" class="learn-empty">还没有试卷。导入 PDF、Word 或文本文件后，可以先校对再保存。</div>
            <router-link v-if="data.drafts" class="learn-line" to="/library?scope=drafts">
              <strong>{{ data.drafts }} 份草稿待校对</strong><strong class="learn-kicker">去校对 →</strong>
            </router-link>
          </section>
          <section class="learn-panel" v-if="data.completed.length">
            <h2>最近完成</h2>
            <router-link v-for="s in data.completed" :key="s.id" :to="resume(s)" class="learn-line">
              <div><h3>{{ s.title }}</h3><p class="learn-small">{{ s.updatedAt.slice(0,10) }} · 独立答对 {{ s.independent }} / {{ s.total }} 题</p></div>
              <strong class="learn-kicker">回顾 →</strong>
            </router-link>
          </section>
        </div>
        <aside class="learn-stack">
          <section class="learn-panel">
            <div class="learn-pair"><h2>错题复习</h2><span class="learn-tag">今天</span></div>
            <p class="due" v-if="data.due"><b>{{ data.due }}</b> 题到期</p>
            <p class="learn-empty" v-else>今天没有到期的错题。</p>
            <div class="learn-pair">
              <router-link class="learn-link" :to="data.due ? '/wrong-question?tab=review' : '/wrong-question'">
                {{ data.due ? '开始复习' : '查看错题本' }} →
              </router-link>
              <router-link class="learn-link" to="/wrong-question?tab=pending">待核对作答</router-link>
            </div>
          </section>
          <RetestSchedule />
          <section class="learn-panel" v-if="data.topics.length">
            <div class="learn-pair"><h2>独立答对</h2><span class="learn-small">近 30 天</span></div>
            <div v-for="t in data.topics" :key="t.topic" class="topic">
              <div class="learn-pair"><strong>{{ t.topic || '未分类' }}</strong><span>{{ t.independent }} / {{ t.attempts }}</span></div>
              <div class="learn-bar"><i :style="{width: t.independent / t.attempts * 100 + '%'}"/></div>
              <p class="learn-small">提示后答对 {{ t.assisted }} · 答错 {{ t.incorrect }}</p>
            </div>
            <p class="learn-small">只统计可自动判定、未提前查看答案的作答。</p>
          </section>
          <section v-else-if="!data.member.classId" class="learn-panel">
            <h2>想和同学一起练习？</h2>
            <p class="learn-empty">个人资料默认私有。入班后可以查看班级共享的试卷，接收老师布置的作业。</p>
            <router-link class="learn-link" to="/settings">查看班级申请 →</router-link>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped>
.day { margin-bottom: 5px; }
.lead { padding: clamp(26px, 4.5vw, 54px); background: var(--tint); border-radius: 24px; display: flex; gap: 20px; justify-content: space-between; align-items: center; overflow: hidden; }
.lead-copy { flex: 1; min-width: 0; }
.lead h2 { text-wrap: balance; font-size: clamp(24px, 3.3vw, 36px); margin: 10px 0 6px; letter-spacing: -.025em; line-height: 1.4; }
.lead .learn-small { font-size: 15px; }
.lead .learn-bar { max-width: 350px; margin-top: 15px; background: var(--accent-border); }
.hero-actions { margin-top: 24px; gap: 22px; }
.hero-actions button { padding: 12px 22px; font-size: 15px; gap: 18px; }
.sketch { width: min(39%, 370px); color: var(--accent); }
.paper { display: flex; gap: 15px; align-items: center; }
.paper svg { flex-shrink: 0; width: 42px; padding: 10px; border-radius: 12px; color: var(--accent); background: var(--accent-light); }
.due { padding: 8px 0; font-size: 15px; }
.due b { font-size: 32px; color: var(--accent); }
.topic { margin: 16px 0; font-size: 14px; }
.topic .learn-bar { margin: 8px 0 4px; }
.fixed { flex-shrink: 0; }
@media (max-width: 620px) {
  .lead { position: relative; padding: 24px 20px; }
  .sketch { position: absolute; width: 94px; top: 2px; right: 0; opacity: .8; }
  .lead .learn-kicker { display: block; max-width: calc(100% - 70px); }
  .lead h2 { margin-top: 18px; font-size: 22px; }
  .paper h3 { font-size: 15px; text-wrap: pretty; }
  .sketch { top: 7px; right: 8px; }
}
</style>
