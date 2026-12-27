<template>
  <div>
    <div class="page-header">
      <h2 class="page-title">错题本</h2>
    </div>

    <!-- 统计卡片 -->
    <div class="stats-grid">
      <div class="stat-card">
        <div class="stat-value">{{ stats.totalCount }}</div>
        <div class="stat-label">总错题数</div>
      </div>
      <div class="stat-card" :class="{ highlight: stats.todayReviewCount > 0 }">
        <div class="stat-value">{{ stats.todayReviewCount }}</div>
        <div class="stat-label">今日待复习</div>
      </div>
      <div class="stat-card">
        <div class="stat-value">{{ stats.learningCount }}</div>
        <div class="stat-label">学习中</div>
      </div>
      <div class="stat-card mastered">
        <div class="stat-value">{{ stats.masteredCount }}</div>
        <div class="stat-label">已掌握</div>
      </div>
    </div>

    <div v-if="paperId" class="learn-pair learn-notice paper-filter">
      <span>只看本卷 · 上方统计覆盖全部试卷</span>
      <router-link class="learn-link" to="/wrong-question">清除试卷筛选</router-link>
    </div>
    <!-- 标签切换 -->
    <div class="tab-switch">
      <button
        class="tab-btn"
        :class="{ active: activeTab === 'all' }"
        @click="activeTab = 'all'"
      >
        全部错题
      </button>
      <button
        class="tab-btn"
        :class="{ active: activeTab === 'review' }"
        @click="activeTab = 'review'"
      >
        今日复习
      </button>
      <button class="tab-btn" :class="{active:activeTab === 'pending'}" @click="activeTab = 'pending'">待核对</button>
    </div>

    <PendingPractice v-if="activeTab === 'pending'" :paper-id="paperId" />
    <!-- 全部错题 -->
    <div v-if="activeTab === 'all'">
      <div class="learn-row card-filters">
        <button v-for="[code, label] in filters" :key="code" class="learn-btn" :aria-pressed="filter === code"
          :class="{primary:filter === code}" @click="filter = code">{{ label }}</button>
        <span v-if="!loading" class="learn-small">共 {{ total }} 题</span>
      </div>
      <div v-if="loading" class="loading-center"><div class="spinner"></div></div>
      <div v-else-if="wrongQuestions.length === 0" class="empty-state">
        <div class="empty-state-icon">&#128218;</div>
        <div class="empty-state-text">暂无错题</div>
        <div class="empty-state-hint">{{ filter === 'ALL' ? '做题时答错的题目会自动添加到错题本' : '当前筛选条件下没有题目' }}</div>
      </div>
      <div v-else>
        <!-- 批量操作栏 -->
        <div class="batch-bar">
          <button class="btn btn-sm" :class="batchMode ? 'btn-primary' : 'btn-secondary'" @click="toggleBatchMode">
            {{ batchMode ? '取消选择' : '批量管理' }}
          </button>
          <template v-if="batchMode && selectedIds.size > 0">
            <span class="batch-count">已选 {{ selectedIds.size }} 题</span>
            <button class="btn btn-sm btn-danger" @click="showDeleteConfirm = true">删除选中</button>
          </template>
        </div>
        <div class="rubric-groups">
          <div v-for="group in groupedQuestions" :key="group.rubricId" class="rubric-group">
            <div class="group-header" role="button" tabindex="0" :aria-expanded="batchMode || expandedGroups.has(group.rubricId)"
            @keydown.enter.self.prevent="batchMode ? selectAllInGroup(group) : toggleGroup(group.rubricId)"
            @keydown.space.self.prevent="batchMode ? selectAllInGroup(group) : toggleGroup(group.rubricId)"
            @click="batchMode ? selectAllInGroup(group) : toggleGroup(group.rubricId)">
              <template v-if="batchMode">
                <input type="checkbox" class="batch-checkbox" :checked="group.questions.every(q => selectedIds.has(q.id))" @click.stop="selectAllInGroup(group)" />
              </template>
              <span class="group-title">{{ group.rubricTitle }}</span>
              <span class="group-count">{{ group.questions.length }} 题</span>
              <span v-if="!batchMode" class="group-arrow" :class="{ expanded: expandedGroups.has(group.rubricId) }">›</span>
            </div>
            <div v-if="batchMode || expandedGroups.has(group.rubricId)" class="group-questions">
              <div
                v-for="q in group.questions"
                :key="q.id"
                class="wrong-question-card"
                :class="{ selected: selectedIds.has(q.id) }"
                @click="batchMode ? toggleSelect(q.id) : undefined"
              >
                <div class="wq-header" role="button" tabindex="0" :aria-expanded="expandedQuestions.has(q.id)"
                  :aria-label="batchMode ? '选择题目' : (expandedQuestions.has(q.id) ? '收起题目复盘' : '展开题目复盘')"
                  @keydown.enter.self.prevent="batchMode ? toggleSelect(q.id) : toggleExpand(q.id)"
                  @keydown.space.self.prevent="batchMode ? toggleSelect(q.id) : toggleExpand(q.id)"
                  @click.stop="batchMode ? toggleSelect(q.id) : toggleExpand(q.id)">
                  <div class="wq-header-left">
                    <template v-if="batchMode">
                      <input type="checkbox" class="batch-checkbox" :checked="selectedIds.has(q.id)" @click.stop="toggleSelect(q.id)" />
                    </template>
                    <span class="question-type-badge" :class="q.questionType">{{ getTypeLabel(q.questionType) }}</span>
                    <span class="mastery-badge" :style="{ background: getMasteryColor(q.masteryLevel), color: '#fff' }">
                      {{ getMasteryLabel(q.masteryLevel) }}
                    </span>
                  </div>
                  <div class="wq-header-right">
                    <span class="wq-time">{{ formatRelativeTime(q.updateTime) }}</span>
                    <span v-if="!batchMode" class="wq-expand-icon" :class="{ expanded: expandedQuestions.has(q.id) }">›</span>
                  </div>
                </div>
                <div class="wq-text"><QuestionMath :text="q.questionText" /></div>
                <div v-if="q.sourceVersion === null" class="wq-time">历史记录未保存配图版本</div>
                <template v-if="q.resources?.length">
                  <img v-for="img in getQuestionImages(q.resources)" :key="img.url" :src="img.url" class="wq-image" />
                </template>
                <!-- 选项配图（几何选择题的图在选项上） -->
                <template v-for="(_, oi) in getOptions(q)" :key="'wq-opt-' + oi">
                  <img v-if="getOptionImage(q.resources, String.fromCharCode(65 + oi))" :src="getOptionImage(q.resources, String.fromCharCode(65 + oi))!" class="wq-option-image" />
                </template>
                <div class="wq-answers">
                  <div class="wq-user-answer">
                    <span class="answer-label">最近错答：</span>
                    <QuestionMath class="answer-value wrong" :text="q.userAnswer || '未作答'" />
                  </div>
                  <div class="wq-correct-answer">
                    <span class="answer-label">参考答案：</span>
                    <QuestionMath class="answer-value correct" :text="q.answer || '原题未提供'" />
                  </div>
                </div>
                <!-- 展开详情 -->
                <div v-if="!batchMode && expandedQuestions.has(q.id)" class="wq-detail">
                  <SolutionImages :resources="q.resources" />
                <ReviewNotes :key="q.id" :id="q.id" :paper-id="q.rubricId" @changed="refreshNotebook" />
                  <div v-if="q.explanation" class="wq-explanation">
                    <div class="detail-label">解析</div>
                    <div class="detail-content"><QuestionMath :text="q.explanation" /></div>
                  </div>
                  <div v-if="q.calculationStepsJson" class="wq-steps">
                    <div class="detail-label">计算步骤</div>
                    <div v-for="(step, si) in parseJson(q.calculationStepsJson)" :key="si" class="step-item">
                      {{ si + 1 }}. <QuestionMath :text="step" />
                    </div>
                  </div>
                  <div class="wq-meta">
                    <span>错 {{ q.wrongCount }} 次</span>
                    <span>对 {{ q.correctCount }} 次</span>
                    <span>间隔 {{ q.intervalDays }} 天</span>
                  </div>
                </div>
                <div v-if="!batchMode" class="wq-actions">
                  <button class="learn-link" :aria-expanded="expandedQuestions.has(q.id)" @click.stop="toggleExpand(q.id)">
                    {{ expandedQuestions.has(q.id) ? '收起复盘' : '复盘与记录' }}
                  </button>
                  <button class="learn-link" @click.stop="viewOriginalQuestion(q)">查看原题</button>
                  <button class="learn-link danger" @click.stop="handleDelete(q.id)">删除</button>
                </div>
              </div>
            </div>
          </div>
        </div>
        <button v-if="wrongQuestions.length < total" class="btn btn-secondary load-more"
          :disabled="loadingMore || deleteLoading" @click="loadWrongQuestions(true)">
          {{ loadingMore ? '加载中…' : '加载更多' }}（{{ wrongQuestions.length }} / {{ total }}）
        </button>
      </div>
    </div>

    <!-- 今日复习 -->
    <div v-if="activeTab === 'review'">
      <div v-if="reviewLoading" class="loading-center"><div class="spinner"></div></div>
      <div v-else-if="reviewQuestions.length === 0" class="empty-state">
        <div class="empty-state-icon">&#127881;</div>
        <div class="empty-state-text">今日没有待复习的错题</div>
        <div class="empty-state-hint">继续保持，加油！</div>
      </div>
      <div v-else class="review-mode">
        <!-- 进度指示 -->
        <div class="progress-bar">
          <div class="progress-text">已完成 {{ reviewCompleted }} / {{ reviewQuestions.length }} 题</div>
          <div class="progress-track">
            <div class="progress-fill" :style="{ width: (reviewCompleted / reviewQuestions.length * 100) + '%' }"></div>
          </div>
        </div>

        <!-- 当前复习题目 -->
        <div v-if="currentReviewIndex < reviewQuestions.length" class="review-card">
          <div class="review-question-header">
            <span class="question-num">第 {{ currentReviewIndex + 1 }} 题</span>
            <span class="question-type-badge" :class="currentReviewQuestion?.questionType">
              {{ getTypeLabel(currentReviewQuestion?.questionType || '') }}
            </span>
            <span class="mastery-badge" :style="{ background: getMasteryColor(currentReviewQuestion?.masteryLevel || 0), color: '#fff' }">
              {{ getMasteryLabel(currentReviewQuestion?.masteryLevel || 0) }}
            </span>
          </div>
          <div class="review-question-text"><QuestionMath :text="currentReviewQuestion?.questionText" /></div>
          <div v-if="currentReviewQuestion?.sourceVersion === null" class="wq-time">历史记录未保存配图版本</div>
          <template v-if="currentReviewQuestion?.resources?.length">
            <img v-for="img in getQuestionImages(currentReviewQuestion?.resources)" :key="img.url" :src="img.url" class="review-image" />
          </template>

          <!-- 选择题/判断题选项 -->
          <div v-if="hasOptions(currentReviewQuestion) && !reviewRevealed" class="review-options">
            <div
              v-for="(opt, oi) in getOptions(currentReviewQuestion)"
              :key="oi"
              class="option-item"
              :class="{ selected: isReviewOptionSelected(String.fromCharCode(65 + oi)) }"
              @click="toggleReviewOption(String.fromCharCode(65 + oi))"
            >
              <span class="option-label">{{ String.fromCharCode(65 + oi) }}.</span>
              <QuestionMath class="option-text" :text="optionDisplayText(opt, oi)" />
              <img v-if="getOptionImage(currentReviewQuestion?.resources, String.fromCharCode(65 + oi))" :src="getOptionImage(currentReviewQuestion?.resources, String.fromCharCode(65 + oi))!" class="option-image" />
            </div>
          </div>

          <!-- 简答题/计算题输入 -->
          <div v-if="isTextQuestion(currentReviewQuestion) && !reviewRevealed" class="text-answer-area">
            <textarea
              v-model="reviewTextAnswer"
              class="text-answer-input"
              maxlength="2000" :disabled="checking" placeholder="请输入答案，多空用分号分隔"
            ></textarea>
          </div>

          <!-- 未揭晓时：确认答案按钮 -->
          <div v-if="!reviewRevealed" class="review-submit">
            <button
              class="btn btn-primary"
              :disabled="checking || (!reviewUserAnswer && !reviewTextAnswer.trim())"
              @click="revealAnswer"
            >
              确认答案
            </button>
          </div>

          <!-- 揭晓答案后 -->
          <div v-if="reviewRevealed" class="review-reveal">
            <div class="reveal-section">
              <div class="your-answer" :class="{ correct: isReviewCorrect() }" :style="!canCheckReview() ? { color: 'inherit' } : undefined">
                你的答案：<QuestionMath :text="reviewUserAnswer || reviewTextAnswer || '未作答'" />
              </div>
              <div class="correct-answer">参考答案：<QuestionMath :text="formatAnswer(currentReviewQuestion) || '暂无标准答案，请自行评估'" /></div>
                <SolutionImages :resources="currentReviewQuestion?.resources" />
              <div v-if="currentReviewQuestion?.explanation" class="question-explanation">
                解析：<QuestionMath :text="currentReviewQuestion.explanation" />
              </div>
            </div>
            <p class="wq-time" role="status">{{ grade?.reason }} {{ grade?.details?.join(' · ') }}</p>
              <p v-if="!canCheckReview()">请按参考答案自评，结果会用于安排复习。</p>
          <div class="review-judge">
              <button v-if="!canCheckReview() || isReviewCorrect()" class="btn btn-success" :disabled="reviewSubmitting" @click="submitReview(true)">答对了</button>
              <button v-if="!canCheckReview() || !isReviewCorrect()" class="btn btn-danger" :disabled="reviewSubmitting" @click="submitReview(false)">答错了</button>
            </div>
          </div>
        </div>

        <!-- 全部完成 -->
        <div v-else class="review-complete">
          <div class="complete-icon">&#127881;</div>
          <div class="complete-text">今日复习已完成！</div>
          <div class="complete-sub">共复习 {{ reviewQuestions.length }} 题</div>
        </div>
      </div>
    </div>

    <!-- 删除确认弹窗 -->
    <div v-if="showDeleteConfirm" class="modal-overlay" @click.self="showDeleteConfirm = false">
      <div class="confirm-modal">
        <h3>确认删除</h3>
        <p v-if="pendingDeleteId !== null">确定删除该错题吗？删除后无法恢复。</p>
        <p v-else>确定删除选中的 {{ selectedIds.size }} 条错题吗？删除后无法恢复。</p>
        <div class="confirm-btns">
          <button class="btn btn-secondary" @click="showDeleteConfirm = false">取消</button>
          <button class="btn btn-danger" @click="pendingDeleteId !== null ? confirmDelete() : confirmBatchDelete()" :disabled="deleteLoading">
            <span v-if="deleteLoading" class="spinner"></span><span v-else>确定删除</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 查看原题弹窗 -->
    <div v-if="showOriginalQuestion" class="modal-overlay" @click.self="showOriginalQuestion = false">
      <div class="original-question-modal">
        <div class="modal-header">
          <h3>原题详情</h3>
          <button class="close-btn" @click="showOriginalQuestion = false">×</button>
        </div>
        <div class="modal-content" v-if="currentOriginalQuestion">
          <div class="original-question-item">
            <div class="oq-header">
              <span class="question-type-badge" :class="currentOriginalQuestion.questionType">
                {{ getTypeLabel(currentOriginalQuestion.questionType) }}
              </span>
            </div>
            <div class="oq-text"><QuestionMath :text="currentOriginalQuestion.questionText" /></div>
            <template v-if="currentOriginalQuestion.resources?.length">
              <img v-for="img in getQuestionImages(currentOriginalQuestion?.resources)" :key="img.url" :src="img.url" class="oq-image" />
            </template>
            
            <!-- 选项 -->
            <div v-if="hasOptions(currentOriginalQuestion)" class="oq-options">
              <div
                v-for="(opt, oi) in getOptions(currentOriginalQuestion)"
                :key="oi"
                class="oq-option"
              >
                <span class="oq-option-label">{{ String.fromCharCode(65 + oi) }}.</span>
                <QuestionMath class="oq-option-text" :text="optionDisplayText(opt, oi)" />
                <img v-if="getOptionImage(currentOriginalQuestion.resources, String.fromCharCode(65 + oi))" :src="getOptionImage(currentOriginalQuestion.resources, String.fromCharCode(65 + oi))!" class="oq-option-image" />
              </div>
            </div>
            
            <!-- 答案 -->
            <div class="oq-answer-section">
              <div class="oq-section-label">参考答案</div>
              <div class="oq-answer-value"><QuestionMath :text="currentOriginalQuestion.answer || '原题未提供'" /></div>
            <SolutionImages :resources="currentOriginalQuestion.resources" />
            </div>
            
            <!-- 解析 -->
            <div v-if="currentOriginalQuestion.explanation" class="oq-explanation-section">
              <div class="oq-section-label">解析</div>
              <div class="oq-explanation-content"><QuestionMath :text="currentOriginalQuestion.explanation" /></div>
            </div>
            
            <!-- 计算步骤 -->
            <div v-if="currentOriginalQuestion.calculationStepsJson" class="oq-steps-section">
              <div class="oq-section-label">计算步骤</div>
              <div v-for="(step, si) in parseJson(currentOriginalQuestion.calculationStepsJson)" :key="si" class="oq-step-item">
                {{ si + 1 }}. <QuestionMath :text="step" />
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import QuestionMath from '../components/QuestionMath.vue'
import { optionDisplayText } from '../utils/questionMath'
import { ref, computed, onMounted, watch } from 'vue'
import { formatAnswer, getTypeLabel, isTextQuestion, optionSlots } from '@/utils/questionTypes'
import { useToast } from '@/composables/useToast'
import {
  apiGetWrongQuestions,
  apiGetTodayReviewQuestions,
  apiGetWrongQuestionStats,
  apiDeleteWrongQuestion,
  apiBatchDeleteWrongQuestions,
  apiCheckReview, apiSubmitReviewResult, type Grade, type ReviewFilter
} from '@/api'
import type { WrongQuestion, WrongQuestionStats } from '@/types'
import ReviewNotes from '@/components/ReviewNotes.vue'
import PendingPractice from '@/components/PendingPractice.vue'
import SolutionImages from '@/components/SolutionImages.vue'
import { getQuestionImages, getOptionImage } from '@/composables/useQuestionResources'

const toast = useToast()
const total = ref(0)
const page = ref(0)
const loadingMore = ref(false)
const pageSize = 20
let listSequence = 0
const reviewSubmitting = ref(false)

// 统计数据
const stats = ref<WrongQuestionStats>({ totalCount: 0, todayReviewCount: 0, masteredCount: 0, learningCount: 0 })

// 标签切换
const props = defineProps<{ reviewDue?: boolean; pending?: boolean; paperId?: number }>()
const filters = [['ALL','全部'],['REPEATED','反复答错'],['PAUSED','已暂停或存疑']] as const
const filter = ref<ReviewFilter>('ALL')
function selectedTab() { return props.reviewDue ? 'review' as const : props.pending ? 'pending' as const : 'all' as const }
const activeTab = ref(selectedTab())
watch(selectedTab, tab => { activeTab.value = tab })
let refreshListOnReturn = false
watch(activeTab, tab => {
  if (tab === 'all' && refreshListOnReturn) {
    refreshListOnReturn = false
    void loadWrongQuestions(false, Math.max(1, page.value))
  }
})

// 全部错题
const wrongQuestions = ref<WrongQuestion[]>([])
const loading = ref(true)
const expandedGroups = ref(new Set<number>())
const expandedQuestions = ref(new Set<number>())

// 今日复习
const reviewQuestions = ref<WrongQuestion[]>([])
const reviewLoading = ref(true)
const currentReviewIndex = ref(0)
const reviewUserAnswer = ref('')
const reviewTextAnswer = ref('')
const reviewRevealed = ref(false)
const reviewCompletedSet = ref(new Set<number>())

// 删除
const showDeleteConfirm = ref(false)
const pendingDeleteId = ref<number | null>(null)
const deleteLoading = ref(false)

// 批量选择
const batchMode = ref(false)
const selectedIds = ref<Set<number>>(new Set())

// 查看原题
const showOriginalQuestion = ref(false)
const currentOriginalQuestion = ref<WrongQuestion | null>(null)

watch([filter, () => props.paperId], () => {
  selectedIds.value.clear()
  expandedQuestions.value.clear()
  expandedGroups.value.clear()
  batchMode.value = showDeleteConfirm.value = showOriginalQuestion.value = false
  pendingDeleteId.value = null
  wrongQuestions.value = []
  page.value = total.value = 0
  void loadWrongQuestions()
})
watch(() => props.paperId, () => { void refreshNotebook() })

onMounted(async () => {
  await Promise.all([loadStats(), loadWrongQuestions(), loadReviewQuestions()])
})

async function loadStats() {
  try {
    const res = await apiGetWrongQuestionStats()
    if (res.code === 200) {
      stats.value = res.data || { totalCount: 0, todayReviewCount: 0, masteredCount: 0, learningCount: 0 }
    }
  } catch (e) { console.error('获取错题统计失败', e) }
}

async function loadWrongQuestions(append = false, pages = 1) {
  if (append && (loading.value || loadingMore.value || wrongQuestions.value.length >= total.value)) return
  const seq = ++listSequence
  loadingMore.value = append
  loading.value = !append
  try {
    let current = append ? page.value : 0
    const items = new Map((append ? wrongQuestions.value : []).map(q => [q.id, q]))
    for (let i = 0; i < pages; i++) {
      const res = await apiGetWrongQuestions(current + 1, pageSize, filter.value, props.paperId)
      if (seq !== listSequence) return
      if (res.code !== 200 || !res.data) throw new Error(res.message || '加载失败')
      current++
      total.value = Number(res.data.total)
      for (const item of res.data.list) items.set(item.id, item)
      if (!res.data.list.length || current * pageSize >= total.value) break
    }
    page.value = current
    wrongQuestions.value = [...items.values()]
    if (!append && wrongQuestions.value.length) expandedGroups.value.add(wrongQuestions.value[0].rubricId)
  } catch (e) {
    if (seq === listSequence) toast.error((e as Error).message || '获取错题列表失败')
  } finally {
    if (seq === listSequence) loading.value = loadingMore.value = false
  }
}

// 删除会让后面的页整体前移，重新读取已展开的页，避免跳过补位的记录。
async function refreshAfterDelete(ids: number[]) {
  const removed = new Set(ids)
  const current = currentReviewQuestion.value?.id
  reviewQuestions.value = reviewQuestions.value.filter(q => !removed.has(q.id))
  for (const id of ids) {
    reviewCompletedSet.value.delete(id)
    expandedQuestions.value.delete(id)
    selectedIds.value.delete(id)
  }
  currentReviewIndex.value = reviewCompletedSet.value.size
  if (current !== currentReviewQuestion.value?.id) resetReviewForm()
  await Promise.all([loadStats(), loadWrongQuestions(false, Math.max(1, page.value))])
}

async function loadReviewQuestions() {
  reviewLoading.value = true
  try {
    const res = await apiGetTodayReviewQuestions()
    if (res.code === 200) {
      reviewQuestions.value = (res.data || []).filter(q => !props.paperId || props.paperId === q.rubricId)
    }
  } catch (e) { console.error('获取今日复习错题失败', e) }
  finally { reviewLoading.value = false }
}

// 按试卷分组
const groupedQuestions = computed(() => {
  const map = new Map<number, { rubricId: number; rubricTitle: string; questions: WrongQuestion[] }>()
  for (const q of wrongQuestions.value) {
    if (!map.has(q.rubricId)) {
      map.set(q.rubricId, { rubricId: q.rubricId, rubricTitle: q.rubricTitle || '未知试卷', questions: [] })
    }
    map.get(q.rubricId)!.questions.push(q)
  }
  return Array.from(map.values())
})

function toggleGroup(rubricId: number) {
  if (expandedGroups.value.has(rubricId)) {
    expandedGroups.value.delete(rubricId)
  } else {
    expandedGroups.value.add(rubricId)
  }
}

function toggleExpand(id: number) {
  if (expandedQuestions.value.has(id)) {
    expandedQuestions.value.delete(id)
  } else {
    expandedQuestions.value.add(id)
  }
}

// 当前复习题目
const currentReviewQuestion = computed(() => reviewQuestions.value[currentReviewIndex.value] || null)

// 复习已完成数
const reviewCompleted = computed(() => reviewCompletedSet.value.size)

// 揭晓答案
const checking = ref(false)
const grade = ref<Grade>()
async function revealAnswer() {
  const q = currentReviewQuestion.value
  const answer = reviewUserAnswer.value || reviewTextAnswer.value
  if (!q || !answer.trim() || checking.value || reviewRevealed.value) return
  checking.value = true
  try {
    const value = await apiCheckReview(q.id, answer, q.nextReviewDate)
    if (value.code !== 200) throw new Error(value.message)
    if (q.id !== currentReviewQuestion.value?.id || answer !== (reviewUserAnswer.value || reviewTextAnswer.value)) return
    grade.value = value.data
    reviewRevealed.value = true
  } catch (e) {
    toast.error((e as Error)?.message || '暂时无法核对，请重试')
  } finally { checking.value = false }
}
function canCheckReview() {
  return !!grade.value && grade.value.verdict !== 'PENDING'
}
function isReviewCorrect() {
  return grade.value?.verdict === 'CORRECT'
}
async function refreshNotebook() {
  await Promise.all([loadStats(), loadReviewQuestions(),
    filter.value === 'PAUSED' ? loadWrongQuestions(false, Math.max(1, page.value)) : undefined])
  currentReviewIndex.value = 0
  reviewCompletedSet.value.clear()
  resetReviewForm()
}

function resetReviewForm() {
  grade.value = undefined
  reviewUserAnswer.value = ''
  reviewTextAnswer.value = ''
  reviewRevealed.value = false
}

// 同一个到期日只允许评定一次。接口失败保留当前题目和答案。
async function submitReview(correct: boolean) {
  const q = currentReviewQuestion.value
  if (!q || reviewSubmitting.value || !reviewRevealed.value || reviewCompletedSet.value.has(q.id)) return
  reviewSubmitting.value = true
  try {
    const res = await apiSubmitReviewResult({ wrongQuestionId: q.id, correct, nextReviewDate: q.nextReviewDate, answer: reviewUserAnswer.value || reviewTextAnswer.value })
    if (currentReviewQuestion.value?.id !== q.id) return
    if (res.code !== 200) {
      if (res.code === 409) {
        await loadReviewQuestions()
        currentReviewIndex.value = 0
        reviewCompletedSet.value.clear()
        resetReviewForm()
      }
      throw new Error(res.message || '提交复习结果失败')
    }
    reviewCompletedSet.value.add(q.id)
    currentReviewIndex.value++
    resetReviewForm()
    void loadStats()
    // 连续复习只在返回列表时刷新一次，避免答一题就重读所有已加载分页。
    if (activeTab.value === 'all') void loadWrongQuestions(false, Math.max(1, page.value))
    else refreshListOnReturn = true
  } catch (e) {
    toast.error((e as Error).message || '提交复习结果失败，请重试')
  } finally {
    reviewSubmitting.value = false
  }
}

// 查看原题
function viewOriginalQuestion(q: WrongQuestion) {
  currentOriginalQuestion.value = q
  showOriginalQuestion.value = true
}

// 删除错题
function handleDelete(id: number) {
  pendingDeleteId.value = id
  showDeleteConfirm.value = true
}

async function confirmDelete() {
  if (pendingDeleteId.value === null || deleteLoading.value) return
  deleteLoading.value = true
  try {
    const res = await apiDeleteWrongQuestion(pendingDeleteId.value)
    if (res.code !== 200) throw new Error(res.message || '删除错题失败')
    const removed = pendingDeleteId.value
    showDeleteConfirm.value = false
    pendingDeleteId.value = null
    await refreshAfterDelete([removed])
  } catch (e) { toast.error((e as Error).message || '删除错题失败') }
  finally { deleteLoading.value = false }
}

// 批量选择
function toggleBatchMode() {
  batchMode.value = !batchMode.value
  if (!batchMode.value) {
    selectedIds.value.clear()
  }
}

function toggleSelect(id: number) {
  if (selectedIds.value.has(id)) {
    selectedIds.value.delete(id)
  } else {
    selectedIds.value.add(id)
  }
}

function selectAllInGroup(group: { questions: WrongQuestion[] }) {
  const allSelected = group.questions.every(q => selectedIds.value.has(q.id))
  if (allSelected) {
    group.questions.forEach(q => selectedIds.value.delete(q.id))
  } else {
    group.questions.forEach(q => selectedIds.value.add(q.id))
  }
}

async function confirmBatchDelete() {
  if (selectedIds.value.size === 0 || deleteLoading.value) return
  deleteLoading.value = true
  try {
    const res = await apiBatchDeleteWrongQuestions(Array.from(selectedIds.value))
    if (res.code !== 200) throw new Error(res.message || '批量删除错题失败')
    const removed = Array.from(selectedIds.value)
    selectedIds.value.clear()
    batchMode.value = false
    showDeleteConfirm.value = false
    await refreshAfterDelete(removed)
  } catch (e) { toast.error((e as Error).message || '批量删除错题失败') }
  finally { deleteLoading.value = false }
}

// ========== 辅助函数 ==========

function getOptions(q: WrongQuestion | null): string[] {
  if (!q || isTextQuestion(q)) return []
  if (q.questionType === 'true_false') return ['正确', '错误']
  const value = parseJson(q.optionsJson || '')
  const options = optionSlots(Array.isArray(value) ? value.map(v => String(v ?? '')) : [], q.resources)
  return options
}

function hasOptions(q: WrongQuestion | null) {
  return getOptions(q).length > 0
}

// 判断是否为多选题
function isMultipleChoice(q: WrongQuestion | null): boolean {
  return q?.questionType === 'multiple_choice'
}

// 多选题选项 toggle
function toggleReviewOption(optionLetter: string) {
  if (checking.value || reviewRevealed.value) return
  if (isMultipleChoice(currentReviewQuestion.value)) {
    const selected = reviewUserAnswer.value ? reviewUserAnswer.value.split(',').map(s => s.trim()) : []
    const idx = selected.indexOf(optionLetter)
    if (idx >= 0) {
      selected.splice(idx, 1)
    } else {
      selected.push(optionLetter)
    }
    selected.sort()
    reviewUserAnswer.value = selected.join(',')
  } else {
    reviewUserAnswer.value = optionLetter
  }
}

// 判断复习选项是否被选中
function isReviewOptionSelected(optionLetter: string): boolean {
  if (!reviewUserAnswer.value) return false
  return reviewUserAnswer.value.split(',').map(s => s.trim()).includes(optionLetter)
}

function parseJson(str: string): string[] {
  if (!str) return []
  try { return JSON.parse(str) } catch { return [] }
}

function formatRelativeTime(dateStr: string): string {
  if (!dateStr) return ''
  const date = new Date(dateStr)
  const now = new Date()
  const diff = now.getTime() - date.getTime()
  const minutes = Math.floor(diff / 60000)
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes}分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours}小时前`
  const days = Math.floor(hours / 24)
  if (days < 30) return `${days}天前`
  return dateStr.substring(0, 10)
}

function getMasteryLabel(level: number): string {
  const map: Record<number, string> = { 0: '未掌握', 1: '初步掌握', 2: '基本掌握', 3: '完全掌握' }
  return map[level] || '未掌握'
}

function getMasteryColor(level: number): string {
  const map: Record<number, string> = { 0: '#ad4d3b', 1: '#98601f', 2: '#376891', 3: '#157258' }
  return map[level] || '#ef4444'
}
</script>

<style scoped>
.load-more { display: block; margin: 20px auto; }
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 28px; }
.page-title { font-size: 28px; font-weight: 700; color: var(--text-primary); letter-spacing: -0.02em; }
.loading-center { display: flex; justify-content: center; padding: 80px 0; }

/* 统计卡片 */
.stats-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); align-items: center;
  padding: 18px 0; margin: 0 0 22px; border-radius: 16px; background: var(--surface); border: 1px solid var(--edge); }
.stat-card { min-width: 0; text-align: center; }
.stat-card + .stat-card { border-inline-start: 1px solid var(--edge); }
.stat-value { font-size: clamp(22px, 3vw, 30px); font-weight: 670; font-variant-numeric: tabular-nums; line-height: 1.3; }
.stat-label { font-size: 13px; margin-top: 3px; color: var(--text-secondary); }
.stat-card.highlight .stat-value { color: var(--warm); }
.stat-card.mastered .stat-value { color: var(--accent); }

.paper-filter, .card-filters { margin-bottom: 16px; }
.tab-switch { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 18px; }
.tab-btn { padding: 10px 24px; border: 1px solid var(--border-glass); border-radius: 12px; background: var(--bg-glass); color: var(--text-muted); cursor: pointer; transition: all 0.3s ease; font-size: 14px; font-weight: 500; }
.tab-btn:hover { border-color: var(--accent); color: var(--text-secondary); }
.tab-btn.active { background: var(--accent-light); color: var(--accent); border-color: var(--accent-border); }

/* 空状态 */
.empty-state { text-align: center; padding: 80px 20px; }
.empty-state-icon { font-size: 48px; margin-bottom: 16px; }
.empty-state-text { font-size: 18px; color: var(--text-secondary); margin-bottom: 8px; }
.empty-state-hint { font-size: 14px; color: var(--text-muted); }

/* 按试卷分组 */
.rubric-groups { display: flex; flex-direction: column; gap: 16px; }
.rubric-group { border: 1px solid var(--border-glass); border-radius: 16px; background: var(--card-bg); overflow: hidden; }
.group-header { display: flex; align-items: center; padding: 16px 20px; cursor: pointer; transition: background 0.2s ease; gap: 10px; }
.group-header:hover { background: rgba(255,255,255,0.03); }
:root.light .group-header:hover { background: rgba(0,0,0,0.03); }
.group-title { flex: 1; font-size: 16px; font-weight: 600; color: var(--text-primary); }
.group-count { font-size: 13px; color: var(--text-muted); margin-right: 12px; }
.group-arrow { font-size: 20px; color: var(--text-muted); transition: transform 0.3s ease; }
.group-arrow.expanded { transform: rotate(90deg); }
.group-questions { border-top: 1px solid var(--border-glass); }

/* 批量操作栏 */
.batch-bar { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
.batch-count { font-size: 14px; color: var(--text-muted); }
.batch-checkbox { width: 18px; height: 18px; accent-color: var(--accent); cursor: pointer; flex-shrink: 0; }
.wrong-question-card.selected { background: rgba(99,102,241,0.08); }

/* 错题卡片 */
.wrong-question-card { padding: 16px 20px; border-bottom: 1px solid var(--border-glass); transition: background 0.2s ease; }
.wrong-question-card:last-child { border-bottom: none; }
.wrong-question-card:hover { background: rgba(255,255,255,0.02); }
:root.light .wrong-question-card:hover { background: rgba(0,0,0,0.02); }

.wq-header { display: flex; align-items: center; justify-content: space-between; cursor: pointer; margin-bottom: 10px; }
.wq-header-left { display: flex; align-items: center; gap: 8px; }
.wq-header-right { display: flex; align-items: center; gap: 8px; }
.wq-time { font-size: 12px; color: var(--text-muted); }
.wq-expand-icon { font-size: 18px; color: var(--text-muted); transition: transform 0.3s ease; }
.wq-expand-icon.expanded { transform: rotate(90deg); }

.question-type-badge { font-size: 11px; padding: 3px 10px; border-radius: 20px; font-weight: 500; }
.question-type-badge.single_choice { background: rgba(99,102,241,0.12); color: #6366f1; }
.question-type-badge.multiple_choice { background: rgba(168,85,247,0.12); color: #a855f7; }
.question-type-badge.true_false { background: rgba(236,72,153,0.12); color: #ec4899; }
.question-type-badge.short_answer { background: rgba(59,130,246,0.12); color: #3b82f6; }
.question-type-badge.calculation { background: rgba(245,158,11,0.12); color: #f59e0b; }

.mastery-badge { font-size: 11px; padding: 3px 10px; border-radius: 20px; font-weight: 500; }

.wq-text { font-size: 15px; line-height: 1.7; color: var(--text-primary); margin-bottom: 12px; }
.wq-image { max-width: 100%; border-radius: 10px; margin-bottom: 12px; }
.wq-option-image { max-width: 55%; border-radius: 10px; margin-bottom: 8px; }

.wq-answers { display: flex; flex-wrap: wrap; gap: 8px 24px; margin-bottom: 8px; }
.wq-user-answer, .wq-correct-answer { font-size: 13px; }
.answer-label { color: var(--text-muted); }
.answer-value.wrong { color: var(--rose); font-weight: 500; }
.answer-value.correct { color: var(--accent); font-weight: 500; }

.wq-detail { padding: 12px 0; border-top: 1px dashed var(--border-glass); margin-top: 8px; }
.wq-explanation { margin-bottom: 10px; }
.detail-label { font-size: 12px; font-weight: 600; color: var(--text-muted); margin-bottom: 6px; text-transform: uppercase; letter-spacing: 0.5px; }
.detail-content { font-size: 14px; color: var(--text-secondary); line-height: 1.7; padding: 10px 14px; background: rgba(59,130,246,0.08); border-radius: 10px; border: 1px solid rgba(59,130,246,0.15); }
.wq-steps { margin-bottom: 10px; }
.step-item { font-size: 14px; color: var(--text-secondary); padding: 4px 0 4px 14px; }
.wq-meta { display: flex; flex-wrap: wrap; gap: 5px 16px; font-size: 12px; color: var(--text-muted); }

.wq-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 20px; margin-top: 8px; }
.wq-actions .danger { margin-left: auto; }
.wq-actions button { min-height: 38px; }

/* 复习模式 */
.review-mode { display: flex; flex-direction: column; gap: 24px; }
.progress-bar { text-align: center; }
.progress-text { font-size: 14px; color: var(--text-muted); margin-bottom: 12px; }
.progress-track { height: 8px; background: var(--bg-glass); border-radius: 4px; overflow: hidden; }
.progress-fill { height: 100%; background: var(--accent-gradient); transition: width 0.3s ease; border-radius: 4px; }

.review-card { padding: 28px; border: 1px solid var(--border-glass); border-radius: 20px; background: var(--card-bg); position: relative; }
.review-card::before { content: ''; position: absolute; top: 0; left: 0; right: 0; height: 3px; background: var(--accent-gradient); border-radius: 20px 20px 0 0; }

.review-question-header { display: flex; align-items: center; gap: 10px; margin-bottom: 20px; }
.review-question-header .question-num { font-weight: 600; font-size: 17px; color: var(--text-primary); }
.review-question-text { font-size: 18px; line-height: 1.8; color: var(--text-primary); margin-bottom: 24px; }
.review-image { max-width: 100%; border-radius: 10px; margin-bottom: 16px; }

.review-options { display: flex; flex-direction: column; gap: 12px; margin-bottom: 24px; }
.option-item { display: flex; align-items: center; gap: 14px; padding: 14px 18px; border: 1px solid var(--border-glass); border-radius: 14px; cursor: pointer; transition: all 0.3s ease; color: var(--text-primary); }
.option-item:hover { border-color: var(--accent); background: rgba(99,102,241,0.05); }
.option-item.selected { border-color: var(--accent); background: var(--accent-light); color: var(--accent); }
.option-label { font-weight: 600; width: 28px; height: 28px; border-radius: 8px; background: var(--bg-glass); display: flex; align-items: center; justify-content: center; font-size: 14px; color: var(--text-primary); }
.option-item.selected .option-label { background: var(--accent); color: #fff; }
.option-image { max-width: 180px; max-height: 130px; border-radius: 8px; }

.text-answer-area { margin-bottom: 24px; }
.text-answer-input { width: 100%; min-height: 120px; padding: 16px; border: 1px solid var(--border-glass); border-radius: 14px; background: var(--bg-glass); color: var(--text-primary); font-size: 15px; font-family: inherit; resize: vertical; line-height: 1.7; }
.text-answer-input:focus { outline: none; border-color: var(--accent); box-shadow: 0 0 0 3px rgba(99,102,241,0.1); }

.review-submit { text-align: center; margin-bottom: 8px; }

.review-reveal { margin-top: 16px; }
.reveal-section { padding: 20px; border-radius: 14px; margin-bottom: 20px; background: var(--bg-glass); border: 1px solid var(--border-glass); }
.your-answer { font-size: 16px; font-weight: 600; margin-bottom: 8px; }
.your-answer.correct { color: var(--success); }
.your-answer:not(.correct) { color: #ef4444; }
.correct-answer { font-size: 14px; color: var(--text-muted); margin-bottom: 12px; }
.question-explanation { padding: 12px 16px; background: rgba(59,130,246,0.08); border-radius: 10px; color: #3b82f6; border: 1px solid rgba(59,130,246,0.15); font-size: 14px; line-height: 1.7; }

.review-judge { display: flex; gap: 16px; justify-content: center; }
.btn-success { padding: 12px 32px; border: none; border-radius: 12px; background: linear-gradient(135deg, #10b981 0%, #059669 100%); color: #fff; cursor: pointer; font-size: 15px; font-weight: 600; transition: all 0.3s ease; }
.btn-success:hover { transform: translateY(-2px); box-shadow: 0 4px 16px rgba(16,185,129,0.4); }
.btn-danger { padding: 12px 32px; border: none; border-radius: 12px; background: linear-gradient(135deg, #ef4444 0%, #dc2626 100%); color: #fff; cursor: pointer; font-size: 15px; font-weight: 600; transition: all 0.3s ease; }
.btn-danger:hover { transform: translateY(-2px); box-shadow: 0 4px 16px rgba(239,68,68,0.4); }

/* 复习完成 */
.review-complete { text-align: center; padding: 80px 20px; }
.complete-icon { font-size: 64px; margin-bottom: 16px; }
.complete-text { font-size: 22px; font-weight: 600; color: var(--text-primary); margin-bottom: 8px; }
.complete-sub { font-size: 14px; color: var(--text-muted); }

/* 弹窗 */
.modal-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 1000; backdrop-filter: blur(4px); }
.confirm-modal { background: var(--card-bg); border: 1px solid var(--border-glass); border-radius: 16px; padding: 24px; min-width: 320px; text-align: center; }
.confirm-modal h3 { margin: 0 0 12px; font-size: 18px; color: var(--text-primary); }
.confirm-modal p { margin: 0 0 20px; color: var(--text-secondary); font-size: 14px; }
.confirm-btns { display: flex; gap: 12px; justify-content: center; }

/* 查看原题弹窗 */
.original-question-modal { background: var(--card-bg); border: 1px solid var(--border-glass); border-radius: 20px; max-width: 700px; width: 90%; max-height: 85vh; overflow: hidden; display: flex; flex-direction: column; }
.modal-header { display: flex; align-items: center; justify-content: space-between; padding: 18px 24px; border-bottom: 1px solid var(--border-glass); }
.modal-header h3 { margin: 0; font-size: 20px; font-weight: 700; color: var(--text-primary); }
.close-btn { width: 36px; height: 36px; border: none; border-radius: 50%; background: var(--bg-glass); color: var(--text-secondary); font-size: 20px; cursor: pointer; display: flex; align-items: center; justify-content: center; transition: all 0.2s ease; }
.close-btn:hover { background: rgba(239,68,68,0.1); color: #ef4444; }
.modal-content { padding: 24px; overflow-y: auto; }
.original-question-item { display: flex; flex-direction: column; gap: 16px; }
.oq-header { display: flex; gap: 8px; margin-bottom: 4px; }
.oq-text { font-size: 17px; line-height: 1.8; color: var(--text-primary); }
.oq-image { max-width: 100%; border-radius: 12px; }
.oq-options { display: flex; flex-direction: column; gap: 10px; }
.oq-option { display: flex; gap: 12px; padding: 12px 16px; background: var(--bg-glass); border-radius: 12px; border: 1px solid var(--border-glass); }
.oq-option-label { font-weight: 600; color: var(--text-primary); width: 20px; }
.oq-option-text { color: var(--text-secondary); }
.oq-option-image { max-width: 180px; max-height: 130px; border-radius: 8px; }
.oq-answer-section, .oq-explanation-section, .oq-steps-section { padding: 16px; background: rgba(16,185,129,0.06); border: 1px solid rgba(16,185,129,0.18); border-radius: 12px; }
.oq-explanation-section { background: rgba(59,130,246,0.08); border-color: rgba(59,130,246,0.18); }
.oq-steps-section { background: rgba(245,158,11,0.06); border-color: rgba(245,158,11,0.18); }
.oq-section-label { font-size: 13px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.5px; margin-bottom: 10px; }
.oq-answer-section .oq-section-label { color: #10b981; }
.oq-explanation-section .oq-section-label { color: #3b82f6; }
.oq-steps-section .oq-section-label { color: #f59e0b; }
.oq-answer-value { font-size: 16px; font-weight: 600; color: #10b981; }
.oq-explanation-content { font-size: 15px; line-height: 1.7; color: var(--text-secondary); }
.oq-step-item { font-size: 15px; line-height: 1.7; color: var(--text-secondary); padding: 4px 0; }
.group-title, .wrong-question-card, .review-card { min-width: 0; overflow-wrap: anywhere; }
.wq-header, .wq-header-left { gap: 6px; flex-wrap: wrap; }
[role=button]:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }
@media (max-width: 640px) {
  .page-header { margin-bottom: 18px; }
  .stats-grid { margin-bottom: 16px; padding: 13px 0; }
  .stat-label { font-size: 12px; }
  .tab-switch { gap: 6px; margin-bottom: 14px; }
  .tab-btn { flex: 1; padding: 10px 6px; }
  .card-filters.learn-row { gap: 6px; font-size: 12px; }
  .card-filters .learn-btn { padding: 7px 9px; font-size: 13px; min-height: 36px; }
  .group-header, .wrong-question-card { padding: 14px; }
  .group-count { margin-right: 2px; flex-shrink: 0; }
  .review-card { padding: 16px; }
}
</style>
