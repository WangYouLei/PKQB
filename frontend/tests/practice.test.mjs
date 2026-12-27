import assert from 'node:assert/strict'
import test from 'node:test'
import { harness, deferred } from './harness.mjs'

function setup(t, overrides = {}) {
  const cache = new Map()
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'sessionStorage')
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: {
    getItem: k => cache.get(k) ?? null, setItem: (k, v) => cache.set(k, v), removeItem: k => cache.delete(k)
  } })
  t.after(() => {
    if (previous) Object.defineProperty(globalThis, 'sessionStorage', previous)
    else delete globalThis.sessionStorage
  })
  const h = harness(t)
  const { usePractice } = h.load('@/composables/usePractice')
  const first = { id: 'session', rubricId: 3, revision: 7, paperVersion: 5, total: 2, position: 1,
    answer: '', hintLevel: 0, state: 'ACTIVE', prompt: { questionType: 'fill_in_the_blanks' }, marks: [], assignmentId: '' }
  const client = {
    startSession: async () => first, readSession: async () => first,
    writeProgress: async (id, p) => ({ ...first, ...p, position: p.target, revision: p.revision + 1 }),
    ...overrides
  }
  return { cache, first, client, page: (user = 7) => h.setup(() => usePractice(user, client)) }
}
const entry = { rubricId: 3 }

test('输入保留原样，重复提交只发一次，未确认的提交重试复用编号', async t => {
  const requests = []
  const response = deferred()
  const { page, first, cache } = setup(t, { submitAttempt: async (id, body) => {
    requests.push({ ...body })
    if (requests.length === 1) return response.promise
    return { ...first, ...body, grade: { verdict: 'PENDING', reason: '无标准答案' } }
  } })
  const ui = page()
  await ui.open(entry)
  ui.change('x < 2')
  const sent = ui.submit()
  await ui.submit()
  assert.equal(requests.length, 1)
  response.fail({ code: 503, message: '网络错误' })
  await sent
  assert.equal(ui.answer.value, 'x < 2')
  assert.equal(ui.message.value, '待同步')
  assert.equal(cache.size, 1)
  ui.change('改写')
  assert.equal(ui.answer.value, 'x < 2')
  const restored = page()
  await restored.open(entry)
  assert.ok(restored.pending.value.attempt)
  await restored.retry()
  assert.ok(requests[0].attemptId)
  assert.deepEqual(requests[0], requests[1])
  assert.equal(requests[0].answer, 'x < 2')
  assert.equal(requests[0].revision, 7)
  assert.equal(restored.view.value.grade.verdict, 'PENDING')
  assert.equal(restored.pending.value, undefined)
  assert.equal(cache.size, 0)
})

test('连续点切题按钮只走一步，切换练习后到达的旧响应被丢弃', async t => {
  const request = deferred()
  const calls = []
  const { page, first, client } = setup(t, { writeProgress: (id, data) => { calls.push(data); return request.promise } })
  const ui = page()
  await ui.open(entry)
  ui.change('B')
  const moving = ui.go(2)
  await ui.go(2)
  assert.equal(calls.length, 1)
  assert.deepEqual(calls[0], { revision: 7, position: 1, target: 2, answer: 'B', hintLevel: 0 })
  client.startSession = async () => ({ ...first, rubricId: 4, id: 'other' })
  await ui.open({ rubricId: 4 })
  request.finish({ ...first, position: 2, revision: 8 })
  await moving
  assert.equal(ui.view.value.id, 'other')
  assert.equal(ui.view.value.position, 1)
  assert.equal(ui.answer.value, '')
})

test('并发更新保留本地输入，先取新版本，再经用户确认才能改写', async t => {
  const { page, client, cache, first } = setup(t)
  const ui = page()
  await ui.open(entry)
  const saved = client.writeProgress
  client.writeProgress = async () => { throw { code: 409, message: '另一窗口已修改' } }
  ui.change('我的推导')
  await ui.flush()
  assert.equal(ui.conflict.value, true)
  assert.equal(ui.answer.value, '我的推导')
  assert.equal(ui.retry(), undefined)
  ui.resolve(true)
  assert.equal(ui.conflict.value, true)
  client.readSession = async () => ({ ...first, revision: 8, answer: '手机上的答案' })
  await ui.sync()
  assert.equal(ui.answer.value, '手机上的答案')
  assert.equal(ui.pending.value.answer, '我的推导')
  assert.equal(cache.size, 1)
  ui.resolve(true)
  assert.equal(ui.answer.value, '我的推导')
  assert.equal(ui.pending.value.revision, 8)
  client.writeProgress = saved
  await ui.flush()
  assert.equal(ui.view.value.revision, 9)
  assert.equal(cache.size, 0)
})

test('草稿只在当前账号和练习恢复，不能把第一题答案写入另一题', async t => {
  const { page, client, first } = setup(t)
  const ui = page()
  await ui.open(entry)
  ui.change('原始输入')
  const other = page(8)
  await other.open(entry)
  assert.equal(other.answer.value, '')
  client.readSession = async () => ({ ...first, revision: 8, position: 2, answer: '第二题' })
  await ui.sync()
  assert.equal(ui.conflict.value, true)
  ui.resolve(true)
  assert.equal(ui.conflict.value, true)
  assert.equal(ui.answer.value, '第二题')
  ui.resolve(false)
  assert.equal(ui.pending.value, undefined)
  assert.equal(ui.answer.value, '第二题')
})

test('保存过程中继续输入并交卷，等旧请求完成并使用新的进度版本', async t => {
  const firstWrite = deferred()
  const sent = []
  const { page, first } = setup(t, {
    writeProgress: () => firstWrite.promise,
    submitAttempt: async (id, input) => { sent.push(input); return { ...first, answer: input.answer, revision: 9, grade: { verdict: 'CORRECT' } } }
  })
  const ui = page()
  await ui.open(entry)
  ui.change('1')
  const save = ui.flush()
  ui.change('1/2')
  const submit = ui.submit()
  assert.equal(sent.length, 0)
  firstWrite.finish({ ...first, revision: 8, answer: '1' })
  await Promise.all([save, submit])
  assert.equal(sent[0].answer, '1/2')
  assert.equal(sent[0].revision, 8)
  assert.equal(ui.answer.value, '1/2')
  assert.equal(ui.pending.value, undefined)
  assert.equal(ui.locked.value, true)
})

test('截止作业和历史轮次只允许读取，不发送草稿或提交', async t => {
  const { page, client, first } = setup(t)
  let reads = 0
  client.startSession = async () => ({ ...first, readOnly: true, assignmentId: 'task' })
  client.readSession = async (id, position) => { reads++; return { ...first, position, readOnly: true, assignmentId: 'task' } }
  const ui = page()
  await ui.open(entry)
  ui.change('禁止改写')
  assert.equal(ui.submit(), undefined)
  assert.equal(ui.restart(), undefined)
  await ui.go(2)
  assert.equal(reads, 1)
  assert.equal(ui.view.value.position, 2)
  assert.equal(ui.answer.value, '')
})

test('禁用存储时冲突刷新失败保留页面、输入和再次对比的机会', async t => {
  const { page, client, first } = setup(t)
  sessionStorage.setItem = () => { throw new Error('无存储权限') }
  sessionStorage.getItem = () => { throw new Error('无存储权限') }
  client.writeProgress = async () => { throw { code:409, message:'进度有变' } }
  const ui = page()
  await ui.open(entry)
  ui.change('仍在本地的内容')
  await ui.flush()
  client.readSession = async () => { throw new Error('没有网络') }
  await ui.sync()
  assert.equal(ui.view.value.id, first.id)
  assert.equal(ui.answer.value, '仍在本地的内容')
  assert.equal(ui.pending.value.answer, '仍在本地的内容')
  client.readSession = async () => ({ ...first, answer:'新设备内容', revision:8 })
  await ui.sync()
  assert.equal(ui.answer.value, '新设备内容')
  assert.equal(ui.compared.value, true)
  ui.resolve(true)
  assert.equal(ui.pending.value.revision, 8)
  assert.equal(ui.answer.value, '仍在本地的内容')
  assert.match(ui.message.value, /本地存储不可用/)
})

test('网络断开后重读以回执确认跳过或答题，其他窗口移动题号不会造成误冲突', async t => {
  const { page, client, first, cache } = setup(t)
  const ui = page()
  await ui.open(entry)
  ui.change('未采用的中间过程')
  let receipt
  client.submitAttempt = async (_id, input) => { receipt = input.attemptId; throw new Error('响应丢失') }
  await ui.submit(true)
  client.readSession = async () => ({ ...first, revision:9, position:2, answer:'第二题的输入',
    marks:[{ position:1, attemptId:receipt, verdict:'PENDING', hintLevel:3 }] })
  const restored = page()
  await restored.open({ ...entry, sessionId:first.id })
  assert.ok(receipt)
  assert.equal(restored.answer.value, '第二题的输入')
  assert.equal(restored.conflict.value, false)
  assert.equal(cache.size, 0)
})

test('相同答案但其他提交编号仍提示冲突，撤回卷时清除屏幕上的题目', async t => {
  const { page, client, first } = setup(t)
  const ui = page()
  await ui.open(entry)
  ui.change('B')
  client.submitAttempt = async () => { throw {code:409, message:'另一窗口已经作答'} }
  await ui.submit()
  client.readSession = async () => ({ ...first, revision:8, answer:'B', grade:{verdict:'CORRECT'},
    marks:[{position:1,attemptId:'different'}] })
  await ui.sync()
  assert.equal(ui.conflict.value, true)
  assert.equal(ui.pending.value.answer, 'B')
  client.readSession = async () => { throw {code:403, message:'已停止共享'} }
  await ui.sync()
  assert.equal(ui.view.value, undefined)
  assert.match(ui.error.value, /停止共享/)
  assert.equal(ui.pending.value.answer, 'B')
})

test('跨标签页退出只移除对应账号的练习输入', t => {
  const { cache } = setup(t)
  cache.set('pkqb:practice:7:one','mine')
  cache.set('pkqb:practice:70:two','another')
  cache.set('other-key','untouched')
  Object.defineProperty(sessionStorage, 'length', { get:()=>cache.size })
  sessionStorage.key = i => [...cache.keys()][i]
  harness(t).load('@/utils/session').clearPracticeCache(7)
  assert.deepEqual([...cache.keys()], ['pkqb:practice:70:two','other-key'])
})
