<template>
  <div>
    
    <!-- 切换按钮 -->
    <div class="tab-switch">
      <button
        class="tab-btn"
        :class="{ active: activeTab === 'files' }"
        @click="activeTab = 'files'"
      >
        我的文件
      </button>
      <button
        class="tab-btn"
        :class="{ active: activeTab === 'rubrics' }"
        @click="activeTab = 'rubrics'"
      >
        我的试卷
      </button>
      <!-- 批量管理切换按钮 -->
      <button
        class="tab-btn batch-toggle-btn"
        :class="{ active: batchMode }"
        @click="toggleBatchMode"
      >
        {{ batchMode ? '退出管理' : '批量管理' }}
      </button>
    </div>

    <!-- 我的文件列表 -->
    <div v-if="activeTab === 'files'">
      <div v-if="loading" class="loading-center"><div class="spinner"></div></div>
      <div v-else-if="files.length === 0" class="empty-state">
        <div class="empty-state-icon">&#128194;</div>
        <div class="empty-state-text">暂无文件</div>
        <div class="empty-state-hint">点击上方按钮生成你的第一个文件</div>
      </div>
      <div v-else class="file-grid">
        <div v-for="file in files" :key="file.id" class="batch-card-wrapper" @click="batchMode && toggleFileSelection(file.id)">
          <!-- 批量选择复选框 -->
          <div v-if="batchMode" class="batch-checkbox" :class="{ checked: selectedFileIds.has(file.id) }" @click.stop="toggleFileSelection(file.id)">
            <svg v-if="selectedFileIds.has(file.id)" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3"><polyline points="20 6 9 17 4 12"/></svg>
          </div>
          <FileCard :file="file" :showEdit="!batchMode" :showDelete="!batchMode" @preview="handlePreviewFile" @download="handleDownloadFile" @remove="handleDeleteFile" @updated="handleFileUpdated" />
        </div>
      </div>
    </div>

    <!-- 试卷列表 -->
    <div v-if="activeTab === 'rubrics'">
      <div v-if="rubricLoading" class="loading-center"><div class="spinner"></div></div>
      <div v-else-if="rubrics.length === 0" class="empty-state">
        <div class="empty-state-icon">&#128220;</div>
        <div class="empty-state-text">暂无试卷</div>
        <div class="empty-state-hint">导入资料并核对题目后，就能创建第一份试卷</div>
      </div>
      <div v-else class="rubric-list">
        <PaperCard v-for="rubric in rubrics" :key="rubric.id" :paper="rubric" personal
          :selecting="batchMode" :selected="selectedRubricIds.has(rubric.id)" :copying="copying"
          @select="toggleRubricSelection(rubric.id)" @review="handleOpenRubric(rubric)" @copy="editCopy(rubric)"
          @rename="showEditRubric(rubric)" @export="handleGenerateHtml(rubric)" />
      </div>
    </div>

    <!-- 删除确认弹窗 -->
    <div v-if="showDeleteConfirm" class="modal-overlay confirm-overlay" @click.self="showDeleteConfirm = false">
      <div class="confirm-modal">
        <h3>确认删除</h3>
        <p>确定删除该试卷吗？删除后无法恢复。</p>
        <div class="confirm-btns">
          <button class="btn btn-secondary" @click="showDeleteConfirm = false">取消</button>
          <button class="btn btn-danger" @click="confirmDeleteRubric" :disabled="deleteLoading">
            <span v-if="deleteLoading" class="spinner"></span><span v-else>确定删除</span>
          </button>
        </div>
      </div>
    </div>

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

    <!-- 删除文件确认弹窗 -->
    <div v-if="showFileDeleteConfirm" class="modal-overlay" @click.self="showFileDeleteConfirm = false">
      <div class="confirm-modal">
        <h3>确认删除</h3>
        <p>确定要删除文件 "{{ pendingDeleteFile?.fileName }}" 吗？</p>
        <div class="confirm-btns">
          <button class="btn btn-secondary" @click="showFileDeleteConfirm = false">取消</button>
          <button class="btn btn-danger" @click="confirmDeleteFile">确定删除</button>
        </div>
      </div>
    </div>

    <!-- 批量删除确认弹窗 -->
    <div v-if="showBatchDeleteConfirm" class="modal-overlay confirm-overlay" @click.self="showBatchDeleteConfirm = false">
      <div class="confirm-modal">
        <h3>确认批量删除</h3>
        <p>确定删除选中的 {{ batchSelectedCount }} 项吗？删除后无法恢复。</p>
        <div class="confirm-btns">
          <button class="btn btn-secondary" @click="showBatchDeleteConfirm = false">取消</button>
          <button class="btn btn-danger" @click="confirmBatchDelete" :disabled="batchDeleteLoading">
            <span v-if="batchDeleteLoading" class="spinner"></span><span v-else>确定删除</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 批量操作底栏 -->
    <div v-if="batchMode" class="batch-action-bar">
      <div class="batch-action-left">
        <span class="batch-selected-count">已选择 {{ batchSelectedCount }} 项</span>
        <button class="btn btn-ghost btn-sm" @click="clearSelection" :disabled="batchSelectedCount === 0">取消选择</button>
      </div>
      <button class="btn btn-danger" @click="handleBatchDelete" :disabled="batchSelectedCount === 0">
        批量删除
      </button>
    </div>

    <!-- 修改试卷弹窗 -->
    <div v-if="showEditModal" class="modal-overlay" @click.self="showEditModal = false">
      <div class="modal-content">
        <h3 style="font-size:18px;margin-bottom:20px">修改试卷</h3>
        <div class="form-group">
          <label class="form-label">试卷名称</label>
          <input v-model="editRubricForm.title" class="form-input" placeholder="请输入试卷名称" />
        </div>
        <div class="form-group" style="display:flex;align-items:center;justify-content:space-between">
          <label class="form-label" style="margin-bottom:0">{{ needsTarget ? '公开给当前班级' : '公开给原班级' }}</label>
          <label class="toggle">
            <input :disabled="needsTarget && !shareClass && editRubricForm.isPrivate" :checked="!editRubricForm.isPrivate" @change="editRubricForm.isPrivate = !($event?.target as HTMLInputElement)?.checked" type="checkbox" />
            <span class="toggle-slider"></span>
          </label>
        </div>
        <p class="form-label" aria-live="polite">{{ needsTarget ? shareLabel : originalRubric?.className }}</p>
        <div style="display:flex;gap:12px;margin-top:24px">
          <button class="btn btn-secondary" @click="showEditModal = false">取消</button>
          <button class="btn btn-danger" @click="deleteRubric" :disabled="deleteLoading">
            <span v-if="deleteLoading" class="spinner"></span><span v-else>删除</span>
          </button>
          <button class="btn btn-primary" @click="submitEditRubric" :disabled="editLoading">
            <span v-if="editLoading" class="spinner"></span><span v-else>保存</span>
          </button>
        </div>
      </div>
    </div>

    <ExamPlayer :player="player" :can-edit="true" />
  </div>
</template>

<script setup lang="ts">
import ExamPlayer from '@/components/ExamPlayer.vue'
import { usePaperSharing } from '@/composables/usePaperSharing'
import { useExamPlayer } from '@/composables/useExamPlayer'
import { useFileActions } from '@/composables/useFileActions'
import { ref, onMounted, watch, computed } from 'vue'
import { apiGetMyFiles, apiGetMyRubrics, apiUpdateRubric, apiDeleteRubric, apiGenerateRubricHtml, apiDeleteFile, apiBatchDeleteRubrics, apiBatchDeleteFiles } from '@/api'
import { copyPaper, errorText } from '@/api/learning'
import type { HtmlFileItem, RubricItem } from '@/types'
import FileCard from '@/components/FileCard.vue'
import PaperCard from '@/components/PaperCard.vue'

// 标签页切换
const activeTab = ref<'files' | 'rubrics'>('rubrics')

// 批量管理模式
const batchMode = ref(false)
const selectedRubricIds = ref<Set<number>>(new Set())
const selectedFileIds = ref<Set<number>>(new Set())
const showBatchDeleteConfirm = ref(false)
const batchDeleteLoading = ref(false)

// 当前批量选中的数量
const batchSelectedCount = computed(() => {
  return activeTab.value === 'files' ? selectedFileIds.value.size : selectedRubricIds.value.size
})

// 切换标签页时清空选择
watch(activeTab, () => {
  clearSelection()
})

// 文件相关
const files = ref<HtmlFileItem[]>([])
const loading = ref(true)

// 试卷相关
const rubrics = ref<RubricItem[]>([])
const rubricLoading = ref(true)
const player = useExamPlayer({ notify: showToastMsg })
const handleOpenRubric = player.openRubric
const copying = ref<number>()
async function editCopy(rubric: RubricItem) {
  if (copying.value || !window.confirm('为《' + rubric.title + '》创建一份仅自己可见的副本？原卷和练习记录会保留。')) return
  copying.value = rubric.id
  try {
    const { rubricId } = await copyPaper(rubric.id)
    await loadRubrics()
    const created = rubrics.value.find(item => item.id === rubricId)
    if (created) await handleOpenRubric(created, true)
    else showToastMsg('已创建副本', '请刷新我的试卷后编辑副本')
  } catch (e) { showToastMsg('错误', errorText(e)) }
  finally { copying.value = undefined }
}
const { handlePreviewFile, handleDownloadFile } = useFileActions(showToastMsg)

// 修改试卷弹窗
const showEditModal = ref(false)
const { target: shareClass, label: shareLabel, refresh: refreshClass } = usePaperSharing()
const editRubricForm = ref({
  id: 0,
  title: '',
  isPrivate: false
})
const originalRubric = computed(() => rubrics.value.find(row => row.id === editRubricForm.value.id))
// 已公开的旧卷继续留在原班，只有从私有变为公开或补绑旧卷时才使用当前班级。
const needsTarget = computed(() => !!originalRubric.value?.isPrivate || !originalRubric.value?.classId)
const editLoading = ref(false)
const deleteLoading = ref(false)
const showDeleteConfirm = ref(false)

// 提示弹窗
const showToast = ref(false)
const toastTitle = ref('')
const toastMessage = ref('')

function showToastMsg(title: string, message: string) {
  toastTitle.value = title
  toastMessage.value = message
  showToast.value = true
}

// ========== 批量管理相关 ==========

/** 切换批量管理模式 */
function toggleBatchMode() {
  batchMode.value = !batchMode.value
  if (!batchMode.value) {
    // 退出批量模式时清空选择
    clearSelection()
  }
}

/** 切换试卷选中状态 */
function toggleRubricSelection(id: number) {
  const newSet = new Set(selectedRubricIds.value)
  if (newSet.has(id)) {
    newSet.delete(id)
  } else {
    newSet.add(id)
  }
  selectedRubricIds.value = newSet
}

/** 切换文件选中状态 */
function toggleFileSelection(id: number) {
  const newSet = new Set(selectedFileIds.value)
  if (newSet.has(id)) {
    newSet.delete(id)
  } else {
    newSet.add(id)
  }
  selectedFileIds.value = newSet
}

/** 清空选择 */
function clearSelection() {
  selectedRubricIds.value = new Set()
  selectedFileIds.value = new Set()
}

/** 点击批量删除按钮 */
function handleBatchDelete() {
  showBatchDeleteConfirm.value = true
}

/** 确认批量删除 */
async function confirmBatchDelete() {
  batchDeleteLoading.value = true
  try {
    if (activeTab.value === 'files') {
      // 批量删除文件
      const ids = Array.from(selectedFileIds.value)
      const res = await apiBatchDeleteFiles(ids)
      if (res.code === 200) {
        showToastMsg('成功', `成功删除 ${ids.length} 个文件`)
        await loadFiles()
      } else {
        showToastMsg('错误', res.message || '批量删除失败')
      }
    } else {
      // 批量删除试卷
      const ids = Array.from(selectedRubricIds.value)
      const res = await apiBatchDeleteRubrics(ids)
      if (res.code === 200) {
        showToastMsg('成功', `成功删除 ${ids.length} 个试卷`)
        await loadRubrics()
      } else {
        showToastMsg('错误', res.message || '批量删除失败')
      }
    }
    // 删除成功后退出批量模式
    showBatchDeleteConfirm.value = false
    batchMode.value = false
    clearSelection()
  } catch (e) {
    console.error('批量删除失败', e)
    showToastMsg('错误', '批量删除失败')
  } finally {
    batchDeleteLoading.value = false
  }
}

onMounted(async () => {
  await Promise.all([loadFiles(), loadRubrics()])
})

async function loadFiles() {
  try {
    const res = await apiGetMyFiles()
    if (res.code === 200) {
      // 直接使用 isPrivate 字段
      files.value = res.data || []
    }
  } catch (e) { console.error('获取文件列表失败', e) }
  finally { loading.value = false }
}

async function loadRubrics() {
  try {
    const res = await apiGetMyRubrics()
    if (res.code === 200) {
      rubrics.value = res.data || []
    }
  } catch (e) { console.error('获取试卷列表失败', e) }
  finally { rubricLoading.value = false }
}

// 显示修改试卷弹窗
function showEditRubric(rubric: RubricItem) {
  editRubricForm.value = {
    id: rubric.id,
    title: rubric.title,
    isPrivate: rubric.isPrivate || !rubric.classId
  }
  showEditModal.value = true
  if (rubric.isPrivate || !rubric.classId) void refreshClass()
}

// 提交修改
async function submitEditRubric() {
  if (!editRubricForm.value.title.trim()) {
    showToastMsg('提示', '请输入试卷名称')
    return
  }
  const publishing = needsTarget.value && !editRubricForm.value.isPrivate
  if (publishing && !shareClass.value) {
    showToastMsg('提示', '请先确认当前共享班级')
    return
  }
  editLoading.value = true
  try {
    const res = await apiUpdateRubric({
      id: editRubricForm.value.id,
      title: editRubricForm.value.title,
      isPrivate: editRubricForm.value.isPrivate,
      classId: publishing ? shareClass.value?.id : undefined
    })
    if (res.code === 200) {
      await Promise.all([loadRubrics(), loadFiles()])
      showEditModal.value = false
      showToastMsg('成功', '修改成功')
    } else {
      showToastMsg('错误', res.message || '修改失败')
    }
  } catch (e) { console.error('修改试卷失败', e) }
  finally { editLoading.value = false }
}

// 删除试卷
function deleteRubric() {
  showDeleteConfirm.value = true
}

async function confirmDeleteRubric() {
  deleteLoading.value = true
  try {
    const res = await apiDeleteRubric(editRubricForm.value.id)
    if (res.code === 200) {
      rubrics.value = rubrics.value.filter(r => r.id !== editRubricForm.value.id)
      showEditModal.value = false
      showDeleteConfirm.value = false
      showToastMsg('成功', '删除成功')
    } else {
      showToastMsg('错误', res.message || '删除失败')
    }
  } catch (e) { 
    console.error('删除试卷失败', e)
    showToastMsg('错误', '删除失败')
  }
  finally { deleteLoading.value = false }
}

// 删除文件
const showFileDeleteConfirm = ref(false)
const pendingDeleteFile = ref<HtmlFileItem | null>(null)

function handleDeleteFile(file: HtmlFileItem) {
  pendingDeleteFile.value = file
  showFileDeleteConfirm.value = true
}

function handleFileUpdated(updatedFile: HtmlFileItem) {
  const idx = files.value.findIndex(f => f.id === updatedFile.id)
  if (idx !== -1) {
    files.value[idx] = updatedFile
  }
  showToastMsg('成功', '修改成功')
}

async function confirmDeleteFile() {
  if (!pendingDeleteFile.value) return
  const file = pendingDeleteFile.value
  showFileDeleteConfirm.value = false
  
  try {
    const res = await apiDeleteFile(file.id)
    if (res.code === 200) {
      showToastMsg('成功', '删除成功')
      await loadFiles()
    } else {
      showToastMsg('错误', res.message || '删除失败')
    }
  } catch (e) {
    console.error('删除文件失败', e)
    showToastMsg('错误', '删除失败')
  } finally {
    pendingDeleteFile.value = null
  }
}

// 生成HTML文件
async function handleGenerateHtml(rubric: RubricItem) {
  try {
    const res = await apiGenerateRubricHtml(rubric.id, rubric.title + '.html', rubric.isPrivate)
    if (res.code === 200) {
      showToastMsg('导出完成', res.message || 'HTML 已保存到您的文件列表中。')
      await loadFiles()
    } else {
      showToastMsg('错误', res.message || '生成失败')
    }
  } catch (e) {
    console.error('生成HTML失败', e)
    showToastMsg('错误', '生成失败')
  }
}


</script>

<style scoped>
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 28px; }
.page-title { font-size: 28px; font-weight: 700; color: var(--text-primary); letter-spacing: -0.02em; }
.loading-center { display: flex; justify-content: center; padding: 80px 0; }

.tab-switch { display: flex; gap: 8px; margin-bottom: 28px; }
.tab-btn { padding: 10px 24px; border: 1px solid var(--border-glass); border-radius: 12px; background: var(--bg-glass); color: var(--text-muted); cursor: pointer; transition: all 0.3s ease; font-size: 14px; font-weight: 500; }
.tab-btn:hover { border-color: var(--accent); color: var(--text-secondary); }
.tab-btn.active { background: var(--accent-gradient); color: #fff; border-color: transparent; box-shadow: 0 4px 16px rgba(99,102,241,0.3); }

.rubric-list { display: flex; flex-direction: column; gap: 16px; }

.modal-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 1000; backdrop-filter: blur(4px); }
.confirm-overlay { z-index: 1100; }
.confirm-modal { background: var(--card-bg); border: 1px solid var(--border-glass); border-radius: 16px; padding: 24px; min-width: 320px; text-align: center; }
.confirm-modal h3 { margin: 0 0 12px; font-size: 18px; color: var(--text-primary); }
.confirm-modal p { margin: 0 0 20px; color: var(--text-secondary); font-size: 14px; }
.confirm-btns { display: flex; gap: 12px; justify-content: center; }

/* 批量管理按钮 */
.batch-toggle-btn { margin-left: auto; }
.batch-toggle-btn.active { background: linear-gradient(135deg, #f59e0b 0%, #d97706 100%); border-color: transparent; box-shadow: 0 4px 16px rgba(245,158,11,0.3); }

/* 批量选择复选框 */
.batch-checkbox { width: 22px; height: 22px; border: 2px solid var(--border-glass); border-radius: 6px; display: flex; align-items: center; justify-content: center; cursor: pointer; transition: all 0.2s ease; flex-shrink: 0; background: var(--bg-glass); }
.batch-checkbox:hover { border-color: var(--accent); }
.batch-checkbox.checked { background: var(--accent-gradient); border-color: transparent; }
.batch-checkbox svg { width: 14px; height: 14px; color: #fff; }

/* 文件卡片批量选择包装器 */
.batch-card-wrapper { position: relative; display: flex; align-items: flex-start; gap: 10px; }
.batch-card-wrapper .batch-checkbox { margin-top: 16px; z-index: 1; }
.batch-card-wrapper .file-card { flex: 1; }

/* 试卷卡片批量选中样式 */

/* 批量操作底栏 */
.batch-action-bar { position: fixed; bottom: 0; left: 0; right: 0; display: flex; align-items: center; justify-content: space-between; padding: 16px 32px; background: var(--card-bg); border-top: 1px solid var(--border-glass); box-shadow: 0 -4px 24px rgba(0,0,0,0.2); z-index: 100; backdrop-filter: blur(12px); }
.batch-action-left { display: flex; align-items: center; gap: 16px; }
.batch-selected-count { font-size: 14px; font-weight: 500; color: var(--text-secondary); }
.btn-ghost { background: transparent; border: 1px solid var(--border-glass); color: var(--text-secondary); }
.btn-ghost:hover { border-color: var(--accent-border); color: var(--accent); }
.btn-ghost:disabled { opacity: 0.4; cursor: not-allowed; }
.tab-switch { flex-wrap: wrap; gap: 12px; }
@media (max-width: 600px) {
  .tab-btn { padding: 9px 12px; }
}
</style>
