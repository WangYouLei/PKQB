import axios, { type AxiosResponse } from 'axios'
import type { Result } from '@/types'
import { useToast } from '@/composables/useToast'
import { clearSession } from '@/utils/session'

const request = axios.create({
  baseURL: '/api',
  timeout: 30000,
  withCredentials: true,
})

// 只在内存中关联请求与当时的登录，防止切换账号后旧请求的 401 清除新会话。
const requestSession = new WeakMap<object, string | null>()
request.interceptors.request.use(config => {
  requestSession.set(config, localStorage.getItem('token'))
  return config
})

request.interceptors.response.use(
  (response: AxiosResponse) => {
    return response
  },
  (error) => {
    if (axios.isCancel(error)) return Promise.reject(error)
    const toast = useToast()
    
    if (error.response?.status === 401) {
      const expected = requestSession.get(error.config)
      if (expected == null || !clearSession(expected)) return Promise.reject(error.response.data || error)
      toast.error('登录已过期，请重新登录')
      window.location.href = '/login'
    } else if (error.response?.status === 403) {
      toast.error('权限不足')
    } else if (error.response?.status === 404) {
      toast.error('资源不存在')
    } else if (error.response?.status === 500) {
      toast.error('服务器错误，请稍后重试')
    } else if (error.code === 'ECONNABORTED') {
      toast.error('请求超时，请稍后重试')
    } else if (!error.response) {
      toast.error('网络错误，请检查网络连接')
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

/**
 * 供无法走 axios 的原生 fetch / SSE 请求复用的鉴权头
 * 统一从 localStorage 读取 token，避免各组件各自手写一份（原来散落在 5 个视图里）
 */
export function authHeaders(): Record<string, string> {
  const token = localStorage.getItem('token')
  return token ? { token } : {}
}

export { get, post, put, del }
export default request
