import test from 'node:test'
import assert from 'node:assert/strict'
import { deferred, harness, ok } from './harness.mjs'

const notice = id => ({ id, type: 'SYSTEM', title: '通知' + id, message: '消息' + id, isRead: false })

// 每个用例有独立的登录缓存和订阅实例，允许模拟断线、切换账号和迟到回调。
function fixture(t, api = {}) {
  const values = new Map([['token', 'session-one'], ['userId', '7']])
  const streams = []
  class Source {
    static CLOSED = 2
    constructor(url) {
      assert.equal(url, '/api/notification/subscribe')
      streams.push(this)
    }
    addEventListener(name, fn) { this[name] = fn }
    push(id) { this.notification({ data: JSON.stringify(notice(id)) }) }
    close() { this.readyState = Source.CLOSED }
  }
  const replace = (name, value) => {
    const original = Object.getOwnPropertyDescriptor(globalThis, name)
    Object.defineProperty(globalThis, name, { configurable: true, value })
    t.after(() => {
      if (original) Object.defineProperty(globalThis, name, original)
      else delete globalThis[name]
    })
  }
  replace('localStorage', { getItem: key => values.get(key) ?? null, removeItem: key => values.delete(key) })
  replace('EventSource', Source)
  const f = harness(t, api)
  const ui = f.load('@/composables/useNotifications').useNotifications()
  ui.connect()
  t.after(() => ui.disconnect())
  return { f, ui, streams, values, ids: () => ui.notifications.value.map(item => item.id) }
}

test('刷新期间的推送不会被较早的列表覆盖，重连或重复投递不会产生两条记录', async t => {
  const history = deferred()
  const { ui, streams, ids } = fixture(t, { apiGetNotifications: () => history.promise })
  const pending = ui.refresh()
  streams[0].push(8)
  streams[0].push(8)
  streams[0].push(10)
  history.finish(ok([notice(8), notice(6)]))
  await pending
  assert.deepEqual(ids(), [10, 8, 6])
  assert.equal(ui.unreadCount.value, 3)
})

test('切换账号后忽略旧连接的推送、读确认和历史列表', async t => {
  const history = deferred()
  const read = deferred()
  const { ui, streams, ids, values } = fixture(t, {
    apiGetNotifications: () => history.promise,
    apiMarkNotificationRead: () => read.promise
  })
  streams[0].push(9)
  const loading = ui.refresh()
  const pending = ui.markAsRead(9)
  values.set('token', 'session-two')
  ui.connect()
  streams[0].push(11)
  streams[1].push(9)
  read.finish(ok(null))
  history.finish(ok([notice(10)]))
  await Promise.all([loading, pending])
  assert.deepEqual(ids(), [9])
  assert.equal(ui.unreadCount.value, 1)
  assert.equal(streams[0].readyState, EventSource.CLOSED)
})

test('删除、已读失败保留本地状态，清空期间收到新通知仍然可见', async t => {
  const clear = deferred()
  const { ui, streams, ids, f } = fixture(t, {
    apiDeleteNotification: async () => { throw new Error('网络中断') },
    apiMarkNotificationRead: () => ({ code: 500 }), apiClearNotifications: () => clear.promise
  })
  streams[0].push(9)
  assert.equal(await ui.deleteNotification(9), false)
  assert.equal(await ui.markAsRead(9), false)
  assert.equal(f.notices.length, 2)
  assert.equal(ui.unreadCount.value, 1)
  const pending = ui.clearNotifications()
  streams[0].push(10)
  clear.finish(ok(null))
  assert.equal(await pending, true)
  assert.deepEqual(ids(), [10])
})

test('单次登录退出只清除自身资料，旧响应不影响后续登录和界面偏好', t => {
  const { f, values } = fixture(t)
  values.set('theme', 'light')
  const { clearSession } = f.load('@/utils/session')
  assert.equal(clearSession('old-session'), false)
  assert.equal(values.get('userId'), '7')
  assert.equal(clearSession('session-one'), true)
  assert.deepEqual([...values], [['theme', 'light']])
})
