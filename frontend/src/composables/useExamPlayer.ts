import { adoptSolution } from '@/api/learning'
import { reactive, ref, watch, onScopeDispose } from 'vue'
import { apiSolve, apiBatchSaveQuestions, apiGetRubricSnapshot } from '@/api'
import type { RubricItem, RubricQuestion } from '@/types'
import { formatAnswer, getTypeLabel, optionSlots, resolveOptionKeys, splitSteps } from '@/utils/questionTypes'
import { questionStrings } from '@/utils/questionJson'
import { optionDisplayText } from '@/utils/questionMath'

export interface ExamPlayerOptions {
  /** 页面自行决定提示方式（弹窗或全局 toast） */
  notify: (title: string, message: string) => void
}

/**
 * 试卷作答 / 背题 / 改题模式的公共逻辑，供 MyFiles.vue 与 ClassFiles.vue 复用
 */
export function useExamPlayer(options: ExamPlayerOptions) {
  const notify = options.notify

  const showRubricDetail = ref(false)
  const currentRubric = ref<RubricItem | null>(null)
  const questions = ref<RubricQuestion[]>([])
  const questionsLoading = ref(false)

  // 练习与判分交由独立练习页，弹窗只负责背题和编辑。
  const examMode = ref<'review' | 'edit'>('review')

  // AI解答加载状态
  const aiLoading = reactive<Record<number, boolean>>({})
  const aiResults = reactive<Record<number, { answer?: string; explanation?: string; steps?: string; receipt?: string | null }>>({})
  const saveAllLoading = ref(false)
  const solving = new Map<number, AbortController>()
  let loaded: { id: number; version: number } | undefined
  // 编辑草稿与已发布的版本分开保留，切换到背题时不展示未保存的改动。
  let published: RubricQuestion[] = []
  let draft: RubricQuestion[] | undefined
  let temporaryId = 0

  function questionKey(q: RubricQuestion) {
    // 快照中的主键为正数，编辑器新增的题目使用唯一负数，保存时移除。
    return q.id!
  }

  // 选项/计算步骤解析缓存：题目加载时一次性解析，渲染时只查表，避免模板里反复 JSON.parse
  // 缓存记录来源字符串，源字段被编辑后自动失效，不会出现陈旧数据
  interface ParsedCache {
    source: string
    value: string[]
  }

  const optionsCache = new WeakMap<RubricQuestion, ParsedCache>()
  const stepsCache = new WeakMap<RubricQuestion, ParsedCache>()

  function readCache(cache: WeakMap<RubricQuestion, ParsedCache>, q: RubricQuestion, source?: string): string[] {
    const key = source || ''
    const cached = cache.get(q)
    if (cached && cached.source === key) return cached.value
    const value = questionStrings(key)
    cache.set(q, { source: key, value })
    return value
  }

  let openSequence = 0

  function discardSession() {
    ++openSequence
    loaded = undefined
    published = []
    draft = undefined
    questions.value = []
    questionsLoading.value = false
    saveAllLoading.value = false
    solving.forEach(controller => controller.abort())
    solving.clear()
    for (const key of Object.keys(aiResults)) delete aiResults[Number(key)]
    for (const key of Object.keys(aiLoading)) delete aiLoading[Number(key)]
  }

  watch(showRubricDetail, open => {
    if (!open) {
      discardSession()
      currentRubric.value = null
    }
  }, { flush: 'sync' })
  function showModeQuestions() {
    if (examMode.value === 'edit') {
      draft ??= published.map(q => ({ ...q, resources: q.resources?.map(image => ({ ...image })) }))
      questions.value = draft
    } else {
      questions.value = published
    }
  }

  watch(examMode, (mode, previous) => {
    if (!loaded || (previous !== 'edit' && mode !== 'edit')) return
    showModeQuestions()
  }, { flush: 'sync' })
  onScopeDispose(discardSession)

  /** 先清空旧卷，再读取同一版本的题目。A、B、A 快速切换时仍只接受最后一次结果。 */
  async function openRubric(rubric: RubricItem, editing = false) {
    discardSession()
    const seq = openSequence
    currentRubric.value = rubric
    showRubricDetail.value = true
    examMode.value = editing ? 'edit' : 'review'
    questionsLoading.value = true
    try {
      const res = await apiGetRubricSnapshot(rubric.id)
      if (seq !== openSequence || currentRubric.value?.id !== rubric.id) return
      if (res.code !== 200 || !res.data || !Array.isArray(res.data.questions)
        || !Number.isSafeInteger(res.data.version)
        || res.data.questions.some(q => !q.id || q.rubricId !== rubric.id)) {
        throw new Error(res.message || '试卷题目或版本不完整')
      }
      published = res.data.questions
      showModeQuestions()
      loaded = { id: rubric.id, version: res.data.version }
      rubric.questionCount = questions.value.length
      return true
    } catch (e) {
      if (seq === openSequence) {
        questions.value = []
        notify('错误', (editing ? '保存已完成，重新读取失败，请重新打开试卷。' : '获取题目失败。') + ((e as Error).message || ''))
      }
    } finally {
      if (seq === openSequence) questionsLoading.value = false
    }
    return false
  }

  // 判断题目是否有选项
  // 展示默认选项时不回写题目，避免只修改解析就改变判断题答案或原有 JSON。
  function getOptions(q: RubricQuestion): string[] {
    if (!q || !needsOptions(q.questionType)) return []
    if (q.questionType === 'true_false') return ['正确', '错误']
    return optionSlots(readCache(optionsCache, q, q.optionsJson), q.resources)
  }

  function hasOptions(q: RubricQuestion): boolean {
    return getOptions(q).length > 0
  }

  function needsOptions(questionType: string): boolean {
    return questionType === 'single_choice' || questionType === 'multiple_choice' || questionType === 'true_false'
  }

  // 改题模式下展示用的选项；返回副本，供模板只读渲染
  function getOptionsForEdit(q: RubricQuestion): string[] {
    if (q.questionType === 'true_false') {
      return ['正确', '错误']
    }
    const opts = getOptions(q)
    return opts.length > 0 ? opts.slice() : ['', '', '', '']
  }

  /**
   * 改题模式下修改某个选项的内容
   * 原来模板用 v-model 绑定 getOptionsForEdit(q)[oi]，写进的是临时数组，
   * 内容永远回不到 optionsJson；这里统一以 optionsJson 为唯一数据源写回
   */
  function updateOption(q: RubricQuestion, index: number, value: string) {
    const options = getOptionsForEdit(q)
    while (options.length <= index) {
      options.push('')
    }
    options[index] = value
    invalidateSolution(q)
    q.optionsJson = JSON.stringify(options)
  }

  function addOption(q: RubricQuestion) {
    const options = getOptionsForEdit(q)
    if (options.length >= 26 || q.questionType === 'true_false') return
    options.push('')
    q.optionsJson = JSON.stringify(options)
    invalidateSolution(q)
  }

  /** 删除选项时同步移动图片标签和答案。标准答案被删后要求重新确认，避免误判。 */
  function removeOption(q: RubricQuestion, index: number) {
    const options = getOptionsForEdit(q)
    if (options.length <= 2 || index < 0 || index >= options.length || q.questionType === 'true_false') return
    const keys = resolveOptionKeys(q, options)
    const removed = String.fromCharCode(65 + index)
    const move = (key: string) => key > removed ? String.fromCharCode(key.charCodeAt(0) - 1) : key
    if (keys.includes(removed)) {
      q.answer = ''
      notify('提示', '已删除正确选项，请重新确认答案')
    } else if (keys.length && (q.questionType === 'multiple_choice' || /^[a-z]$/i.test(q.answer.trim()))) {
      q.answer = keys.map(move).join(',')
    }
    q.resources = q.resources?.filter(image => image.type !== 'option_image' || image.label !== removed)
      .map(image => image.type === 'option_image' && image.label && /^[A-Z]$/.test(image.label)
        ? { ...image, label: move(image.label) } : image)
    const bodies = options.map((text, position) => optionDisplayText(text, position))
    bodies.splice(index, 1)
    q.optionsJson = JSON.stringify(bodies)
    invalidateSolution(q)
  }

  /** 原题或选项发生变化后，旧请求和旧建议都不能套用到新题上。 */
  function invalidateSolution(q: RubricQuestion) {
    const key = questionKey(q)
    solving.get(key)?.abort()
    solving.delete(key)
    delete aiLoading[key]
    delete aiResults[key]
  }

  // 计算步骤（解析结果缓存，渲染时查表）
  function getSteps(q: RubricQuestion): string[] {
    const source = q.calculationStepsJson
    if (source && !source.trimStart().startsWith('[')) return source.split(/\r?\n/)
    return readCache(stepsCache, q, source)
  }

  function updateSteps(q: RubricQuestion, text: string) {
    // 输入阶段保留空行和行末空白，避免键入回车后光标被重置。
    q.calculationStepsJson = JSON.stringify(text.split(/\r?\n/))
  }

  async function generateAiAll(idx: number) {
    const q = questions.value[idx]
    if (!q || saveAllLoading.value) return
    const key = questionKey(q)
    if (solving.has(key)) return
    const prompt = { questionText: q.questionText, questionType: q.questionType, options: getOptions(q), useKnowledge: false }
    const controller = new AbortController()
    solving.set(key, controller)
    aiLoading[key] = true
    try {
      const res = await apiSolve(prompt, controller.signal)
      if (controller.signal.aborted || !questions.value.includes(q)
        || q.questionText !== prompt.questionText || q.questionType !== prompt.questionType
        || JSON.stringify(getOptions(q)) !== JSON.stringify(prompt.options)) return
      if (res.code !== 200) throw new Error(res.message || 'AI解答失败')
      const data = res.data
      if (data.status && data.status !== 'SUGGESTION') {
        delete aiResults[key]
        throw new Error(data.checks?.join('；') || '解答存在疑点，请对照原题人工核验')
      }
      aiResults[key] = {
        receipt: data.receipt,
        answer: data.answer || '',
        explanation: data.explanation || '',
        steps: data.steps.join('\n')
      }
      notify('成功', 'AI解答完成，请查看下方生成结果')
    } catch (e) {
      if (!controller.signal.aborted) notify('错误', (e as Error).message || 'AI解答失败')
    } finally {
      if (solving.get(key) === controller) {
        solving.delete(key)
        delete aiLoading[key]
      }
    }
  }

  /** 同一份解答可分步采用，整份只记一次，不因反馈故障打断编辑。 */
  function adopted(q: RubricQuestion) {
    const result = aiResults[questionKey(q)]
    if (!result?.receipt) return
    void adoptSolution(result.receipt).catch(() => { /* 编辑内容独立保存。 */ })
    result.receipt = undefined
  }

  function useAiAnswer(idx: number) {
    const q = questions.value[idx]
    const value = aiResults[questionKey(q)]?.answer
    if (value) {
      q.answer = formatAnswer({ questionType: q.questionType, answer: value })
      adopted(q)
    }
  }

  function useAiExplanation(idx: number) {
    const q = questions.value[idx]
    const value = aiResults[questionKey(q)]?.explanation
    if (value) {
      q.explanation = value
      adopted(q)
    }
  }

  function useAiSteps(idx: number) {
    const q = questions.value[idx]
    const value = aiResults[questionKey(q)]?.steps
    if (value) {
      q.calculationStepsJson = JSON.stringify(splitSteps(value))
      adopted(q)
    }
  }

  function clearAiAnswer(idx: number) {
    const result = aiResults[questionKey(questions.value[idx])]
    if (result) result.answer = ''
  }

  function clearAiExplanation(idx: number) {
    const result = aiResults[questionKey(questions.value[idx])]
    if (result) result.explanation = ''
  }

  function clearAiSteps(idx: number) {
    const result = aiResults[questionKey(questions.value[idx])]
    if (result) result.steps = ''
  }

  function addQuestionAfter(idx: number) {
    const newQuestion: RubricQuestion = {
      id: --temporaryId,
      rubricId: currentRubric.value?.id || 0,
      questionType: 'single_choice',
      questionText: '',
      optionsJson: '[]',
      answer: '',
      explanation: '',
      calculationStepsJson: '',
      orderIndex: idx + 2
    }
    questions.value.splice(idx + 1, 0, newQuestion)
  }

  function deleteQuestion(idx: number) {
    if (questions.value.length <= 1) {
      notify('提示', '试卷至少保留一道题目')
      return
    }
    if (confirm('确定要删除这道题目吗？')) {
      const key = questionKey(questions.value[idx])
      solving.get(key)?.abort()
      delete aiResults[key]
      questions.value.splice(idx, 1)
    }
  }

  async function saveAllQuestions() {
    const rubric = currentRubric.value
    if (!rubric || !loaded || loaded.id !== rubric.id || questionsLoading.value || saveAllLoading.value) return
    if (!questions.value.length || questions.value.some(q => q.rubricId !== rubric.id)) {
      notify('错误', '题目与试卷不匹配，请重新打开')
      return
    }
    const seq = openSequence
    saveAllLoading.value = true
    try {
      const questionsData = questions.value.map((q, idx) => ({
        id: q.id && q.id > 0 ? q.id : undefined,
        rubricId: rubric.id,
        questionType: q.questionType,
        questionText: q.questionText,
        optionsJson: needsOptions(q.questionType) ? q.optionsJson : undefined,
        answer: q.answer,
        explanation: q.explanation,
        calculationStepsJson: q.calculationStepsJson ? JSON.stringify(getSteps(q).filter(step => step.trim())) : undefined,
        resources: q.resources,
        orderIndex: idx + 1
      }))
      const res = await apiBatchSaveQuestions(rubric.id, questionsData, loaded.version)
      if (seq !== openSequence) return
      if (res.code !== 200) throw new Error(res.message || '保存失败')
      // 以数据库生成的主键和持久图片地址为准，不允许继续使用临时编号作答。
      if (await openRubric(rubric, true)) notify('成功', '保存成功')
    } catch (e) {
      if (seq === openSequence) notify('错误', (e as Error).message || '保存失败')
    } finally {
      if (seq === openSequence) saveAllLoading.value = false
    }
  }

  return {
    // 状态
    showRubricDetail,
    currentRubric,
    questions,
    questionsLoading,
    examMode,
    aiLoading,
    aiResults,
    saveAllLoading,
    // 试卷打开
    openRubric,
    // 题目解析/选项
    hasOptions,
    needsOptions,
    getOptions,
    getOptionsForEdit,
    updateOption,
    invalidateSolution,
    getSteps,
    updateSteps,
    questionKey,
    addOption,
    removeOption,
    // 作答
    formatAnswer,
    getTypeLabel,
    // AI 解答与改题
    generateAiAll,
    useAiAnswer,
    useAiExplanation,
    useAiSteps,
    clearAiAnswer,
    clearAiExplanation,
    clearAiSteps,
    addQuestionAfter,
    deleteQuestion,
    saveAllQuestions
  }
}
