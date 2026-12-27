// 仅缓存当前站点应用壳和带内容摘要的构建文件。题图、下载、接口和用户访问地址不入缓存。
const CACHE_NAME = 'pkqb-cache-v4'
const SHELL = '/index.html'
const BUILD_ASSET = /^\/assets\/[\w.-]+-[\w-]{8,}\.(?:css|js|woff2?|ttf|svg|png|webp)$/i
const APP_PAGE = /^\/(?:index\.html|login|register|today|practice\/\d+|retest\/[\w-]+|teaching|library|my-files|class-files|ai-chat|rag-chat|kb-upload|rubric-upload|settings|wrong-question)?\/?$/

self.addEventListener('install', event => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE_NAME)
    await cache.addAll([SHELL, '/pkqb.svg', '/manifest.json'])
    await self.skipWaiting()
  })())
})

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const names = await caches.keys()
    await Promise.all(names.filter(name => /^pkqb-cache-v\d+$/.test(name) && name !== CACHE_NAME)
      .map(name => caches.delete(name)))
    await self.clients.claim()
  })())
})

self.addEventListener('fetch', event => {
  const request = event.request
  if (request.method !== 'GET' || request.headers.has('authorization') || request.cache === 'no-store') return
  const url = new URL(request.url)
  if (url.origin !== self.location.origin) return
  if (request.mode === 'navigate') {
    if (APP_PAGE.test(url.pathname)) event.respondWith(navigate(request))
    return
  }
  if (!url.search && BUILD_ASSET.test(url.pathname)) event.respondWith(asset(request))
})

/** 浏览器禁用存储或缓存空间不足时，仍然可以正常在线加载。 */
async function cached(key) {
  try { return await (await caches.open(CACHE_NAME)).match(key) }
  catch { return undefined }
}

async function remember(key, response) {
  if (response.status !== 200 || response.type !== 'basic' || response.redirected ||
      /(?:no-store|private)/i.test(response.headers.get('cache-control') || '')) return
  try { await (await caches.open(CACHE_NAME)).put(key, response.clone()) }
  catch { /* 保留在线响应。 */ }
}

async function navigate(request) {
  let result
  try { result = await fetch(request) }
  catch { return (await cached(SHELL)) || Response.error() }
  if (result.headers.get('content-type')?.startsWith('text/html')) await remember(SHELL, result)
  return result
}

async function asset(request) {
  const copy = await cached(request)
  if (copy) return copy
  const result = await fetch(request)
  if (!result.headers.get('content-type')?.startsWith('text/html')) await remember(request, result)
  return result
}
