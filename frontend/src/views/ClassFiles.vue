<template>
  <div>

    <!-- 切换按钮 -->
    <div class="tab-switch">
      <button 
        class="tab-btn" 
        :class="{ active: activeTab === 'files' }" 
        @click="switchTab('files')"
      >
        班级文件
      </button>
      <button 
        class="tab-btn" 
        :class="{ active: activeTab === 'rubrics' }" 
        @click="switchTab('rubrics')"
      >
        班级试卷
      </button>
    </div>

    <!-- 班级文件列表 -->
    <div v-if="activeTab === 'files'">
      <div v-if="loading" class="loading-center"><div class="spinner"></div></div>
      <div v-else-if="files.length === 0" class="empty-state">
        <div class="empty-state-icon">&#128101;</div>
        <div class="empty-state-text">暂无共享文件</div>
        <div class="empty-state-hint">班级中还没有同学分享公开文件</div>
      </div>
      <div v-else class="file-grid">
        <FileCard v-for="file in files" :key="file.id" :file="file" :showEdit="file.userId === userStore.userId" :showDelete="file.userId === userStore.userId" @preview="handlePreviewFile" @download="handleDownloadFile" @remove="handleDeleteFile" @updated="handleFileUpdated" />
      </div>
    </div>

    <!-- 试卷列表 -->
    <div v-if="activeTab === 'rubrics'">
      <div v-if="rubricLoading" class="loading-center"><div class="spinner"></div></div>
      <div v-else-if="rubrics.length === 0" class="empty-state">
        <div class="empty-state-icon">&#128220;</div>
        <div class="empty-state-text">暂无公开试卷</div>
        <div class="empty-state-hint">班级中还没有同学分享试卷</div>
      </div>
      <div v-else class="rubric-list">
        <PaperCard v-for="rubric in rubrics" :key="rubric.id" :paper="rubric" @review="handleOpenRubric(rubric)" />
      </div>
    </div>

    <ExamPlayer :player="player" :can-edit="false" />

    <!-- 提示弹窗 -->
    <div v-if="showToast" class="modal-overlay" @click="showToast = false">
      <div class="confirm-modal">
        <h3>{{ toastTitle }}</h3>
        <p>{{ toastMessage }}</p>
        <div class="confirm-btns">
          <button class="btn btn-primary" @click="showToast = false">确定</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import ExamPlayer from '@/components/ExamPlayer.vue'
import { useExamPlayer } from '@/composables/useExamPlayer'
import { useFileActions } from '@/composables/useFileActions'
import { ref, onMounted } from 'vue'
import { apiGetClassPublicFiles, apiGetPublicRubrics, apiDeleteFile } from '@/api'
import { useUserStore } from '@/stores/user'
import type { HtmlFileItem, RubricItem } from '@/types'
import FileCard from '@/components/FileCard.vue'
import PaperCard from '@/components/PaperCard.vue'

const userStore = useUserStore()

// 标签页切换
const activeTab = ref<'files' | 'rubrics'>('rubrics')

// 文件相关
const files = ref<HtmlFileItem[]>([])
const loading = ref(true)

// 试卷相关
const rubrics = ref<RubricItem[]>([])
const rubricLoading = ref(true)
const player = useExamPlayer({ notify: showToastMsg })
const handleOpenRubric = player.openRubric
const { handlePreviewFile, handleDownloadFile } = useFileActions(showToastMsg)

// 提示弹窗
const showToast = ref(false)
const toastTitle = ref('')
const toastMessage = ref('')

function showToastMsg(title: string, message: string) {
  toastTitle.value = title
  toastMessage.value = message
  showToast.value = true
}

onMounted(async () => {
  await Promise.all([loadFiles(), loadRubrics()])
})

async function switchTab(tab: 'files' | 'rubrics') {
  activeTab.value = tab
  if (tab === 'rubrics' && rubrics.value.length === 0) {
    await loadRubrics()
  }
}

async function loadFiles() {
  try {
    const res = await apiGetClassPublicFiles()
    if (res.code === 200) files.value = res.data || []
  } catch (e) { console.error('获取班级共享文件失败', e) }
  finally { loading.value = false }
}

async function loadRubrics() {
  try {
    const res = await apiGetPublicRubrics()
    if (res.code === 200) {
      rubrics.value = res.data || []
    }
  } catch (e) { console.error('获取公开试卷列表失败', e) }
  finally { rubricLoading.value = false }
}

async function handleDeleteFile(file: HtmlFileItem) {
  if (!confirm(`确定要删除文件"${file.fileName}"吗？`)) return
  
  try {
    const res = await apiDeleteFile(file.id)
    if (res.code === 200) {
      files.value = files.value.filter(f => f.id !== file.id)
    }
  } catch (e) {
    console.error('删除文件失败', e)
    alert('删除文件失败')
  }
}

function handleFileUpdated(updatedFile: HtmlFileItem) {
  const idx = files.value.findIndex(f => f.id === updatedFile.id)
  if (idx !== -1) {
    files.value[idx] = updatedFile
  }
}


</script>

<style scoped>
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 24px; }
.page-title { font-size: 24px; font-weight: 700; color: var(--text-primary); }
.page-hint { font-size: 14px; color: var(--text-muted); }
.loading-center { display: flex; justify-content: center; padding: 64px 0; }

/* 标签切换 */
.tab-switch { display: flex; gap: 8px; margin-bottom: 24px; }
.tab-btn { padding: 10px 24px; border: 1px solid var(--border-glass); border-radius: 12px; background: var(--bg-glass); color: var(--text-muted); cursor: pointer; transition: all 0.3s ease; font-size: 14px; font-weight: 500; }
.tab-btn:hover { border-color: var(--accent); color: var(--text-secondary); }
.tab-btn.active { background: var(--accent-gradient); color: #fff; border-color: transparent; box-shadow: 0 4px 16px rgba(99,102,241,0.3); }

/* 试卷列表 */
.rubric-list { display: flex; flex-direction: column; gap: 16px; }

.modal-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 1000; backdrop-filter: blur(4px); }
.confirm-modal { background: var(--card-bg); border: 1px solid var(--border-glass); border-radius: 16px; padding: 24px; min-width: 320px; text-align: center; }
.confirm-modal h3 { margin: 0 0 12px; font-size: 18px; color: var(--text-primary); }
.confirm-modal p { margin: 0 0 20px; color: var(--text-secondary); font-size: 14px; }
.confirm-btns { display: flex; gap: 12px; justify-content: center; }
.tab-switch { flex-wrap: wrap; gap: 12px; }
@media (max-width: 600px) {
  .tab-btn { padding: 9px 12px; }
}
</style>
