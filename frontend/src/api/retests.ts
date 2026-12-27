import { post } from './request'
import { dataOf } from './membership'

export type Retest = { id: string; topic: string; start: string; end: string; started: boolean }
export type RetestSummary = {
  today: string; due: Retest[]; upcoming: Retest[]; recent: Retest[]
  stats: {
    eligible: number; covered: number; opened: number; submitted: number; independent: number; correct: number
    assisted: number; revealed: number; closed: number; absent: number
  }
}
export type RetestView = {
  entry: Retest; revision: number; text: string; options: string[]; hints: string[]
  solution?: { selection?: string | null; verdict?: 'CORRECT' | 'INCORRECT' | null; answer: string; explanation: string } | null
}
export type RetestAnswer = { revision: number; answer: string; attemptId: string }
const base = '/learning/retests/'
const path = (id: string) => base + encodeURIComponent(id)
export const visitRetests = () => dataOf(post<RetestSummary>(base + 'visit'))
export const openRetest = (id: string) => dataOf(post<RetestView>(path(id) + '/open'))
export const retestHint = (id: string, revision: number, level: number) =>
  dataOf(post<RetestView>(path(id) + '/hint', { revision, level }))
export const submitRetest = (id: string, input: RetestAnswer) => dataOf(post<RetestView>(path(id) + '/submit', input))
