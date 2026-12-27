<script setup lang="ts">
import { computed, ref } from 'vue'
import StudyTutor from './StudyTutor.vue'
import { errorText, saveToBank, type Session } from '@/api/learning'

const props = defineProps<{ view: Session; busy: boolean }>()
const emit = defineEmits<{ hint: [level: number] }>()
const initialTopic = props.view.prompt.tagged === false ? '' : props.view.prompt.topic || ''
const topic = ref(initialTopic)
const error = ref('')
const saved = ref(false)
const saving = ref(false)
const hints = computed(() => {
  const { questionType } = props.view.prompt
  const topic = initialTopic
  if (topic === '条件概率') return ['圈出已知条件，它会限制抽取的范围。', '在满足条件的人中，数一数同时符合目标的人。把后者与前者相比。']
  if (topic === '事件独立性') return ['先看题目是否说明两个事件相互独立。', '如果一个事件发生，另一个事件发生的概率会因此改变吗？']
  if (topic === '不放回抽样') return ['两次抽样之间，袋里的物品发生了什么变化？', '先分别更新剩余物品的总数和目标颜色的数量，再计算比例。']
  if (questionType === 'calculation') return ['列出题目中的已知量，写清各自单位和要求解的量。', '先只用符号写出等式，检查单位一致后再代入数值。']
  if (questionType === 'multiple_choice') return ['把每个选项当成一道判断题。', '逐个检查必要条件，尤其留意“只有”“一定”和“所有”。']
  if (questionType === 'short_answer') return ['把题目中的要求分开，逐项列出关键词。', '每个结论都补上一条依据，最后回看有没有漏掉某个问题。']
  return ['找出问句中的关键词，再把与它有关的条件圈出来。', '尝试代入一个符合全部条件的简单例子，排除与它矛盾的结论。']
})

async function collect() {
  if (saving.value) return
  saving.value = true
  error.value = ''
  try { await saveToBank(props.view, topic.value.trim()); saved.value = true }
  catch (e) { error.value = errorText(e) }
  finally { saving.value = false }
}
</script>

<template>
  <div class="learn-stack">
    <section v-if="!view.grade && !view.readOnly" class="learn-panel learn-stack">
      <h2>解题提示</h2>
      <p v-if="view.hintLevel === 0" class="learn-small">先试着独立作答。使用提示后答对，会单独记录。</p>
      <p v-for="(hint, index) in hints.slice(0, view.hintLevel)" :key="index" class="learn-notice">{{ hint }}</p>
      <button v-if="view.hintLevel < 2" class="learn-btn" :disabled="busy" @click="emit('hint', view.hintLevel + 1)">
        {{ view.hintLevel ? '再看一步' : '给我一点提示' }}
      </button>
      <button v-if="view.hintLevel < 3" class="learn-link" :disabled="busy" @click="emit('hint', 3)">提前查看答案</button>
      <p v-else class="learn-small">本题已提前查看答案，不计入独立答对。</p>
    </section>
    <StudyTutor v-if="view.grade" :view="view" />
    <section v-if="view.own" class="learn-panel learn-stack">
      <h2>个人题库</h2>
      <template v-if="!saved">
        <label class="learn-small">知识点
          <input class="learn-field" v-model="topic" maxlength="120" placeholder="可选，便于组卷" :disabled="view.paperVersion !== view.latestVersion"/>
        </label>
        <p class="learn-small" v-if="topic.trim() && topic.trim() !== initialTopic">会给原卷添加知识点并产生新版本，本轮练习仍使用旧版本。</p>
        <button class="learn-btn" :disabled="busy || saving" @click="collect">收藏这道题</button>
        <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
      </template>
      <router-link v-else class="learn-link" to="/library?scope=bank">已收藏，去组卷 →</router-link>
    </section>
  </div>
</template>

<style scoped>
.learn-field { display: block; margin-top: 6px; width: 100%; }
</style>
