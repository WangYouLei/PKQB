<template>
  <div>
    <div class="page-header">
      <h2 class="page-title">&#128218; 上传知识库</h2>
      <span class="page-hint">默认仅自己可见。上传后可在资料库中选择是否共享给班级。</span>
    </div>

    <RecentUploads :items="recent" :error="recentError" :busy="uploading" :refreshing="refreshing"
                   @refresh="refresh" @resume="resumeTask" />
    <div class="card" style="padding:32px">
      <DocumentPicker v-model="selectedFile" :disabled="uploading" />
      <button class="btn btn-primary" style="margin-top:16px" @click="handleFileUpload" :disabled="!selectedFile || uploading">
        <span v-if="uploading" class="spinner"></span><span v-else>上传到知识库</span>
      </button>

      <p v-if="uploading" role="status">{{ progress }}，离开后可从近期任务继续查看。</p>
      <!-- 结果提示 -->
      <div v-if="uploadResult" class="upload-result" :class="uploadResult.success ? 'success' : 'error'">
        <div class="result-icon">{{ uploadResult.success ? '&#9989;' : '&#10060;' }}</div>
        <div class="result-text">{{ uploadResult.message }}</div>
        <button class="btn btn-sm btn-ghost" @click="uploadResult=null">关闭</button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import DocumentPicker from '@/components/DocumentPicker.vue'
import RecentUploads from '@/components/RecentUploads.vue'
import { useUploadTask } from '@/composables/useUploadTask'
import { ref } from 'vue'

const selectedFile = ref<File|null>(null)
const { recent, recentError, refreshing, refresh, busy: uploading, progress, run } = useUploadTask('KNOWLEDGE')
const uploadResult = ref<{ success: boolean; message: string } | null>(null)

async function processUpload(input: { file: File } | { taskId: string }) {
  uploadResult.value = null
  try {
    const status = await run(input)
    if (!status) return
    const success = status.status === 'SUCCESS'
    uploadResult.value = { success, message: status.message || (success ? '上传完成' : '上传失败') }
    if (success && 'file' in input && selectedFile.value === input.file) {
      selectedFile.value = null
    }
  } catch (e: unknown) {
    uploadResult.value = { success: false, message: (e as Error).message || '上传失败，请查看近期任务' }
  }
}

function handleFileUpload() {
  if (selectedFile.value) return processUpload({ file: selectedFile.value })
}

function resumeTask(taskId: string) {
  return processUpload({ taskId })
}
</script>

<style scoped>
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 24px; }
.page-title { font-size: 24px; font-weight: 700; color: var(--text-primary); }
.page-hint { font-size: 14px; color: var(--text-muted); }
.upload-result { margin-top: 24px; padding: 16px 20px; border-radius: 12px; display: flex; align-items: center; gap: 12px; }
.upload-result.success { background: rgba(34,197,94,0.1); border: 1px solid rgba(34,197,94,0.3); }
.upload-result.error { background: rgba(239,68,68,0.1); border: 1px solid rgba(239,68,68,0.3); }
.result-icon { font-size: 24px; }
.result-text { flex: 1; font-size: 14px; }
</style>
