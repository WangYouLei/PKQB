/** 试点只切换登录后的默认入口，深链接、访问权限和已保存的练习始终由原路由与服务端负责。 */
export function chooseLanding(user: string | null, configured: string | null) {
  const threshold = configured != null && /^(?:0|[1-9]\d?|100)$/.test(configured) ? Number(configured) : 100
  const id = Number(user)
  if (!Number.isSafeInteger(id) || id < 1) return '/library'
  return id % 100 < threshold ? '/today' : '/library'
}

/** 每次重定向读取当前账号，避免退出后另一位同学沿用上一位的入口。 */
export function learningEntry() {
  return chooseLanding(localStorage.getItem('userId'),
    document.querySelector('meta[name="pkqb-today-percent"]')?.getAttribute('content') ?? null)
}
