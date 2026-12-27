<template>
  <div class="modal-overlay" @click.self="closeEditModel">
    <div class="modal-card" role="dialog" aria-modal="true" aria-label="修改模型">
      <div class="modal-header">
        <h3>修改模型</h3>
        <button class="modal-close" type="button" @click="closeEditModel" :disabled="savingEditModel" aria-label="关闭">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <line x1="18" y1="6" x2="6" y2="18"/>
            <line x1="6" y1="6" x2="18" y2="18"/>
          </svg>
        </button>
      </div>
      <div class="modal-body">
        <label class="input-label">模型渠道</label>
        <select v-model="editingModelChannel" class="form-select modal-select">
          <option v-for="option in channels" :key="option.value" :value="option.value">
            {{ option.label }}
          </option>
        </select>

        <label class="input-label">模型名称</label>
        <input
          v-model="editingModelName" maxlength="100"
          type="text"
          class="form-input"
          :placeholder="getPlaceholderForChannel(editingModelChannel)"
          @keyup.enter="submitEditModel"
        />
        <p class="input-hint">
          修改后使用目标渠道的密钥校验模型。视觉模型将使用系统生成的纯色测试图。
        </p>
      </div>
      <div class="modal-actions">
        <button class="btn btn-outline" type="button" @click="closeEditModel" :disabled="savingEditModel">
          取消
        </button>
        <button
          class="btn btn-primary"
          type="button"
          @click="submitEditModel"
          :disabled="savingEditModel || !editingModelName.trim() || !available"
        >
          <svg v-if="savingEditModel" class="spinner" viewBox="0 0 24 24">
            <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
          </svg>
          {{ savingEditModel ? '保存中...' : '保存' }}
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useToast } from '@/composables/useToast'
import { apiUpdateModel } from '@/api'
import type { ModelsEntity, ModelChannelOption } from '@/types'
import { getPlaceholderForChannel } from './channels'

const props = defineProps<{ model: ModelsEntity; channels: ModelChannelOption[] }>()
const emit = defineEmits<{ close: []; updated: [] }>()
const toast = useToast()
const editingModelName = ref(props.model.modelName)
const editingModelChannel = ref(props.model.modelChannel || 'dashscope')
const savingEditModel = ref(false)
const available = computed(() => props.channels.some(c => c.value === editingModelChannel.value))

function closeEditModel() {
  if (!savingEditModel.value) emit('close')
}

async function submitEditModel() {
  if (savingEditModel.value || !available.value) return
  const newName = editingModelName.value.trim()
  const newChannel = editingModelChannel.value
  const oldChannel = props.model.modelChannel || 'dashscope'

  if (!newName) {
    toast.warning('请输入模型名称')
    return
  }
  if (newName === props.model.modelName && newChannel === oldChannel) {
    toast.warning('模型名称和渠道均未变化')
    return
  }

  savingEditModel.value = true
  try {
    const res = await apiUpdateModel(props.model.id, newName, newChannel)
    if (res.code === 200) {
      toast.success('模型修改成功')
      emit('updated')
    } else {
      toast.error(res.message || '模型修改失败')
    }
  } catch (error) {
    const err = error as { message?: string }
    toast.error(err?.message || '模型修改失败')
  } finally {
    savingEditModel.value = false
  }
}
</script>

<style scoped>
.modal-overlay {
  position: fixed;
  inset: 0;
  z-index: 1000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(0, 0, 0, 0.6);
  backdrop-filter: blur(4px);
}

.modal-card {
  width: 100%;
  max-width: 440px;
  background: var(--bg-secondary);
  border: 1px solid var(--border-glass);
  border-radius: 16px;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.4);
  overflow: hidden;
}

.modal-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 18px 20px;
  border-bottom: 1px solid var(--border-glass);
}

.modal-header h3 {
  font-size: 16px;
  font-weight: 600;
  color: var(--text-primary);
}

.modal-close {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
}

.modal-close:hover:not(:disabled) {
  background: var(--bg-glass);
  color: var(--text-primary);
}

.modal-close svg {
  width: 18px;
  height: 18px;
}

.modal-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 20px;
}

.modal-select {
  padding: 10px 12px;
  border: 1px solid var(--border-color);
  border-radius: 8px;
  background: var(--bg-primary);
  color: var(--text-primary);
  font-size: 14px;
}

.modal-body .form-input {
  width: 100%;
}

.modal-body .input-hint {
  margin-top: 4px;
}

.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  padding: 16px 20px;
  border-top: 1px solid var(--border-glass);
}

.modal-actions .btn {
  min-width: 88px;
  width: auto;
}
@media (max-width: 640px) {
  .modal-actions .btn {
    flex: 1;
    width: auto;
  }
}
</style>
