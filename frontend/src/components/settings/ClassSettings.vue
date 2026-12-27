<template>
  <section class="settings-card" aria-labelledby="membership-heading">
    <div class="card-header">
      <div class="header-content"><h2 id="membership-heading">我的班级</h2>
        <p>个人账号可以独立学习。班级资料在管理员通过申请后开放。</p>
      </div>
      <button type="button" class="btn btn-sm" :disabled="busy" @click="load()">刷新</button>
    </div>
    <div class="card-body" aria-live="polite">
      <p v-if="message" role="alert">{{ message }}</p>
      <p v-if="!entry && busy">正在读取班级信息…</p>
      <template v-if="entry">
        <p v-if="entry.classId">{{ entry.className }} · {{ entry.teacher ? '任课教师' : '班级成员' }}。转班请联系管理员。</p>
        <div v-else-if="entry.latest?.state === 'PENDING'" class="input-group">
          <span>已申请加入{{ entry.latest.className || '该班级' }}，等待审核。</span>
          <button type="button" class="btn btn-sm" :disabled="busy" @click="withdraw">撤销申请</button>
        </div>
        <template v-else>
          <p v-if="entry.latest?.state === 'REJECTED'">申请未通过，请先核对学号和班级名称。</p>
          <form class="input-group" @submit.prevent="apply">
            <input class="form-input" aria-label="申请加入的班级全名" placeholder="输入班级全名" v-model.trim="name" required maxlength="100">
            <button class="btn btn-primary btn-sm" :disabled="!name || busy">申请加入</button>
          </form>
        </template>
      </template>
    </div>
  </section>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { membership, applyClass, cancelClass, type Membership } from '@/api/membership'

const entry = ref<Membership>()
const busy = ref(false)
const name = ref('')
const message = ref('')
async function load(change?: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  message.value = ''
  try {
    if (change) await change()
    entry.value = await membership()
    name.value = ''
  } catch (e) {
    message.value = (e as Error)?.message || '班级信息加载失败，请稍后重试'
  } finally { busy.value = false }
}
function apply() {
  if (name.value) void load(() => applyClass(name.value))
}
function withdraw() {
  const id = entry.value?.latest?.id
  if (id) void load(() => cancelClass(id))
}
onMounted(() => load())
</script>
