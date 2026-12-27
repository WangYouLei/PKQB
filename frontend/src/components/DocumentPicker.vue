<template>
  <button type="button" class="upload-zone" :class="{ 'drag-over': dragOver && !disabled }" :disabled="disabled"
    @click="input?.click()" @dragover.prevent="dragOver = true" @dragleave="dragOver = false"
    @drop.prevent="drop">
    <span class="upload-zone-icon" aria-hidden="true">{{ paper ? '📄' : '📎' }}</span>
    <span class="upload-zone-text">点击或拖拽{{ paper ? '题目' : '' }}文件到此处</span>
    <span class="upload-zone-hint">支持 PDF、Word、Excel、PowerPoint、TXT 和 Markdown，单文件不超过 50 MB</span>
  </button>
  <input ref="input" type="file" :disabled="disabled" :accept="acceptedDocuments" hidden @change="choose" />
  <div v-if="modelValue" class="selected-document">
    <span>{{ modelValue.name }}</span>
    <button type="button" class="btn btn-sm btn-ghost" :disabled="disabled" @click="select(null)">移除</button>
  </div>
  <p v-if="error" role="alert" class="selection-error">{{ error }}</p>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { acceptedDocuments, documentError } from '@/utils/documentUpload'

const props = defineProps<{ modelValue: File | null; disabled: boolean; paper?: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [file: File | null] }>()
const input = ref<HTMLInputElement | null>(null)
const dragOver = ref(false)
const error = ref('')

function select(file: File | null) {
  if (props.disabled) return
  error.value = file ? documentError(file) : ''
  // 文件无效时也清除上次选择，避免用户误提交上一份文档。
  emit('update:modelValue', error.value ? null : file)
}

function choose(event: Event) {
  const field = event.target as HTMLInputElement
  const file = field.files?.[0]
  // File 对象由父页面持有，清空原生值后可以连续选择同一份文件。
  field.value = ''
  if (file) select(file)
}

function drop(event: DragEvent) {
  dragOver.value = false
  if (props.disabled) return
  const files = event.dataTransfer?.files
  if (!files?.length) return
  if (files.length !== 1) {
    select(null)
    error.value = '每次只能上传一份文档'
    return
  }
  select(files[0])
}
</script>

<style scoped>
.upload-zone {
  display: grid;
  width: 100%;
  gap: 6px;
  padding: 40px 24px;
  border: 2px dashed var(--border-color);
  border-radius: 16px;
  background: transparent;
  color: var(--text-primary);
  font: inherit;
  text-align: center;
  cursor: pointer;
}
.upload-zone:hover:not(:disabled), .upload-zone.drag-over {
  border-color: var(--accent);
  background: var(--accent-light);
}
.upload-zone:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }
.upload-zone:disabled { cursor: wait; opacity: .65; }
.upload-zone > span { pointer-events: none; }
.upload-zone-icon { font-size: 42px; margin-bottom: 6px; }
.upload-zone-text { font-size: 16px; }
.upload-zone-hint { font-size: 13px; color: var(--text-muted); }
.selected-document {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 16px;
  padding: 12px 16px;
  background: var(--accent-light);
  border-radius: 12px;
}
.selected-document span { color: var(--accent); font-weight: 500; overflow-wrap: anywhere; }
.selected-document button { flex-shrink: 0; }
.selection-error { margin-top: 12px; color: var(--danger, #dc2626); }
</style>
