import { execFileSync } from 'node:child_process'
import { existsSync, mkdtempSync, realpathSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, dirname, join, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

/** 两端使用自己安装的 Vite 和 Vue 插件，只打开临时测试页面，不连接开发服务器或真实接口。 */
export async function checkBrowser(root, build, vue) {
  const browser = [
    process.env.CHROME_BIN,
    ...[process.env.PROGRAMFILES, process.env['PROGRAMFILES(X86)'], process.env.LOCALAPPDATA]
      .filter(Boolean).flatMap(dir => [join(dir, 'Google/Chrome/Application/chrome.exe'), join(dir, 'Microsoft/Edge/Application/msedge.exe')]),
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    '/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser'
  ].find(path => path && existsSync(path))
  if (!browser) throw new Error('请安装 Chromium 内核浏览器或用 CHROME_BIN 指定可执行文件。')

  const parent = realpathSync(tmpdir())
  const temp = mkdtempSync(join(parent, 'pkqb-browser-'))
  try {
    const outDir = join(temp, 'dist')
    await build({
      configFile: false, root, base: './', plugins: [vue()], publicDir: resolve(root, '../../public'), logLevel: 'error',
      resolve: { alias: { '@': resolve(root, '../../src') } },
      build: { outDir, sourcemap: false, cssCodeSplit: false }
    })
    const page = pathToFileURL(join(outDir, 'index.html')).href
    const output = execFileSync(browser, [
      '--headless', '--no-first-run', '--no-default-browser-check', '--disable-extensions',
      '--disable-background-networking', '--allow-file-access-from-files', '--window-size=1366,900',
      '--user-data-dir=' + join(temp, 'profile'), '--virtual-time-budget=10000', '--dump-dom', page
    ], { windowsHide: true, encoding: 'utf8', timeout: 60000, maxBuffer: 4 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] })
    const result = output.match(/<pre id="result"[^>]*>([\s\S]*?)<\/pre>/)?.[1]
    if (!result?.startsWith('PASS')) throw new Error(result || '浏览器未返回测试结果')
    console.log(result)
  } finally {
    // 只清理上面新建的临时目录，防止跟随意外的路径替换。
    if (dirname(temp) === parent && realpathSync(temp) === temp && basename(temp).startsWith('pkqb-browser-')) {
      rmSync(temp, { recursive: true, force: true, maxRetries: 6, retryDelay: 200 })
    }
  }
}
