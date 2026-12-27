import { defineStore } from 'pinia'
import { apiAdminLogin, apiAdminLogout } from '@/api'
import { clearAdminSession, currentAdminToken, readAdminToken, storeAdminSession } from '@/session'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: currentAdminToken(),
    userId: Number(localStorage.getItem('admin_userId')) || 0,
    username: localStorage.getItem('admin_username') || '',
    role: Number(localStorage.getItem('admin_role')) || 0
  }),
  getters: {
    isLoggedIn: (s) => !!s.token && s.role === 1
  },
  actions: {
    async login(username: string, password: string) {
      const initial = this.token
      const res = await apiAdminLogin({ username, password })
      if (res.code !== 200 || !res.data?.token) throw new Error(res.message || '登录失败')
      if (res.data.role !== 1) throw new Error('该账号不是管理员账号')
      if (this.token !== initial || readAdminToken() !== initial) throw new Error('登录状态已变化，请刷新页面')
      storeAdminSession(res.data)
      this.token = res.data.token
      this.userId = res.data.userId
      this.username = res.data.username
      this.role = res.data.role
    },
    async logout() {
      const token = this.token
      try {
        if (token && token === readAdminToken()) {
          const res = await apiAdminLogout()
          if (res.code !== 200) throw new Error(res.message || '退出失败')
        }
      } finally {
        // 网络错误也清理本机状态，调用页面会明确提醒服务端退出尚未确认。
        if (token === this.token) {
          clearAdminSession(token)
          this.token = ''
          this.userId = 0
          this.username = ''
          this.role = 0
        }
      }
    }
  }
})
