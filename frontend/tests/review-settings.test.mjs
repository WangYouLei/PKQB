import assert from 'node:assert/strict'
import test from 'node:test'
import { nextTick } from 'vue'
import { deferred, harness, ok } from './harness.mjs'

const wrong = id => ({
  id, rubricId: id % 2 + 1, questionType: 'true_false', questionText: '判断' + id,
  answer: '√', nextReviewDate: '2026-01-01'
})

test('错题加载更多后跨页按卷分组，删除末页的最后一条能回到完整第一页', async t => {
  let items = Array.from({ length: 25 }, (_, i) => wrong(i + 1))
  const calls = []
  const fixture = harness(t, {
    apiGetWrongQuestions: (page, size) => {
      calls.push([page, size])
      return ok({ total: items.length, list: items.slice((page - 1) * size, page * size) })
    },
    apiGetWrongQuestionStats: () => ok({ totalCount: items.length }),
    apiGetTodayReviewQuestions: () => ok(items),
    apiBatchDeleteWrongQuestions: ids => { items = items.filter(q => !ids.includes(q.id)); return ok(true) },
    apiDeleteWrongQuestion: id => { items = items.filter(q => q.id !== id); return ok(true) }
  })
  const ui = fixture.view('WrongQuestionBook')
  await fixture.mount()
  assert.equal(ui.wrongQuestions.value.length, 20)
  await Promise.all([ui.loadWrongQuestions(true), ui.loadWrongQuestions(true)])
  assert.deepEqual(calls, [[1, 20], [2, 20]])
  assert.equal(ui.wrongQuestions.value[20].id, 21)
  assert.deepEqual(ui.groupedQuestions.value.map(g => g.questions.length), [13, 12])
  ui.selectedIds.value = new Set([22, 23, 24, 25])
  await ui.confirmBatchDelete()
  assert.equal(ui.total.value, 21)
  ui.handleDelete(21)
  await ui.confirmDelete()
  assert.equal(ui.wrongQuestions.value.length, 20)
  assert.equal(ui.reviewQuestions.value.length, 20)
  assert.equal(ui.total.value, 20)
  assert.equal(ui.page.value, 1)
})

test('一次复习提交只推进一题，接口失败不跳题，复习期间不反复加载全部分页', async t => {
  const task = deferred()
  const calls = []
  let lists = 0
  const fixture = harness(t, {
    apiGetWrongQuestions: () => { lists++; return ok({ total: 2, list: [wrong(41), wrong(42)] }) },
    apiGetWrongQuestionStats: () => ok({ totalCount: 2 }),
    apiGetTodayReviewQuestions: () => ok([wrong(41), wrong(42)]),
    apiCheckReview: (_id, answer) => ok({ verdict: answer === 'A' ? 'CORRECT' : 'INCORRECT', details: [] }),
    apiSubmitReviewResult: data => {
      calls.push(data)
      return calls.length === 1 ? task.promise : { code: 500, message: '保存失败' }
    }
  })
  const ui = fixture.view('WrongQuestionBook')
  await fixture.mount()
  ui.activeTab.value = 'review'
  ui.toggleReviewOption('A')
  await ui.revealAnswer()
  assert.equal(ui.isReviewCorrect(), true)
  const first = ui.submitReview(true)
  await ui.submitReview(false)
  assert.deepEqual(calls, [{ wrongQuestionId: 41, correct: true, nextReviewDate: '2026-01-01', answer: 'A' }])
  task.finish(ok('通过'))
  await first
  assert.equal(ui.currentReviewQuestion.value.id, 42)
  assert.equal(ui.reviewRevealed.value, false)
  ui.toggleReviewOption('B')
  await ui.revealAnswer()
  await ui.submitReview(false)
  assert.equal(ui.currentReviewQuestion.value.id, 42)
  assert.equal(ui.reviewCompleted.value, 1)
  assert.equal(ui.reviewRevealed.value, true)
  assert.equal(fixture.notices.at(-1)[0], '保存失败')
  assert.equal(lists, 1)
  ui.activeTab.value = 'all'
  await nextTick()
  assert.equal(lists, 2)
})

test('按实际能力筛选视觉模型，保存与删除独立传递渠道，清空必须另行确认', async t => {
  const calls = []
  const originalConfirm = globalThis.confirm
  const originalAlert = globalThis.alert
  t.after(() => { globalThis.confirm = originalConfirm; globalThis.alert = originalAlert })
  globalThis.alert = () => {}
  let confirmed = true
  globalThis.confirm = () => confirmed
  const fixture = harness(t, {
    apiGetApiKeyStatus: () => ok({
      configuredChannels: ['deepseek', 'openai', 'kimi'],
      channels: [{ value: 'deepseek', vision: false }, { value: 'openai', vision: true }],
      allModels: [], hasOwnApiKey: true
    }),
    apiAddModel: (...args) => { calls.push(['add', ...args]); return ok('成功') },
    apiSaveApiKey: (...args) => { calls.push(['save', ...args]); return ok('成功') },
    apiDeleteApiKey: channel => { calls.push(['remove', channel]); return ok('成功') },
    apiDeleteAllApiKeys: () => { calls.push(['clear']); return ok('成功') }
  })
  const ui = fixture.view('Settings')
  await fixture.mount()
  ui.newModelIsVision.value = true
  ui.newModelName.value = 'vision-model'
  await nextTick()
  assert.deepEqual(ui.addChannels.value.map(c => c.value), ['openai'])
  await ui.handleAddModel()
  ui.keyChannel.value = 'openai'
  ui.handleApiKeyFocus()
  ui.apiKeyInput.value = 'demo'
  await ui.handleSave()
  ui.keyChannel.value = 'deepseek'
  await ui.handleDelete()
  ui.keyChannel.value = 'kimi'
  assert.equal(ui.channelAvailable.value, false)
  ui.handleApiKeyFocus()
  ui.apiKeyInput.value = 'unsupported'
  await ui.handleSave()
  await ui.handleDelete()
  confirmed = false
  await ui.handleDeleteAll()
  assert.deepEqual(calls, [
    ['add', 'vision-model', 2, 'openai'], ['save', 'demo', 'openai'],
    ['remove', 'deepseek'], ['remove', 'kimi']
  ])
  confirmed = true
  await ui.handleDeleteAll()
  assert.deepEqual(calls.at(-1), ['clear'])
})
