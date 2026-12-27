// 在同一份离线构建内用独立的真实视口复跑页面，避免主窗口最小尺寸掩盖手机端溢出。
const widths = [320, 390, 768, 1024]
const prefix = '#layout-'

function checkWidth(width, count) {
  return new Promise((resolve, reject) => {
    const frame = document.createElement('iframe')
    frame.width = String(width)
    frame.height = width >= 768 ? '960' : '844'
    frame.style.cssText = 'display:block;border:0'
    const timer = setTimeout(() => finish('等待页面超时'), 7500)
    function finish(error) {
      clearTimeout(timer)
      window.removeEventListener('message', receive)
      frame.remove()
      if (error) reject(new Error(width + 'px · ' + error))
      else resolve()
    }
    function receive(event) {
      if (event.source !== frame.contentWindow || event.data?.width !== width) return
      if (event.data.error) finish(event.data.error)
      else finish(event.data.checked === count ? '' : '未检查所有页面')
    }
    window.addEventListener('message', receive)
    frame.src = location.href.split('#')[0] + prefix + width
    document.body.append(frame)
  })
}

/** 子窗口只接收本地测试路由和断言，父窗口只接收尺寸、成功数和错误信息。 */
export async function browserSuite({ run, layout, count, result }) {
  const width = Number(location.hash.slice(prefix.length))
  if (window.parent !== window && location.hash.startsWith(prefix) && widths.includes(width)) {
    let checked = 0
    let error = ''
    try {
      document.documentElement.classList.add('light')
      result.hidden = true
      await layout(async name => {
        await document.fonts.ready
        const root = document.documentElement
        const area = document.getElementById('app')
        const edge = [...area.querySelectorAll('header,nav,main,main *')].find(node => {
          const rect = node.getBoundingClientRect()
          if (!rect.width || rect.right <= root.clientWidth + 2) return false
          // 宽表格、公式等允许在自己的容器内滚动。
          for (let parent = node.parentElement; parent && parent !== area; parent = parent.parentElement) {
            if (['auto', 'scroll'].includes(getComputedStyle(parent).overflowX)) return false
          }
          return true
        })
        // innerWidth 是设定的视口宽度。垂直滚动条会缩小 clientWidth，横向溢出按实际可用宽度判断。
        if (window.innerWidth !== width || root.scrollWidth > root.clientWidth || edge) {
          throw new Error(name + ' 页面宽度 ' + root.scrollWidth + '/' + root.clientWidth +
            (edge ? ' 溢出元素 ' + edge.tagName + '.' + edge.className : ''))
        }
        checked++
      })
    } catch (cause) { error = cause?.message || String(cause) }
    // file: 页面没有可指定的普通 HTTP 源，父窗口严格校验触发消息的子窗口。
    window.parent.postMessage({ width, checked, error }, '*')
    return
  }
  try {
    await run()
    const passed = result.textContent
    result.textContent = '正在检查页面布局'
    await Promise.all(widths.map(size => checkWidth(size, count)))
    result.textContent = passed + ' ｜ 布局通过 ' + widths.length * count + ' 项'
  } catch (error) {
    result.textContent = 'FAIL ' + error.message + ' / ' + document.getElementById('app').innerText.slice(0, 380)
  }
}
