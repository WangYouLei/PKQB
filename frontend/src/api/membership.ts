import { get, post, del } from './request'
import type { Result } from '@/types'

export type Membership = {
  classId: number | null
  className: string | null
  teacher: boolean
  latest?: {
    id: string
    classId: number
    className: string | null
    state: 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED'
    createdAt: string
  } | null
}

/** 同时处理 HTTP 成功但业务码失败的历史响应。 */
export async function dataOf<T>(request: Promise<Result<T>>): Promise<T> {
  const response = await request
  if (response.code !== 200) throw Object.assign(new Error(response.message || '操作失败'), { code: response.code })
  return response.data
}
export const membership = () => dataOf(get<Membership>('/membership'))
export const applyClass = (className: string) => dataOf(post<void>('/membership/applications', { className }))
export const cancelClass = (id: string) => dataOf(del<void>('/membership/applications/' + encodeURIComponent(id)))
