<script setup lang="ts">
import { ref } from 'vue'
import { errorText, recheckAnswer } from '@/api/learning'

const props = defineProps<{ sessionId: string; position: number; correctedVersion?: number | null; disabled?: boolean }>()
const emit = defineEmits<{ confirmed: [version: number]; denied: [] }>()
const checking = ref(false)
const message = ref('')
const error = ref('')
async function recheck() {
  if (checking.value || props.disabled || !window.confirm('用原卷作者更新后的答案核对这次作答？确认原判有误后会暂停该版错题的自动复习，不修改原始成绩。')) return
  checking.value = true
  message.value = error.value = ''
  try {
    const result = await recheckAnswer(props.sessionId, props.position)
    message.value = result.message
    if (result.correctedVersion != null) emit('confirmed', result.correctedVersion)
  } catch (e) {
    error.value = errorText(e, '暂时无法核对新版答案')
    if ([403, 404].includes(Number((e as { code?: number }).code))) emit('denied')
  } finally { checking.value = false }
}
</script>

<template>
  <div class="recheck">
    <p v-if="correctedVersion != null" class="learn-notice" role="status">新版已确认原作答正确。原卷第 {{ correctedVersion }} 版为更正依据，首次判定仍保留。</p>
    <button v-else type="button" class="learn-link" :disabled="checking || disabled" @click="recheck">
      {{ checking ? '正在核对…' : '按新版答案复核' }}
    </button>
    <p v-if="message && correctedVersion == null" class="learn-small" role="status">{{ message }}</p>
    <p v-if="error" class="learn-error" role="alert">{{ error }}</p>
  </div>
</template>

<style scoped>
.recheck { margin-top: 8px; font-size: 14px; overflow-wrap: anywhere; }
.recheck p { margin: 6px 0; }
</style>
