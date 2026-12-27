import { computed, ref } from 'vue'
import { apiGetShareClass } from '@/api'

/** 每次打开共享表单时刷新所属班级，避免使用转班或改名前的本地登录缓存。 */
export function usePaperSharing() {
  const target = ref<{ id: number; className: string } | null>(null)
  const loading = ref(false)
  const failed = ref(false)
  let request = 0
  const label = computed(() => loading.value ? '正在确认班级…'
    : failed.value ? '班级查询失败，暂时只能保存私有试卷'
      : target.value?.className ?? '尚未加入班级，试卷仅自己可见')

  async function refresh() {
    const current = ++request
    loading.value = true
    failed.value = false
    target.value = null
    try {
      const response = await apiGetShareClass()
      if (current !== request) return false
      if (response.code === 200) target.value = response.data ?? null
      else failed.value = true
    } catch {
      if (current === request) failed.value = true
    } finally {
      if (current === request) loading.value = false
    }
    return current === request && !!target.value
  }

  return { target, loading, label, refresh }
}
