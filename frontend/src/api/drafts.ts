import request, { get, post, del } from './request'
import { dataOf } from './membership'
import type { QuestionItem, Region, Result } from '@/types'

export type Draft = {
  id: string; title: string; revision: number; sourceName: string; updatedAt: string; expiresAt?: string | null
}
export type Pair = { original: QuestionItem; current: QuestionItem }
export type Detail = { draft: Draft; items: Pair[]; proofSeconds?: number | null }
export type Save = { id?: string; title: string; revision: number; sourceName: string; items: Pair[]; proofSeconds?: number }
const base = '/learning/drafts'
const path = (id: string) => base + '/' + encodeURIComponent(id)
export const getDrafts = () => dataOf(get<Draft[]>(base))
export const getDraft = (id: string) => dataOf(get<Detail>(path(id)))
export const saveDraft = (cmd: Save) => dataOf(post<Detail>(base, cmd))
export const deleteDraft = (d: Draft) => dataOf(del<void>(path(d.id), undefined, { revision: d.revision }))
export const deleteSource = (d: Draft) => dataOf(del<void>(path(d.id) + '/source', undefined, { revision: d.revision }))
export const cropPage = (id: string, page: number, region: Region, requestId: string) =>
  dataOf(post<string>(path(id) + '/recognize', { page, region, requestId }))

/** 单独提交明确授权的原件。仅保存草稿时不会传输原件。 */
export async function keepSource(d: Draft, file: File) {
  const body = new FormData()
  body.append('file', file)
  body.append('revision', String(d.revision))
  const result = await request.post<Result<Draft>>(path(d.id) + '/source', body, { timeout: 180000 })
  return dataOf(Promise.resolve(result.data))
}

/** 文件读取失败时只展示明确的业务说明，不把错误页当作下载内容。 */
async function loadBlob(url: string) {
  try { return (await request.get<Blob>(url, { responseType: 'blob', timeout: 90000 })).data }
  catch (e) {
    let reason = ''
    if (e instanceof Blob && e.size < 65536) {
      try { reason = JSON.parse(await e.text()).message } catch { /* 代理错误可能是 HTML。 */ }
    }
    throw new Error(reason || '原件不可用，请检查有效期及网络')
  }
}
export const previewPage = (id: string, page: number) => loadBlob(path(id) + '/pages/' + page)
export async function downloadSource(d: Draft) {
  const file = await loadBlob(path(d.id) + '/source')
  const a = document.createElement('a')
  const url = URL.createObjectURL(file)
  a.href = url
  a.download = d.sourceName || '校对原件'
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
