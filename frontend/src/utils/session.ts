/** 学生端持久化的登录信息。保留主题和侧栏等与账号无关的偏好。 */
const loginKeys = ['userId', 'username', 'studentNo', 'classId', 'className', 'avatarUrl', 'token']

/** 退出或在另一标签页更换账号时，只清理离开账号在本标签页中的练习缓存。 */
export function clearPracticeCache(userId: string | number | null) {
  if (!userId) return
  try {
    const prefix = 'pkqb:practice:' + userId + ':'
    for (let i = sessionStorage.length - 1; i >= 0; i--) {
      const name = sessionStorage.key(i)
      if (name?.startsWith(prefix)) sessionStorage.removeItem(name)
    }
  } catch { /* 禁用标签页存储时仍须完成账户退出。 */ }
}

/** 仅允许清除发起操作的那次登录，旧请求失败不能登出刚登录的新账号。 */
export function clearSession(expected: string | null) {
  if (localStorage.getItem('token') !== expected) return false
  clearPracticeCache(localStorage.getItem('userId'))
  for (const key of loginKeys) localStorage.removeItem(key)
  return true
}
