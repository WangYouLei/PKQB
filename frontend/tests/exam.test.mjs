import assert from 'node:assert/strict'
import test from 'node:test'
import { nextTick } from 'vue'
import { harness, deferred, ok } from './harness.mjs'

const rubric = id => ({ id, title: '试卷' + id, createId: 7, className: '一班', isPrivate: true })
const item = (id, rubricId = 1, type = 'single_choice', answer = 'B') => ({
  id, rubricId, questionText: '第' + id + '题', questionType: type, answer,
  optionsJson: '["A. 红色","蓝色"]', resources: []
})
const snapshot = (questions, version = 0) => ok({ questions, version })

for (const name of ['MyFiles', 'ClassFiles']) {
  test(name + ' 切换试卷时丢弃迟到的数据，加载失败后禁止保存旧题', async t => {
    const old = deferred()
    const saved = []
    const ui = harness(t, {
      apiGetRubricSnapshot: id => id === 1 ? old.promise :
        id === 2 ? snapshot([item(21, 2)]) : { code: 500, message: '加载失败' },
      apiBatchSaveQuestions: (...args) => saved.push(args)
    }).exam(name)
    const pending = ui.handleOpenRubric(rubric(1))
    await ui.handleOpenRubric(rubric(2))
    old.finish(snapshot([item(11)]))
    await pending
    assert.equal(ui.currentRubric.value.id, 2)
    assert.equal(ui.questions.value[0].id, 21)
    await ui.handleOpenRubric(rubric(3))
    assert.equal(ui.questions.value.length, 0)
    assert.equal(ui.hasOptions(undefined), false)
    await ui.saveAllQuestions()
    assert.deepEqual(saved, [])
  })

  test(name + ' 编辑保存带原 ID 和版本号，刷新后使用新增题的数据库 ID', async t => {
    let saved, loads = 0
    const ui = harness(t, {
      apiGetRubricSnapshot: () => ++loads === 1 ?
        snapshot([item(11), item(12, 1, 'calculation'), item(13, 1, 'true_false', '√')], 8) :
        snapshot([item(11), item(14), item(12), item(13)], 9),
      apiBatchSaveQuestions: (...args) => { saved = args; return ok('已保存') }
    }).exam(name)
    await ui.handleOpenRubric(rubric(1))
    const [choice, calc] = ui.questions.value
    ui.updateOption(choice, 1, '改后的选项')
    ui.updateSteps(calc, '第一步\n第二步\n')
    assert.deepEqual(ui.getSteps(calc), ['第一步', '第二步', ''])
    ui.addQuestionAfter(0)
    ui.questions.value[1].questionText = '新增题'
    await nextTick()
    await ui.saveAllQuestions()
    const [id, body, version] = saved
    assert.equal(id, 1)
    assert.equal(version, 8)
    assert.deepEqual(body.map(q => q.id), [11, undefined, 12, 13])
    assert.deepEqual(JSON.parse(body[0].optionsJson), ['A. 红色', '改后的选项'])
    assert.deepEqual(JSON.parse(body[2].calculationStepsJson), ['第一步', '第二步'])
    assert.equal(body[3].answer, '√')
    assert.equal(ui.questions.value[1].id, 14)
    assert.equal(ui.saveAllLoading.value, false)
  })
}

test('AI 结果跟随题目 ID，换卷后丢弃旧题结果并取消请求', async t => {
  const tasks = [deferred(), deferred()]
  const signals = []
  const ui = harness(t, {
    apiGetRubricSnapshot: id => snapshot([item(11, id), item(12, id)]),
    apiSolve: (body, signal) => tasks[signals.push(signal) - 1].promise
  }).exam('MyFiles')
  await ui.handleOpenRubric(rubric(1))
  const first = ui.generateAiAll(1)
  ui.addQuestionAfter(0)
  tasks[0].finish(ok({ answer: 'C', explanation: '', steps: [] }))
  await first
  assert.equal(ui.aiResults[12].answer, 'C')
  ui.useAiAnswer(2)
  assert.equal(ui.questions.value[2].answer, 'C')
  const second = ui.generateAiAll(0)
  await ui.handleOpenRubric(rubric(2))
  assert.equal(signals[1].aborted, true)
  tasks[1].finish(ok({ answer: '错误的卷', explanation: '', steps: [] }))
  await second
  assert.deepEqual(ui.aiResults, {})
})

test('只将试卷导出为 HTML，原件保留文件名和 MIME，私有卷不能默认公开', async t => {
  const calls = []
  const fixture = harness(t, {
    apiGenerateRubricHtml: (...args) => { calls.push(args); return ok({}) },
    apiGetMyFiles: () => ok([])
  })
  const { getFilePresentation } = fixture.load('@/composables/useFileActions')
  assert.deepEqual(getFilePresentation({ fileName: 'lecture.pdf' }),
    { name: 'lecture.pdf', type: 'application/pdf', html: false, preview: true })
  assert.equal(getFilePresentation({ fileName: '笔记.docx' }).preview, false)
  assert.equal(getFilePresentation({ fileName: '试卷', rubricId: 1 }).name, '试卷.html')
  const ui = fixture.exam('MyFiles')
  await ui.handleGenerateHtml(rubric(1))
  assert.deepEqual(calls, [[1, '试卷1.html', true]])
})

test('单选正文有歧义时不判对也不记错，越界和无效多选答案需要自行核对', t => {
  const { matchesOption, resolveOptionKeys } = harness(t).load('@/utils/questionTypes')
  const ambiguous = { questionType: 'single_choice', answer: '蓝色' }
  const options = ['A. 蓝色', 'B. 蓝色']
  for (const key of ['A', 'B']) assert.equal(matchesOption(ambiguous, options, key), false)
  assert.deepEqual(resolveOptionKeys({ ...ambiguous, answer: 'A' }, options), ['A'])
  assert.deepEqual(resolveOptionKeys({ ...ambiguous, answer: 'Z' }, options), [])
  assert.deepEqual(resolveOptionKeys({ questionType: 'multiple_choice', answer: 'BA' }, options), ['A', 'B'])
  assert.deepEqual(resolveOptionKeys({ questionType: 'multiple_choice', answer: 'AC' }, options), [])
})

test('删选项同步重排文字、答案和配图，未保存草稿不替换已发布题面', async t => {
  const question = {
    ...item(11, 1, 'multiple_choice', 'A,D'),
    optionsJson: '["A. 一","B. 二","C. 三","D. 四"]',
    resources: [{ type: 'option_image', label: 'B', url: 'second' }, { type: 'option_image', label: 'D', url: 'fourth' }]
  }
  const ui = harness(t, { apiGetRubricSnapshot: () => snapshot([question], 7) }).exam('MyFiles')
  await ui.handleOpenRubric(rubric(1))
  ui.examMode.value = 'edit'
  const draft = ui.questions.value[0]
  ui.removeOption(draft, 1)
  assert.deepEqual(ui.getOptions(draft), ['一', '三', '四'])
  assert.equal(draft.answer, 'A,C')
  assert.deepEqual(draft.resources.map(r => r.label), ['C'])
  ui.examMode.value = 'review'
  assert.equal(ui.questions.value[0].answer, 'A,D')
  assert.equal(ui.questions.value[0].resources[1].label, 'D')
  ui.examMode.value = 'edit'
  assert.equal(ui.questions.value[0].answer, 'A,C')
  ui.removeOption(draft, 0)
  assert.equal(draft.answer, '')
  assert.equal(draft.resources[0].label, 'B')
})

test('生成解答期间修改选项会中止旧请求，迟到结果不会附加到新题面', async t => {
  const response = deferred()
  let signal
  const ui = harness(t, {
    apiGetRubricSnapshot: () => snapshot([item(77)], 3),
    apiSolve: (_body, captured) => { signal = captured; return response.promise }
  }).exam('MyFiles')
  await ui.handleOpenRubric(rubric(1))
  ui.examMode.value = 'edit'
  const pending = ui.generateAiAll(0)
  ui.updateOption(ui.questions.value[0], 0, '新选项')
  assert.equal(signal.aborted, true)
  response.finish(ok({ answer: 'A', explanation: '旧题面', steps: [] }))
  await pending
  assert.deepEqual(ui.aiResults, {})
})
