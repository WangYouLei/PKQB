import { browserSuite } from '../../../scripts/layout-checks.mjs'
import { createApp, h, nextTick } from 'vue'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { useUserStore } from '@/stores/user'
import request from '@/api/request'
import Login from '@/views/Login.vue'
import Register from '@/views/Register.vue'
import { useToast } from '@/composables/useToast'
import { clearSession } from '@/utils/session'
import MyFiles from '@/views/MyFiles.vue'
import ClassFiles from '@/views/ClassFiles.vue'
import AIChat from '@/views/AIChat.vue'
import RAGChat from '@/views/RAGChat.vue'
import RubricUpload from '@/views/RubricUpload.vue'
import KBUpload from '@/views/KBUpload.vue'
import Settings from '@/views/Settings.vue'
import WrongQuestionBook from '@/views/WrongQuestionBook.vue'
import StudyRoom from '@/views/StudyRoom.vue'
import Today from '@/views/Today.vue'
import Library from '@/views/Library.vue'
import Teaching from '@/views/Teaching.vue'
import RetestRoom from '@/views/RetestRoom.vue'
import '@/style.css'
import '@/styles/learning.css'

const checks = []
const errors = []
const attempts = []
const reviews = []
let listRequests = 0
const accountActions = []
const registrations = []
const streams = []
const submitted = []
const result = document.getElementById('result')
const scope = document.getElementById('app')
const taskId = '01234567-89ab-cdef-0123-456789abcdef'
const pixel = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw=='
const paper = { title: '物理练习', createId: 7, id: 3, questionCount: 1, isPrivate: true, classId: 1, className: '原班' }
const subject = {
  questionType: 'single_choice', questionText: '一加一是多少？', optionsJson: '["一","二"]',
  answer: 'B', id: 99, rubricId: 3, explanation: '相加得到二',
  resources: [{ type: 'option_image', label: 'A', url: pixel }, { type: 'answer_image', url: pixel },
    { type: 'explanation_image', url: pixel }]
}
const card = {
  ...subject, id: 42, questionId: 99, rubricTitle: paper.title, userAnswer: 'A', sourceVersion: 7,
  nextReviewDate: '2026-01-03', reviewCount: 0, consecutiveCorrect: 0, masteryLevel: 0
}
const messages = (n, label) => [
  { id: 'q' + n, role: 'user', timestamp: 10, content: label + '问题' },
  { id: 'a' + n, role: 'assistant', timestamp: 11, content: label + '回答' }
]
const parsed = { ...subject, question: subject.questionText, options: ['一', '二'], calculationSteps: [] }
const task = { taskId, fileName: '章节练习.pdf', status: 'SUCCESS', createTime: '2026-01-02T03:04:05', message: '已处理' }
const ok = data => ({ code: 200, data, message: '已完成' })
const status = {
  channels: [{ value: 'openai', label: 'OpenAI', vision: true }],
  configuredChannels: ['openai'], hasOwnApiKey: true, mode: 'PERSONAL', apiKeyStatus: { openai: true },
  allModels: [{ id: 8, modelName: 'offline-model', modelType: 0, modelChannel: 'openai' }],
  modelCount: 1, maxModelCount: 4
}

// 使用真实 API 包装和页面，只在 HTTP 传输层提供离线响应。未知请求视为失败。
const retestEntry = { id:'due', topic:'不放回抽样', start:'2026-01-02', end:'2026-01-06', started:false }
const retest = { entry:retestEntry, revision:0, text:'抽出后还剩几只球？', options:['1','2','3','4'], hints:[] }
const retried = []
let showRetest = false
let paperCopy
let currentSession
let textOnly = false
let variantDraft
const tutorRequests = []
const crops = []
const adoptions = []
let classMode = false
let teaching = false
let classroomTask
const member = () => ({ classId: 2, className: '现在的班级', teacher: teaching })
const membershipPaper = { ...paper, classId: 2, isPrivate: false }
function freshSession() {
  return { id: classMode ? 'shared' : 'mine', rubricId: 3, own: !classMode, paperVersion: 7, latestVersion: 7,
    assignmentId: '', title: paper.title, state: 'ACTIVE', revision: 0, position: 1, total: 1,
    prompt: { id: 99, revisionId: 'question-7', questionType: subject.questionType, topic: '加法',
      questionText: subject.questionText, optionsJson: subject.optionsJson, resources: textOnly ? [] : subject.resources.slice(0, 1) },
    answer: '', hintLevel: 0, marks: [], counts: { independent: 0, assisted: 0, wrong: 0, pending: 0, revealed: 0 } }
}
function respond({ url, params, data, method }) {
  switch (url) {
    case '/auth/register':
      registrations.push(JSON.parse(data))
      return ok(null)
    case '/auth/login': {
      const login = JSON.parse(data)
      if (login.password !== 'offline-pass') return { code:403, message:'学号或密码错误' }
      return ok({ token:'test-personal', username:'小林', studentNo:login.studentNo, userId:22, classId:null, className:null })
    }
    case '/files/my':
    case '/files/class/public': return ok([])
    case '/rubric/my': return ok(teaching ? [membershipPaper] : paperCopy ? [paper, paperCopy] : [paper])
    case '/learning/papers/3/copy': paperCopy = { ...paper, title:'物理练习 · 副本', id:4 }; return ok({ rubricId:4 })
    case '/rubric/4/questions/snapshot': return ok({ version:0, questions:[{ ...subject, id:100, rubricId:4 }] })
    case '/rubric/public': return ok([{ ...paper, isPrivate: false, createId: 8 }])
    case '/membership': return ok(member())
    case '/rubric/share-class': return ok({ id: 2, className: '现在的班级' })
    case '/rubric/3/questions/snapshot': return ok({ version: 7, questions: [subject] })
    case '/learning/retests/visit': return ok({ today:'2026-01-02', due:showRetest ? [retestEntry] : [], upcoming:[], recent:[],
      stats:{ eligible:showRetest ? 1 : 0, covered:1, submitted:0, opened:0, independent:0, correct:0, assisted:0, revealed:0, closed:0, absent:0 } })
    case '/learning/retests/due/open': return ok({ ...retest, hints:[...retest.hints] })
    case '/learning/retests/due/hint':
      assert(JSON.parse(data).level === 1, '按顺序请求提示')
      retest.hints.push('更新抽取总数')
      retest.revision++
      return ok({ ...retest, hints:[...retest.hints] })
    case '/learning/retests/due/submit': {
      retried.push(JSON.parse(data))
      if (retried.length === 1) return {code:503, message:'同步暂时失败'}
      retest.solution = {selection:retried[1].answer, answer:'B', explanation:'原来三只球，取走一只还剩两只', verdict:'CORRECT'}
      return ok({ ...retest, hints:[...retest.hints] })
    }
    case '/learning/today': return ok({ today: '2026-01-02', member: member(), active: [], completed: [], tasks: [],
      papers: [], topics: [], due: 0, drafts: 0 })
    case '/learning/sample': return ok({ rubricId: 3 })
    case '/learning/bank': return method === 'post' ? ok('question-7') :
      ok([{ id: 'question-7', topic: '加法', text: '一加一是多少？', type: 'single_choice', seen: true, needsReview: true }])
    case '/learning/bank/compose': {
      assert(JSON.parse(data).ids.join() === 'question-7', '组卷使用收藏时的题目版本')
      return ok({ rubricId: 3 })
    }
    case '/teaching/assignments':
      if (method === 'get') return ok(classroomTask ? [classroomTask] : [])
      classroomTask = { ...JSON.parse(data), id: 'task', total: 1, withdrawn: false, ended: false }
      return ok(classroomTask)
    case '/teaching/assignments/task':
      if (method === 'delete') { classroomTask.withdrawn = true; return ok(null) }
      return ok({ task: classroomTask, students: [{ name: '测试同学', userId: 7, submitted: 1, independent: 1,
        assisted: 0, wrong: 0, revealed: 0, pending: 0 }], questions: [{ position: 1, topic: '加法', submitted: 1, independent: 1, wrong: 0 }] })
    case '/practice/sessions/mine/questions/1/explain': {
      const scope = JSON.parse(data)
      tutorRequests.push(scope)
      if (tutorRequests.length === 3) return ok({ status:'SUGGESTION', answer:'B', explanation:'验算结果等于二',
        steps:['相加得二'], receipt:'tutor-idea', checks:[] })
      return ok({ answer: 'A', status: 'CONFLICT', explanation:'逐一相加', steps:['加上一个一'], checks:['与原题答案冲突'],
        covered:['列式'], missing:['单位'], diagnosis:'可能漏读条件', verification: { answer:'B', explanation:'独立推导', status:'SUGGESTION' },
        references: scope.useKnowledge ? [{ number:1, fileId:12, source:'算术.pdf', version:'original', page:7, text:'讲义示例' }] : [] })
    }
    case '/practice/sessions/mine/questions/1/variant':
      return ok({ question:'两个二相加得几？', questionType:'single_choice', options:['四','六'], explanation:'2+2=4',
        origin:{ locator:'AI 生成的同类题', originalAnswer:'', suggestedAnswer:'A', confirmed:false }, topic:'加法', answer:'A', resources:[] })
    case '/learning/drafts': {
      const draft = JSON.parse(data)
      variantDraft = { draft:{ id:'new-question', title:draft.title, revision:1, sourceName:'' }, items:draft.items }
      return ok(variantDraft)
    }
    case '/learning/solutions/tutor-idea/adopt':
      adoptions.push(url)
      return ok(null)
    case '/learning/drafts/proof': {
      const origin = { page:3, region:{ left:41, top:102, right:702, bottom:690 }, locator:'原件第 3 页', originalAnswer:'A', confirmed:true }
      const q = { ...parsed, question:'首次识别题面', answer:'A', origin }
      return ok({ draft:{ id:'proof', title:'对照卷', revision:1, sourceName:'原卷.pdf', expiresAt:'2026-02-21T00:00:00' },
        items:[{ original:q, current:q }] })
    }
    case '/learning/drafts/proof/pages/3':
      return new Blob([Uint8Array.from(atob(pixel.split(',')[1]), ch => ch.charCodeAt(0))], { type:'image/gif' })
    case '/learning/drafts/proof/recognize':
      crops.push(JSON.parse(data))
      return ok(taskId)
    case '/learning/drafts/new-question': return ok(variantDraft)
    case '/ai/solutions': return ok({ status:'CONFLICT', answer:'B', checks:['选项与推导冲突'], explanation:'冲突', steps:[] })
    case '/practice/sessions': currentSession = freshSession(); return ok(currentSession)
    case '/practice/sessions/shared':
    case '/practice/sessions/mine': return ok(currentSession)
    case '/practice/sessions/shared/progress':
    case '/practice/sessions/mine/progress': {
      const cmd = JSON.parse(data)
      currentSession = { ...currentSession, revision: currentSession.revision + 1, answer: cmd.answer, hintLevel: cmd.hintLevel }
      return ok(currentSession)
    }
    case '/practice/sessions/shared/attempts':
    case '/practice/sessions/mine/attempts': {
      const body = JSON.parse(data)
      attempts.push(body)
      if (attempts.length === 1) return { code: 503, message: '暂时无法保存' }
      if (attempts.length === 3) {
        currentSession = { ...currentSession, revision: 3, answer: 'B' }
        return { code: 409, message: '另一窗口已修改' }
      }
      currentSession = { ...currentSession, answer: body.answer, grade: { verdict:'INCORRECT', reason:'请重新计算', details:[] },
        solution: { ...subject, resources: subject.resources.slice(1) }, marks: [{ position: 1, verdict: 'INCORRECT', hintLevel: 0 }],
        state: 'FINISHED', latestVersion: 8, revision: 1, counts: { ...currentSession.counts, wrong: 1 } }
      return ok(currentSession)
    }
    case '/wrong-question/pending':
      return ok([{ title:'待自评的题', rubricId:3, sessionId:'mine', position:1, submittedAt:'2026-01-01T00:00:00' }])
    case '/wrong-question/list':
      listRequests++
      if (params.filter === 'REPEATED') return ok({ total:1, list:[{...card, wrongCount:2}] })
      if (params.filter === 'PAUSED') return ok({ total:0, list:[] })
      return ok({ total: 2, list: [card, { ...card, id: 43, sourceVersion: null, resources: [] }] })
    case '/wrong-question/stats': return ok({ totalCount: 2, todayReviewCount: 1 - reviews.length, masteredCount: 0, learningCount: 2 })
    case '/wrong-question/today-review': return ok([card])
    case '/wrong-question/42/notebook':
    case '/wrong-question/43/notebook':
    case '/wrong-question/41/notebook': return ok({ note:{reason:'UNSET',note:'',paused:false}, history:[],
      first:{ sessionId:'earlier', position:1, answer:'A', submittedAt:'2026-01-01T02:00:00', verdict:'INCORRECT', hintLevel:1 },
      latest:{ sessionId:'mine', position:1, answer:'B', submittedAt:'2026-01-02T03:00:00', verdict:'CORRECT', hintLevel:0 } })
    case '/practice/sessions/mine/questions/1/recheck':
    case '/practice/sessions/earlier/questions/1/recheck':
      return ok({ correctedVersion:8, message:'已暂停原版错题复习' })
    case '/wrong-question/42/check': return ok({ verdict:'CORRECT', reason:'与参考答案一致', details:[] })
    case '/wrong-question/review': reviews.push(JSON.parse(data)); return ok(null)
    case '/user/password':
    case '/auth/logout': accountActions.push(url); return ok(null)
    case '/ai/tasks/recent': return ok([task])
    case '/ai/rubric-parse-task/' + taskId: return ok({ ...task, result: [parsed] })
    case '/ai/kb-upload-task/' + taskId: return ok({ ...task, message: '资料已收录' })
    case '/rubric/add-rubric': submitted.push(JSON.parse(data)); return ok('已保存')
    case '/ai/usage': return ok({ hasOwnApiKey: false, used: 0, remaining: 10, limit: 10 })
    case '/ai/get-historyList': return ok(['session1'])
    case '/ai/history/page':
      if (params.before === 2 && params.anchor === 'q2') return ok({ offset: 0, messages: messages(1, '更早的') })
      return ok({ offset: 2, messages: messages(2, '最近的') })
    case '/apikey/status': return ok(status)
    default: throw new Error('缺少离线响应 ' + url)
  }
}

request.defaults.adapter = async config => {
  try {
    return { data: respond(config), status: 200, statusText: 'OK', headers: {}, config }
  } catch (error) {
    errors.push(error.message)
    throw error
  }
}

window.fetch = async (url, init) => {
  if (!['/api/ai/query', '/api/ai/rag-query'].includes(url)) throw new Error('未知流式请求')
  streams.push({ url, body: JSON.parse(init.body) })
  const receipt = { committed: true, replyId: 'new-a', userId: 'new-q', timestamp: 30, userTimestamp: 29 }
  return new Response('data: "离线答复"\n\ndata: ' + JSON.stringify(receipt) + '\n\n',
    { headers: { 'Content-Type': 'text/event-stream' } })
}
window.alert = () => {}
window.confirm = () => true
window.addEventListener('error', event => errors.push(event.message))
window.addEventListener('unhandledrejection', event => errors.push(String(event.reason)))

const routes = [MyFiles, ClassFiles, AIChat, RAGChat, RubricUpload, KBUpload, Settings, WrongQuestionBook]
  .map((component, index) => ({ path: '/' + index, component }))
routes.push({ path: '/retest/:id', component: RetestRoom, props:true })
routes.push({ path: '/practice/:rubricId', component: StudyRoom }, { path: '/today', component: Today },
  { path: '/library', component: Library }, { path: '/teaching', component: Teaching })
routes.push({ path: '/rubric-upload', component: RubricUpload, props: to => ({ draftId:to.query.draft }) })
routes.push({ path:'/login', component:Login }, { path:'/register', component:Register }, { path:'/', redirect:'/today' })
const router = createRouter({ history: createMemoryHistory(), routes })
const pinia = createPinia()
const app = createApp({ render: () => h(RouterView) })
app.config.errorHandler = error => errors.push(String(error))
app.use(pinia)
useUserStore(pinia).$patch({ userId: 7, username: '测试同学', studentNo: '007', classId: 1, className: '旧班级' })

const one = selector => scope.querySelector(selector)
const has = text => scope.textContent.includes(text)
const button = label => [...scope.querySelectorAll('button')].find(node => node.textContent.trim() === label)
const tick = async () => {
  await nextTick()
  await new Promise(resolve => setTimeout(resolve, 5))
}
function assert(condition, label) {
  if (!condition) throw new Error(label)
}
async function waitFor(test, label) {
  for (let i = 0; i < 70; i++) {
    if (errors.length) throw new Error(errors.join(', '))
    if (test()) return
    await tick()
  }
  throw new Error('等待超时 ' + label)
}
async function click(getNode, label) {
  await waitFor(() => getNode() && !getNode().disabled, label)
  getNode().click()
  await tick()
}
const press = label => click(() => button(label), label)
const hit = selector => click(() => one(selector), selector)
function type(selector, value) {
  const field = one(selector)
  assert(field, '缺失输入框 ' + selector)
  field.value = value
  field.dispatchEvent(new Event('input', { bubbles: true }))
}
async function visit(index, query = {}) {
  await router.push({ path: '/' + index, query })
  await tick()
}

async function exercise(shared) {
  classMode = shared
  await visit(shared ? 1 : 0)
  await press(shared ? '班级试卷' : '我的试卷')
  await press(shared ? '背题' : '背题与编辑')
  await waitFor(() => one('.review-mode .option-image') && one('.review-mode .solution-image'), '背题配图')
  assert(!!button('修改题目') === !shared, '编辑权限')
  await hit('.back-btn')
  if (!shared) {
    await press('更多')
    await press('标题与分享')
    await waitFor(() => has('现在的班级'), '重新公开时查询实时班级')
    await press('取消')
  }
  await hit('.rubric-card')
  await waitFor(() => one('.option-item'), '练习选项')
  assert(!one('.solution-image'), '作答前隐藏答案配图')
  await hit('.option-item')
  assert(one('.option-item.selected') && !one('.solution-image'), '选择后允许修改')
  await press('提交答案')
  if (!shared) {
    await press('重试提交')
    await waitFor(() => one('.option-item.wrong') && one('.option-item.correct'), '选项判分')
    assert(scope.querySelectorAll('.solution-image').length === 2, '揭晓答案图与解析图')
    assert(attempts.length === 2 && attempts[0].attemptId && attempts[0].attemptId === attempts[1].attemptId, '重试标识')
    assert(attempts[0].position === 1 && attempts[0].answer === 'A' && currentSession.paperVersion === 7, '原卷快照及提交内容')
    await press('收藏这道题')
    await waitFor(() => has('已收藏'), '收藏题目')
    await press('按新版答案复核')
    await waitFor(() => has('原判错误中有 1 题已更正') && one('.numbers .corrected'), '更正须反映在答题卡和小结')
    assert(!one('.numbers .INCORRECT') && !one('.option-item.wrong') && has('原卷旧版答案（已更正）'), '不能继续以错题样式展示已更正答案')
    checks.push('练习复核与历史成绩')
  } else {
    assert(has('另一窗口已修改') && !button('重试提交') && !button('收藏这道题'), '新进度不能被覆盖，共享卷不可收藏')
    await press('读取最新进度')
    assert(has('本地第 1 题的输入') && one('.option-item.selected b').textContent === 'B', '分开展示新旧答案')
    await press('使用已同步进度')
  }
  checks.push(shared ? '班级练习与并发冲突' : '个人练习与失败重试')
}

async function tutor() {
  textOnly = true
  classMode = false
  await router.push('/practice/3')
  await waitFor(() => one('.option-item'), '题内答疑文字题')
  assert(!button('讲解我的作答'), '提交前不展示讲解')
  await hit('.option-item')
  await press('提交答案')
  await press('讲解我的作答')
  await waitFor(() => has('与原题答案冲突') && has('可能漏读条件'), '冲突与可能的错因')
  assert(!has('讲义示例') && !tutorRequests[0].useKnowledge && !tutorRequests[0].verify, '默认不使用资料或复核')
  for (const box of scope.querySelectorAll('.study-tutor input')) box.click()
  await press('重新讲解')
  await waitFor(() => has('讲义示例') && has('第 7 页') && has('独立推导'), '同版原文定位和独立复核')
  assert(tutorRequests[1].useKnowledge && tutorRequests[1].verify && !tutorRequests[1].answer, '仅传范围')
  assert(!button('采纳这次讲解'), '冲突解答不可计为采纳')
  await press('重新讲解')
  await press('采纳这次讲解')
  await waitFor(() => has('已采纳这次讲解'), '主动确认采纳')
  assert(!button('采纳这次讲解') && adoptions.length === 1 && currentSession.grade.verdict === 'INCORRECT', '不重复计量，不改写首次判分')
  checks.push('明确采纳与判分隔离')
  await press('生成同类题')
  await waitFor(() => has('两个二相加得几？'), '同类题预览')
  assert(!has('2+2=4'), '预览不提前揭晓')
  await press('保存为私人草稿并校对')
  await waitFor(() => has('AI 生成的同类题') && has('还有 1 题没有确认答案'), '同类题校对')
  assert(!variantDraft.items[0].current.origin.confirmed, '模型答案未自动采纳')
  await press('单题 AI 建议')
  await waitFor(() => has('选项与推导冲突'), '冲突阻止一键采纳')
  assert(!button('采用到校对稿'), '未核验建议不可采纳')
  textOnly = false
  checks.push('题内讲解、引用与复核', '同类题校对与冲突阻断')
}

async function workspace() {
  classMode = false
  await router.push('/today')
  await waitFor(() => has('试做 3 题'), '新用户体验')
  await hit('.hero-actions button')
  await press('给我一点提示')
  await waitFor(() => has('再看一步') && !one('.solution-image'), '分步提示')
  assert(currentSession.hintLevel === 1, '保存提示级别')
  await router.push('/library?scope=bank')
  await press('选本页错题和提示题')
  await press('组卷并练习')
  await waitFor(() => one('.option-item'), '进入组卷')
  checks.push('今日学习、提示和组卷')
  teaching = true
  await router.push('/teaching')
  await waitFor(() => one('select option:nth-child(2)'), '可用班级试卷')
  one('select').selectedIndex = 1
  one('select').dispatchEvent(new Event('change', { bubbles: true }))
  type('input[maxlength="200"]', '第一章测试')
  type('input[type="date"]', '2027-02-28')
  await press('发布作业')
  await press('查看进度')
  await waitFor(() => has('逐题统计') && has('测试同学'), '教学报告')
  await press('撤回')
  assert(classroomTask.withdrawn && !has('逐题统计'), '撤回作业')
  teaching = false
  checks.push('发布、统计和撤回作业')
}

async function delayed() {
  showRetest = true
  await router.push('/today')
  await waitFor(() => has('独立试一题'), '到期复测')
  assert(!has('抽出后还剩几只球'), '打开复测前不提前展示题目')
  await hit('.retests a.learn-line')
  await waitFor(() => has('抽出后还剩几只球'), '打开复测')
  assert(!has('还剩两只'), '正式作答前不提前展示解析')
  await press('给我一点提示')
  await waitFor(() => has('更新抽取总数'), '复测分步帮助')
  await hit('.options .choice:nth-child(2)')
  await press('提交复测答案')
  await press('重试提交')
  await waitFor(() => has('提示后答对') && has('还剩两只'), '区分提示后的正确作答')
  assert(retried[0].attemptId && retried[0].attemptId === retried[1].attemptId && retried[1].revision === 1, '复测幂等重试')
  assert(!button('提交复测答案'), '已完成复测只回顾')
  showRetest = false
  checks.push('同类题延迟复测与重试')
}

async function chat(rag) {
  await visit(rag ? 3 : 2)
  await hit('.session-item')
  await waitFor(() => has('最近的回答'), '最近的消息')
  await press('查看更早的消息')
  await waitFor(() => has('更早的回答') && !button('查看更早的消息'), '向前翻页')
  type('.chat-input', '再问一题')
  await hit('.send-btn')
  await waitFor(() => has('离线答复'), '流式答复')
  const sent = streams.at(-1)
  assert(sent.url === (rag ? '/api/ai/rag-query' : '/api/ai/query') && sent.body.includeReceipt, '会话类型及回执')
  checks.push(rag ? '知识库聊天' : '普通聊天')
}

async function proofread() {
  await router.push('/rubric-upload?draft=proof')
  await waitFor(() => has('首次识别题面') && has('还有 0 题没有确认答案'), '已保存的私人校对稿')
  await press('对照原文')
  await waitFor(() => one('.sheet img')?.naturalWidth, '本人可见的原件页')
  await press('只重识别选区')
  await waitFor(() => button('替换当前题并重新核对'), '局部识别的候选')
  assert(crops.length === 1 && crops[0].page === 3 && crops[0].region.left === 41 &&
    crops[0].region.bottom === 690 && crops[0].requestId, '只传已保存的页码、框选区域和幂等号')
  assert(has('首次识别题面'), '局部识别不会自动改题')
  await press('替换当前题并重新核对')
  await waitFor(() => has(subject.questionText) && has('还有 1 题没有确认答案'), '替换后取消旧答案确认')
  await press('恢复首次提取')
  await waitFor(() => has('首次识别题面') && !has(subject.questionText), '恢复原始题面')
  assert(has('还有 1 题没有确认答案'), '还原后需再次核对')
  checks.push('原件对照、局部识别与撤销')
}

async function uploads() {
  await visit(4, { task: taskId })
  await press('查看结果')
  await waitFor(() => has(subject.questionText), '恢复试题')
  await press('上传题目')
  await waitFor(() => has('现在的班级'), '读取最新班级')
  type('input[placeholder="请输入试卷标题"]', '离线试卷')
  await press('确定上传')
  await waitFor(() => submitted.length === 1, '保存恢复的试题')
  assert(submitted[0].classId === 2 && submitted[0].rubrics.length === 1, '按当前班级编号创建')
  await visit(5, { task: taskId })
  const picker = one('input[type="file"]')
  const file = new File(['class-notes'], '随堂笔记.pptx')
  function choose(item) {
    const transfer = new DataTransfer()
    transfer.items.add(item)
    picker.files = transfer.files
    picker.dispatchEvent(new Event('change', { bubbles: true }))
  }
  choose(file)
  await waitFor(() => has(file.name), '选中课件')
  assert(!picker.value, '原生文件选择值已重置')
  await press('移除')
  choose(file)
  await waitFor(() => has(file.name), '再次选择同一个文件')
  choose(new File([], '空白文档.txt'))
  await waitFor(() => has('文件为空') && !has(file.name), '无效选择不会提交上次的文件')
  checks.push('选择、移除与重新选择文档')
  await press('查看结果')
  await waitFor(() => has('资料已收录'), '恢复知识库结果')
  checks.push('上传草稿与班级归属', '知识库任务恢复')
}

async function review() {
  await visit(7)
  await waitFor(() => has('历史记录未保存配图版本'), '旧错题的配图提示')
  await hit('.wrong-question-card:first-child .wq-header')
  await hit('.wrong-question-card:last-child .wq-header')
  assert(scope.querySelectorAll('.solution-image').length === 2, '错题列表仅显示已冻结的配图')
  await press('今日复习')
  await waitFor(() => one('.review-options .option-image'), '复习时显示选项配图')
  assert(!one('.solution-image'), '复习时先隐藏答案')
  await hit('.review-options .option-item:nth-child(2)')
  await press('确认答案')
  await waitFor(() => has('答对了'), '服务端复习预览')
  assert(scope.querySelectorAll('.solution-image').length === 2, '复习揭晓后显示两张配图')
  await press('答对了')
  assert(reviews.length === 1 && reviews[0].wrongQuestionId === 42 && reviews[0].correct
    && reviews[0].nextReviewDate === card.nextReviewDate, '复习结果绑定计划日期')
  await press('全部错题')
  await waitFor(() => listRequests === 2, '复习完成后刷新错题列表')
  checks.push('错题快照与复习')
  await waitFor(() => has('首次作答') && has('最近作答') && has('回到原卷第 1 题'), '首次和最近一次作答')
  await press('按新版答案复核')
  await waitFor(() => has('新版已确认原作答正确') && has('第 8 版'), '按解答新版确认更正')
  checks.push('按原始作答复核更正')
  await press('反复答错')
  await waitFor(() => scope.querySelectorAll('.wrong-question-card').length === 1 && has('共 1 题'), '反复答错筛选')
  await press('已暂停或存疑')
  await waitFor(() => has('当前筛选条件下没有题目'), '存疑筛选')
  await press('待核对')
  await waitFor(() => has('待自评的题') && has('去核对'), '单独展示待自评作答')
  assert(one('a.learn-btn')?.getAttribute('href')?.includes('position=1'), '核对链接包含题号')
  checks.push('作答溯源与错题筛选')
  await visit(0)
  await press('我的试卷')
  await press('更多')
  await press('编辑副本')
  await waitFor(() => one('.edit-mode .edit-textarea') && has('物理练习 · 副本'), '打开私人副本编辑')
  assert(paperCopy.id !== paper.id && paper.title === '物理练习', '原卷未覆盖')
  await hit('.back-btn')
  checks.push('创建并编辑私人副本')
}

async function passwordChange() {
  localStorage.setItem('token', 'offline-session')
  type('input[placeholder="请输入原密码"]', 'offline-old')
  type('input[placeholder="请输入新密码"]', 'offline-new')
  await press('修改密码')
  await waitFor(() => one('[autocomplete="current-password"]'), '改密后回到登录页')
  assert(accountActions.join() === '/user/password,/auth/logout', '改密成功后清除登录 Cookie')
  assert(!localStorage.getItem('token') && !useUserStore(pinia).userId, '清除当前用户信息')
  checks.push('修改密码后重新登录')
}

async function access() {
  for (const name of ['', '  高二三班  ']) {
    await hit('a[href$="/register"]')
    await waitFor(() => one('[autocomplete="new-password"]'), '切换到注册页')
    type('input[name=username]', '小林')
    type('input[name=studentNo]', 'lin22')
    type('input[name=password]', 'offline-pass')
    type('input[name=className]', name)
    await hit('button[type=submit]')
    await waitFor(() => has('欢迎回来'), '注册后回到登录页')
    const submitted = registrations.at(-1)
    assert(submitted.className === name.trim() && submitted.classId === null, '注册不能直接设置班级')
    const message = useToast().messages.value.at(-1)?.message
    assert(message?.includes(name ? '待审核' : '个人账号注册成功'), '个人模式和入班申请要分别提示')
  }
  assert(registrations.length === 2, '每次注册只提交一次')
  checks.push('个人注册与入班申请')
  type('input[name=studentNo]', 'lin22')
  type('input[name=password]', 'wrong-pass')
  await hit('button[type=submit]')
  await waitFor(() => has('学号或密码错误') && !useUserStore(pinia).isLoggedIn, '失败后保留表单和错误说明')
  type('input[name=password]', 'offline-pass')
  await hit('button[type=submit]')
  await waitFor(() => router.currentRoute.value.path === '/today', '登录后回到学习入口')
  assert(useUserStore(pinia).userId === 22 && !useUserStore(pinia).classId, '个人模式登录不依赖班级')
  clearSession('test-personal')
  checks.push('登录失败与个人模式登录')
}

async function run() {
  await router.push('/0')
  app.use(router)
  await router.isReady()
  app.mount(scope)
  await exercise(false)
  await exercise(true)
  await workspace()
  await delayed()
  await tutor()
  await chat(false)
  await chat(true)
  await uploads()
  await proofread()
  await review()
  await visit(6)
  await hit('.advanced-options summary')
  await hit('button[title="修改模型名称和渠道"]')
  await waitFor(() => one('[role="dialog"] .form-input')?.value === 'offline-model', '模型编辑弹窗')
  await hit('.modal-close')
  assert(!one('[role="dialog"]') && one('#key-channel')?.value === 'openai', '设置页渠道和弹窗')
  checks.push('设置与模型编辑')
  await passwordChange()
  await access()
  app.unmount()
  await tick()
  assert(!errors.length, errors.join(', '))
  result.textContent = 'PASS ' + checks.join(' · ')
}

// 页面宽度检查复用上面的离线接口，并使用实际产品路由、顶部导航和长标题。
async function layout(check) {
  const { default: production } = await import('@/router')
  const nav = createRouter({ history:createMemoryHistory(), routes:production.options.routes })
  paper.title = '概率与统计 · 条件概率专项练习'
  paper.className = member().className
  showRetest = teaching = true
  currentSession = freshSession()
  currentSession.prompt.questionText = '从数学社等可能抽取一名成员，抽到物理社成员的概率是多少？'
  const adapter = request.defaults.adapter
  request.defaults.adapter = async config => {
    if (config.url === '/learning/today') return { status:200, headers:{}, config,
      data:ok({ today:'2026-01-02', member:member(), active:[{...currentSession, submitted:0}],
        completed:[], tasks:[], papers:[], topics:[], due:3, drafts:1 }) }
    return adapter(config)
  }
  await nav.push('/today')
  app.use(nav)
  await nav.isReady()
  app.mount(scope)
  const pages = [
    ['/today', () => has('继续练习')],
    ['/practice/3?session=mine', () => one('.option-item')],
    ['/retest/due', () => one('.options .choice')],
    ['/wrong-question', () => one('.wrong-question-card')],
    ['/rubric-upload', () => has('章节练习.pdf')],
    ['/library?scope=mine', () => has('我的资料') && has('批量管理')],
    ['/teaching', () => has('发布作业') && !one('.learn-error')],
    ['/settings', () => one('.advanced-options')],
    ['/login', () => one('[autocomplete="current-password"]')],
    ['/register', () => one('[autocomplete="new-password"]')]
  ]
  for (const [path, ready] of pages) {
    if (nav.currentRoute.value.fullPath !== path) await nav.push(path)
    await waitFor(ready, path)
    await tick()
    assert(!errors.length, errors.join(', '))
    await check(path)
  }
  app.unmount()
}
browserSuite({ run, layout, count:10, result })
