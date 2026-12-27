import type { AdminLoginResponse } from '@/types'

// 所有请求绑定本标签页登录的账号，其他标签切换身份后，不允许旧页面以新账号继续写入。
export function readAdminToken() {
  return localStorage.getItem('admin_token') || ''
}

let activeToken = readAdminToken()

export function currentAdminToken() {
  return activeToken
}

export function storeAdminSession(data: AdminLoginResponse) {
  localStorage.setItem('admin_userId', String(data.userId))
  localStorage.setItem('admin_username', data.username)
  localStorage.setItem('admin_role', String(data.role))
  localStorage.setItem('admin_token', data.token)
  activeToken = data.token
}

// 登录过期和主动退出共用同一校验，避免迟到的响应清掉新登录的账号。
export function clearAdminSession(expected: string) {
  if (!expected || expected !== activeToken || expected !== readAdminToken()) return false
  localStorage.removeItem('admin_userId')
  localStorage.removeItem('admin_username')
  localStorage.removeItem('admin_role')
  localStorage.removeItem('admin_token')
  activeToken = ''
  return true
}
