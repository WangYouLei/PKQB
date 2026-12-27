import { get } from './request'

export type ReportingDays = 7 | 30 | 90
export type LearningReport = {
  start: string
  end: string
  first: { started: number; finished: number }
  attempts: {
    submitted: number; independent: number; assisted: number; wrong: number; pending: number
    assessed: number; revealed: number; corrected: number
  }
  retests: {
    first: string; last: string; participants: number
    stats: {
      eligible: number; covered: number; opened: number; submitted: number; independent: number
      correct: number; assisted: number; revealed: number; closed: number; absent: number
    }
  }
  workflow: { resumed: number; failed: number; proofed: number; items: number; proofMs: number }
  solutions: Array<{
    purpose: 'TUTOR' | 'EDITOR'; review: boolean; samples: number; suggested: number; conflicts: number
    unverified: number; failed: number; adopted: number; rounds: number; units: number; elapsedMs: number
  }>
}

/** 固定时间窗口内的匿名汇总，禁止前端传入学号、班级或任意日期。 */
export async function learningReport(days: ReportingDays) {
  const result = await get<LearningReport>('/admin/learning/overview', { days })
  if (result.code !== 200 || !result.data) throw new Error(result.message || '暂时无法读取报告')
  return result.data
}
