<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { listBank, compose, removeFromBank, errorText, type Choice } from '@/api/learning'
import { getTypeLabel } from '@/utils/questionTypes'
import QuestionMath from './QuestionMath.vue'

const router = useRouter()
const choices = ref<Choice[]>([])
const selected = ref<string[]>([])
const title = ref('我的专项练习')
const topic = ref('')
const filter = ref('')
const page = ref(1)
const busy = ref(false)
const error = ref('')
async function load(target = 1) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const next = target === 1 ? topic.value.trim() : filter.value
    choices.value = await listBank(target, next)
    filter.value = next
    page.value = target
  } catch (e) { error.value = errorText(e) }
  finally { busy.value = false }
}
async function create() {
  if (busy.value || !selected.value.length || !title.value.trim()) return
  busy.value = true
  error.value = ''
  try { await router.push('/practice/' + (await compose(title.value.trim(), selected.value)).rubricId) }
  catch (e) { error.value = errorText(e) }
  finally { busy.value = false }
}
async function remove(item: Choice) {
  if (busy.value || !window.confirm('取消收藏这道题？已生成的试卷和练习记录会保留。')) return
  busy.value = true
  error.value = ''
  try {
    await removeFromBank(item.id)
    choices.value = choices.value.filter(c => c.id !== item.id)
    selected.value = selected.value.filter(id => id !== item.id)
  } catch (e) { error.value = errorText(e) }
  finally { busy.value = false }
  if (!error.value) await load(!choices.value.length && page.value > 1 ? page.value - 1 : page.value)
}
function pick(weak: boolean) {
  const matching = choices.value.filter(c => weak ? c.needsReview : !c.seen).map(c => c.id)
  selected.value = [...new Set([...selected.value, ...matching])].slice(0, 100)
}
onMounted(() => load())
</script>

<template>
  <div class="learn-stack">
    <section class="learn-panel learn-stack">
      <div class="learn-pair">
        <h2>组合一份私人练习</h2><span class="learn-kicker">已选 {{ selected.length }} / 100</span>
      </div>
      <p class="learn-small">按勾选顺序组卷。每次收藏都保留当时的题目版本，原卷更新后不会改动收藏。</p>
      <form class="learn-row" @submit.prevent="create">
        <input class="learn-field" aria-label="新试卷名称" v-model="title" maxlength="200"/>
        <button class="learn-btn primary" :disabled="busy || !selected.length || !title.trim()">组卷并练习</button>
        <button type="button" class="learn-link" :disabled="!selected.length || busy" @click="selected = []">清空选择</button>
      </form>
      <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
    </section>
    <div class="learn-pair">
      <form class="learn-row" @submit.prevent="load()">
        <input class="learn-field" placeholder="按完整知识点筛选" aria-label="知识点" maxlength="120" v-model="topic" />
        <button class="learn-btn" :disabled="busy">筛选</button>
      </form>
      <div class="learn-row">
        <button class="learn-link" :disabled="busy" @click="pick(false)">选本页未做题</button>
        <button class="learn-link" :disabled="busy" @click="pick(true)">选本页错题和提示题</button>
      </div>
    </div>
    <div class="learn-panel">
      <p class="learn-empty" v-if="!choices.length">
        {{ busy ? '正在读取题库…' : filter || page > 1 ? '这一页没有符合条件的收藏。' : '打开自己的试卷，在练习页收藏想反复练习的题目。' }}
      </p>
      <div class="learn-line" v-for="c in choices" :key="c.id">
        <label class="question">
          <input type="checkbox" :value="c.id" v-model="selected" :disabled="busy || (selected.length >= 100 && !selected.includes(c.id))"/>
          <span>
            <span class="learn-small">{{ c.topic || '未分类' }} · {{ getTypeLabel(c.type) }} · {{ !c.seen ? '未做' : c.needsReview ? '错过或用过提示' : '已练习' }}</span>
            <br/><QuestionMath :text="c.text"/>
          </span>
        </label>
        <button :disabled="busy" class="learn-link" @click="remove(c)">取消收藏</button>
      </div>
    </div>
    <div v-if="page > 1 || choices.length === 40" class="learn-row">
      <button class="learn-link" :disabled="page === 1 || busy" @click="load(page - 1)">上一页</button>
      第 {{ page }} 页
      <button class="learn-link" :disabled="choices.length < 40 || busy" @click="load(page + 1)">下一页</button>
    </div>
  </div>
</template>

<style scoped>
.question { display: flex; align-items: flex-start; gap: 16px; cursor: pointer; }
.question span { min-width: 0; }
.question input { flex-shrink: 0; accent-color: var(--jade); width: 18px; height: 18px; margin-top: 5px; }
.learn-line button { flex-shrink: 0; }
</style>
