import request, { post, get, del, put } from './request'
import type { Result, RegisterRequest, LoginRequest, LoginResponse, HtmlFileItem, QuestionItem, RubricItem, RubricQuestion, RubricGenerateResponse, ApiKeyStatus, HistorySessionData, WrongQuestion, WrongQuestionPage, WrongQuestionStats, NotificationItem } from '@/types'

export const apiRegister = async (data: RegisterRequest) => {
  const res = await post<void>('/auth/register', data)
  return res
}

export const apiLogin = async (data: LoginRequest) => {
  const res = await post<LoginResponse>('/auth/login', data)
  return res
}

export const apiLogout = async () => {
  const res = await post<void>('/auth/logout')
  return res
}

export const apiGetMyFiles = async () => {
  const res = await get<HtmlFileItem[]>('/files/my')
  return res
}

export const apiDeleteFile = async (fileId: number) => {
  const res = await del<void>(`/files/${fileId}`)
  return res
}

export const apiUpdateFile = async (fileId: number, fileName?: string, isPrivate?: boolean) => {
  const res = await put<HtmlFileItem>(`/files/${fileId}`, null, { 
    file_name: fileName, 
    is_private: isPrivate 
  })
  return res
}

export const apiGetClassPublicFiles = async () => {
  const res = await get<HtmlFileItem[]>('/files/class/public')
  return res
}

// ========== AI 相关 API ==========

/** 上传文档到知识库（文件） */
export const apiAddDocumentsFile = async (file: File, requestId?: string) => {
  const formData = new FormData()
  formData.append('file', file)
  if (requestId) formData.append('requestId', requestId)
  const res = await request.post('/ai/add-documentsFile', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    // 50MB 文件上传耗时受网络影响较大，避免默认 30s 超时
    timeout: 180000
  })
  return res.data as Result<string>
}

/** 上传题目文件解析（AI，异步）：提交任务并返回任务ID */
export const apiAddRubricFile = async (file: File, modelType?: number, requestId?: string) => {
  const formData = new FormData()
  formData.append('file', file)
  if (requestId) formData.append('requestId', requestId)
  if (modelType !== undefined) {
    formData.append('modelType', String(modelType))
  }
  const res = await request.post('/ai/handle-rubricFile', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    // 提交阶段需把整份文件读入内存，50MB 文件留足上传时间
    timeout: 180000
  })
  return res.data as Result<string>
}

/** 题目文件异步解析任务状态 */
export type UploadKind = 'PAPER' | 'KNOWLEDGE'
export interface RecentUpload {
  taskId: string
  fileName: string
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  message: string
  createTime: string
}

/** 仅查询当前登录用户的同类任务，不在浏览器长期保存文件或试卷内容。 */
export const apiRecentUploads = (kind: UploadKind) => get<RecentUpload[]>('/ai/tasks/recent', { kind })

export interface RubricParseTaskStatus {
  taskId: string
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  stage?: string
  message?: string
  result?: QuestionItem[] | null
}

/** 查询题目文件异步解析任务状态（轮询获取进度与结果） */
export const apiGetRubricParseTask = async (taskId: string) => {
  const res = await get<RubricParseTaskStatus>(`/ai/rubric-parse-task/${taskId}`)
  return res
}

/** 查询知识库上传异步任务状态（轮询获取进度与结果） */
export const apiGetKbUploadTask = async (taskId: string) => {
  const res = await get<RubricParseTaskStatus>(`/ai/kb-upload-task/${taskId}`)
  return res
}

/** 上传题目文件解析（本地） */
export const apiAddRubricFileLocal = async (file: File) => {
  const formData = new FormData()
  formData.append('file', file)
  const res = await request.post('/ai/handle-rubricFile-local', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 300000
  })
  return res.data as Result<QuestionItem[]>
}

/** 获取历史会话列表 */
export const apiGetHistoryList = async (type: 'rag' | 'chat') => {
  const res = await get<string[]>('/ai/get-historyList', { type })
  return res
}

/** 根据 sessionId 获取具体对话历史 */
export const apiGetHistoryPage = (sessionId: string, type: 'rag' | 'chat', before?: number, anchor?: string) =>
  get<{ offset: number; messages: HistorySessionData[] }>('/ai/history/page', { sessionId, type, before, anchor })

/** 兼容需要完整会话的调用方。 */
export const apiGetHistoryBySessionId = async (sessionId: string, type: 'rag' | 'chat') => {
  const res = await get<HistorySessionData[]>('/ai/get-history-by-sessionId', { sessionId, type })
  return res
}

/** 删除会话历史 */
export const apiDeleteHistory = async (sessionId: string, type: 'rag' | 'chat') => {
  const res = await del<boolean>('/ai/delete-history', undefined, { sessionId, type })
  return res
}

/** 删除会话中的指定消息 */
export const apiDeleteMessages = async (sessionId: string, type: 'rag' | 'chat', messageIndices: number[], messageIds?: string[]) => {
  const res = await del<boolean>('/ai/delete-messages', undefined, { sessionId, type, messageIndices: messageIndices.join(','), messageIds: messageIds?.join(',') })
  return res
}

/** 获取使用次数 */
export const apiGetUsage = async (type: 'rag' | 'chat') => {
  const res = await get<{ hasOwnApiKey: boolean; used: number; limit: number; remaining: number }>('/ai/usage', { type })
  return res
}

// ========== 试卷相关 API ==========

/** 获取当前可共享试卷的班级，未分班时为空。 */
export const apiGetShareClass = () => get<{ id: number; className: string } | null>('/rubric/share-class')

/** 获取我的试卷列表 */
export const apiGetMyRubrics = async () => {
  const res = await get<RubricItem[]>('/rubric/my')
  return res
}

/** 获取班级公开试卷列表 */
export const apiGetPublicRubrics = async () => {
  const res = await get<RubricItem[]>('/rubric/public')
  return res
}

/** 根据试卷ID获取题目列表 */
export const apiGetRubricSnapshot = (rubricId: number) =>
  get<{ version: number; questions: RubricQuestion[] }>(`/rubric/${rubricId}/questions/snapshot`)

/** 获取不带编辑版本的兼容题目列表 */
export const apiGetQuestionsByRubricId = async (rubricId: number) => {
  const res = await get<RubricQuestion[]>(`/rubric/${rubricId}/questions`)
  return res
}

/** 修改试卷 */
export const apiUpdateRubric = async (data: { id: number; title: string; isPrivate: boolean; classId?: number }) => {
  const res = await put<void>('/rubric/update', data)
  return res
}

/** 批量删除试卷 */
export const apiBatchDeleteRubrics = async (rubricIds: number[]) => {
  const res = await del<void>('/rubric/batch', rubricIds)
  return res
}

/** 上传题目资源图片 */
export const apiUploadResourceImage = async (file: File) => {
  const formData = new FormData()
  formData.append('file', file)
  const res = await request.post('/rubric/upload-image', formData, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
  return res.data as Result<{ url: string }>
}

/** 批量删除文件 */
export const apiBatchDeleteFiles = async (fileIds: number[]) => {
  const res = await del<void>('/files/batch', fileIds)
  return res
}

/** 删除试卷 */
export const apiDeleteRubric = async (rubricId: number) => {
  const res = await del<void>(`/rubric/${rubricId}`)
  return res
}

/** 根据Rubric生成HTML文件 */
export const apiGenerateRubricHtml = async (rubricId: number, fileName?: string, isPrivate?: boolean) => {
  const res = await post<RubricGenerateResponse>('/rubric/generate-html', {
    rubricId,
    fileName,
    isPrivate
  })
  return res
}

// ========== API Key 管理 ==========

/** 保存用户 API Key */
export const apiSaveApiKey = async (apiKey: string, channel: string) => {
  const res = await post<string>('/apikey', { apiKey, channel })
  return res
}

/** 删除用户 API Key */
export const apiDeleteApiKey = (channel: string) => del<string>('/apikey', undefined, { channel })

/** 用户单独确认后，才删除所有渠道和关联模型。 */
export const apiDeleteAllApiKeys = async () => {
  const res = await del<string>('/apikey', undefined, { all: true })
  return res
}

/** 获取用户 API Key 状态 */
export const apiGetApiKeyStatus = async () => {
  const res = await get<ApiKeyStatus>('/apikey/status')
  return res
}

/** 添加用户模型 */
export const apiAddModel = async (modelName: string, modelType: number = 1, modelChannel?: string) => {
  const res = await request.post<Result<string>>('/apikey/model', null, {
    params: { modelName, modelType, modelChannel }, timeout: 190_000
  })
  return res.data
}

/** 删除用户模型 */
export const apiDeleteModel = async (modelId: number) => {
  const res = await del<string>('/apikey/model', undefined, { modelId })
  return res
}

/** 修改用户模型（名称与渠道） */
export const apiUpdateModel = async (modelId: number, modelName: string, modelChannel?: string) => {
  const res = await request.put<Result<string>>('/apikey/model', null, {
    params: { modelId, modelName, modelChannel }, timeout: 190_000
  })
  return res.data
}

/** 设置主模型 */
export const apiSetMainModel = async (modelId: number) => {
  const res = await put<string>('/apikey/model/main', null, { modelId })
  return res
}

// ========== 用户头像管理 ==========

/** 获取头像上传路径（contentType 必传且与上传时携带的 Content-Type 头一致，OSS 签名校验要求） */
export const apiGetAvatarUploadPath = async (contentType: string) => {
  const res = await get<{ objectKey: string; uploadUrl: string }>('/user/avatar/upload-path', { contentType })
  return res
}

/** 更新用户头像 */
export const apiUpdateAvatar = async (objectKey: string) => {
  const res = await put<string>('/user/avatar', { objectKey })
  return res
}

// ========== 用户信息管理 ==========

/** 修改用户名 */
export const apiUpdateUsername = async (username: string) => {
  const res = await put<void>('/user/username', null, { username })
  return res
}

/** 修改密码 */
export const apiUpdatePassword = async (oldPassword: string, newPassword: string) => {
  const res = await put<void>('/user/password', { oldPassword, newPassword })
  return res
}

// ========== AI 解答相关 API ==========

/** AI解答题目 */
export interface SolutionReference {
  number: number
  fileId: number
  source: string
  version: string
  page?: number | null
  chunk?: number | null
  text: string
}

export interface SolutionResponse {
  receipt?: string | null
  answer: string
  explanation: string
  steps: string[]
  status?: 'SUGGESTION' | 'CONFLICT' | 'UNVERIFIED'
  checks?: string[]
  references?: SolutionReference[]
  diagnosis?: string
  covered?: string[]
  missing?: string[]
  verification?: Pick<SolutionResponse, 'answer' | 'explanation' | 'status'> | null
}

export const apiSolve = async (question: { questionText: string; questionType: string; options: string[]; useKnowledge?: boolean; verify?: boolean }, signal?: AbortSignal) => {
  const res = await request.post<Result<SolutionResponse>>('/ai/solutions', question, { timeout: 150_000, signal })
  return res.data
}

/** 兼容旧版单项解答和字符串响应协议。 */
export const apiAiSolveQuestion = async (params: {
  questionText: string
  questionType: string
  optionsJson?: string
  generateType: 'answer' | 'explanation' | 'steps' | 'all'
}, signal?: AbortSignal) => {
  // 并行解题最长等待 120 秒，保留网络传输余量；切换试卷时取消等待。
  const res = await request.post<Result<string>>('/ai/ai-solve', null, { params, timeout: 150_000, signal })
  return res.data
}

/** 创建试卷，作者身份由服务端按当前登录用户核验。 */
export const apiCreateRubric = (data: {
  title: string
  className: string
  classId?: number
  createId: number | null
  createStudentNo: string
  isPrivate: boolean
  rubrics: QuestionItem[]
}, proofSeconds?: number) => post<string>('/rubric/add-rubric', data, { proofSeconds })

/** 批量保存题目 */
export const apiBatchSaveQuestions = async (rubricId: number, questions: RubricQuestion[], version: number) => {
  const res = await post<void>(`/rubric/${rubricId}/questions/batch`, questions, { version })
  return res
}

/** 追加题目到已有试卷（仅创建者可操作） */
export const apiAppendRubricQuestions = async (rubricId: number, questions: QuestionItem[]) => {
  const res = await post<void>(`/rubric/${rubricId}/questions/append`, questions)
  return res
}

// ========== 错题本相关 API ==========

/** 添加错题 */
export const apiAddWrongQuestion = async (data: { questionId: number; rubricId: number; userAnswer?: string; version?: number; attemptId?: string }) => {
  const res = await post<void>('/wrong-question', data)
  return res
}

/** 获取错题列表（服务端分页） */
export type ReviewFilter = 'ALL' | 'REPEATED' | 'PAUSED'
export const apiGetWrongQuestions = async (page = 1, pageSize = 20, filter: ReviewFilter = 'ALL', rubricId?: number) => {
  const res = await get<WrongQuestionPage>('/wrong-question/list', { page, pageSize, filter, rubricId })
  return res
}

/** 获取今日待复习错题 */
export const apiGetTodayReviewQuestions = async () => {
  const res = await get<WrongQuestion[]>('/wrong-question/today-review')
  return res
}

/** 提交复习结果 */
export type Grade = { verdict: 'CORRECT' | 'INCORRECT' | 'PENDING'; reason: string; details: string[] }
export const apiCheckReview = (id: number, answer: string, nextReviewDate: string) =>
  post<Grade>('/wrong-question/' + id + '/check', { answer, nextReviewDate })

export const apiSubmitReviewResult = async (data: { wrongQuestionId: number; correct: boolean; nextReviewDate?: string; answer?: string }) => {
  const res = await post<void>('/wrong-question/review', data)
  return res
}

/** 删除错题 */
export const apiDeleteWrongQuestion = async (wrongQuestionId: number) => {
  const res = await del<void>(`/wrong-question/${wrongQuestionId}`)
  return res
}

/** 批量删除错题 */
export const apiBatchDeleteWrongQuestions = async (ids: number[]) => {
  const res = await del<void>('/wrong-question/batch', ids)
  return res
}

/** 获取错题统计 */
export const apiGetWrongQuestionStats = async () => {
  const res = await get<WrongQuestionStats>('/wrong-question/stats')
  return res
}

// ========== 通知相关 API ==========

/** 获取通知列表 */
export const apiGetNotifications = async () => {
  const res = await get<NotificationItem[]>('/notification/list')
  return res
}

/** 标记已读 */
export const apiMarkNotificationRead = async (id: number) => {
  const res = await put<void>(`/notification/read/${id}`)
  return res
}

/** 全部已读 */
export const apiMarkAllNotificationsRead = async () => {
  const res = await put<void>('/notification/read-all')
  return res
}

/** 删除通知 */
export const apiDeleteNotification = async (id: number) => {
  const res = await del<void>(`/notification/${id}`)
  return res
}

/** 清空通知 */
export const apiClearNotifications = async () => {
  const res = await post<void>('/notification/clear')
  return res
}
