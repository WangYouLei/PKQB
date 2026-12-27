import { get, post, put, del } from './request'
import { dataOf, type Membership } from './membership'
import type { Grade } from '@/api'
import type { QuestionResource, QuestionOrigin } from '@/types'

export type Verdict = Grade['verdict']
export type Counts = { independent: number; assisted: number; wrong: number; pending: number; revealed: number }
export type Mark = { position: number; verdict: Verdict; hintLevel: number; selfCorrect?: boolean | null; attemptId?: string; correctedVersion?: number | null }
export type Prompt = {
  id: number; revisionId: string; topic: string; tagged?: boolean; questionType: string; questionText: string
  optionsJson?: string | null; resources: QuestionResource[]
}
export type Session = {
  id: string; rubricId: number; paperVersion: number; latestVersion: number; own: boolean; assignmentId: string; readOnly: boolean
  title: string; state: 'ACTIVE' | 'FINISHED' | 'ARCHIVED'; revision: number; total: number; position: number
  prompt: Prompt; answer: string; hintLevel: number; grade?: Grade | null
  solution?: { origin?: QuestionOrigin | null; answer: string; explanation: string; calculationStepsJson?: string | null; resources: QuestionResource[] } | null
  marks: Mark[]; counts: Counts; updatedAt: string
}
export type Attempt = { revision: number; position: number; attemptId: string; answer: string; skipped: boolean }
export type Progress = { revision: number; position: number; answer: string; target: number; hintLevel: number }
export type Recent = Pick<Session, 'id' | 'title' | 'rubricId' | 'state' | 'position' | 'total' | 'updatedAt'> &
  { submitted: number; independent: number }
export type Assignment = {
  id: string; title: string; rubricId: number; total: number; dueDate: string; withdrawn: boolean; ended: boolean
}
export type Report = {
  task: Assignment
  students: Array<Counts & { userId: number; name: string; submitted: number }>
  questions: Array<{ position: number; topic: string; submitted: number; independent: number; wrong: number }>
}
export type Today = {
  today: string; member: Membership; due: number; drafts: number; active: Recent[]; completed: Recent[]
  tasks: Array<{ task: Assignment; sessionId?: string; submitted: number; finished: boolean }>
  topics: Array<{ topic: string; attempts: number; independent: number; assisted: number; incorrect: number }>
  papers: Array<{ id: number; title: string; total: number; own: boolean }>
}
export type Choice = { id: string; topic: string; text: string; type: string; seen: boolean; needsReview: boolean }
export type Created = { rubricId: number }

const base = '/practice/sessions'
const session = (id: string) => base + '/' + encodeURIComponent(id)
const tasks = '/teaching/assignments'
const bank = '/learning/bank'
/** 仅由主动采纳触发，不传送题目、解答或用户输入。 */
export const adoptSolution = (receipt: string) =>
  dataOf(post<void>('/learning/solutions/' + encodeURIComponent(receipt) + '/adopt'))
export const readToday = () => dataOf(get<Today>('/learning/today'))
export const copyPaper = (id: number) => dataOf(post<Created>('/learning/papers/' + id + '/copy'))
export const sample = () => dataOf(post<Created>('/learning/sample'))
export const startSession = (rubricId: number, assignmentId?: string) => dataOf(post<Session>(base, { rubricId, assignmentId }))
export const readSession = (id: string, position?: number) => dataOf(get<Session>(session(id), { position }))
export const writeProgress = (id: string, input: Progress) => dataOf(put<Session>(session(id) + '/progress', input))
export const submitAttempt = (id: string, input: Attempt) => dataOf(post<Session>(session(id) + '/attempts', input))
export const assessAttempt = (id: string, position: number, correct: boolean) =>
  dataOf(post<Session>(session(id) + '/assessment', { position, correct }))
export type Recheck = { correctedVersion: number | null; message: string }
export const recheckAnswer = (id: string, position: number) =>
  dataOf(post<Recheck>(session(id) + '/questions/' + position + '/recheck'))
export const archiveSession = (view: Session) =>
  dataOf(post<void>(session(view.id) + '/archive', { revision: view.revision }))

export const listBank = (page: number, topic: string) => dataOf(get<Choice[]>(bank, { page, topic }))
export const saveToBank = (view: Session, topic: string) => dataOf(post<string>(bank, {
  rubricId: view.rubricId, version: view.paperVersion, position: view.position, topic
}))
export const removeFromBank = (id: string) => dataOf(del<void>(bank + '/' + encodeURIComponent(id)))
export const compose = (title: string, ids: string[]) => dataOf(post<Created>(bank + '/compose', { title, ids }))
export const assignments = () => dataOf(get<Assignment[]>(tasks))
export const publish = (rubricId: number, title: string, dueDate: string) =>
  dataOf(post<Assignment>(tasks, { rubricId, title, dueDate }))
export const report = (id: string) => dataOf(get<Report>(tasks + '/' + encodeURIComponent(id)))
export const withdraw = (id: string) => dataOf(del<void>(tasks + '/' + encodeURIComponent(id)))

/** 只展示服务端返回的说明，不向界面输出请求对象或堆栈。 */
export function errorText(error: unknown, fallback = '操作失败，请重试') {
  return (error as { message?: string })?.message || fallback
}
