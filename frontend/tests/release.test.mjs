import { readFileSync } from 'node:fs'
import test from 'node:test'
import assert from 'node:assert/strict'
import { harness } from './harness.mjs'

test('默认首页支持逐步放量和切回资料库，同一账号总是进入相同分组', t => {
  const { chooseLanding } = harness(t).load('@/utils/learningEntry')
  assert.equal(chooseLanding('101', null), '/today')
  assert.equal(chooseLanding('200', '0'), '/library')
  assert.equal(chooseLanding('109', '10'), '/today')
  assert.equal(chooseLanding('209', '10'), '/today')
  assert.equal(chooseLanding('110', '10'), '/library')
  assert.equal(chooseLanding(null, '100'), '/library')
  assert.equal(chooseLanding('99', '100'), '/today')
  assert.equal(chooseLanding('98', '无效值'), '/today')
})

function worker() {
  const listeners = {}
  const values = new Map()
  const removed = []
  const origin = 'https://school.invalid'
  const self = { location:{ origin }, clients:{ claim() {} }, skipWaiting() {},
    addEventListener(name, handle) { listeners[name] = handle } }
  const key = req => typeof req === 'string' ? req : req.url
  const cache = {
    addAll(keys) { keys.forEach(k => values.set(k, 'installed')) },
    put(req, response) { values.set(key(req), response) },
    match(req) { return values.get(key(req)) }
  }
  const caches = {
    async keys() { return ['pkqb-cache-v1', 'pkqb-cache-v4', 'another-project', 'pkqb-other'] },
    delete(name) { removed.push(name) },
    async open(name) { assert.equal(name, 'pkqb-cache-v4'); return cache }
  }
  const network = async request => {
    if (request.offline) throw new Error('offline')
    const headers = new Headers({ 'content-type':request.mode === 'navigate' ? 'text/html' : 'text/javascript',
      'cache-control':request.control || 'public' })
    return { status:200, type:'basic', headers, clone: () => 'online-copy' }
  }
  const run = new Function('self', 'caches', 'fetch', readFileSync(new URL('../public/sw.js', import.meta.url), 'utf8'))
  run(self, caches, network)
  const call = (name, request) => {
    let response
    const assign = value => { response = value }
    listeners[name]({ request, waitUntil:assign, respondWith:assign })
    return response
  }
  const request = (url, opts = {}) => call('fetch', {
    url:new URL(url, origin).href, method:'GET', headers:new Headers(), ...opts
  })
  return { call, request, removed, values, cache }
}

test('离线缓存避开接口、跨域和下载，升级时只清理本应用旧缓存', async () => {
  const { call, request, removed, values } = worker()
  await call('install')
  await call('activate')
  assert.deepEqual(removed, ['pkqb-cache-v1'])
  const file = '/assets/practice-DE610_KV.js'
  for (const route of ['/api/files/download/1', 'https://other.invalid' + file, '/avatar.jpg', file + '?token=x']) {
    assert.equal(request(route), undefined)
  }
  assert.equal(request(file, { headers:new Headers({ authorization:'test' }) }), undefined)
  assert.equal(request(file, { method:'POST' }), undefined)
  assert.equal(request(file, { cache:'no-store' }), undefined)
  assert.equal(request('/other-app', { mode:'navigate' }), undefined)
  await request(file, { control:'private, no-store' })
  assert.equal(values.size, 3)
  await request(file)
  assert.equal(await request(file, { offline:true }), 'online-copy')
})

test('动态路由只更新公共入口，不存练习编号或访问历史，缓存不可写时在线响应仍可用', async () => {
  const { request, values, cache } = worker()
  const link = '/practice/345?session=local'
  await request(link, { mode:'navigate' })
  assert.deepEqual([...values.keys()], ['/index.html'])
  assert.equal(await request('/today', { mode:'navigate', offline:true }), 'online-copy')
  cache.put = () => { throw new Error('空间已满') }
  assert.equal((await request(link, { mode:'navigate' })).status, 200)
  assert.equal((await request('/assets/practice-DE610_KV.js')).status, 200)
})
