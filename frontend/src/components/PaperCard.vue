<script setup lang="ts">
import { computed, ref } from 'vue'
import type { RubricItem } from '@/types'

const props = defineProps<{
  paper: RubricItem; personal?: boolean; selecting?: boolean; selected?: boolean; copying?: number
}>()
const emit = defineEmits<{ select: []; review: []; copy: []; rename: []; export: [] }>()
const more = ref(false)
const scope = computed(() => {
  if (!props.personal) return props.paper.className + ' · 班级共享'
  return props.paper.isPrivate || !props.paper.classId ? '仅自己可见' : '共享至 ' + props.paper.className
})
</script>

<template>
  <article class="rubric-card" :class="{chosen:selecting && selected}"
    @click="selecting ? emit('select') : $router.push('/practice/' + paper.id)" @keydown.esc="more = false">
    <div class="identity">
      <input v-if="selecting" type="checkbox" :aria-label="'选择' + paper.title" :checked="selected"
        @click.stop @change="emit('select')" />
      <div>
        <h3>{{ paper.title }}</h3>
        <div class="rubric-meta">
          <span>{{ scope }}</span>
          <span v-if="paper.questionCount != null">{{ paper.questionCount }} 题</span>
          <span v-if="!personal">{{ paper.creatorName || paper.createId }}</span>
          <time v-if="paper.createTime">{{ paper.createTime.slice(0, 10) }}</time>
        </div>
      </div>
    </div>
    <div v-if="!selecting" class="rubric-actions" @click.stop>
      <button class="learn-btn primary" @click="$router.push('/practice/' + paper.id)">练习</button>
      <button class="learn-link" @click="$router.push({path:'/wrong-question',query:{paper:paper.id}})">本卷错题</button>
      <button class="learn-link" @click="emit('review')">{{ personal ? '背题与编辑' : '背题' }}</button>
      <button v-if="personal" class="learn-link more" :aria-expanded="more" :aria-controls="'tools-' + paper.id" @click="more = !more">
        {{ more ? '收起' : '更多' }}<svg width="12" height="12" viewBox="0 0 12 12" fill="none" aria-hidden="true"><path d="M2 4l4 4 4-4" stroke="currentColor" stroke-width="1.5"/></svg>
      </button>
    </div>
    <div v-if="personal && !selecting && more" :id="'tools-' + paper.id" class="rubric-actions extras" @click.stop>
      <button class="learn-link" :disabled="!!copying" @click="emit('copy')">{{ copying === paper.id ? '正在复制…' : '编辑副本' }}</button>
      <button class="learn-link" @click="emit('rename')">标题与分享</button>
      <button class="learn-link" @click="emit('export')">导出 HTML</button>
    </div>
  </article>
</template>

<style scoped>
.rubric-card { display: flex; gap: 14px; flex-wrap: wrap; align-items: center; justify-content: space-between;
  padding: 20px 24px; border: 1px solid var(--edge); background: var(--surface); border-radius: 16px;
  box-shadow: var(--card-shadow); cursor: pointer; transition: border-color .2s; }
.rubric-card:hover { border-color: var(--accent-border); }
.rubric-card.chosen { background: var(--accent-light); border-color: var(--accent); }
.identity { display: flex; gap: 16px; align-items: center; min-width: 0; flex: 1 1 300px; }
.identity > div { min-width: 0; }
.identity h3 { font-size: 17px; font-weight: 620; overflow-wrap: anywhere; text-wrap: pretty; }
input { width: 20px; height: 20px; flex: none; accent-color: var(--jade); }
.rubric-meta, .rubric-actions { display: flex; flex-wrap: wrap; align-items: center; }
.rubric-meta { font-size: 13px; color: var(--text-secondary); gap: 5px 15px; margin-top: 7px; }
.rubric-actions { gap: 10px 20px; cursor: default; }
.rubric-actions .learn-link { min-height: 36px; }
.more { display: inline-flex; align-items: center; gap: 4px; color: var(--text-secondary); }
.more[aria-expanded=true] svg { transform: rotate(180deg); }
.extras { flex-basis: 100%; border-top: 1px solid var(--edge); padding-top: 11px; justify-content: flex-end; }
@media (max-width: 640px) {
  .rubric-card { padding: 16px; gap: 10px; }
  .rubric-actions { width: 100%; justify-content: space-between; gap: 6px; }
}
@media (max-width: 360px) {
  .rubric-actions .learn-link { font-size: 13px; }
  .rubric-actions .learn-btn { padding: 8px 11px; }
}
</style>
