import type { HistorySessionData } from '@/types'
import { ref, nextTick, onMounted, onScopeDispose, watch } from 'vue'
import { useUserStore } from '@/stores/user'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import { useToast } from '@/composables/useToast'
import { authHeaders } from '@/api/request'
import {
  apiGetHistoryList,
  apiGetHistoryPage,
  apiDeleteHistory,
  apiGetUsage,
  apiDeleteMessages
} from '@/api'

export interface ChatMessage {
  id?: string
  role: 'user' | 'assistant'
  content: string
  thinking?: string
  thinkingExpanded?: boolean
  timestamp: number
}

export interface ChatSessionOptions {
  /** 历史记录接口的业务类型 */
  type: 'rag' | 'chat'
  /** 新建会话时 sessionId 的前缀 */
  sessionIdPrefix: string
  /** 流式问答接口地址（不含 userId 查询参数） */
  endpoint: string
  /** 模型没有返回任何正文时的兜底文案 */
  emptyReply: string
  /** 免费次数用尽时的提示文案 */
  quotaMessage: string
}

/** 流式渲染的合并刷新间隔（毫秒），避免每收到一个 token 就重渲染整表 */
const STREAM_FLUSH_INTERVAL = 60

// 处理流式chunk：正文为纯字符串，思考内容为 {thinking:true,text:...} 对象
function appendStreamChunk(msg: ChatMessage, jsonStr: string) {
  try {
    const content = JSON.parse(jsonStr)
    if (typeof content === 'string') {
      msg.content += content
      // 正文开始输出后自动收起思考区块
      if (msg.thinking && msg.thinkingExpanded) msg.thinkingExpanded = false
    } else if (content && typeof content === 'object' && content.thinking) {
      msg.thinking = (msg.thinking || '') + content.text
      if (msg.thinkingExpanded === undefined) msg.thinkingExpanded = true
    }
  } catch (e) {
    msg.content += jsonStr
  }
}

export function useChatSession(options: ChatSessionOptions) {
  const userStore = useUserStore()
  const toast = useToast()

  const sessions = ref<string[]>([])
  const currentSessionId = ref<string | null>(null)
  const messages = ref<ChatMessage[]>([])
  const inputText = ref('')
  const streaming = ref(false)
  const loadingSessions = ref(false)
  const loadingHistory = ref(false)
  // 首条可见消息在完整会话中的下标，供分页、删除和重生成共用。
  const historyOffset = ref(0)
  const deletingMessages = ref(false)
  let listSequence = 0

  function formatContent(text: string) {
    if (!text) return ''
    return DOMPurify.sanitize(marked.parse(text, { async: false, breaks: true }), {
      USE_PROFILES: { html: true }, FORBID_TAGS: ['style', 'form', 'input'], FORBID_ATTR: ['style']
    })
  }
  const chatContainer = ref<HTMLElement | null>(null)
  const textareaRef = ref<HTMLTextAreaElement | null>(null)

  const showDeleteConfirm = ref(false)
  const pendingDeleteSessionId = ref<string | null>(null)

  // 使用次数相关
  const showLimitModal = ref(false)
  const limitMessage = ref('')
  const remainingUsage = ref<number>(-1)
  const hasOwnApiKey = ref(false)

  // 选择模式相关
  const selectMode = ref(false)
  const selectedMessageIndices = ref<Set<number>>(new Set())
  const showDeleteMessagesConfirm = ref(false)
  const hoveredMessageIdx = ref(-1)

  // 会话切换的竞态守卫：只接受最后一次请求的响应
  let sessionRequestSeq = 0
  // 当前流式请求的控制器，用于主动中止
  let activeController: AbortController | null = null

  /** 创建节流刷新器：流式期间按固定间隔合并刷新，结束后强制刷新一次 */
  function createStreamFlusher(controller: AbortController) {
    let timer: ReturnType<typeof setTimeout> | null = null
    let lastFlush = 0

    function flush() {
      timer = null
      if (activeController !== controller || controller.signal.aborted) return
      lastFlush = Date.now()
      // 重新赋值数组以触发视图更新（assistantMsg 是原始对象，原地修改不会响应）
      messages.value = [...messages.value]
      scrollToBottom()
    }

    function schedule() {
      if (timer !== null) return
      const wait = Math.max(0, STREAM_FLUSH_INTERVAL - (Date.now() - lastFlush))
      timer = setTimeout(flush, wait)
    }

    function stop() {
      if (timer !== null) {
        clearTimeout(timer)
        timer = null
      }
    }

    return {
      schedule,
      stop,
      flushNow() {
        stop()
        flush()
      }
    }
  }

  function scrollToBottom() {
    nextTick(() => {
      if (chatContainer.value) chatContainer.value.scrollTop = chatContainer.value.scrollHeight
    })
  }

  function autoResize() {
    const textarea = textareaRef.value
    if (!textarea) return
    textarea.style.height = 'auto'
    const lineHeight = 21
    const maxHeight = lineHeight * 4
    const newHeight = Math.min(textarea.scrollHeight, maxHeight)
    textarea.style.height = newHeight + 'px'
  }

  function handleKeydown(e: KeyboardEvent) {
    if (!e.isComposing && e.key === 'Enter') {
      if (e.shiftKey || e.altKey) {
        e.preventDefault()
        const textarea = textareaRef.value
        if (!textarea) return
        const start = textarea.selectionStart
        const end = textarea.selectionEnd
        inputText.value = inputText.value.substring(0, start) + '\n' + inputText.value.substring(end)
        nextTick(() => {
          textarea.selectionStart = textarea.selectionEnd = start + 1
          autoResize()
        })
      } else {
        e.preventDefault()
        sendMessage()
      }
    }
  }

  watch(inputText, () => {
    nextTick(() => {
      autoResize()
    })
  })

  function formatTime(ts: number): string {
    const d = new Date(ts)
    const month = String(d.getMonth() + 1).padStart(2, '0')
    const day = String(d.getDate()).padStart(2, '0')
    const hour = String(d.getHours()).padStart(2, '0')
    const min = String(d.getMinutes()).padStart(2, '0')
    return `${month}-${day} ${hour}:${min}`
  }

  async function loadSessions() {
    const seq = ++listSequence
    loadingSessions.value = true
    try {
      const res = await apiGetHistoryList(options.type)
      if (seq !== listSequence) return
      if (res.code === 200 && res.data) {
        sessions.value = Array.isArray(res.data) ? (res.data as string[]) : []
      }
    } catch (e) {
      console.error('加载会话列表失败', e)
    } finally {
      if (seq === listSequence) loadingSessions.value = false
    }
  }

  function displayMessages(items: HistorySessionData[]): ChatMessage[] {
    return items.map(m => ({
      id: m.id,
      role: m.role === 'user' ? 'user' : 'assistant',
      content: m.content || '',
      timestamp: m.timestamp ?? 0
    }))
  }

  /** 翻页只向前插入，保留当前阅读位置，换会话后忽略旧请求。 */
  async function loadEarlier() {
    const id = currentSessionId.value
    const seq = sessionRequestSeq
    if (!id || !historyOffset.value || loadingHistory.value || streaming.value || deletingMessages.value || selectMode.value) return
    loadingHistory.value = true
    try {
      const res = await apiGetHistoryPage(id, options.type, historyOffset.value, messages.value[0]?.id)
      if (seq !== sessionRequestSeq || currentSessionId.value !== id) return
      if (res.code !== 200 || !res.data) throw new Error(res.message || '加载历史消息失败')
      const el = chatContainer.value
      const height = el?.scrollHeight || 0
      const top = el?.scrollTop || 0
      messages.value = [...displayMessages(res.data.messages), ...messages.value]
      historyOffset.value = res.data.offset
      await nextTick()
      if (el && seq === sessionRequestSeq) el.scrollTop = top + el.scrollHeight - height
    } catch (e) {
      if (seq === sessionRequestSeq) toast.error((e as Error).message || '加载历史消息失败')
    } finally {
      if (seq === sessionRequestSeq) loadingHistory.value = false
    }
  }

  async function selectSession(sessionId: string) {
    // 切换会话时中止尚未结束的流式请求
    stopGenerating()
    const seq = ++sessionRequestSeq
    currentSessionId.value = sessionId
    loadingHistory.value = true
    inputText.value = ''
    messages.value = []
    historyOffset.value = 0
    cancelSelectMode()
    try {
      const res = await apiGetHistoryPage(sessionId, options.type)
      // 期间又切换了会话，丢弃过期响应
      if (seq !== sessionRequestSeq || currentSessionId.value !== sessionId) return
      if (res.code === 200 && res.data) {
        historyOffset.value = res.data.offset
        messages.value = displayMessages(res.data.messages)
        scrollToBottom()
      } else {
        throw new Error(res.message || '加载历史消息失败')
      }
    } catch (e) {
      if (seq === sessionRequestSeq) {
        currentSessionId.value = null
        toast.error((e as Error).message || '加载历史消息失败')
      }
    } finally {
      if (seq === sessionRequestSeq) loadingHistory.value = false
    }
  }

  function newSession() {
    if (sessions.value.length >= 20) {
      limitMessage.value = '会话数量已达上限(20个)，请删除一个会话后再创建新会话。'
      showLimitModal.value = true
      return
    }
    stopGenerating()
    // 让尚未返回的历史请求失效
    sessionRequestSeq++
    loadingHistory.value = false
    inputText.value = ''
    currentSessionId.value = null
    messages.value = []
    historyOffset.value = 0
    cancelSelectMode()
  }

  function newSessionFromLimit() {
    showLimitModal.value = false
    newSession()
  }

  async function checkUsage() {
    try {
      const res = await apiGetUsage(options.type)
      if (res.code === 200 && res.data) {
        hasOwnApiKey.value = res.data.hasOwnApiKey
        remainingUsage.value = res.data.remaining
      }
    } catch (e) {
      console.error('获取使用次数失败', e)
    }
  }

  function deleteSession(sessionId: string) {
    pendingDeleteSessionId.value = sessionId
    showDeleteConfirm.value = true
  }

  async function confirmDelete() {
    const sessionId = pendingDeleteSessionId.value
    if (!sessionId || deletingMessages.value) return
    showDeleteConfirm.value = false
    pendingDeleteSessionId.value = null
    deletingMessages.value = true
    if (currentSessionId.value === sessionId) stopGenerating()
    try {
      const res = await apiDeleteHistory(sessionId, options.type)
      if (res.code !== 200) throw new Error(res.message || '删除会话失败')
      ++listSequence
      loadingSessions.value = false
      sessions.value = sessions.value.filter(s => s !== sessionId)
      if (currentSessionId.value === sessionId) {
        ++sessionRequestSeq
        loadingHistory.value = false
        currentSessionId.value = null
        inputText.value = ''
        messages.value = []
        historyOffset.value = 0
        cancelSelectMode()
      }
    } catch (e) {
      toast.error((e as Error).message || '删除会话失败，请重试')
    } finally {
      deletingMessages.value = false
    }
  }

  // 消息多选与删除
  function enterSelectModeFromMessage(userMsgIdx: number) {
    if (streaming.value || loadingHistory.value || deletingMessages.value) return
    selectMode.value = true
    selectedMessageIndices.value = new Set()
    toggleMessageSelection(userMsgIdx)
  }

  function cancelSelectMode() {
    showDeleteMessagesConfirm.value = false
    selectMode.value = false
    selectedMessageIndices.value = new Set()
  }

  function toggleMessageSelection(idx: number) {
    const newSet = new Set(selectedMessageIndices.value)
    const msg = messages.value[idx]

    if (msg.role === 'user') {
      if (newSet.has(idx)) {
        newSet.delete(idx)
        if (idx + 1 < messages.value.length && messages.value[idx + 1].role === 'assistant') {
          newSet.delete(idx + 1)
        }
      } else {
        newSet.add(idx)
        if (idx + 1 < messages.value.length && messages.value[idx + 1].role === 'assistant') {
          newSet.add(idx + 1)
        }
      }
    } else {
      if (newSet.has(idx)) {
        newSet.delete(idx)
        if (idx - 1 >= 0 && messages.value[idx - 1].role === 'user') {
          newSet.delete(idx - 1)
        }
      } else {
        newSet.add(idx)
        if (idx - 1 >= 0 && messages.value[idx - 1].role === 'user') {
          newSet.add(idx - 1)
        }
      }
    }

    selectedMessageIndices.value = newSet
  }

  function requestDeleteMessages() {
    if (selectedMessageIndices.value.size === 0) return
    showDeleteMessagesConfirm.value = true
  }

  function copyMessage(content: string) {
    navigator.clipboard.writeText(content).then(() => {
      toast.success('复制成功', 2000)
    }).catch(err => {
      console.error('复制失败', err)
      toast.error('复制失败', 2000)
    })
  }

  /** 主动中止当前流式请求（用户点击停止 / 切换会话 / 组件卸载） */
  function stopGenerating() {
    if (!activeController) return
    activeController.abort()
    activeController = null
    streaming.value = false
  }

  /** 只有收到服务端的持久化回执才确认成功。失败或切换会话时不留下半轮消息。 */
  async function streamQuery(userMsg: ChatMessage, reply: ChatMessage, original?: ChatMessage) {
    const controller = new AbortController()
    activeController = controller
    const flusher = createStreamFlusher(controller)
    const sessionId = currentSessionId.value
    const seq = sessionRequestSeq
    let committed = false
    function rollback() {
      if (committed || seq !== sessionRequestSeq) return
      const index = messages.value.indexOf(reply)
      if (index < 0) return
      if (original) {
        messages.value[index] = original
      } else if (messages.value.indexOf(userMsg) === index - 1) {
        messages.value.splice(index - 1, 2)
        if (!inputText.value) inputText.value = userMsg.content
      }
    }
    // 立即撤销本轮临时消息，旧请求稍后结束时不能移除下一轮的内容。
    controller.signal.addEventListener('abort', rollback, { once: true })
    streaming.value = true
    try {
      const response = await fetch(options.endpoint, {
        method: 'POST',
        headers: { ...authHeaders(), 'Content-Type': 'application/json' },
        body: JSON.stringify({
          query: userMsg.content, sessionId, includeReceipt: true,
          replaceMessageId: original?.id, expectedTimestamp: original?.timestamp,
          replaceMessageIndex: original ? historyOffset.value + messages.value.indexOf(reply) : undefined
        }),
        signal: controller.signal
      })
      if (controller.signal.aborted || seq !== sessionRequestSeq) return false
      if (!response.ok) {
        const error = await response.text()
        throw new Error(error.includes('今日使用次数已达上限') ? options.quotaMessage : '请求失败，请重新加载会话后重试')
      }
      const reader = response.body?.getReader()
      if (!reader) throw new Error('无法读取响应流')
      const decoder = new TextDecoder()
      let buffer = ''
      function accept(line: string) {
        if (!line.startsWith('data:')) return
        const raw = line.slice(5).trim()
        if (!raw || raw === '[DONE]') return
        if (raw.startsWith('{')) {
          const event = JSON.parse(raw)
          if (event.committed && event.replyId && event.userId) {
            if (original && event.replyId !== original.id) throw new Error('回复标识不一致')
            reply.id = event.replyId
            reply.timestamp = event.timestamp
            userMsg.id = event.userId
            userMsg.timestamp = event.userTimestamp
            committed = true
            return
          }
        }
        appendStreamChunk(reply, raw)
        flusher.schedule()
      }
      while (true) {
        const { done, value } = await reader.read()
        if (controller.signal.aborted || seq !== sessionRequestSeq) return false
        buffer += decoder.decode(value, { stream: !done })
        const lines = buffer.split('\n')
        buffer = lines.pop() || ''
        lines.forEach(accept)
        if (done) {
          if (buffer) accept(buffer)
          break
        }
      }
      if (!committed || !reply.content.trim()) throw new Error(reply.content ? '未确认保存，请重新加载会话' : options.emptyReply)
      return true
    } catch (e) {
      if (!controller.signal.aborted && seq === sessionRequestSeq) toast.error((e as Error).message || '对话失败')
      return false
    } finally {
      controller.signal.removeEventListener('abort', rollback)
      rollback()
      flusher.flushNow()
      if (activeController === controller) {
        activeController = null
        streaming.value = false
      }
    }
  }

  async function regenerateMessage(aiMsgIdx: number) {
    if (streaming.value || loadingHistory.value || deletingMessages.value) return
    const userMsg = messages.value[aiMsgIdx - 1]
    const original = messages.value[aiMsgIdx]
    if (userMsg?.role !== 'user' || original?.role !== 'assistant' || !original.id) {
      toast.error('请重新加载原问答')
      return
    }
    cancelSelectMode()
    const seq = sessionRequestSeq
    const reply: ChatMessage = { role: 'assistant', content: '', timestamp: Date.now() }
    messages.value[aiMsgIdx] = reply
    const committed = await streamQuery(userMsg, reply, original)
    if (seq !== sessionRequestSeq) return
    if (committed) {
      toast.success('已替换原回复')
      void checkUsage()
    }
  }

  async function confirmDeleteMessages() {
    const id = currentSessionId.value
    if (!id || streaming.value || deletingMessages.value || !selectedMessageIndices.value.size) return
    const seq = sessionRequestSeq
    const indices = [...selectedMessageIndices.value]
    const ids = indices.map(index => messages.value[index]?.id || '')
    if (ids.some(key => !key)) {
      toast.error('请先重新加载会话')
      return
    }
    deletingMessages.value = true
    try {
      const res = await apiDeleteMessages(id, options.type, indices.map(i => i + historyOffset.value), ids)
      if (seq !== sessionRequestSeq || id !== currentSessionId.value) return
      if (res.code !== 200 || !res.data) throw new Error(res.message || '删除失败')
      messages.value = messages.value.filter((_, idx) => !indices.includes(idx))
      cancelSelectMode()
      if (!messages.value.length && historyOffset.value > 0) await selectSession(id)
      toast.success('删除成功', 2000)
    } catch (e) {
      if (seq === sessionRequestSeq) toast.error((e as Error).message || '删除失败')
    } finally {
      deletingMessages.value = false
      if (seq === sessionRequestSeq) showDeleteMessagesConfirm.value = false
    }
  }

  async function sendMessage() {
    const text = inputText.value.trim()
    if (!text || streaming.value || loadingHistory.value || deletingMessages.value) return

    // 检查使用次数
    if (!hasOwnApiKey.value && remainingUsage.value === 0) {
      limitMessage.value = options.quotaMessage
      showLimitModal.value = true
      return
    }

    if (!currentSessionId.value) {
      currentSessionId.value = `${options.sessionIdPrefix}${Date.now()}`
    }

    // 退出选择模式
    cancelSelectMode()

    const seq = sessionRequestSeq
    const userMsg: ChatMessage = { role: 'user', content: text, timestamp: Date.now() }
    const reply: ChatMessage = { role: 'assistant', content: '', timestamp: Date.now() }
    messages.value.push(userMsg, reply)
    inputText.value = ''
    scrollToBottom()
    const committed = await streamQuery(userMsg, reply)
    if (seq !== sessionRequestSeq) return
    if (!committed) return
    await loadSessions()
    await checkUsage()
  }

  onMounted(() => {
    loadSessions()
    checkUsage()
  })

  // 组件卸载时中止未完成的流式请求
  onScopeDispose(() => {
    sessionRequestSeq++
    listSequence++
    stopGenerating()
  })

  return {
    userStore,
    formatContent,
    loadingHistory,
    historyOffset,
    loadEarlier,
    deletingMessages,
    sessions,
    currentSessionId,
    messages,
    inputText,
    streaming,
    loadingSessions,
    chatContainer,
    textareaRef,
    showDeleteConfirm,
    showLimitModal,
    limitMessage,
    selectMode,
    selectedMessageIndices,
    showDeleteMessagesConfirm,
    hoveredMessageIdx,
    scrollToBottom,
    autoResize,
    handleKeydown,
    formatTime,
    loadSessions,
    selectSession,
    newSession,
    newSessionFromLimit,
    deleteSession,
    confirmDelete,
    enterSelectModeFromMessage,
    cancelSelectMode,
    toggleMessageSelection,
    requestDeleteMessages,
    copyMessage,
    regenerateMessage,
    confirmDeleteMessages,
    sendMessage,
    stopGenerating
  }
}
