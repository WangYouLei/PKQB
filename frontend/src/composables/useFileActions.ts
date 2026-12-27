import { authHeaders } from '@/api/request'
import type { HtmlFileItem } from '@/types'

/** 以服务端的业务来源识别导出试卷，普通文件名和扩展名原样保留。 */
export function getFilePresentation(file: HtmlFileItem) {
  const html = file.rubricId != null
  const name = html && !/\.html?$/i.test(file.fileName) ? file.fileName + '.html' : file.fileName
  const type = html ? 'text/html' : file.contentType || (/\.pdf$/i.test(name) ? 'application/pdf' : 'application/octet-stream')
  const preview = html || ['application/pdf', 'text/plain', 'image/png', 'image/jpeg'].includes(type)
  return { html, name, type, preview }
}

export function useFileActions(notify: (title: string, message: string) => void) {
  async function transfer(file: HtmlFileItem, preview: boolean) {
    const info = getFilePresentation(file)
    const directDownload = !preview || !info.preview
    // 在点击事件中同步申请窗口，避免下载完成后浏览器拦截弹窗。
    const tab = directDownload ? null : window.open('', '_blank')
    if (!directDownload && !tab) {
      notify('提示', '无法打开新窗口，请允许弹窗或直接下载')
      return
    }
    if (tab) tab.opener = null
    try {
      const response = await fetch(`/api/files/download/${file.id}`, { headers: authHeaders() })
      if (!response.ok || response.headers.get('content-type')?.includes('application/json')) {
        throw new Error('下载失败，请确认文件仍存在且有访问权限')
      }
      const blob = await response.blob()
      const url = URL.createObjectURL(blob.slice(0, blob.size, info.type))
      try {
        if (tab && info.html) {
          // 隔离导出页面的脚本和应用会话，仍允许离线试卷交互。
          const frame = tab.document.createElement('iframe')
          frame.setAttribute('sandbox', 'allow-scripts')
          frame.style.cssText = 'position:fixed;inset:0;width:100%;height:100%;border:0'
          frame.src = url
          tab.document.title = info.name
          tab.document.body.appendChild(frame)
        } else if (tab) {
          tab.location.replace(url)
        } else {
          if (preview) notify('提示', '此格式暂不支持在线预览，已开始下载原文件')
          const link = document.createElement('a')
          link.href = url
          link.download = info.name
          document.body.appendChild(link)
          link.click()
          link.remove()
        }
      } finally {
        setTimeout(() => URL.revokeObjectURL(url), 60_000)
      }
    } catch (e) {
      tab?.close()
      notify('错误', (e as Error).message || '文件读取失败')
    }
  }

  return {
    handlePreviewFile: (file: HtmlFileItem) => transfer(file, true),
    handleDownloadFile: (file: HtmlFileItem) => transfer(file, false)
  }
}
