import type { QuestionItem } from '@/types'
import { optionSlots, resolveOptionKeys, splitSteps } from './questionTypes'
import { optionDisplayText } from './questionMath'

/** 手工输入与首次提取使用独立对象，撤销时连同原来图片、题型和选项一起恢复。 */
export function editable(q: QuestionItem, index: number): QuestionItem {
  const copy = JSON.parse(JSON.stringify(q)) as QuestionItem
  return {
    ...copy, question: copy.question || '', questionType: copy.questionType || 'short_answer',
    answer: copy.answer || '', explanation: copy.explanation || '',
    options: optionSlots(copy.options, copy.resources), calculationStepsText: copy.calculationSteps?.join('\n') || '',
    origin: copy.origin ?? { locator: '第 ' + (index + 1) + ' 题', originalAnswer: copy.answer || '', confirmed: false }
  }
}

/** 提交时去掉编辑器专用字段，不丢失用户刚输入、尚未失焦的步骤。 */
export function cleanQuestion(q: QuestionItem): QuestionItem {
  return {
    question: q.question, questionType: q.questionType, options: q.options || [], answer: q.answer,
    explanation: q.explanation || '', resources: (q.resources || []).map(({ url, type, label }) => ({ url, type, label })),
    calculationSteps: q.calculationStepsText == null ? q.calculationSteps || [] : splitSteps(q.calculationStepsText),
    topic: q.topic?.trim() || '', origin: q.origin ? { ...q.origin, confirmed: !!q.answer?.trim() && q.origin.confirmed } : undefined
  }
}

/** 只检查能从同一题面明确读出的数值，条件概率、独立性等没有给足信息时不推断。 */
function probabilityWarnings(raw: string) {
  const text = raw.replace(/\s+/g, '').replace(/（/g, '(').replace(/）/g, ')').replace(/\\cap(?![a-z])/g, '∩')
  const known = new Map<string, number>()
  const data = [...text.matchAll(/P\(([A-Z])(?:∩([A-Z]))?\)=([0-9]+(?:\.[0-9]+)?%?)(?![0-9./%])/g)]
  const value = (n: string) => n.endsWith('%') ? Number(n.slice(0, -1)) / 100 : Number(n)
  for (const [, left, right, n] of data) if (!right) known.set(left, value(n))
  const warnings: string[] = []
  for (const [, left, right, n] of data) {
    const amount = value(n)
    if (amount > 1) warnings.push('概率 ' + n + ' 超过 1，请检查小数点或百分号')
    if (!right) continue
    const a = known.get(left)
    const b = known.get(right)
    const upper = Math.min(a ?? 1, b ?? 1)
    if (amount > upper + 1e-12) warnings.push('交集概率 ' + n + ' 超过已知上界 ' + upper + '，请对照原文')
    else if (a != null && b != null && amount < a + b - 1 - 1e-12) warnings.push('交集概率 ' + n + ' 与两个事件的概率不相容')
  }
  return warnings
}

/** 校对只指出可验证的异常，不根据可疑项自行更换参考答案。 */
export function checkQuestions(questions: QuestionItem[]) {
  const numbers = questions.map(q => q.question?.match(/^\s*(?:第\s*)?(\d{1,4})\s*(?:题|[、．)]|\.(?!\d))/)?.[1])
  const counts = new Map<string, number>()
  for (const n of numbers) if (n) counts.set(n, (counts.get(n) ?? 0) + 1)
  return questions.map((q, i) => {
    const issues: string[] = []
    const number = numbers[i]
    if (!q.question?.trim()) issues.push('题干为空')
    if (number && (counts.get(number) ?? 0) > 1) issues.push('原卷题号 ' + number + ' 重复')
    if (!q.answer?.trim()) issues.push('没有文字答案，暂按自评处理')
    if (['single_choice', 'multiple_choice'].includes(q.questionType)) {
      const opts = optionSlots(q.options, q.resources)
      if (opts.length < 2) issues.push('选择题缺少选项')
      opts.forEach((content, j) => {
        const key = String.fromCharCode(65 + j)
        if (!optionDisplayText(content, j).trim() && !q.resources?.some(r => r.label === key && r.type === 'option_image' && r.url)) {
          issues.push(key + ' 选项没有文字或图片')
        }
      })
      if (q.answer && !resolveOptionKeys(q, opts).length) issues.push('答案与选项无法唯一对应')
    }
    if (q.questionType === 'true_false' && q.answer && !resolveOptionKeys(q, ['正确', '错误']).length) issues.push('判断题答案不明确')
    const refs = new Set(q.question?.match(/\[图片\d+]/g) || [])
    const figures = q.resources?.filter(r => r.type === 'question_image' && r.url).length ?? 0
    if (refs.size > figures || q.resources?.some(r => !r.url)) issues.push('题图可能缺失')
    if (q.origin?.suggestedAnswer && q.answer && q.origin.suggestedAnswer.trim() !== q.answer.trim()) issues.push('AI 建议与当前答案不同')
    return [...issues, ...probabilityWarnings(q.question ?? '')]
  })
}
