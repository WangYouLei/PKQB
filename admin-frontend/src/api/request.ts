import axios, { type AxiosResponse } from 'axios'
import type { Result } from '@/types'
import { clearAdminSession, currentAdminToken, readAdminToken } from '@/session'

const request = axios.create({
  baseURL: '/api',
  timeout: 30000
})

function isLogin(url?: string) {
  return url?.split('?')[0] === '/admin/auth/login'
}

request.interceptors.request.use(config => {
  if (!isLogin(config.url)) {
    const token = currentAdminToken()
    if (!token || token !== readAdminToken()) throw new Error('管理端登录状态已变化，请重新登录')
    config.headers.token = token
  }
  return config
})

request.interceptors.response.use(
  (response: AxiosResponse) => {
    if (!isLogin(response.config.url) && response.config.headers.token !== readAdminToken()) {
      throw new Error('已切换管理账号，请刷新页面')
    }
    return response
  },
  error => {
    const config = error.config
    if (error.response?.status === 401 && !isLogin(config?.url)
      && clearAdminSession(String(config?.headers?.token || ''))) {
      window.location.replace(import.meta.env.BASE_URL + 'login')
    }
    return Promise.reject(error.response?.data || error)
  }
)

async function get<T = unknown>(url: string, params?: Record<string, unknown>) {
  const res = await request.get<any, AxiosResponse<Result<T>>>(url, { params })
  return res.data
}

async function post<T = unknown>(url: string, data?: unknown, params?: Record<string, unknown>) {
  const res = await request.post<any, AxiosResponse<Result<T>>>(url, data, { params })
  return res.data
}

async function put<T = unknown>(url: string, data?: unknown, params?: Record<string, unknown>) {
  const res = await request.put<any, AxiosResponse<Result<T>>>(url, data, { params })
  return res.data
}

async function del<T = unknown>(url: string, data?: unknown, params?: Record<string, unknown>) {
  const res = await request.delete<any, AxiosResponse<Result<T>>>(url, { data, params })
  return res.data
}

export { get, post, put, del }
export default request
