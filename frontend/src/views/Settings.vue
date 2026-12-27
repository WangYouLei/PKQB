<template>
  <div class="settings-page">
    <div class="page-header">
      <h1>设置</h1>
      <p>账号、班级和学习偏好</p>
    </div>
    <AvatarSettings />
    <AccountSettings />
    <ClassSettings />
    <details class="advanced-options"><summary>高级设置 · 模型渠道、密钥与用量</summary>

    <div class="settings-card">
      <div class="card-header">
        <div class="header-icon">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <path d="M21 2l-2 2m-7.61 7.61a5.5 5.5 0 1 1-7.778 7.778 5.5 5.5 0 0 1 7.777-7.777zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3m-3.5 3.5L19 4"/>
          </svg>
        </div>
        <div class="header-content">
          <h2>模型渠道与 API Key</h2>
          <p>配置您自己的 API Key 以解除使用次数限制</p>
        </div>
      </div>

      <div class="card-body">
        <div class="status-info" v-if="status">
          <div class="status-item">
            <span class="status-label">当前状态</span>
            <span class="status-value" :class="{ 'has-key': status.hasOwnApiKey }">
              {{ status.hasOwnApiKey ? '已配置个人 API Key' : '使用平台 API Key' }}
            </span>
          </div>
          <div class="status-item">
            <span class="status-label">使用模式</span>
            <span class="status-value">
              {{ status.currentMode === 'PERSONAL' ? '个人文本模型' : '平台文本模型' }}
            </span>
          </div>
          <div class="status-item">
            <span class="status-label">文本对话额度</span>
            <span class="status-value" :class="{ 'limited': status.hasRateLimit }">
              {{ status.hasRateLimit ? '使用平台额度' : '使用个人密钥' }}
            </span>
          </div>
        </div>

        <div class="api-key-section">
          <label for="key-channel" class="input-label">密钥所属渠道</label>
          <select id="key-channel" v-model="keyChannel" class="form-select" :disabled="saving || deleting">
            <option v-for="option in keyOptions" :key="option.value" :value="option.value">
              {{ option.label }}{{ configured.includes(option.value) ? '（已配置）' : '' }}
            </option>
          </select>
          <label class="input-label">API Key</label>
          <div class="input-group">
            <input
              :type="showApiKey ? 'text' : 'password'"
              v-model="apiKeyInput"
              :placeholder="isMaskedKey ? '' : '请输入' + getChannelDisplayName(keyChannel) + '渠道的 API Key'"
              autocomplete="off" :disabled="saving || deleting || !channelAvailable"
              class="api-key-input"
              @focus="handleApiKeyFocus"
              @blur="handleApiKeyBlur"
            />
            <button class="toggle-visibility-btn" @click="showApiKey = !showApiKey">
              <svg v-if="showApiKey" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/>
                <line x1="1" y1="1" x2="23" y2="23"/>
              </svg>
              <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/>
                <circle cx="12" cy="12" r="3"/>
              </svg>
            </button>
          </div>
          <p class="input-hint">
            {{ channelAvailable ? '密钥只用于所选渠道。新增模型时请使用同一渠道。' : '该渠道暂不可用，已存密钥可以删除。' }}
          </p>
        </div>

        <div class="action-buttons">
          <button class="btn btn-primary" @click="handleSave" :disabled="saving || deleting || !channelAvailable || !apiKeyInput.trim() || (isMaskedKey && apiKeyInput === MASKED_KEY)">
            <svg v-if="saving" class="spinner" viewBox="0 0 24 24">
              <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
            </svg>
            {{ saving ? '保存中...' : '保存 API Key' }}
          </button>
          <button 
            class="btn btn-danger" 
            @click="handleDelete" 
             :disabled="deleting || saving"
            v-if="selectedKeyConfigured"
          >
            <svg v-if="deleting" class="spinner" viewBox="0 0 24 24">
              <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
            </svg>
            {{ deleting ? '删除中...' : '删除本渠道密钥' }}
          </button>
        </div>

        <details v-if="configured.length" class="delete-all-keys">
          <summary>清除所有渠道配置</summary>
          <p class="input-hint">将删除全部已保存的个人密钥和关联模型，此操作无法撤销。</p>
          <button class="btn btn-danger" :disabled="saving || deleting" @click="handleDeleteAll">删除全部密钥和模型</button>
        </details>

        <!-- 模型管理 -->
        <div class="model-section" v-if="status?.hasOwnApiKey">
          <div class="model-header">
            <label class="input-label">模型管理</label>
            <span class="model-count">已添加 {{ modelCount }}/{{ maxModelCount }} 个模型</span>
          </div>
          
          <!-- 多模型说明 -->
          <div class="model-info-card">
            <div class="model-info-icon">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <circle cx="12" cy="12" r="10"/>
                <line x1="12" y1="16" x2="12" y2="12"/>
                <line x1="12" y1="8" x2="12.01" y2="8"/>
              </svg>
            </div>
            <div class="model-info-content">
              <h4>多模型协作说明</h4>
              <ul>
                <li><strong>主模型</strong>：用于所有单模型操作（如AI对话、知识库问答等），并负责整合辅助模型的回答</li>
                <li><strong>辅助模型</strong>：首轮解题使用主模型。主动请求独立复核时，可按配置让辅助模型参与核对</li>
                <li><strong>视觉模型</strong>：用于上传题目时的图片识别和PDF解析，支持文字和图片同时理解</li>
                <li><strong>用量提示</strong>：主动复核可能额外消耗一次平台额度。模型结论冲突时请对照原文核验</li>
              </ul>
            </div>
          </div>
          
          <ModelList :models="status.allModels || []" :deleting-model-id="deletingModelId"
                     @edit="editingModel = $event" @promote="handleSetMainModel" @remove="handleDeleteModel" />

          <!-- 添加模型 -->
          <div class="add-model-section" v-if="modelChannels.length && (canAddMainModel || canAddAssistantModel || canAddVisionModel)">
            <div class="add-model-form">
              <div class="model-channel-select">
                <select v-model="newModelChannel" class="form-select">
                  <option v-for="option in addChannels" :key="option.value" :value="option.value">
                    {{ option.label }}
                  </option>
                </select>
              </div>
              <input 
                v-model="newModelName" 
                type="text" 
                class="form-input add-model-input" 
                :placeholder="getPlaceholderForChannel(newModelChannel)"
              />
              <div class="add-model-options">
                <label class="checkbox-label" :class="{ disabled: !canAddMainModel }">
                  <input type="checkbox" v-model="newModelIsMain" :disabled="!canAddMainModel" @change="newModelIsVision = false" />
                  <span>设为主模型</span>
                </label>
                <label class="checkbox-label" :class="{ disabled: !canAddVisionModel }">
                  <input type="checkbox" v-model="newModelIsVision" :disabled="!canAddVisionModel || !modelChannels.some(c => c.vision)" @change="newModelIsMain = false" />
                  <span>视觉模型</span>
                </label>
                <button class="btn btn-primary btn-sm" @click="handleAddModel" :disabled="savingModel || !newModelName.trim() || !newModelChannel">
                  <svg v-if="savingModel" class="spinner" viewBox="0 0 24 24">
                    <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
                  </svg>
                  {{ savingModel ? '添加中...' : '添加模型' }}
                </button>
              </div>
            </div>
            <p class="input-hint" v-if="newModelChannel === 'dashscope'">
              不勾选则默认为辅助模型。您可以在 <a href="https://bailian.console.aliyun.com/" target="_blank" rel="noopener">阿里云百炼控制台</a> 获取模型名称
            </p>
            <p class="input-hint" v-else-if="newModelChannel === 'openai'">
              不勾选则默认为辅助模型。OpenAI 兼容接口支持 Claude、本地部署模型等，请确保已配置对应的 API 地址
            </p>
            <p class="input-hint" v-else-if="newModelChannel === 'deepseek'">
              不勾选则默认为辅助模型。您可以在 <a href="https://platform.deepseek.com/api_keys" target="_blank" rel="noopener">DeepSeek 开放平台</a> 获取 API Key，模型名称如 deepseek-chat、deepseek-reasoner
            </p>
            <p class="input-hint" v-else>
              不勾选则默认为辅助模型。请在对应平台获取模型名称和 API Key
            </p>
          </div>
          
          <!-- 多模型状态提示 -->
          <div class="multi-model-status" v-if="status?.allModels && status.allModels.length > 0">
            <div class="status-badge" :class="{ active: supportsMultiModel }">
              {{ supportsMultiModel ? '✓ 多模型协作已启用' : '○ 需要主模型和至少一个辅助模型，并配置对应的渠道密钥' }}
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="info-card">
      <div class="info-icon">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <circle cx="12" cy="12" r="10"/>
          <line x1="12" y1="16" x2="12" y2="12"/>
          <line x1="12" y1="8" x2="12.01" y2="8"/>
        </svg>
      </div>
      <div class="info-content">
        <h3>使用说明</h3>
        <ul>
          <li>平台对话和知识库问答每天各 10 次，平台试卷解析和知识库录入每天各 5 次。</li>
          <li>文本与视觉模型分别选择密钥。使用个人模型的费用由本人承担。解析中如调用平台模型，整份试卷只计一次。</li>
          <li>本地解析不消耗平台额度。知识库录入需要平台向量索引，每次任务最多计一次。</li>
          <li>删除渠道密钥会同时删除该渠道的模型，其他渠道的配置保留。</li>
        </ul>
      </div>
    </div>
    </details>
    <ModelEditor v-if="editingModel" :key="editingModel.id" :model="editingModel" :channels="editChannels"
                 @close="editingModel = null" @updated="modelUpdated" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, computed, watch } from 'vue'
import { useUserStore } from '@/stores/user'
import { useToast } from '@/composables/useToast'
import { apiGetApiKeyStatus, apiSaveApiKey, apiDeleteApiKey, apiDeleteAllApiKeys, apiAddModel, apiDeleteModel, apiSetMainModel } from '@/api'
import ClassSettings from '@/components/settings/ClassSettings.vue'
import AccountSettings from '@/components/settings/AccountSettings.vue'
import AvatarSettings from '@/components/settings/AvatarSettings.vue'
import ModelEditor from '@/components/settings/ModelEditor.vue'
import ModelList from '@/components/settings/ModelList.vue'
import { getChannelDisplayName, getPlaceholderForChannel } from '@/components/settings/channels'
import '@/components/settings/common.css'
import type { ApiKeyStatus, ModelsEntity } from '@/types'

const userStore = useUserStore()
const status = ref<ApiKeyStatus | null>(null)
const apiKeyInput = ref('')
const showApiKey = ref(false)
const saving = ref(false)
const deleting = ref(false)
const newModelName = ref('')
const newModelIsMain = ref(false)
const newModelIsVision = ref(false)
const newModelChannel = ref('dashscope')
const savingModel = ref(false)
const deletingModelId = ref<number | null>(null)

/** 可选模型渠道（添加与修改共用） */
const keyChannel = ref('dashscope')
const configured = computed(() => status.value?.configuredChannels || [])
const channelOptions = computed(() => status.value?.channels || [])
const keyOptions = computed(() => [
  ...channelOptions.value,
  ...configured.value.filter(key => !channelOptions.value.some(c => c.value === key))
    .map(value => ({ value, label: getChannelDisplayName(value) + '（暂不可用）', vision: false }))
])
const selectedKeyConfigured = computed(() => configured.value.includes(keyChannel.value))
const channelAvailable = computed(() => channelOptions.value.some(c => c.value === keyChannel.value))
const modelChannels = computed(() => channelOptions.value.filter(c => configured.value.includes(c.value)))
const addChannels = computed(() => modelChannels.value.filter(c => !newModelIsVision.value || c.vision))
const editChannels = computed(() => modelChannels.value.filter(c => editingModel.value?.modelType !== 2 || c.vision))

const MASKED_KEY = '***************'
const isMaskedKey = ref(false)

function displaySelectedKey() {
  showApiKey.value = false
  isMaskedKey.value = selectedKeyConfigured.value
  apiKeyInput.value = isMaskedKey.value ? MASKED_KEY : ''
}

watch(keyChannel, displaySelectedKey, { flush: 'sync' })
watch(addChannels, channels => {
  if (!channels.some(c => c.value === newModelChannel.value)) newModelChannel.value = channels[0]?.value || ''
})

const mainModel = computed(() => status.value?.allModels?.find(m => m.modelType === 0))
const assistantModels = computed(() => status.value?.allModels?.filter(m => m.modelType === 1) || [])
const visionModel = computed(() => status.value?.allModels?.find(m => m.modelType === 2) || null)
const modelCount = computed(() => status.value?.modelCount ?? 0)
const maxModelCount = computed(() => status.value?.maxModelCount ?? 4)
const supportsMultiModel = computed(() => status.value?.supportsMultiModel ?? false)

// 按类型判断是否还能添加
const canAddMainModel = computed(() => !mainModel.value)
const canAddAssistantModel = computed(() => assistantModels.value.length < 2)
const canAddVisionModel = computed(() => !visionModel.value)

onMounted(async () => {
  await loadStatus()
})

async function loadStatus() {
  if (!userStore.userId) return
  try {
    const res = await apiGetApiKeyStatus()
    if (res.code === 200) {
      status.value = res.data
      if (!keyOptions.value.some(c => c.value === keyChannel.value)) {
        keyChannel.value = keyOptions.value[0]?.value || ''
      }
      displaySelectedKey()
    }
  } catch (error) {
    console.error('获取 API Key 状态失败:', error)
  }
}

function handleApiKeyFocus() {
  if (isMaskedKey.value && apiKeyInput.value === MASKED_KEY) {
    apiKeyInput.value = ''
    isMaskedKey.value = false
  }
}

function handleApiKeyBlur() {
  if (!apiKeyInput.value.trim() && selectedKeyConfigured.value) {
    apiKeyInput.value = MASKED_KEY
    isMaskedKey.value = true
  }
}

async function handleAddModel() {
  if (savingModel.value || !newModelName.value.trim() || !userStore.userId) return
  if (!addChannels.value.some(c => c.value === newModelChannel.value)) {
    toast.error('请先配置支持该模型类型的渠道')
    return
  }
  
  // 从 checkbox 计算 modelType：主模型=0，视觉=2，辅助模型=1
  const modelType = newModelIsMain.value ? 0 : newModelIsVision.value ? 2 : 1

  // 前端按类型校验
  if (modelType === 0 && !canAddMainModel.value) {
    alert('主模型已存在，最多只能设置1个主模型')
    return
  }
  if (modelType === 1 && !canAddAssistantModel.value) {
    alert('辅助模型已达到最大数量限制（2个）')
    return
  }
  if (modelType === 2 && !canAddVisionModel.value) {
    alert('视觉模型已存在，最多只能设置1个视觉模型')
    return
  }

  savingModel.value = true
  try {
    const res = await apiAddModel(newModelName.value.trim(), modelType, newModelChannel.value)
    if (res.code === 200) {
      alert('模型添加成功')
      newModelName.value = ''
      newModelIsMain.value = false
      newModelIsVision.value = false
      await loadStatus()
    } else {
      alert(res.message || '模型添加失败')
    }
  } catch (error) {
    console.error('添加模型失败:', error)
    alert('模型添加失败')
  } finally {
    savingModel.value = false
  }
}

async function handleDeleteModel(modelId: number) {
  if (!userStore.userId) return
  if (!confirm('确定要删除这个模型吗？')) return
  
  deletingModelId.value = modelId
  try {
    const res = await apiDeleteModel(modelId)
    if (res.code === 200) {
      alert('模型删除成功')
      await loadStatus()
    } else {
      alert(res.message || '模型删除失败')
    }
  } catch (error) {
    console.error('删除模型失败:', error)
    alert('模型删除失败')
  } finally {
    deletingModelId.value = null
  }
}

async function handleSetMainModel(modelId: number) {
  if (!userStore.userId) return
  if (!confirm('确定要将此模型设为主模型吗？')) return
  
  try {
    const res = await apiSetMainModel(modelId)
    if (res.code === 200) {
      alert('主模型设置成功')
      await loadStatus()
    } else {
      alert(res.message || '设置主模型失败')
    }
  } catch (error) {
    console.error('设置主模型失败:', error)
    alert('设置主模型失败')
  }
}

const toast = useToast()

const editingModel = ref<ModelsEntity | null>(null)

async function modelUpdated() {
  editingModel.value = null
  await loadStatus()
}

async function handleSave() {
  if (saving.value || deleting.value || !channelAvailable.value || !userStore.userId || !apiKeyInput.value.trim()) return
  if (isMaskedKey.value && apiKeyInput.value === MASKED_KEY) {
    alert('请输入新的 API Key')
    return
  }
  saving.value = true
  try {
    const res = await apiSaveApiKey(apiKeyInput.value.trim(), keyChannel.value)
    if (res.code === 200) {
      newModelChannel.value = keyChannel.value
      toast.success('已保存所选渠道的密钥')
      apiKeyInput.value = MASKED_KEY
      isMaskedKey.value = true
      await loadStatus()
    } else {
      alert(res.message || '保存失败')
    }
  } catch (error: unknown) {
    alert((error as Error).message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function handleDeleteAll() {
  if (saving.value || deleting.value || !confirm('确定删除全部渠道的个人密钥和全部模型吗？此操作无法撤销。')) return
  deleting.value = true
  try {
    const res = await apiDeleteAllApiKeys()
    if (res.code !== 200) throw new Error(res.message || '删除失败')
    await loadStatus()
    toast.success('已清除全部个人渠道配置')
  } catch (e) {
    toast.error((e as Error).message || '删除失败')
  } finally {
    deleting.value = false
  }
}

async function handleDelete() {
  if (saving.value || deleting.value || !userStore.userId) return
  if (!selectedKeyConfigured.value || !confirm('确定删除' + getChannelDisplayName(keyChannel.value) + '的密钥和关联模型吗？其他渠道将保留。')) return
  
  deleting.value = true
  try {
    const res = await apiDeleteApiKey(keyChannel.value)
    if (res.code === 200) {
      alert('API Key 已删除')
      apiKeyInput.value = ''
      isMaskedKey.value = false
      await loadStatus()
    } else {
      alert(res.message || '删除失败')
    }
  } catch (error: unknown) {
    alert((error as Error).message || '删除失败')
  } finally {
    deleting.value = false
  }
}
</script>

<style scoped>
.advanced-options > summary { padding: 16px 20px; border-radius: 14px; background: var(--card-bg, rgba(127,127,127,.1)); font-weight: 600; margin-bottom: 1rem; cursor: pointer; }
#key-channel { width: 100%; margin-bottom: 16px; }
.delete-all-keys { margin-top: 16px; font-size: 13px; color: var(--text-muted); }
.delete-all-keys summary { cursor: pointer; }
.delete-all-keys button { margin-top: 12px; }
.settings-page {
  padding: 32px;
  max-width: 800px;
  margin: 0 auto;
}

.page-header {
  margin-bottom: 32px;
}

.page-header h1 {
  font-size: 28px;
  font-weight: 700;
  color: var(--text-primary);
  margin-bottom: 8px;
}

.page-header p {
  color: var(--text-secondary);
  font-size: 14px;
}

.status-info {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  margin-bottom: 24px;
  padding: 16px;
  background: rgba(255, 255, 255, 0.02);
  border-radius: 12px;
}

.status-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.status-label {
  font-size: 12px;
  color: var(--text-muted);
  text-transform: uppercase;
  letter-spacing: 0.5px;
}

.status-value {
  font-size: 14px;
  font-weight: 500;
  color: var(--text-secondary);
}

.status-value.has-key {
  color: var(--success);
}

.status-value.limited {
  color: var(--warning);
}

.api-key-section {
  margin-bottom: 24px;
}

.model-section { margin-top: 24px; padding-top: 24px; border-top: 1px solid var(--border-glass); }

.model-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}

.model-count {
  font-size: 13px;
  color: var(--text-muted);
  background: rgba(99, 102, 241, 0.1);
  padding: 4px 12px;
  border-radius: 20px;
}

.model-info-card {
  display: flex;
  gap: 12px;
  padding: 16px;
  background: rgba(99, 102, 241, 0.05);
  border: 1px solid rgba(99, 102, 241, 0.15);
  border-radius: 12px;
  margin-bottom: 20px;
}

.model-info-icon {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: rgba(99, 102, 241, 0.1);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.model-info-icon svg {
  width: 18px;
  height: 18px;
  color: var(--accent);
}

.model-info-content h4 {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 8px;
}

.model-info-content ul {
  list-style: none;
  padding: 0;
  margin: 0;
}

.model-info-content li {
  font-size: 12px;
  color: var(--text-secondary);
  margin-bottom: 4px;
  padding-left: 12px;
  position: relative;
}

.model-info-content li::before {
  content: '•';
  position: absolute;
  left: 0;
  color: var(--accent);
}

.model-info-content li strong {
  color: var(--text-primary);
}

.model-channel-select {
  margin-bottom: 8px;
}

.model-channel-select .form-select {
  padding: 8px 12px;
  border: 1px solid var(--border-color);
  border-radius: 6px;
  background: var(--bg-primary);
  color: var(--text-primary);
  font-size: 14px;
}

.add-model-section {
  padding: 16px;
  background: rgba(255, 255, 255, 0.02);
  border: 1px dashed var(--border-glass);
  border-radius: 12px;
}

.add-model-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.add-model-input {
  width: 100%;
}

.add-model-options {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}

.checkbox-label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--text-secondary);
  cursor: pointer;
}

.checkbox-label input[type="checkbox"] {
  width: 16px;
  height: 16px;
  accent-color: var(--accent);
}

.checkbox-label.disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.multi-model-status {
  margin-top: 16px;
}

.status-badge {
  font-size: 13px;
  padding: 10px 16px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.02);
  color: var(--text-muted);
  border: 1px solid var(--border-glass);
}

.status-badge.active {
  background: rgba(16, 185, 129, 0.1);
  color: #10b981;
  border-color: rgba(16, 185, 129, 0.3);
}

.info-card {
  display: flex;
  gap: 16px;
  padding: 20px;
  background: rgba(99, 102, 241, 0.05);
  border: 1px solid rgba(99, 102, 241, 0.2);
  border-radius: 16px;
}

.info-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: rgba(99, 102, 241, 0.1);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.info-icon svg {
  width: 20px;
  height: 20px;
  color: var(--accent);
}

.info-content h3 {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 8px;
}

.info-content ul {
  list-style: none;
  padding: 0;
  margin: 0;
}

.info-content li {
  font-size: 13px;
  color: var(--text-secondary);
  margin-bottom: 6px;
  padding-left: 16px;
  position: relative;
}

.info-content li::before {
  content: '•';
  position: absolute;
  left: 0;
  color: var(--accent);
}

.info-content li strong {
  color: var(--text-primary);
}

@media (max-width: 640px) {
  .settings-page {
    padding: 20px;
  }
  .status-info {
    flex-direction: column;
    gap: 16px;
  }
  
  .action-buttons {
    flex-direction: column;
  }
}
</style>
