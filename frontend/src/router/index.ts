import { learningEntry } from '@/utils/learningEntry'
import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'Login', component: () => import('@/views/Login.vue') },
    { path: '/register', name: 'Register', component: () => import('@/views/Register.vue') },
    {
      path: '/',
      component: () => import('@/views/Home.vue'),
      redirect: learningEntry,
      children: [
        { path: 'today', name: 'Today', component: () => import('@/views/Today.vue') },
        { path: 'practice/:rubricId', name: 'Practice', component: () => import('@/views/StudyRoom.vue') },
        { path: 'retest/:id', name: 'Retest', props: true, component: () => import('@/views/RetestRoom.vue') },
        { path: 'teaching', name: 'Teaching', component: () => import('@/views/Teaching.vue') },
        { path: 'library', name: 'Library', component: () => import('@/views/Library.vue') },
        { path: 'my-files', name: 'MyFiles', redirect: to => ({ path: '/library', query: { ...to.query, scope: 'mine' } }) },
        { path: 'class-files', name: 'ClassFiles', redirect: to => ({ path: '/library', query: { ...to.query, scope: 'class' } }) },
        { path: 'ai-chat', name: 'AIChat', component: () => import('@/views/AIChat.vue') },
        { path: 'rag-chat', name: 'RAGChat', component: () => import('@/views/RAGChat.vue') },
        { path: 'kb-upload', name: 'KBUpload', component: () => import('@/views/KBUpload.vue') },
        { path: 'rubric-upload', name: 'RubricUpload', props: to => ({ draftId: typeof to.query.draft === 'string' ? to.query.draft : '' }), component: () => import('@/views/RubricUpload.vue') },
        { path: 'settings', name: 'Settings', component: () => import('@/views/Settings.vue') },
        { path: 'wrong-question', name: 'WrongQuestionBook', props: to => ({ reviewDue: to.query.tab === 'review', pending: to.query.tab === 'pending',
      paperId: typeof to.query.paper === 'string' && /^[1-9]\d*$/.test(to.query.paper) &&
        Number.isSafeInteger(Number(to.query.paper)) ? Number(to.query.paper) : undefined }), component: () => import('@/views/WrongQuestionBook.vue') },
      ],
    },
  ],
})

router.beforeEach((to, _from, next) => {
  const token = localStorage.getItem('token')
  const publicPages = ['/login', '/register']
  if (!publicPages.includes(to.path) && !token) {
    next('/login')
  } else if (publicPages.includes(to.path) && token) {
    next('/')
  } else {
    next()
  }
})

export default router
