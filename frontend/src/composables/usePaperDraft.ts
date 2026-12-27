import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { errorText } from '@/api/learning'
import { getDraft, saveDraft, keepSource, type Detail, type Draft } from '@/api/drafts'
import { checkQuestions, cleanQuestion, editable } from '@/utils/proofreading'
import type { QuestionItem } from '@/types'
import { proofTime } from '@/utils/proofTime'

/** 将校对内容与上传文件、临时任务分开管理。换文件不会改变已打开校对稿的来源。 */
export function usePaperDraft() {
  const timing = proofTime()
  const questions = ref<QuestionItem[]>([])
  const originals = ref<QuestionItem[]>([])
  const draft = ref<Draft>()
  const source = shallowRef<File>()
  const sourceName = ref('')
  const title = ref('')
  const retain = ref(false)
  const busy = ref(false)
  const error = ref('')
  const saved = ref('')
  const changed = ref(false)
  const comparing = ref<number>()
  const onlyIssues = ref(false)
  const issues = computed(() => checkQuestions(questions.value))
  const flagged = computed(() => issues.value.filter(row => row.length > 0).length)
  const unconfirmed = computed(() => questions.value.filter(q => !q.answer?.trim() || !q.origin?.confirmed).length)
  let generation = 0
  let loadingId = ''
  let edits = 0
  /** 解析或图片上传等待期间如果另开了稿件，旧结果只能留在任务列表。 */
  function checkpoint() {
    const current = generation
    const input = edits
    return {
      current: () => current === generation,
      edited: () => input !== edits
    }
  }
  watch([questions, title], () => {
    edits++
    saved.value = ''
    changed.value = !!questions.value.length
  }, { deep: true, flush: 'sync' })
  onScopeDispose(() => { generation++ })

  function reset() {
    timing.reset()
    generation++
    loadingId = ''
    draft.value = source.value = comparing.value = undefined
    sourceName.value = title.value = error.value = saved.value = ''
    retain.value = onlyIssues.value = busy.value = false
    questions.value = []
    originals.value = []
    changed.value = false
  }
  function begin(items: QuestionItem[], name = '', file?: File) {
    reset()
    source.value = file
    sourceName.value = file?.name ?? name
    title.value = sourceName.value.replace(/\.[^.]+$/, '').slice(0, 200) || '待校对试卷'
    const base = items.map(editable)
    const current = base.map(editable)
    for (const q of current) if (q.origin) q.origin.confirmed = false
    originals.value = base
    questions.value = current
    timing.active()
  }
  function restore(details: Detail) {
    timing.reset(details.proofSeconds ?? 0)
    timing.active()
    draft.value = details.draft
    sourceName.value = details.draft.sourceName
    title.value = details.draft.title
    originals.value = details.items.map((pair, i) => editable(pair.original, i))
    questions.value = details.items.map((pair, i) => editable(pair.current, i))
    changed.value = false
  }
  async function open(id: string, reload = false) {
    if (!id || loadingId === id || (busy.value && !loadingId)) return
    if (draft.value?.id === id && (!reload || changed.value)) return
    if (changed.value && !window.confirm('有尚未保存的校对修改。放弃这些修改并打开另一份草稿吗？')) return
    // 重新进入已保存的稿件时先移除缓存，防止删除或失效后仍能显示旧原件。
    if (!changed.value) reset()
    const seq = ++generation
    loadingId = id
    error.value = saved.value = ''
    busy.value = true
    try {
      const details = await getDraft(id)
      if (seq !== generation) return
      source.value = comparing.value = undefined
      onlyIssues.value = retain.value = false
      restore(details)
    } catch (e) { if (seq === generation) error.value = errorText(e) }
    finally {
      if (seq === generation) { busy.value = false; loadingId = '' }
    }
  }
  async function save(asNew = false) {
    if (busy.value || !questions.value.length || !title.value.trim()) return
    const seq = ++generation
    busy.value = true
    saved.value = error.value = ''
    const keep = retain.value && source.value && !draft.value?.expiresAt ? source.value : undefined
    try {
      const details = await saveDraft({
        id: asNew ? undefined : draft.value?.id, revision: asNew ? 0 : draft.value?.revision ?? 0,
        title: title.value.trim(), sourceName: sourceName.value, proofSeconds: timing.seconds(),
        items: questions.value.map((q, i) => ({ original: cleanQuestion(originals.value[i]), current: cleanQuestion(q) }))
      })
      if (seq !== generation) return
      restore(details)
      saved.value = '私人草稿已保存，可在资料库继续校对。'
      if (keep) {
        const retained = await keepSource(details.draft, keep)
        if (seq !== generation) return
        draft.value = retained
        retain.value = false
        saved.value = '草稿和原件已保存。'
      }
    } catch (e) {
      if (seq === generation) error.value = errorText(e)
    } finally { if (seq === generation) busy.value = false }
  }
  function revert(i: number) {
    if (busy.value || !window.confirm('恢复首次识别的文字、答案和题图？这道题的校对修改将被替换。')) return
    questions.value[i] = editable(originals.value[i], i)
    if (questions.value[i].origin) questions.value[i].origin!.confirmed = false
  }
  function replace(i: number, candidate: QuestionItem) {
    if (busy.value || !questions.value[i]) return
    const next = editable(candidate, i)
    next.origin = { ...next.origin, originalAnswer: originals.value[i].origin?.originalAnswer ?? originals.value[i].answer, confirmed: false }
    next.topic = questions.value[i].topic
    questions.value[i] = next
    comparing.value = undefined
  }
  function confirmClear() {
    if (!window.confirm('请确认你已逐题核对。仅确认有答案且未检测到异常的题目，其他题目保持原状。')) return
    const warnings = issues.value
    // 一次替换数组。逐题写入会让同步深度监听对整卷重复遍历。
    questions.value = questions.value.map((q, i) => {
      if (!q.origin || q.origin.confirmed || !q.answer?.trim() || warnings[i].length) return q
      return { ...q, origin: { ...q.origin, confirmed: true } }
    })
  }
  return { questions, originals, draft, timing, source, sourceName, title, retain, busy, error, saved, changed, onlyIssues,
    comparing, issues, flagged, unconfirmed, checkpoint, reset, begin, open, save, revert, replace, confirmClear }
}
