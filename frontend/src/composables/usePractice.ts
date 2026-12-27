import { submissionId } from '@/utils/submissionId'
import { computed, onScopeDispose, ref } from 'vue'
import {
  archiveSession, assessAttempt, errorText, readSession, startSession, submitAttempt, writeProgress,
  type Attempt, type Session
} from '@/api/learning'

type Local = {
  position: number; revision: number; answer: string; attempt?: Attempt
}
export type Entry = { rubricId: number; sessionId?: string; assignmentId?: string }
type Transport = {
  startSession: typeof startSession; readSession: typeof readSession; writeProgress: typeof writeProgress
  submitAttempt: typeof submitAttempt; assessAttempt: typeof assessAttempt; archiveSession: typeof archiveSession
}
const api = { startSession, readSession, writeProgress, submitAttempt, assessAttempt, archiveSession }

/** 一次请求只使用一份已确认快照。临时编辑只在当前账号、标签页和练习内恢复。 */
export function usePractice(user: number, client: Transport = api) {
  const view = ref<Session>()
  const answer = ref('')
  const error = ref('')
  const loading = ref(false)
  const writing = ref(false)
  const moving = ref(false)
  const localOnly = ref(false)
  const pending = ref<Local>()
  const conflict = ref(false)
  const compared = ref(false)
  let sequence = 0
  let timer: ReturnType<typeof setTimeout> | undefined
  let saving: Promise<boolean> | undefined
  // 浏览器禁用存储或配额用尽时，在同一页面重新读取进度不能丢掉输入。
  let volatileDraft: { session: string; data: Local } | undefined
  const busy = computed(() => loading.value || writing.value || moving.value)
  const locked = computed(() => !!view.value?.grade || view.value?.state !== 'ACTIVE' || view.value?.readOnly ||
    moving.value || conflict.value || loading.value || !!pending.value?.attempt)
  const message = computed(() => {
    if (localOnly.value) return '本地存储不可用，请保持此页打开'
    if (conflict.value) return '进度有变化'
    if (busy.value) return '同步中…'
    if (pending.value) return '待同步'
    if (view.value?.readOnly || view.value?.state === 'ARCHIVED') return '只读回顾'
    return '已同步'
  })

  function key(s: Session) { return 'pkqb:practice:' + user + ':' + s.id }
  function persist(s: Session, local?: Local) {
    pending.value = local
    volatileDraft = local ? { session: s.id, data: local } : undefined
    try {
      if (local) sessionStorage.setItem(key(s), JSON.stringify(local))
      else sessionStorage.removeItem(key(s))
      localOnly.value = false
    } catch { localOnly.value = !!local }
  }
  function restore(s: Session): Local | undefined {
    if (volatileDraft?.session === s.id) return volatileDraft.data
    try {
      const local: Local | null = JSON.parse(sessionStorage.getItem(key(s)) || 'null')
      if (!local || !Number.isInteger(local.revision) || !Number.isInteger(local.position) ||
          typeof local.answer !== 'string' || local.answer.length > 2000) return
      const request = local.attempt
      if (request && (request.position !== local.position || request.revision !== local.revision ||
          typeof request.attemptId !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(request.attemptId) ||
          typeof request.skipped !== 'boolean' || request.answer !== (request.skipped ? '' : local.answer))) return
      return local
    } catch { return }
  }
  function accept(s: Session) {
    view.value = s
    answer.value = s.answer ?? ''
    error.value = ''
    compared.value = conflict.value = false
    persist(s)
  }
  function fail(e: unknown) {
    const code = Number((e as { code?: number })?.code)
    if (code === 403 || code === 404) {
      // 撤权后立即移除当前题面和资料，未交的原始输入仅保留给本人。
      view.value = undefined
      conflict.value = true
      compared.value = false
    } else if (code === 409) {
      conflict.value = true
      compared.value = false
    }
    error.value = errorText(e, '同步失败，输入已保留')
    return false
  }

  async function open(entry: Entry) {
    const seq = ++sequence
    const refresh = !!entry.sessionId && entry.sessionId === (view.value?.id ?? volatileDraft?.session)
    clearTimeout(timer)
    loading.value = true
    saving = undefined
    if (!refresh) {
      view.value = pending.value = volatileDraft = undefined
      answer.value = ''
      compared.value = conflict.value = localOnly.value = false
    }
    moving.value = writing.value = false
    error.value = ''
    try {
      if (!user || !Number.isSafeInteger(entry.rubricId) || entry.rubricId < 1) throw new Error('练习链接无效')
      const s = entry.sessionId ? await client.readSession(entry.sessionId) :
        await client.startSession(entry.rubricId, entry.assignmentId)
      if (seq !== sequence) return
      if (s.rubricId !== entry.rubricId || (entry.sessionId && entry.sessionId !== s.id) ||
          (entry.assignmentId && entry.assignmentId !== s.assignmentId)) {
        throw new Error('练习与试卷不匹配，请从今日学习重新进入')
      }
      const local = restore(s)
      view.value = s
      answer.value = s.answer ?? ''
      compared.value = conflict.value = false
      if (!local) { pending.value = undefined; localOnly.value = false; return }
      const confirmed = local.attempt
        ? s.marks.some(m => m.position === local.position && m.attemptId === local.attempt!.attemptId)
        : s.position === local.position && local.answer === answer.value
      if (confirmed) {
        persist(s)
      } else if (!s.readOnly && s.state === 'ACTIVE' && s.position === local.position && s.revision === local.revision && !s.grade) {
        pending.value = local
        answer.value = local.answer
        if (local.attempt) error.value = '上次提交尚未收到确认，请重试。'
        else schedule()
      } else {
        pending.value = local
        compared.value = conflict.value = true
        error.value = '另一窗口已更改进度。请核对这份未同步输入，再决定使用哪一份。'
      }
    } catch (e) {
      if (seq === sequence) {
        if (refresh) fail(e)
        else error.value = errorText(e, '无法打开练习，请重试')
      }
    } finally { if (seq === sequence) loading.value = false }
  }

  function schedule() {
    clearTimeout(timer)
    timer = setTimeout(() => { void flush() }, 700)
  }
  function change(text: string) {
    const s = view.value
    if (!s || locked.value) return
    answer.value = text
    error.value = ''
    persist(s, { position: s.position, revision: s.revision, answer: text })
    schedule()
  }

  /** 慢请求期间可以继续输入。回包只推进版本，不能抹掉其后输入的字符。 */
  function flush(): Promise<boolean> {
    clearTimeout(timer)
    if (saving) return saving
    const s = view.value
    if (!s || conflict.value || pending.value?.attempt) return Promise.resolve(false)
    if (!pending.value) return Promise.resolve(true)
    const seq = sequence
    const sent = answer.value
    writing.value = true
    saving = client.writeProgress(s.id, {
      revision: s.revision, position: s.position, target: s.position, answer: sent, hintLevel: s.hintLevel
    }).then(fresh => {
      if (seq !== sequence) return false
      if (sent === answer.value) accept(fresh)
      else {
        view.value = fresh
        persist(fresh, { position: fresh.position, revision: fresh.revision, answer: answer.value })
        schedule()
      }
      return true
    }).catch(e => seq === sequence ? fail(e) : false).finally(() => {
      if (seq === sequence) { writing.value = false; saving = undefined }
    })
    return saving
  }

  /** 切题、提示和交卷串行执行，绝不使用发出保存请求之前的版本号提交。 */
  async function commit(action: (s: Session) => Promise<Session>) {
    if (!view.value || moving.value || loading.value || conflict.value) return false
    const seq = sequence
    moving.value = true
    clearTimeout(timer)
    try {
      if (saving && !await saving) return false
      if (seq !== sequence) return false
      clearTimeout(timer)
      const next = await action(view.value)
      if (seq !== sequence) return false
      accept(next)
      return true
    } catch (e) { return seq === sequence ? fail(e) : false }
    finally { if (seq === sequence) moving.value = false }
  }

  function go(target: number, hintLevel?: number) {
    if (pending.value?.attempt) return
    return commit(s => s.state !== 'ACTIVE' || s.readOnly ? client.readSession(s.id, target) :
      client.writeProgress(s.id, {
        revision: s.revision, position: s.position, target, answer: answer.value, hintLevel: hintLevel ?? s.hintLevel
      }))
  }
  function submit(skipped = false) {
    if (locked.value || (!skipped && !answer.value.trim())) return
    return commit(s => {
      const attempt: Attempt = {
        revision: s.revision, position: s.position, answer: skipped ? '' : answer.value, skipped,
        attemptId: submissionId()
      }
      persist(s, { position: s.position, revision: s.revision, answer: answer.value, attempt })
      return client.submitAttempt(s.id, attempt)
    })
  }
  function retry() {
    if (conflict.value) return
    const attempt = pending.value?.attempt
    if (attempt) return commit(s => client.submitAttempt(s.id, attempt))
    if (pending.value) return flush()
    if (view.value) return sync()
  }
  function assess(correct: boolean) {
    return commit(s => client.assessAttempt(s.id, s.position, correct))
  }
  async function sync() {
    const s = view.value
    if (s && !busy.value) await open({ rubricId: s.rubricId, sessionId: s.id })
  }
  function resolve(keepLocal: boolean) {
    const s = view.value
    const local = pending.value
    if (!s || !compared.value || !local || busy.value) return
    if (keepLocal && (s.readOnly || s.grade || s.state !== 'ACTIVE' || s.position !== local.position)) return
    accept(s)
    if (keepLocal) change(local.answer)
  }
  function restart() {
    if (pending.value || !view.value || view.value.assignmentId) return
    return commit(async s => {
      if (s.state === 'ACTIVE') await client.archiveSession(s)
      return client.startSession(s.rubricId)
    })
  }
  async function beforeLeave() {
    if (moving.value) return false
    if (pending.value && !conflict.value && !pending.value.attempt) {
      if (saving) await saving
      if (pending.value && !error.value) await flush()
    }
    return !pending.value || window.confirm(localOnly.value ?
      '本地暂时无法保存，离开会丢失当前输入。确定离开吗？' :
      '还有未同步的输入，离开后可在本标签页重新打开练习恢复。确定离开吗？')
  }
  onScopeDispose(() => { ++sequence; clearTimeout(timer) })
  return { view, answer, error, loading, writing, moving, busy, pending, conflict, compared, locked, message,
    open, change, flush, go, submit, retry, assess, sync, resolve, restart, beforeLeave }
}
