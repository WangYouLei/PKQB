import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import assert from 'node:assert/strict'
import ts from 'typescript'
import * as vue from 'vue'
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc'

const root = fileURLToPath(new URL('../src/', import.meta.url))
const nativeRequire = createRequire(import.meta.url)
export const ok = data => ({ code: 200, data })

export function deferred() {
  let finish, fail
  const promise = new Promise((resolve, reject) => { finish = resolve; fail = reject })
  return { promise, finish, fail }
}

// 编译仓库里的实际页面和组合函数。替换网络、登录及提示边界，每个用例独享 Vue 作用域。
export function harness(t, api = {}) {
  const scope = vue.effectScope()
  const cache = new Map()
  const notices = []
  const mounted = []
  const notify = (...args) => notices.push(args)
  const mocks = {
    vue: { ...vue, onMounted: callback => mounted.push(callback), onActivated() {}, onDeactivated() {} },
    '@/stores/user': { useUserStore: () => ({ userId: 7, username: '测试' }) },
    '@/composables/useToast': { useToast: () => ({ error: notify, success: notify, info: notify, warning: notify }) },
    '@/api/request': { authHeaders: () => ({}) },
    '@/api': api
  }
  t.after(() => scope.stop())

  function load(name, base = root) {
    if (name.endsWith('.css')) return {}
    if (Object.hasOwn(mocks, name)) return mocks[name]
    if (name.endsWith('.vue') && !name.startsWith('@/views/') &&
        !name.startsWith('@/components/settings/') && !['@/components/ChatWorkspace.vue', '@/components/ExamPlayer.vue'].includes(name)) return {}
    if (!name.startsWith('@/') && !name.startsWith('.')) return nativeRequire(name)
    const path = name.startsWith('@/') ? resolve(root, name.slice(2)) : resolve(base, name)
    const file = /\.(vue|ts)$/.test(path) ? path : path + '.ts'
    if (cache.has(file)) return cache.get(file)
    let code = readFileSync(file, 'utf8')
    if (file.endsWith('.vue')) {
      const { descriptor, errors } = parse(code, { filename: file })
      assert.deepEqual(errors, [])
      const script = compileScript(descriptor, { id: 'test' })
      const template = compileTemplate({
        source: descriptor.template.content, filename: file, id: 'test',
        compilerOptions: { bindingMetadata: script.bindings, isTS: true }
      })
      assert.deepEqual(template.errors, [])
      code = script.content
    }
    const output = ts.transpileModule(code, { compilerOptions: {
      module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true
    } })
    const exports = {}
    cache.set(file, exports)
    const run = new Function('require', 'exports', output.outputText + '\n//# sourceURL=' + file.replaceAll('\\', '/'))
    run(key => load(key, dirname(file)), exports)
    return exports
  }

  const render = (path, props) => scope.run(() => load(path).default.setup(props, { expose() {} }))
  const view = name => render('@/views/' + name + '.vue', {})
  const component = (name, props) => render('@/components/' + name + '.vue', props)
  return {
    load, notices, notify, view, component,
    exam(name) {
      const page = view(name)
      const player = component('ExamPlayer', { player: page.player, canEdit: name === 'MyFiles' })
      return { ...page, ...player }
    },
    dispose: () => scope.stop(),
    setup: factory => scope.run(factory),
    mount: () => Promise.all(mounted.map(callback => callback()))
  }
}
