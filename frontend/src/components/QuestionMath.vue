<script setup lang="ts">
import { computed } from 'vue'
import 'katex/dist/katex.min.css'
import { splitQuestionMath } from '../utils/questionMath'

const props = defineProps<{ text?: string | null }>()
const parts = computed(() => splitQuestionMath(props.text ?? ''))
</script>

<template>
  <span class="question-math">
    <template v-for="(part, index) in parts" :key="index">
      <span
        v-if="part.html !== undefined"
        class="math-formula"
        :class="{ 'math-display': part.display }"
        v-html="part.html"
      ></span>
      <span v-else>{{ part.text }}</span>
    </template>
  </span>
</template>

<style scoped>
.question-math {
  min-width: 0;
  max-width: 100%;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.math-formula {
  display: inline-block;
  max-width: 100%;
  overflow-x: auto;
  vertical-align: middle;
  white-space: normal;
  overflow-wrap: normal;
}

.math-display {
  display: block;
}
</style>
