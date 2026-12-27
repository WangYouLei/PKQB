<template>
  <div>
    <header class="page-header">
      <h2 class="page-title">入班与教学授权</h2>
      <button class="btn" :disabled="busy" @click="reload">刷新</button>
    </header>
    <p>批准前请按名册核对学号。待审成员看不到班级资料。每次显示最早的 100 条申请。</p>
    <div class="table-card">
      <table>
        <thead><tr><th>申请人</th><th>学号</th><th>班级</th><th>提交时间</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="r in pending" :key="r.id">
            <td>{{ r.username }}</td><td>{{ r.studentNo }}</td><td>{{ r.className || '已删除' }}</td>
            <td>{{ r.createdAt.replace('T',' ') }}</td>
            <td>
              <button class="btn btn-sm btn-primary" :disabled="busy || !r.className" @click="decide(r, true)">批准</button>
              <button class="btn btn-sm" :disabled="busy" @click="decide(r, false)">拒绝</button>
            </td>
          </tr>
          <tr v-if="!pending.length"><td colspan="5" class="empty">{{ busy ? '加载中' : '暂无待审申请' }}</td></tr>
        </tbody>
      </table>
    </div>
    <h3>教师授权</h3>
    <p>教师可以给所在班级布置作业、查看作业学情。转班或收回授权后，学生将无法打开该教师的作业，已有记录会保留。</p>
    <form class="toolbar" @submit.prevent="search">
      <input class="form-input" v-model.trim="keyword" required placeholder="请输入姓名或学号" aria-label="姓名或学号" />
      <button class="btn" :disabled="busy || !keyword">查找成员</button>
    </form>
    <div v-if="candidates.length" class="table-card">
      <table>
        <thead><tr><th>成员</th><th>学号</th><th>班级</th><th>操作</th></tr></thead>
        <tbody><tr v-for="u in candidates" :key="u.id">
          <td>{{ u.username }}</td><td>{{ u.studentNo }}</td><td>{{ u.className || '未分班' }}</td>
          <td><button class="btn btn-sm" :disabled="busy || !u.classId || teachers.some(t => t.userId === u.id)"
            @click="grant(u.id,u.classId,u.username,true)">授予教师权限</button></td>
        </tr></tbody>
      </table>
    </div>
    <h3>已授权教师</h3>
    <div class="table-card">
      <table>
        <thead><tr><th>教师</th><th>所在班级</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="t in teachers" :key="t.userId"><td>{{ t.username }}</td><td>{{ t.className }}</td>
            <td><button class="btn btn-sm btn-danger" :disabled="busy" @click="grant(t.userId,t.classId,t.username,false)">收回授权</button></td>
          </tr>
          <tr v-if="!teachers.length"><td colspan="3" class="empty">暂无教师授权</td></tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { get, put } from '@/api/request'
import { apiAdminUserPage } from '@/api'
import { useToast } from '@/composables/useToast'
import type { AdminUserVO, Result } from '@/types'

type Teacher = { userId:number; username:string; classId:number; className:string }
type Application = Teacher & { id:string; studentNo:string; createdAt:string }
const route = '/admin/membership'
const toast = useToast()
const pending = ref<Application[]>([])
const teachers = ref<Teacher[]>([])
const candidates = ref<AdminUserVO[]>([])
const keyword = ref('')
const busy = ref(false)
function requireOk<T>(response: Result<T>) {
  if (response.code !== 200) throw new Error(response.message)
  return response.data
}
async function manage(fn: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  try { await fn() }
  catch (e) { toast.error((e as Error)?.message || '处理失败，请刷新后再试') }
  finally { busy.value = false }
}
async function load() {
  const [applications, grants] = await Promise.all([
    get<Application[]>(route + '/applications'), get<Teacher[]>(route + '/teachers')
  ])
  pending.value = requireOk(applications)
  teachers.value = requireOk(grants)
}
function reload() { return manage(load) }
function search() {
  return manage(async () => {
    candidates.value = requireOk(await apiAdminUserPage({ keyword:keyword.value, page:1, size:20 })).records
    if (!candidates.value.length) toast.error('未找到成员')
  })
}
function decide(r:Application, approve:boolean) {
  if (!confirm((approve ? '批准' : '拒绝') + r.username + ' 加入' + r.className + '的申请？')) return
  return manage(async () => {
    requireOk(await put(route+'/applications/'+r.id, { approve }))
    await load()
    toast.success('已处理申请')
  })
}
function grant(userId:number,classId:number|null,name:string,enabled:boolean) {
  if (!classId || !confirm('确认'+(enabled?'授予':'收回')+name+'的本班教师权限？'+(enabled?'':'学生将无法打开该教师的作业，原有记录会保留。'))) return
  return manage(async () => {
    requireOk(await put(route+'/teachers', { userId, classId, enabled }))
    await load()
    toast.success('教师权限已更新')
  })
}
onMounted(reload)
</script>
<style scoped>
h3 { margin: 24px 0 8px; }
p { margin: 8px 0 14px; line-height: 1.7; }
.table-card { overflow-x: auto; }
</style>
