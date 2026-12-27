import request from './request'
import { dataOf } from './membership'
import type { SolutionReference, SolutionResponse } from './index'
import type { Session } from './learning'
import type { QuestionItem, Result } from '@/types'

/** 题干、作答和参考答案由后端根据身份读取，不接受浏览器拼装的上下文。 */
function ask<T>(view: Session, action: 'explain' | 'variant', signal: AbortSignal, scope?: { useKnowledge: boolean; verify: boolean }) {
  const url = '/practice/sessions/' + encodeURIComponent(view.id) + '/questions/' + view.position + '/' + action
  return dataOf(request.post<Result<T>>(url, scope, { timeout: 150_000, signal }).then(r => r.data))
}
export const explain = (view: Session, useKnowledge: boolean, verify: boolean, signal: AbortSignal) =>
  ask<SolutionResponse>(view, 'explain', signal, { useKnowledge, verify })
export const variant = (view: Session, signal: AbortSignal) => ask<QuestionItem>(view, 'variant', signal)

/** 每次查看原文均重新鉴权。仅允许 PDF 在新窗口预览，其他类型以附件下载。 */
export async function openReference(ref: SolutionReference, signal: AbortSignal) {
  const path = '/files/download/' + ref.fileId + '/versions/' + encodeURIComponent(ref.version)
  let file: Blob
  try {
    file = (await request.get<Blob>(path, { signal, responseType: 'blob', timeout: 90_000 })).data
  } catch (e) {
    let reason = ''
    if (e instanceof Blob && e.size < 65536) {
      try { reason = JSON.parse(await e.text()).message } catch { /* 不展示网关返回的页面。 */ }
    }
    throw new Error(reason || '原件已变更、不可见或暂时无法下载，请重新检索资料')
  }
  if (signal.aborted) return
  const pdf = file.type.split(';')[0] === 'application/pdf'
  const url = URL.createObjectURL(file)
  const link = document.createElement('a')
  link.href = url + (pdf && ref.page ? '#page=' + ref.page : '')
  if (pdf) { link.target = '_blank'; link.rel = 'noopener noreferrer' }
  else link.download = ref.source || '参考资料'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
}
