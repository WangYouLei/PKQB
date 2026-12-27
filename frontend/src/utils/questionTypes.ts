import { optionDisplayText } from './questionMath'
import type { QuestionResource } from '@/types'

/** 题型编码与后端 RubricQuestionTypeEnum 保持一致。 */
export const questionTypes = {
  single_choice: '单选题',
  multiple_choice: '多选题',
  true_false: '判断题',
  short_answer: '简答题',
  fill_in_the_blanks: '填空题',
  calculation: '计算题'
} as const

export type QuestionType = keyof typeof questionTypes

export function getTypeLabel(type: string) {
  return questionTypes[type as QuestionType] || type
}

export function isTextQuestion(q?: { questionType: string } | null) {
  return !!q && ['short_answer', 'fill_in_the_blanks', 'calculation'].includes(q.questionType)
}

export function splitSteps(text: string) {
  return text.split(/\r?\n/).map(step => step.trim()).filter(Boolean)
}

/** 仅在判题时将多种选项分隔符归一化，兼容旧试卷中的 AC 与 A,C。 */
export function optionKeys(answer: string) {
  const letters = (answer || '').replace(/[,，、\s]+/g, '').toUpperCase()
  return /^[A-Z]+$/.test(letters) ? [...new Set(letters)].sort() : []
}

/** 保留原始存储值，仅在展示和判断时将判断题答案转为统一文字。 */
export function formatAnswer(q: { questionType: string; answer?: string }) {
  const answer = q.answer ?? ''
  if (q.questionType !== 'true_false') return answer
  const value = answer.trim().toLowerCase()
  if (['√', '正确', '对', '是', 'yes', 'true', '1', 'a'].includes(value)) return '正确'
  if (['×', '错误', '错', '否', 'no', 'false', '0', 'b'].includes(value)) return '错误'
  return answer
}

/** 同一标准答案生成唯一的判分依据。完整正文对应多个选项时只能自行核对。 */
export function resolveOptionKeys(q: { questionType: string; answer?: string }, options: string[]): string[] {
  const answer = formatAnswer(q).trim()
  if (!answer || !options.length || options.length > 26) return []
  if (q.questionType === 'true_false') return answer === '正确' ? ['A'] : answer === '错误' ? ['B'] : []
  if (q.questionType === 'multiple_choice') {
    const keys = optionKeys(answer)
    return keys.every(key => key.charCodeAt(0) - 65 < options.length) ? keys : []
  }
  if (q.questionType !== 'single_choice') return []
  if (/^[A-Z]$/i.test(answer)) {
    const key = answer.toUpperCase()
    return key.charCodeAt(0) - 65 < options.length ? [key] : []
  }
  const matches = options.flatMap((text, index) =>
    text.trim() === answer || optionDisplayText(text, index).trim() === answer
      ? [String.fromCharCode(65 + index)] : [])
  return matches.length === 1 ? matches : []
}

/** 练习与复习共用选项判断，避免选项正文重名时多个选项同时判为正确。 */
export function matchesOption(q: { questionType: string; answer?: string }, options: string[], letter: string) {
  return resolveOptionKeys(q, options).includes(letter)
}

/** 图片选项可能没有文字，按照标签补齐到最后一个实际选项，保留中间空位。 */
export function optionSlots(options: string[] | null | undefined, resources?: QuestionResource[]) {
  const values = options ?? []
  let count = values.length
  for (const image of resources ?? []) {
    if (image.type === 'option_image' && /^[A-Z]$/.test(image.label || '')) {
      count = Math.max(count, image.label!.charCodeAt(0) - 64)
    }
  }
  return count === values.length ? values : [...values, ...Array<string>(count - values.length).fill('')]
}
