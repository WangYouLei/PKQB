import test from 'node:test'
import assert from 'node:assert/strict'
import { harness, ok, deferred } from './harness.mjs'

const paper = { taskId: 'test', status: 'SUCCESS', message: '试卷已恢复',
  result: [{ question: '一加一', calculationSteps: ['过程一', '过程二'] }] }

test('刷新可从本人近期任务恢复试卷，恢复不需要再次提交文件', async t => {
  const f = harness(t, {
    apiRecentUploads: kind => { assert.equal(kind, 'PAPER'); return ok([paper]) },
    apiGetRubricParseTask: id => { assert.equal(id, 'test'); return ok(paper) }
  })
  const ui = f.view('RubricUpload')
  await f.mount()
  assert.equal(ui.recent.value[0].taskId, 'test')
  await ui.resumeTask('test')
  assert.equal(ui.questions.value[0].calculationStepsText, '过程一\n过程二')
  assert.equal(ui.parseResult.value.message, '试卷已恢复')
  assert.equal(ui.parsing.value, false)
  const old = globalThis.window
  t.after(() => { globalThis.window = old })
  globalThis.window = { confirm: () => false }
  ui.questions.value[0].question = '已手工修改'
  await ui.resumeTask('test')
  assert.equal(ui.questions.value[0].question, '已手工修改')
})

test('知识库任务查询区分过期、成功和失败，查看旧结果不清空新选中的文件', async t => {
  const f = harness(t, {
    apiRecentUploads: kind => { assert.equal(kind, 'KNOWLEDGE'); return ok([]) },
    apiGetKbUploadTask: id => id === 'old' ? { code: 404, message: '任务已过期' }
      : ok({ taskId: id, status: id, message: id === 'SUCCESS' ? '已收录' : '解析失败' })
  })
  const ui = f.view('KBUpload')
  await f.mount()
  ui.selectedFile.value = { name: '新资料.pdf' }
  await ui.resumeTask('old')
  assert.equal(ui.uploadResult.value.message, '任务已过期')
  await ui.resumeTask('FAILED')
  assert.equal(ui.uploadResult.value.success, false)
  await ui.resumeTask('SUCCESS')
  assert.equal(ui.uploadResult.value.success, true)
  assert.equal(ui.selectedFile.value.name, '新资料.pdf')
})

test('回执丢失复用原请求号，主动重新提交更换标识', async t => {
  const requests = []
  const f = harness(t, {
    apiRecentUploads: () => ok([]),
    apiAddRubricFile: (_, mode, id) => {
      requests.push([mode, id])
      if (requests.length === 1) throw Error('回执丢失')
      return ok('test')
    },
    apiGetRubricParseTask: () => ok(paper)
  })
  const tasks = f.setup(() => f.load('@/composables/useUploadTask').useUploadTask('PAPER'))
  const input = { file: { name: 'a.pdf' }, modelType: 2 }
  await assert.rejects(tasks.run(input), /回执丢失/)
  await tasks.run(input)
  await tasks.run(input)
  assert.deepEqual(requests[0], requests[1])
  assert.notEqual(requests[1][1], requests[2][1])
})

test('离开页面时取消等待，迟到的任务响应不会覆盖页面内容', async t => {
  const late = deferred()
  const f = harness(t, {
    apiRecentUploads: () => ok([]),
    apiGetRubricParseTask: () => late.promise
  })
  const ui = f.view('RubricUpload')
  const pending = ui.resumeTask('test')
  f.dispose()
  late.finish(ok(paper))
  await pending
  assert.equal(ui.questions.value.length, 0)
  assert.equal(ui.parsing.value, false)
})

test('离开页面会唤醒正在等待下一次轮询的任务', { timeout: 1200 }, async t => {
  const f = harness(t, {
    apiRecentUploads: () => ok([]),
    apiGetKbUploadTask: () => ok({ status: 'RUNNING', message: '建立索引中' })
  })
  const ui = f.view('KBUpload')
  const waiting = ui.resumeTask('test')
  await Promise.resolve()
  assert.equal(ui.progress.value, '建立索引中')
  f.dispose()
  await waiting
  assert.equal(ui.uploading.value, false)
})

test('新卷默认私有，过期查询不能覆盖转班后的共享范围', async t => {
  const old = deferred()
  let attempts = 0
  const f = harness(t, {
    apiGetShareClass: () => ++attempts === 1 ? old.promise : ok({ id: 2, className: '二班' })
  })
  const ui = f.view('RubricUpload')
  ui.showUploadForm()
  assert.equal(ui.rubricIsPrivate.value, true)
  ui.showUploadForm()
  await new Promise(resolve => setImmediate(resolve))
  old.finish(ok({ id: 1, className: '一班' }))
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(ui.shareClass.value.id, 2)
  assert.equal(ui.rubricIsPrivate.value, true)
  assert.equal(ui.shareLabel.value, '二班')
})

test('未分班学生仍可创建私有卷，不能误提交公开卷', async t => {
  const f = harness(t, { apiGetShareClass: () => ok(null) })
  const ui = f.view('RubricUpload')
  ui.showUploadForm()
  await new Promise(resolve => setImmediate(resolve))
  ui.rubricTitle.value = '私人笔记'
  assert.equal(ui.rubricIsPrivate.value, true)
  assert.equal(ui.canSubmit.value, true)
  ui.rubricIsPrivate.value = false
  assert.equal(ui.canSubmit.value, false)
})

test('仅在服务端确认接收记录已失效时换号一次，绝不无限重提', async t => {
  const ids = []
  const f = harness(t, {
    apiRecentUploads: () => ok([]),
    apiAddDocumentsFile: (_, id) => {
      ids.push(id)
      return { code: 410, message: '原请求已失效' }
    }
  })
  const tasks = f.setup(() => f.load('@/composables/useUploadTask').useUploadTask('KNOWLEDGE'))
  await assert.rejects(tasks.run({ file: { name: 'a.pdf' } }), /已失效/)
  assert.equal(ids.length, 2)
  assert.notEqual(ids[0], ids[1])
})

test('文档选择和拖放共用类型与大小限制，50 MB 边界保留', t => {
  const { documentError, acceptedDocuments, maxDocumentBytes } = harness(t).load('@/utils/documentUpload')
  for (const type of ['pdf', 'DOC', 'docx', 'XLS', 'xlsx', 'ppt', 'pptx', 'txt', 'md']) {
    assert.ok(acceptedDocuments.split(',').includes('.' + type.toLowerCase()))
    assert.equal(documentError({ name: '学习资料.' + type, size: maxDocumentBytes }), '')
  }
  assert.match(documentError({ name: '资料.pdf', size: 0 }), /为空/)
  assert.match(documentError({ name: '资料.pdf', size: maxDocumentBytes + 1 }), /超过/)
  assert.match(documentError({ name: '资料.pdf.exe', size: 1 }), /格式/)
})
