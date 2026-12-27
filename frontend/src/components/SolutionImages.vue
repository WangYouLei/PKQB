<template>
  <figure v-for="(image, index) in images" :key="image.id ?? index" class="solution-image">
    <figcaption>{{ image.type === 'answer_image' ? '答案配图' : '解析配图' }}</figcaption>
    <img :src="image.url" :alt="image.type === 'answer_image' ? '答案配图' : '解析配图'" loading="lazy" />
  </figure>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { QuestionResource } from '@/types'

const props = defineProps<{ resources?: QuestionResource[] | null }>()
// 由父组件控制揭晓时机，答题前不渲染参考答案或解析中的图片。
const images = computed(() => (props.resources ?? [])
  .filter(item => item.type === 'answer_image' || item.type === 'explanation_image')
  .sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0)))
</script>

<style scoped>
.solution-image { margin: 12px 0; }
.solution-image figcaption { color: var(--text-muted); font-size: 13px; margin-bottom: 6px; }
.solution-image img { display: block; max-width: 100%; max-height: 360px; object-fit: contain; border-radius: 8px; }
</style>
