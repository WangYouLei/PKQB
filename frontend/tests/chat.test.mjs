import test from 'node:test'
import assert from 'node:assert/strict'
import { harness, ok, deferred } from './harness.mjs'

const rounds = () => ['第一问', '第一答', '第二问', '第二答'].map((content, i) => ({
  id: 'id' + i, content, role: i % 2 === 0 ? 'user' : 'assistant', timestamp: 100 + i
}))

function response(text, replyId = 'id1', userId = 'id0') {
  // 通过真实 ReadableStream 分块，并把最后一帧留在没有换行的缓冲区内。
  const stream = 'data: {"thinking":true,"text":"分析"}\n\n' +
    'data: ' + JSON.stringify(text) + '\r\n\r\n' +
    'data: ' + JSON.stringify({ committed: true, replyId, userId, userTimestamp: 100, timestamp: 888 })
  const data = new TextEncoder().encode(stream)
  return new Response(new ReadableStream({
    start(controller) {
      controller.enqueue(data.slice(0, 33))
      controller.enqueue(data.slice(33, 58))
      controller.enqueue(data.slice(58))
      controller.close()
    }
  }))
}

function session(t, view, overrides = {}) {
  const fixture = harness(t, {
    apiGetUsage: () => ok({ hasOwnApiKey: true, remaining: 1 }),
    apiGetHistoryList: () => ok(['A', 'B']),
    apiGetHistoryPage: () => ok({ offset: 0, messages: rounds() }),
    ...overrides
  })
  const original = globalThis.fetch
  t.after(() => { globalThis.fetch = original })
  globalThis.fetch = () => { throw new Error('测试禁止真实请求') }
  fixture.view(view)
  const ui = fixture.component('ChatWorkspace', { mode: view === 'AIChat' ? 'chat' : 'rag' })
  return { ui, notices: fixture.notices }
}

for (const view of ['AIChat', 'RAGChat']) {
  test(view + ' 的 A、B、A 三次历史请求乱序时只接受最后一次', async t => {
    const tasks = [deferred(), deferred(), deferred()]
    let calls = 0
    const { ui } = session(t, view, { apiGetHistoryPage: () => tasks[calls++].promise })
    const first = ui.selectSession('A')
    const second = ui.selectSession('B')
    const third = ui.selectSession('A')
    tasks[2].finish(ok({ offset: 0, messages: rounds() }))
    await third
    tasks[1].finish(ok([{ role: 'user', content: '串入 B' }]))
    tasks[0].finish(ok([{ role: 'user', content: '过期的 A' }]))
    await Promise.all([first, second])
    assert.equal(ui.currentSessionId.value, 'A')
    assert.equal(ui.messages.value[0].content, '第一问')
    assert.equal(ui.loadingHistory.value, false)
  })

  test(view + ' 重新生成原位替换，失败、无持久化回执及取消时恢复原回复', async t => {
    const { ui } = session(t, view)
    await ui.selectSession('A')
    let body
    globalThis.fetch = async (url, options) => {
      body = JSON.parse(options.body)
      return response('新回复')
    }
    await ui.regenerateMessage(1)
    assert.deepEqual(body, {
      query: '第一问', sessionId: 'A', replaceMessageId: 'id1', replaceMessageIndex: 1, expectedTimestamp: 101, includeReceipt: true
    })
    assert.deepEqual(ui.messages.value.map(m => m.content), ['第一问', '新回复', '第二问', '第二答'])
    assert.equal(ui.messages.value[1].timestamp, 888)
    assert.equal(ui.messages.value[1].id, 'id1')
    assert.equal(ui.messages.value[1].thinking, '分析')
    globalThis.fetch = async () => new Response('服务暂不可用', { status: 503 })
    await ui.regenerateMessage(1)
    assert.equal(ui.messages.value[1].content, '新回复')
    globalThis.fetch = async () => new Response('data: "没有提交的回复"\n\n')
    await ui.regenerateMessage(1)
    assert.equal(ui.messages.value[1].content, '新回复')
    const task = deferred()
    globalThis.fetch = () => task.promise
    const pending = ui.regenerateMessage(1)
    ui.stopGenerating()
    assert.equal(ui.messages.value[1].content, '新回复')
    task.finish(response('已取消的回复'))
    await pending
    assert.equal(ui.messages.value[1].content, '新回复')
  })
}

test('停止后立刻发送，旧请求的延迟结束不会删除新问答', async t => {
  const { ui } = session(t, 'AIChat')
  const initial = deferred()
  globalThis.fetch = () => initial.promise
  ui.inputText.value = '第一条'
  const pending = ui.sendMessage()
  ui.stopGenerating()
  assert.equal(ui.inputText.value, '第一条')
  assert.equal(ui.messages.value.length, 0)
  globalThis.fetch = async () => response('保留这条', 'a', 'q')
  ui.inputText.value = '第二条'
  await ui.sendMessage()
  initial.finish(response('丢弃这条'))
  await pending
  assert.deepEqual(ui.messages.value.map(m => m.content), ['第二条', '保留这条'])
  assert.deepEqual(ui.messages.value.map(m => m.id), ['q', 'a'])
})

test('删除操作只针对发起请求的那次会话，并校验消息标识', async t => {
  const task = deferred()
  let call
  const { ui } = session(t, 'RAGChat', {
    apiDeleteMessages: (...args) => { call = args; return task.promise }
  })
  await ui.selectSession('A')
  ui.selectedMessageIndices.value = new Set([0, 1])
  const pending = ui.confirmDeleteMessages()
  await ui.selectSession('B')
  task.finish(ok(true))
  await pending
  assert.deepEqual(call, ['A', 'rag', [0, 1], ['id0', 'id1']])
  assert.equal(ui.messages.value.length, 4)
})

test('删除会话失败保留原文，删除成功后迟到的历史不能重新打开会话', async t => {
  const old = deferred()
  let count = 0
  const { ui, notices } = session(t, 'AIChat', {
    apiDeleteHistory: () => ++count === 1 ? { code: 500, message: '删除未完成' } : ok(true),
    apiGetHistoryPage: id => id === 'A' ? ok({ offset: 0, messages: rounds() }) : old.promise
  })
  await ui.selectSession('A')
  ui.deleteSession('A')
  await ui.confirmDelete()
  assert.equal(ui.currentSessionId.value, 'A')
  assert.equal(ui.messages.value.length, 4)
  assert.equal(notices.at(-1)[0], '删除未完成')
  const pending = ui.selectSession('B')
  ui.deleteSession('B')
  await ui.confirmDelete()
  old.finish(ok({ offset: 0, messages: rounds() }))
  await pending
  assert.equal(ui.currentSessionId.value, null)
  assert.equal(ui.messages.value.length, 0)
})

test('分页会话保持绝对下标，重新生成、删除和加载更早消息互不串位', async t => {
  const pageRequests = []
  let removed
  const { ui } = session(t, 'AIChat', {
    apiGetHistoryPage: (...args) => {
      pageRequests.push(args)
      return pageRequests.length === 1 ? ok({ offset: 4, messages: rounds() })
        : ok({ offset: 0, messages: rounds().map(m => ({ ...m, id: 'old-' + m.id })) })
    },
    apiDeleteMessages: (...args) => { removed = args; return ok(true) }
  })
  await ui.selectSession('A')
  let sent
  globalThis.fetch = async (_, options) => { sent = JSON.parse(options.body); return response('重试') }
  await ui.regenerateMessage(1)
  assert.equal(sent.replaceMessageIndex, 5)
  ui.selectedMessageIndices.value = new Set([2, 3])
  await ui.confirmDeleteMessages()
  assert.deepEqual(removed, ['A', 'chat', [6, 7], ['id2', 'id3']])
  await ui.loadEarlier()
  assert.deepEqual(pageRequests[1], ['A', 'chat', 4, 'id0'])
  assert.equal(ui.historyOffset.value, 0)
  assert.equal(ui.messages.value.length, 6)
  assert.equal(ui.messages.value.at(-1).content, '重试')
})
