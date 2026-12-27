import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import { readAdminToken, currentAdminToken } from './session'
import './style.css'

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.mount('#app')

// 其他标签切换身份后销毁页面内的旧名单和统计结果，重新执行路由鉴权。
window.addEventListener('storage', event => {
  if ((event.key === 'admin_token' || event.key === null) && readAdminToken() !== currentAdminToken()) {
    window.location.reload()
  }
})
