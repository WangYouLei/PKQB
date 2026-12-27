import { onMounted, onScopeDispose, ref } from 'vue'
import {
  apiAddDocumentsFile, apiAddRubricFile, apiGetKbUploadTask, apiGetRubricParseTask, apiRecentUploads
} from '@/api'
import type { RecentUpload, RubricParseTaskStatus, UploadKind } from '@/api'

type Input = { file: File; modelType?: number } | { taskId: string }

/** 两个上传场景共用的提交、进度轮询和恢复流程。切换页面时唤醒等待者并丢弃迟到的响应。 */
export function useUploadTask(kind: UploadKind, loadRecent = true) {
  const recent = ref<RecentUpload[]>([])
  const recentError = ref('')
  const refreshing = ref(false)
  const busy = ref(false)
  const progress = ref('')
  const requests = new WeakMap<File, Map<number, string>>()
  let disposed = false
  let sequence = 0
  let wake: (() => void) | undefined

  async function refresh() {
    if (disposed) return
    const seq = ++sequence
    refreshing.value = true
    try {
      const result = await apiRecentUploads(kind)
      if (seq !== sequence) return
      if (result.code !== 200) throw new Error(result.message)
      recent.value = result.data || []
      recentError.value = ''
    } catch {
      if (seq === sequence) recentError.value = '暂时无法获取近期任务，可稍后刷新。'
    } finally {
      if (seq === sequence) refreshing.value = false
    }
  }

  function wait() {
    return new Promise<void>(resolve => {
      const timer = setTimeout(finish, 2500)
      function finish() {
        clearTimeout(timer)
        wake = undefined
        resolve()
      }
      wake = finish
    })
  }

  // 上传回执丢失时，相同 File 和解析方式重试复用请求号。已确认终态后允许主动重新解析。
  async function submit(file: File, modelType?: number, retryUnaccepted = true): Promise<string> {
    const mode = modelType ?? 0
    const ids = requests.get(file) || new Map<number, string>()
    const id = ids.get(mode) || globalThis.crypto?.randomUUID?.()
      || Date.now().toString(36) + '-' + Math.random().toString(36).slice(2)
    ids.set(mode, id)
    requests.set(file, ids)
    const res = kind === 'PAPER' ? await apiAddRubricFile(file, modelType, id) : await apiAddDocumentsFile(file, id)
    if (res.code === 404) ids.delete(mode)
    // 服务端确认该请求从未开始执行。只对未进入执行阶段的失败接收换号一次。
    if (res.code === 410 && retryUnaccepted && !disposed) {
      ids.delete(mode)
      return submit(file, modelType, false)
    }
    if (res.code !== 200 || !res.data) throw new Error(res.message || '提交失败，请先查看近期任务')
    return res.data
  }

  async function run(input: Input): Promise<RubricParseTaskStatus | null> {
    if (busy.value || disposed) return null
    busy.value = true
    progress.value = 'taskId' in input ? '正在恢复任务…' : '正在提交文件…'
    try {
      const taskId = 'taskId' in input ? input.taskId : await submit(input.file, input.modelType)
      if (disposed) return null
      void refresh()
      let failures = 0
      while (!disposed) {
        let res
        try {
          res = kind === 'PAPER' ? await apiGetRubricParseTask(taskId) : await apiGetKbUploadTask(taskId)
          failures = 0
        } catch {
          if (disposed) return null
          if (++failures >= 5) throw new Error('进度查询暂时中断，请稍后从近期任务继续查看')
          progress.value = '网络中断，正在重试…'
          await wait()
          continue
        }
        if (disposed) return null
        if (res.code !== 200 || !res.data) {
          if (res.code === 404 && 'file' in input) requests.delete(input.file)
          throw new Error(res.message || '查询任务失败，请刷新近期任务')
        }
        const status = res.data
        if (status.status !== 'RUNNING') {
          if ('file' in input) requests.get(input.file)?.delete(input.modelType ?? 0)
          return status
        }
        progress.value = status.message || '正在处理…'
        await wait()
      }
      return null
    } finally {
      busy.value = false
      progress.value = ''
      void refresh()
    }
  }

  if (loadRecent) onMounted(refresh)
  onScopeDispose(() => {
    disposed = true
    sequence++
    wake?.()
  })
  return { recent, recentError, refreshing, busy, progress, refresh, run }
}
