<template>
  <div v-if="models.length" class="model-list">
    <div v-for="model in models" :key="model.id" class="model-item" :class="role(model).style + '-model'">
      <div class="model-badge" :class="role(model).style">{{ role(model).label }}</div>
      <div class="model-info">
        <div class="model-name">{{ model.modelName }}</div>
        <div class="model-channel-tag">{{ getChannelDisplayName(model.modelChannel) }}</div>
      </div>
      <div class="model-actions">
        <span v-if="role(model).hint" class="model-status">{{ role(model).hint }}</span>
        <button class="btn btn-sm btn-outline" @click="emit('edit', model)" title="修改模型名称和渠道">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/>
            <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/>
          </svg>
          修改
        </button>
        <button v-if="model.modelType === 1" class="btn btn-sm btn-outline" @click="emit('promote', model.id)" title="设为主模型">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <polygon points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"/>
          </svg>
          设为主模型
        </button>
        <button v-if="model.modelType !== 0" class="btn btn-sm btn-danger-outline" @click="emit('remove', model.id)" :disabled="deletingModelId === model.id" title="删除模型">
          <svg v-if="deletingModelId === model.id" class="spinner" viewBox="0 0 24 24">
            <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
          </svg>
          <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <polyline points="3 6 5 6 21 6"/>
            <path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/>
          </svg>
          删除
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { ModelsEntity } from '@/types'
import { getChannelDisplayName } from './channels'

defineProps<{ models: ModelsEntity[]; deletingModelId: number | null }>()
const emit = defineEmits<{ edit: [model: ModelsEntity]; promote: [id: number]; remove: [id: number] }>()
const roles = [
  { label: '主模型', style: 'main', hint: '用于文本对话和解题' },
  { label: '辅助模型', style: 'assistant', hint: '' },
  { label: '视觉', style: 'vision', hint: '用于图片识别和 PDF 解析' }
]
const role = (model: ModelsEntity) => roles[model.modelType] || roles[1]
</script>

<style scoped>
.model-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-bottom: 20px;
}

.model-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px;
  background: var(--bg-glass);
  border: 1px solid var(--border-glass);
  border-radius: 12px;
  transition: all 0.3s ease;
}

.model-item.main-model {
  background: rgba(99, 102, 241, 0.08);
  border-color: rgba(99, 102, 241, 0.3);
}

.model-item.assistant-model:hover {
  border-color: var(--accent);
}

.model-item.vision-model {
  background: rgba(245, 158, 11, 0.05);
  border-color: rgba(245, 158, 11, 0.2);
}

.model-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 4px 10px;
  border-radius: 20px;
  text-transform: uppercase;
  letter-spacing: 0.5px;
}

.model-badge.main {
  background: var(--accent-gradient);
  color: #fff;
}

.model-badge.assistant {
  background: rgba(16, 185, 129, 0.15);
  color: #10b981;
}

.model-badge.vision {
  background: rgba(245, 158, 11, 0.15);
  color: #f59e0b;
}

.model-name {
  flex: 1;
  font-size: 14px;
  font-weight: 500;
  color: var(--text-primary);
}

.model-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.model-channel-tag {
  font-size: 11px;
  color: var(--text-muted);
  padding: 2px 6px;
  background: var(--bg-secondary);
  border-radius: 4px;
  width: fit-content;
}

.model-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.model-status {
  font-size: 12px;
  color: var(--text-muted);
}

@media (max-width: 640px) {
  .model-item, .model-actions { flex-wrap: wrap; }
  .model-name { overflow-wrap: anywhere; }
}
</style>
