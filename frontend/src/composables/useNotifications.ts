import { computed, ref } from 'vue'
import {
  apiGetNotifications, apiMarkNotificationRead, apiMarkAllNotificationsRead,
  apiDeleteNotification, apiClearNotifications
} from '@/api'
import { useToast } from '@/composables/useToast'
import type { NotificationItem } from '@/types'

interface PushMessage {
  id: number | null
  type: string
  title: string
  message: string
  timestamp: string
  read: boolean
  taskId?: string | null
}

const LIMIT = 100
const notifications = ref<NotificationItem[]>([])
const unreadCount = computed(() => notifications.value.filter(item => !item.isRead).length)
let source: EventSource | null = null
let reconnect: ReturnType<typeof setTimeout> | undefined
let generation = 0
let loading = 0
let refreshing = false
let incoming = new Set<number>()

// 每次登录独立管理连接。旧连接的回调和旧用户尚未完成的请求不得覆盖新用户。
function disconnect() {
  generation++
  refreshing = false
  loading++
  if (reconnect !== undefined) clearTimeout(reconnect)
  reconnect = undefined
  source?.close()
  source = null
  incoming.clear()
  notifications.value = []
}

function connect() {
  disconnect()
  if (!localStorage.getItem('token')) return
  subscribe(generation)
}

function subscribe(session: number) {
  if (session !== generation) return
  // 原生 EventSource 自动携带同源 HttpOnly Cookie，凭证不进入 URL。
  const current = new EventSource('/api/notification/subscribe')
  source = current
  current.addEventListener('notification', event => {
    if (current !== source || session !== generation) return
    try {
      const data: PushMessage = JSON.parse(event.data)
      if (data.id == null) {
        // 唯一主键缺失时无法进行标记和删除，仅作为实时提醒展示。
        useToast().info(data.message)
        return
      }
      if (notifications.value.some(item => item.id === data.id)) return
      const item = {
        id: data.id, taskId: data.taskId, userId: Number(localStorage.getItem('userId')),
        type: data.type, title: data.title, message: data.message,
        isRead: data.read, createTime: data.timestamp
      }
      notifications.value = [item, ...notifications.value].slice(0, LIMIT)
      incoming.add(data.id)
      if (incoming.size > LIMIT) incoming = new Set(notifications.value.map(row => row.id))
    } catch {
      useToast().warning('通知格式异常，请重新打开通知中心')
    }
  })
  current.onopen = () => {
    if (current === source) void refresh()
  }
  current.onerror = () => {
    if (current !== source || current.readyState !== EventSource.CLOSED) return
    source = null
    // 原生自动重连期间无需介入。连接彻底关闭时，先通过列表请求确认登录仍然有效。
    reconnect = setTimeout(async () => {
      if (session !== generation || !localStorage.getItem('token')) return
      await refresh()
      if (session === generation && localStorage.getItem('token')) subscribe(session)
    }, 3000)
  }
}

/** 只合并本轮查询期间到达的实时通知，既保留新消息，也能同步其他设备的删除。 */
async function refresh() {
  const request = ++loading
  refreshing = true
  incoming = new Set()
  try {
    const res = await apiGetNotifications()
    if (request !== loading) return
    if (res.code !== 200 || !res.data) throw new Error(res.message)
    const pushes = notifications.value.filter(row => incoming.has(row.id))
    notifications.value = [...pushes, ...res.data.filter(row => !incoming.has(row.id))].slice(0, LIMIT)
  } catch {
    if (request === loading) useToast().warning('通知列表未更新，请稍后重试')
  } finally {
    if (request === loading) refreshing = false
  }
}

/** 服务器确认操作后才修改本地列表。成功的修改使更早发出的列表读取结果失效。 */
async function update(action: () => Promise<{ code: number; message?: string }>, apply: () => void) {
  const session = generation
  try {
    const response = await action()
    if (session !== generation) return false
    if (response.code !== 200) throw new Error(response.message || '操作失败')
    apply()
    if (refreshing) void refresh()
    return true
  } catch {
    if (session === generation) useToast().error('通知操作未完成，请重试')
    return false
  }
}

function markAsRead(id: number) {
  return update(() => apiMarkNotificationRead(id), () => {
    const item = notifications.value.find(row => row.id === id)
    if (item) item.isRead = true
  })
}

function markAllRead() {
  const ids = new Set(notifications.value.map(row => row.id))
  return update(apiMarkAllNotificationsRead, () => {
    for (const row of notifications.value) if (ids.has(row.id)) row.isRead = true
  })
}

function deleteNotification(id: number) {
  return update(() => apiDeleteNotification(id), () => {
    notifications.value = notifications.value.filter(row => row.id !== id)
  })
}

function clearNotifications() {
  const ids = new Set(notifications.value.map(row => row.id))
  return update(apiClearNotifications, () => {
    notifications.value = notifications.value.filter(row => !ids.has(row.id))
  })
}

/** 首页持有连接，侧栏和移动端通知面板共享同一份数据。 */
export function useNotifications() {
  return { notifications, unreadCount, connect, disconnect, refresh, markAsRead, markAllRead, deleteNotification, clearNotifications }
}
