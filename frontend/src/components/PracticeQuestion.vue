<script setup lang="ts">
import { computed } from 'vue'
import type { Session } from '@/api/learning'
import { getOptionImage, getQuestionImages } from '@/composables/useQuestionResources'
import { optionDisplayText } from '@/utils/questionMath'
import { getTypeLabel, optionSlots, optionKeys, formatAnswer, matchesOption } from '@/utils/questionTypes'
import { questionStrings } from '@/utils/questionJson'
import QuestionMath from './QuestionMath.vue'
import SolutionImages from './SolutionImages.vue'

const props = defineProps<{ view: Session; answer: string; locked: boolean }>()
const emit = defineEmits<{ change: [value: string] }>()
const q = computed(() => props.view.prompt)
const options = computed(() => {
  if (q.value.questionType === 'true_false') return ['正确', '错误']
  if (!['single_choice', 'multiple_choice'].includes(q.value.questionType)) return []
  return optionSlots(questionStrings(q.value.optionsJson), q.value.resources)
})
const corrected = computed(() => props.view.marks.find(m => m.position === props.view.position)?.correctedVersion != null)
const multiple = computed(() => q.value.questionType === 'multiple_choice')
const choices = computed(() => options.value.map((raw, index) => {
  const key = String.fromCharCode(index + 65)
  const text = optionDisplayText(raw, index)
  const image = getOptionImage(q.value.resources, key)
  const selected = optionKeys(props.answer).includes(key)
  const correct = !corrected.value && !!props.view.solution && props.view.grade?.verdict !== 'PENDING' && matchesOption(
    { questionType: q.value.questionType, answer: props.view.solution.answer }, options.value, key)
  const wrong = !corrected.value && !!props.view.grade && props.view.grade.verdict === 'INCORRECT' && selected && !correct
  return { key, text, image, selected, correct, wrong }
}))
const placeholder = computed(() => {
  if (q.value.questionType === 'fill_in_the_blanks') return '按顺序作答，多个空之间用分号隔开'
  if (q.value.questionType === 'calculation') return '输入结果，按题目要求保留单位。含推导过程的作答可自行核对。'
  return '写下你的答案或推理过程'
})
const result = computed(() => {
  if (corrected.value) return '首次判定为错，现已更正'
  if (props.view.hintLevel === 3) return props.view.answer ? '已看答案后作答' : '已跳过'
  return ({ PENDING: '待核对', CORRECT: props.view.hintLevel ? '提示后答对' : '独立答对', INCORRECT: '答错了' })[props.view.grade!.verdict]
})
function choose(key: string) {
  if (!multiple.value) { emit('change', key); return }
  const current = new Set(optionKeys(props.answer))
  if (current.has(key)) current.delete(key)
  else current.add(key)
  emit('change', [...current].sort().join(','))
}
</script>

<template>
  <article class="learn-stack question">
    <div class="learn-row">
      <strong class="learn-kicker">第 {{ view.position }} 题</strong>
      <span class="learn-tag">{{ getTypeLabel(q.questionType) }}</span>
      <span v-if="q.topic" class="learn-small">{{ q.topic }}</span>
    </div>
    <h2><QuestionMath :text="q.questionText"/></h2>
    <img v-for="(image, i) in getQuestionImages(q.resources)" :key="i" :src="image.url" :alt="'题图 ' + (i + 1)" />
    <div v-if="choices.length" class="choices">
      <p class="learn-small" v-if="multiple && !view.grade">可选多项，选好后再提交。</p>
      <button v-for="o in choices" :key="o.key" class="option-item" :aria-pressed="o.selected"
        :class="{ selected: o.selected, correct: o.correct, wrong: o.wrong }"
        :disabled="locked || !o.text && !o.image" @click="choose(o.key)">
        <b>{{ o.key }}</b>
        <span>
          <QuestionMath :text="o.text" />
          <img v-if="o.image" class="option-image" :src="o.image" :alt="o.key + ' 选项图'" />
          <small v-if="!o.text && !o.image">此选项缺少内容</small>
        </span>
        <strong v-if="o.correct || o.wrong">{{ o.correct ? '✓' : '×' }}</strong>
      </button>
    </div>
    <textarea v-else rows="5" class="learn-field" aria-label="我的答案" :placeholder="placeholder" :value="answer"
      maxlength="2000" :disabled="locked" @input="emit('change', ($event.target as HTMLTextAreaElement).value)" />
    <section v-if="view.grade" aria-live="polite" class="feedback" :class="corrected ? 'PENDING' : view.grade.verdict">
      <h3>{{ result }}</h3>
      <p v-if="!corrected">{{ view.grade.reason }}</p>
      <div class="learn-row" v-if="!corrected && view.grade.details?.length">
        <span v-for="detail in view.grade.details" :key="detail">{{ detail }}</span>
      </div>
      <p v-if="!corrected && view.grade.verdict === 'INCORRECT' && view.hintLevel < 3" class="learn-small">已加入错题本，可在错题本记录原因。</p>
    </section>
    <section v-if="view.solution" class="solution">
      <h3>{{ corrected ? '原卷旧版答案（已更正）' : '参考答案' }}</h3>
      <p><QuestionMath :text="formatAnswer({ questionType: q.questionType, answer: view.solution.answer }) || '原题未附文字答案'"/></p>
      <p v-if="view.solution.explanation"><QuestionMath :text="view.solution.explanation"/></p>
      <ol v-if="view.solution.calculationStepsJson">
        <li v-for="(step, i) in questionStrings(view.solution.calculationStepsJson)" :key="i"><QuestionMath :text="step"/></li>
      </ol>
      <SolutionImages :resources="view.solution.resources" />
      <details v-if="view.solution.origin">
        <summary>原卷与校对记录 · {{ view.solution.origin.locator || '导入题目' }}</summary>
        <p class="learn-small">首次提取 · {{ view.solution.origin.originalAnswer || '原文无可用答案' }}</p>
        <p v-if="view.solution.origin.suggestedAnswer" class="learn-small">AI 建议 · {{ view.solution.origin.suggestedAnswer }}</p>
        <p class="learn-small">{{ view.solution.origin.confirmed ? '发布时已确认答案' : '发布时未确认答案，原始候选只供核对。' }}</p>
      </details>
    </section>
  </article>
</template>

<style scoped>
.question { gap: 16px; }
.question h2 { line-height: 1.85; font-size: 19px; font-weight: 550; }
.question img { display: block; max-width: 100%; max-height: 360px; border-radius: 10px; object-fit: contain; }
.choices { display: grid; gap: 12px; }
.option-item { display: flex; align-items: center; text-align: left; border: 1px solid var(--edge); background: var(--surface); color: inherit; width: 100%; padding: 15px 18px; cursor: pointer; gap: 16px; border-radius: 13px; font-size: 16px; line-height: 1.65; }
.option-item:disabled { opacity: 1; cursor: default; }
.option-item b { display: grid; place-items: center; width: 32px; height: 32px; border-radius: 9px; background: var(--bg-tertiary); color: var(--text-secondary); font-size: 14px; flex-shrink: 0; }
.option-item span { min-width: 0; overflow-wrap: anywhere; }
.option-item strong { margin-left: auto; }
.option-item.selected, .option-item.correct, .option-item:not(:disabled):hover { border-color: var(--accent); background: var(--accent-light); }
.option-item.selected b, .option-item.correct b { background: var(--jade); color: white; }
.option-item.wrong { border-color: var(--rose); background: var(--error-light); }
.option-item.wrong b { background: #a74435; }
.feedback { padding: 16px 20px; background: var(--accent-light); border-radius: 12px; font-size: 14px; }
.feedback.INCORRECT { background: var(--error-light); }
.feedback.PENDING { background: var(--bg-tertiary); }
.feedback h3 { color: var(--accent); }
.feedback.INCORRECT h3 { color: var(--rose); }
.feedback.PENDING h3 { color: var(--warm); }
.solution { line-height: 1.8; }
.solution ol { padding-left: 22px; }
.solution p { margin-top: 6px; }
@media (max-width: 600px) {
  .question h2 { font-size: 17px; line-height: 1.72; }
  .option-item { padding: 10px 13px; gap: 12px; }
  .choices { gap: 9px; }
}
</style>
