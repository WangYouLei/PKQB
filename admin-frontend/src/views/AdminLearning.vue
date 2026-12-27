<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { learningReport, type LearningReport, type ReportingDays } from '@/api/learning'

const windows: ReportingDays[] = [7, 30, 90]
const days = ref<ReportingDays>(30)
const report = ref<LearningReport>()
const loading = ref(false)
const error = ref('')
const stats = computed(() => report.value?.retests.stats)
const facts = computed(() => {
  const s = stats.value
  if (!s) return []
  return [
    { name: '有合格新题', value: s.covered, total: s.eligible },
    { name: '实际提交', value: s.submitted, total: s.covered },
    { name: '独立提交', value: s.independent, total: s.submitted },
    { name: '独立答对', value: s.correct, total: s.independent }
  ]
})
const rate = (amount: number, total: number) => total ? (100 * amount / total).toFixed(1) + '%' : '—'
const average = (total: number, samples: number, unit: string) =>
  samples ? (total / samples).toFixed(1) + unit : '—'
async function load(value: ReportingDays) {
  if (loading.value) return
  days.value = value
  loading.value = true
  error.value = ''
  report.value = undefined
  try { report.value = await learningReport(value) }
  catch (e) { error.value = (e as Error).message || '报表暂时不可用，请重试' }
  finally { loading.value = false }
}
onMounted(() => load(days.value))
</script>

<template>
  <div class="insights">
    <header class="page-header">
      <div><h1 class="page-title">学习成效</h1>
        <p v-if="report">{{ report.start }} 至 {{ report.end }} · 北京时间</p>
      </div>
      <div class="range" role="group" aria-label="统计天数">
        <button v-for="d in windows" :key="d" class="btn btn-sm" :class="{ 'btn-primary': d === days }"
          :aria-pressed="d === days" :disabled="loading" @click="load(d)">近 {{ d }} 天</button>
      </div>
    </header>
    <p v-if="loading" role="status">正在汇总学习记录…</p>
    <div v-if="error" role="alert">{{ error }} <button class="btn" @click="load(days)">重新加载</button></div>
    <template v-if="report && stats">
      <section class="panel cohort">
        <div>
          <h2>同类新题复测</h2>
          <p>首错发生于 {{ report.retests.first }} 至 {{ report.retests.last }}，第 3 至 7 天的观察期已结束。</p>
        </div>
        <template v-if="stats.eligible">
          <div class="result">
            <strong>{{ rate(stats.correct, stats.independent) }}</strong>
            <div>独立答对率 · {{ stats.correct }} / {{ stats.independent }}</div>
            <p>{{ report.retests.participants }} 人参加，{{ stats.assisted }} 次提示后提交，{{ stats.revealed }} 次直接揭晓。</p>
          </div>
          <div class="bars">
            <div v-for="row in facts" :key="row.name" class="bar">
              <span>{{ row.name }}</span>
              <div aria-hidden="true"><i :style="{ width: row.total ? (row.value / row.total * 100) + '%' : '0%' }"/></div>
              <span>{{ row.value }} / {{ row.total }}</span><b>{{ rate(row.value, row.total) }}</b>
            </div>
          </div>
          <p class="wide">同一人同一知识点计一次。有题但未回到今日学习或复测页的样本为 {{ stats.absent }} 个，另有
            {{ stats.eligible - stats.covered }} 个没有合格新题。已确认的误判不参与复测统计。</p>
        </template>
        <p v-else class="wide quiet">暂时没有结束观察期的样本。学生首次答错已标注知识点的客观题后，至少过 7 个完整自然日才纳入这里。</p>
      </section>
      <div class="key-grid">
        <section class="panel">
          <h2>首次练习完成率</h2>
          <strong>{{ rate(report.first.finished, report.first.started) }}</strong>
          <p>首次开始 {{ report.first.started }} 人，已完成首轮 {{ report.first.finished }} 人。仅统计个人练习。</p>
        </section>
        <section class="panel">
          <h2>原判错答已更正</h2>
          <strong>{{ rate(report.attempts.corrected, report.attempts.wrong) }}</strong>
          <p>原判错 {{ report.attempts.wrong }} 次，新版已确认正确 {{ report.attempts.corrected }} 次。仅含主动复核。</p>
        </section>
        <section class="panel">
          <h2>进度读取成功率</h2>
          <strong>{{ rate(report.workflow.resumed, report.workflow.resumed + report.workflow.failed) }}</strong>
          <p>成功 {{ report.workflow.resumed }} 次，失败 {{ report.workflow.failed }} 次。未到达服务器的断网请求不计。</p>
        </section>
        <section class="panel">
          <h2>整卷平均校对用时</h2>
          <strong>{{ average(report.workflow.proofMs / 60000, report.workflow.proofed, ' 分钟') }}</strong>
          <p>{{ report.workflow.proofed }} 份新卷，共 {{ report.workflow.items }} 题。按前台活跃时间估计，分批发布除外。</p>
        </section>
      </div>
      <section class="panel">
        <h2>首次提交 · {{ report.attempts.submitted }} 次</h2>
        <dl class="facts">
          <div><dt>独立答对</dt><dd>{{ report.attempts.independent }}</dd></div>
          <div><dt>提示后答对</dt><dd>{{ report.attempts.assisted }}</dd></div>
          <div><dt>原判答错</dt><dd>{{ report.attempts.wrong }}</dd></div>
          <div><dt>待核对</dt><dd>{{ report.attempts.pending }}</dd></div>
          <div><dt>揭晓或跳过</dt><dd>{{ report.attempts.revealed }}</dd></div>
        </dl>
        <p>包含个人练习和作业。待核对中已有 {{ report.attempts.assessed }} 次自评，未计入独立答对。</p>
      </section>
      <section class="panel">
        <h2>AI 解答与采纳</h2>
        <p v-if="!report.solutions.length" class="quiet">该时段没有结构化解题记录。</p>
        <div v-else class="data" tabindex="0" role="region" aria-label="不同解答方式的表现">
          <table>
            <thead><tr><th>用途</th><th>请求</th><th>轮次</th><th>可供采纳</th><th>冲突</th><th>未核验</th>
              <th>失败</th><th>已采纳</th><th>平均耗时</th><th>平台额度 / 采纳</th></tr></thead>
            <tbody><tr v-for="r in report.solutions" :key="r.purpose + '-' + r.review">
              <td>{{ r.purpose === 'TUTOR' ? '题内讲解' : '校对编辑' }} · {{ r.review ? '请求复核' : '仅首轮' }}</td>
              <td>{{ r.samples }}</td><td>{{ r.rounds }}</td><td>{{ r.suggested }}</td>
              <td>{{ r.conflicts }} · {{ rate(r.conflicts, r.samples) }}</td><td>{{ r.unverified }}</td>
              <td>{{ r.failed }}</td><td>{{ r.adopted }}</td><td>{{ average(r.elapsedMs / 1000, r.samples, ' 秒') }}</td>
              <td>{{ average(r.units, r.adopted, ' 次') }}</td>
            </tr></tbody>
          </table>
        </div>
        <p>采纳仅代表使用者选择使用建议。平台额度按功能次数计，个人密钥不占用额度。供应商实际费用以账单为准。无分母时显示“—”。</p>
      </section>
    </template>
  </div>
</template>

<style scoped>
.insights { max-width: 1340px; margin: 0 auto; display: grid; gap: 18px; font-variant-numeric: tabular-nums; }
.insights > *, .panel > * { min-width: 0; }
.page-header { margin: 0; }
.range { display: flex; gap: 6px; }
.panel { background: var(--bg-secondary); padding: 22px; border-radius: 14px; border: 1px solid var(--border); }
h2 { font-size: 16px; font-weight: 600; }
p, dt { color: var(--text-secondary); line-height: 1.7; font-size: 13px; }
p { margin-top: 6px; }
.quiet { background: var(--bg-tertiary); padding: 18px; border-radius: 10px; }
.cohort { display: grid; grid-template-columns: minmax(200px, 0.9fr) minmax(300px, 1.6fr); gap: 20px; }
.cohort > div:first-child, .wide { grid-column: 1 / -1; }
strong { display: block; font-size: 28px; margin: 8px 0; font-weight: 650; }
.result strong { font-size: 40px; color: #8ee7c1; margin-top: 0; }
.bars { display: grid; gap: 12px; }
.bar { display: grid; grid-template-columns: 5em minmax(40px,1fr) auto 4.5em; gap: 14px; align-items: center; }
.bar div { background: var(--border); height: 8px; border-radius: 20px; overflow: hidden; }
.bar i { display: block; background: #999ff9; height: 100%; border-radius: inherit; }
.bar:last-child i { background: #6bd7aa; }
.bar b { text-align: right; }
.key-grid { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(210px,100%),1fr)); gap: 14px; }
.facts { display: flex; gap: 16px 48px; flex-wrap: wrap; margin: 18px 0 12px; }
dd { font-size: 20px; }
.data { margin: 14px 0; overflow-x: auto; white-space: nowrap; }
td, th { padding: 11px 14px; }
@media(max-width: 900px) {
  .cohort { grid-template-columns: 1fr; }
  .panel { padding: 16px; }
  .bar { gap: 8px; font-size: 12px; }
}
</style>
