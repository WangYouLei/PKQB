<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiGetMyRubrics } from '@/api'
import { dataOf, membership } from '@/api/membership'
import { assignments, publish, report, withdraw, errorText, type Assignment, type Report } from '@/api/learning'
import type { RubricItem } from '@/types'

const tasks = ref<Assignment[]>([])
const papers = ref<RubricItem[]>([])
const className = ref('')
const active = ref<Report>()
const selected = ref<number>()
const title = ref('')
const date = ref('')
const busy = ref(false)
const error = ref('')

async function run(operation: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await operation() }
  catch (cause) { active.value = undefined; error.value = errorText(cause) }
  finally { busy.value = false }
}
async function load() {
  const member = await membership()
  if (!member.teacher || !member.classId) throw new Error('当前账号在本班没有教学权限。')
  className.value = member.className || '当前班级'
  const [all, list] = await Promise.all([dataOf(apiGetMyRubrics()), assignments()])
  papers.value = all.filter(p => !p.isPrivate && p.classId === member.classId && p.questionCount !== 0)
  tasks.value = list
}
function create() {
  const id = selected.value
  if (!id || !title.value.trim() || !date.value || busy.value) return
  if (!window.confirm('将“' + title.value.trim() + '”布置给' + className.value + '的当前学生，截止日为 ' + date.value + '。确定发布？')) return
  void run(async () => {
    const result = await publish(id, title.value.trim(), date.value)
    active.value = undefined
    tasks.value.unshift(result)
    title.value = date.value = ''
    selected.value = undefined
  })
}
function inspect(id: string) { void run(async () => { active.value = await report(id) }) }
function cancel(item: Assignment) {
  if (!window.confirm('撤回这份作业后，学生将不能再打开或提交。确定撤回？')) return
  void run(async () => {
    await withdraw(item.id)
    item.withdrawn = true
    active.value = undefined
  })
}
onMounted(() => run(load))
</script>

<template>
  <div class="learn-stack">
    <router-link class="learn-link back" to="/today">← 今日学习</router-link>
    <div class="learn-pair"><h1>班级教学</h1><span v-if="className" class="learn-tag">{{ className }}</span></div>
    <div v-if="error" class="learn-error learn-pair" role="alert">{{ error }}<button class="learn-link" @click="run(load)">重新加载</button></div>
    <p v-if="busy" role="status" class="learn-small">正在处理…</p>
    <template v-if="className">
      <div class="learn-split">
        <section class="learn-panel">
          <h2>已布置的作业</h2>
          <p class="learn-empty" v-if="!tasks.length && !busy">第一次发布作业后，可以在这里查看学生进度。</p>
          <div class="learn-line" v-for="t in tasks" :key="t.id">
            <div><h3>{{ t.title }}</h3><p class="learn-small">{{ t.total }} 题 · {{ t.dueDate }} 截止 · {{ t.withdrawn ? '已撤回或停止共享' : t.ended ? '已截止' : '进行中' }}</p></div>
            <div class="learn-row task-actions">
              <button class="learn-link" :disabled="busy" @click="inspect(t.id)">查看进度</button>
              <button v-if="!t.withdrawn" class="learn-link danger" :disabled="busy" @click="cancel(t)">撤回</button>
            </div>
          </div>
        </section>
        <form class="learn-panel learn-stack" @submit.prevent="create">
          <h2>布置作业</h2>
          <p class="learn-small">只列出自己已共享到{{ className }}的试卷。发布后固定当前版本和学生名单，截止日按北京时间计算。</p>
          <router-link v-if="!papers.length" class="learn-link" to="/library">先去共享一份试卷 →</router-link>
          <template v-else>
            <label>试卷
              <select required class="learn-field" v-model="selected"><option disabled :value="undefined">选择试卷</option>
                <option v-for="p in papers" :key="p.id" :value="p.id">{{ p.title }}</option>
              </select>
            </label>
            <label>作业名称<input class="learn-field" v-model="title" required maxlength="200"/></label>
            <label>截止日期<input class="learn-field" type="date" required v-model="date"/></label>
            <button class="learn-btn primary" :disabled="busy || !selected || !date || !title.trim()">发布作业</button>
          </template>
        </form>
      </div>
      <section class="learn-panel learn-stack" v-if="active">
        <div class="learn-pair"><h2>{{ active.task.title }}</h2><button class="learn-link" @click="inspect(active.task.id)" :disabled="busy">刷新进度</button></div>
        <p class="learn-small">仅统计本次作业和仍在班级的学生。个人练习、答案内容、笔记与聊天记录不会显示。</p>
        <div class="learn-table">
          <table><thead><tr><th>学生</th><th>已提交</th><th>独立答对</th><th>提示后答对</th><th>答错</th><th>需自评</th><th>看答案或跳过</th></tr></thead>
            <tbody><tr v-for="s in active.students" :key="s.userId">
              <td>{{ s.name }}</td><td>{{ s.submitted }} / {{ active.task.total }}</td><td>{{ s.independent }}</td>
              <td>{{ s.assisted }}</td><td>{{ s.wrong }}</td><td>{{ s.pending }}</td><td>{{ s.revealed }}</td>
            </tr></tbody>
          </table>
        </div>
        <h3>逐题统计</h3>
        <div class="learn-table"><table><thead><tr><th>题号</th><th>知识点</th><th>已交人数</th><th>独立答对</th><th>答错</th></tr></thead>
          <tbody><tr v-for="q in active.questions" :key="q.position">
            <td>{{ q.position }}</td><td>{{ q.topic || '未分类' }}</td><td>{{ q.submitted }}</td><td>{{ q.independent }}</td><td>{{ q.wrong }}</td>
          </tr></tbody>
        </table></div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.back { justify-self: start; }
.task-actions { flex-shrink: 0; }
label { font-size: 14px; min-width: 0; }
.learn-field { width: 100%; margin-top: 6px; }
@media (max-width: 560px) { .learn-line { flex-wrap: wrap; } }
</style>
