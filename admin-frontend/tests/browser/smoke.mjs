import { browserSuite } from '../../../scripts/layout-checks.mjs'
import { createApp, h, nextTick } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { createPinia } from 'pinia'
import request from '@/api/request'
import { useAuthStore } from '@/stores/auth'
import Layout from '@/views/Layout.vue'
import AdminMembership from '@/views/AdminMembership.vue'
import AdminLearning from '@/views/AdminLearning.vue'
import '@/style.css'

// 打开真实管理页面，所有请求只由当前脚本响应。测试身份和数据不会提交到任何服务。
const scope = document.querySelector('#app')
const result = document.querySelector('#result')
const errors = []
const checks = []
const person = { id:5, userId:5, studentNo:'fake-8', classId:2, username:'离线成员', className:'测试二班' }
let pending = [{ ...person, id:'request', createdAt:'2026-01-02T10:00:00' }]
let teachers = []
let retry = false
let revoked = ''
let stale
let disconnected = false
const report = {
  start:'2026-02-01', end:'2026-03-02', first:{ started:4, finished:3 },
  attempts:{ submitted:10, independent:3, assisted:2, wrong:2, corrected:1, pending:2, assessed:1, revealed:1 },
  retests:{ first:'2026-01-24', last:'2026-02-22', participants:3,
    stats:{ eligible:8, covered:6, opened:5, submitted:4, independent:3, correct:2, assisted:1, revealed:1, closed:6, absent:1 } },
  workflow:{ resumed:5, failed:1, proofed:2, items:8, proofMs:360000 },
  solutions:[{ purpose:'TUTOR', review:true, samples:4, suggested:2, conflicts:1, unverified:1, failed:0, rounds:8, adopted:2,
    units:6, elapsedMs:7200 }]
}
function assert(value, reason) { if (!value) throw new Error(reason) }
function respond({ url, params, data, method }) {
  switch (url) {
    case '/admin/membership/applications': return pending
    case '/admin/membership/applications/request':
      assert(method === 'put' && JSON.parse(data).approve, '批准操作没有绑定申请编号')
      pending = []
      return null
    case '/admin/user/page':
      assert(params.keyword === 'fake-8', '未按学号搜索')
      return { records:[person] }
    case '/admin/membership/teachers':
      if (method === 'get') return teachers
      const command = JSON.parse(data)
      assert(method === 'put' && command.userId === 5 && command.classId === 2, '错误的班级或账号')
      teachers = command.enabled ? [person] : []
      return null
    case '/admin/learning/overview':
      if (params.days === 90 && !retry) { retry = true; return undefined }
      if (params.days === 7) return { ...report, solutions:[], retests:{ ...report.retests, stats:{ eligible:0 } },
        first:{ started:0, finished:0 } }
      return report
    default: throw new Error('未知接口 ' + url)
  }
}
request.defaults.adapter = async config => {
  if (config.url === '/admin/auth/login') {
    assert(!config.headers.token, '登录请求不应夹带上次的管理凭证')
    const { username } = JSON.parse(config.data)
    return { config, status:200, headers:{}, data:username === 'bad' ? { code:401, message:'用户名或密码错误' } :
      { code:200, data:{ username, token:'test-' + username, userId:7, role:1 } } }
  }
  if (config.url === '/admin/auth/logout') {
    if (disconnected) throw new Error('模拟断网')
    revoked = config.headers.token
    return { config, status:200, headers:{}, data:{ code:200 } }
  }
  if (config.url === '/admin/delayed') return new Promise((_, reject) => {
    stale = () => reject({ config, response:{ status:401, data:{ code:401, message:'旧凭证已过期' } } })
  })
  try {
    assert(config.headers.token === 'test-admin', '没有使用当前管理端凭证')
    const data = respond(config)
    return { config, status:200, statusText:'OK', headers:{}, data:data === undefined
      ? { code:503, message:'离线模拟失败' } : { code:200, data } }
  } catch (e) { errors.push(e.message); throw e }
}
window.confirm = () => true
window.addEventListener('error', e => errors.push(e.message))
window.addEventListener('unhandledrejection', e => errors.push(String(e.reason)))
const router = createRouter({ history:createMemoryHistory(), routes:[
  { path:'/login', component:{ render:() => h('p', '请登录') } },
  { path:'/', component:Layout, children:[
    { path:'membership', component:AdminMembership }, { path:'learning', component:AdminLearning },
    ...['users','classes'].map(path => ({ path, component:{ render:() => null } }))
  ] }
] })
const app = createApp({ render:() => h(RouterView) })
app.config.errorHandler = err => errors.push(String(err))
app.use(createPinia())
const has = text => scope.innerText.includes(text)
const tick = async () => { await nextTick(); await new Promise(resolve => setTimeout(resolve, 8)) }
async function until(check, reason) {
  for (let i = 0; i < 75; i++) {
    if (errors.length) throw new Error(errors.join())
    if (check()) return
    await tick()
  }
  throw new Error(reason)
}
async function click(label) {
  const button = () => [...scope.querySelectorAll('button,a')].find(n => n.innerText.trim() === label && !n.disabled)
  await until(button, '找不到 ' + label)
  button().click()
  await tick()
}
async function run() {
  const auth = useAuthStore()
  localStorage.setItem('token', 'student')
  const message = await auth.login('bad', 'test').catch(e => e.message)
  assert(message === '用户名或密码错误' && !auth.isLoggedIn, '登录失败应保留原错误且不写入凭证')
  await auth.login('first', 'test')
  const late = request.get('/admin/delayed').catch(e => e.code)
  await until(() => stale, '旧请求没有发出')
  await auth.login('admin', 'test')
  stale()
  assert(await late === 401 && localStorage.getItem('admin_token') === 'test-admin', '旧请求清掉了新身份')
  checks.push('登录失败与旧请求隔离')
  await router.push('/membership')
  app.use(router)
  await router.isReady()
  app.mount(scope)
  await click('批准')
  await until(() => has('暂无待审申请'), '批准后应刷新')
  checks.push('审批入班')
  const field = scope.querySelector('input[aria-label="姓名或学号"]')
  field.value = person.studentNo
  field.dispatchEvent(new Event('input', { bubbles:true }))
  await click('查找成员')
  await click('授予教师权限')
  await until(() => teachers.length && has('收回授权'), '授予后显示名册')
  await click('收回授权')
  await until(() => !teachers.length && has('暂无教师授权'), '撤权后刷新名册')
  checks.push('授权与收回')
  await click('学习成效')
  await until(() => has('66.7%') && has('3 人参加') && has('3.0 分钟') && has('3.0 次'), '分母、耗时或额度口径错误')
  assert(!has('fake-8') && !has('离线成员'), '统计页不展示学生个人信息')
  checks.push('学习成效口径')
  await click('近 7 天')
  await until(() => has('暂时没有结束观察期的样本') && has('没有结构化解题记录'), '未处理空报告')
  assert(!has('NaN') && !has('Infinity') && !has('66.7%'), '空报告不能沿用旧分母')
  await click('近 90 天')
  await until(() => has('离线模拟失败'), '未显示业务失败')
  await click('重新加载')
  await until(() => has('66.7%') && !has('离线模拟失败'), '重试未恢复报告')
  checks.push('空样本与失败重试')
  await click('退出')
  await until(() => has('请登录'), '退出后未返回管理端登录页')
  assert(revoked === 'test-admin' && !auth.isLoggedIn && !localStorage.getItem('admin_token'), '未撤销当前会话')
  await auth.login('admin', 'test')
  disconnected = true
  assert(await auth.logout().catch(e => e.message) === '模拟断网', '未提示远端退出失败')
  assert(!auth.isLoggedIn && !localStorage.getItem('admin_token') && localStorage.getItem('token') === 'student',
    '退出时应独立清理管理端状态')
  checks.push('退出撤销与断网清理')
  app.unmount()
  assert(!errors.length, errors.join())
  result.textContent = 'PASS ' + checks.join(' · ')
}

async function layout(check) {
  await useAuthStore().login('admin', 'test')
  await router.push('/membership')
  app.use(router)
  await router.isReady()
  app.mount(scope)
  await until(() => has('批准'), '未加载入班申请')
  await check('成员审批')
  await router.push('/learning')
  await until(() => has('66.7%'), '未加载学习成效')
  await check('学习成效')
  app.unmount()
}
browserSuite({ run, layout, count:2, result })
