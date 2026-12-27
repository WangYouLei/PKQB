import assert from 'node:assert/strict'
import test from 'node:test'
import { harness, deferred } from './harness.mjs'

const subject = {
  question: '1. P(A)=0.6，P(B)=0.5，P(A∩B)=0.78，求条件概率。',
  questionType: 'single_choice', options: ['A. 0.2','B. 0.5'], answer: 'A', explanation: '',
  resources: [], calculationSteps: [], origin: { page: 3, confirmed: false, originalAnswer: 'A' }
}

test('校对指出交集超过上界、重复题号和缺图，不能把分数前缀误当小数', t => {
  const { checkQuestions } = harness(t).load('@/utils/proofreading')
  const clone = { ...subject, question: '1. 观察[图片2]', options: ['A. ', 'B. 选项'], answer: 'D' }
  const [first, second] = checkQuestions([subject, clone])
  assert.match(first.join(), /题号 1 重复/)
  assert.match(first.join(), /0.78 超过已知上界 0.5/)
  assert.match(second.join(), /题图可能缺失/)
  assert.match(second.join(), /A 选项没有文字/)
  assert.match(second.join(), /无法唯一对应/)
  const clean = [subject.question.replace('0.78', '0.18'), 'P(A)=1/2，P(B)=1/4，P(A∩B)=1/5']
  for (const question of clean) assert.deepEqual(checkQuestions([{ ...subject, question }]), [[]])
})

test('编辑、局部重识别和撤销操作保留首次识别的原题和答案来源', t => {
  const h = harness(t)
  const page = h.setup(() => h.load('@/composables/usePaperDraft').usePaperDraft())
  const old = globalThis.window
  t.after(() => { globalThis.window = old })
  globalThis.window = { confirm: () => true }
  page.begin([subject], '概率题.pdf')
  page.questions.value[0].question = '修正题面'
  page.questions.value[0].options[0] = '新选项'
  assert.equal(page.originals.value[0].question, subject.question)
  assert.equal(page.originals.value[0].options[0], 'A. 0.2')
  page.replace(0, { ...subject, answer: 'B', origin: { confirmed: true, originalAnswer: 'B' } })
  assert.equal(page.questions.value[0].origin.originalAnswer, 'A')
  assert.equal(page.questions.value[0].origin.confirmed, false)
  page.revert(0)
  assert.equal(page.questions.value[0].answer, 'A')
  assert.equal(page.questions.value[0].question, subject.question)
  assert.equal(page.retain.value, false)
})

test('批量确认跳过缺答案和可疑内容，默认不写入确认状态', t => {
  const h = harness(t)
  const page = h.setup(() => h.load('@/composables/usePaperDraft').usePaperDraft())
  const old = globalThis.window
  t.after(() => { globalThis.window = old })
  globalThis.window = { confirm: () => true }
  page.begin([subject, { ...subject, question: '确认无误' }, { ...subject, question: '缺答案', answer: '' }])
  assert.equal(page.unconfirmed.value, 3)
  page.confirmClear()
  assert.equal(page.unconfirmed.value, 2)
  assert.equal(page.questions.value[1].origin.confirmed, true)
  assert.equal(page.questions.value[0].origin.confirmed, false)
  assert.equal(page.questions.value[2].origin.confirmed, false)
})

test('跨设备返回校对稿时移除已删除内容，不覆盖本地改动，连续切换只显示最新选择', async t => {
  const h = harness(t)
  const api = h.load('@/api/drafts')
  const detail = id => ({ draft:{ id, title:id, revision:1, sourceName:'原件.pdf' }, items:[{ original:subject, current:subject }] })
  const first = deferred()
  api.getDraft = async id => id === 'a' ? first.promise : detail(id)
  const page = h.setup(() => h.load('@/composables/usePaperDraft').usePaperDraft())
  const pending = page.open('a')
  await page.open('b')
  first.finish(detail('a'))
  await pending
  assert.equal(page.draft.value.id, 'b')
  page.title.value = '还没保存'
  await page.open('b', true)
  assert.equal(page.title.value, '还没保存')
  page.changed.value = false
  api.getDraft = async () => { throw new Error('草稿已删除') }
  await page.open('b', true)
  assert.equal(page.draft.value, undefined)
  assert.equal(page.questions.value.length, 0)
  assert.match(page.error.value, /已删除/)
})

test('晚到的解析不能替换新稿，等待期间发生编辑时提示用户再次确认', t => {
  const h = harness(t)
  const page = h.setup(() => h.load('@/composables/usePaperDraft').usePaperDraft())
  page.begin([subject], '原卷.pdf')
  const task = page.checkpoint()
  assert.equal(task.current(), true)
  assert.equal(task.edited(), false)
  page.questions.value[0].answer = 'B'
  assert.equal(task.edited(), true)
  assert.equal(task.current(), true)
  page.begin([subject], '另一份试卷.pdf')
  assert.equal(task.current(), false)
  assert.equal(page.title.value, '另一份试卷')
})

test('保存草稿不默认留存原件，原件上传失败仍能找回已确认的草稿', async t => {
  const h = harness(t)
  const api = h.load('@/api/drafts')
  let uploaded = 0
  api.saveDraft = async body => ({ draft:{ id:'private', revision:(body.revision ?? 0) + 1,
    sourceName:body.sourceName, title:body.title }, items:body.items })
  api.keepSource = async () => { uploaded++; throw new Error('原件未留存') }
  const page = h.setup(() => h.load('@/composables/usePaperDraft').usePaperDraft())
  page.begin([subject], '', { name:'当前文档.pdf' })
  await page.save()
  assert.equal(uploaded, 0)
  assert.equal(page.changed.value, false)
  page.retain.value = true
  await page.save()
  assert.equal(uploaded, 1)
  assert.equal(page.draft.value.revision, 2)
  assert.equal(page.questions.value[0].question, subject.question)
  assert.match(page.error.value, /原件未留存/)
  assert.match(page.saved.value, /草稿已保存/)
})

test('校对计时只保留累计值，排除隐藏时间并限制空闲计时', t => {
  let now = 0
  const timer = harness(t).load('@/utils/proofTime').proofTime(() => now)
  timer.reset(15)
  timer.active()
  now = 8000
  timer.active()
  now += 6 * 60_000
  timer.pause()
  now += 200_000
  assert.equal(timer.seconds(), 83)
  timer.active()
  now += 6200
  assert.equal(timer.seconds(), 89)
  timer.reset()
  assert.equal(timer.seconds(), 0)
})
