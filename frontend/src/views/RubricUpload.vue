<template>
  <div>
    <div class="page-header">
      <h2 class="page-title">导入资料</h2>
      <router-link class="learn-link" to="/library?scope=drafts">打开校对草稿 →</router-link>
    </div>
    <RecentUploads :items="recent" :error="recentError" :busy="processing" :refreshing="refreshing"
                   @refresh="refresh" @resume="resumeTask" />
    <div class="learn-panel learn-stack">
      <div class="learn-row import-options">
        <label><input type="checkbox" v-model="paperMode" :disabled="processing" /> 整理成试卷</label>
        <label><input type="checkbox" v-model="knowledgeMode" :disabled="processing" /> 用于资料答疑</label>
      </div>
      <p class="learn-small">可以同时选择。试卷需要校对后发布，答疑资料单独入库，默认仅自己可见。两项任务独立处理，模型与索引可能各自产生费用。</p>
      <DocumentPicker v-model="selectedFile" :paper="paperMode" :disabled="processing" />
      <div v-if="paperMode" class="learn-row">
        <button class="learn-btn primary" @click="confirmParse(2)" :disabled="!selectedFile || processing">视觉模型解析</button>
        <button class="learn-btn" @click="confirmParse(1)" :disabled="!selectedFile || processing">纯文本模型解析</button>
        <button class="learn-btn" @click="confirmParseLocal" :disabled="!selectedFile || processing">本地解析题目</button>
      </div>
      <button v-else-if="knowledgeMode" class="learn-btn primary" :disabled="!selectedFile || processing" @click="indexSelected">添加到答疑资料</button>
      <p v-else class="learn-small">请至少选择一种用途。</p>
      <div v-if="indexing || indexResult" class="learn-notice" role="status">
        资料答疑 · {{ indexing ? indexProgress : indexResult }}
        <router-link class="learn-link" to="/kb-upload">查看索引任务</router-link>
      </div>

      <!-- AI解析实时进度 -->
      <div v-if="parsing && parseProgress" style="margin-top:16px;padding:12px 16px;background:var(--accent-light);border-radius:12px;display:flex;align-items:center;gap:10px">
        <span class="spinner"></span>
        <span style="color:var(--accent);font-weight:500">{{ parseProgress }}</span>
      </div>

      <!-- 结果提示 -->
      <div v-if="parseResult" class="upload-result" :class="parseResult.success ? 'success' : 'error'">
        <div class="result-icon">{{ parseResult.success ? '✅' : '❌' }}</div>
        <div class="result-text">{{ parseResult.message }}</div>
        <button class="btn btn-sm btn-ghost" @click="parseResult=null">关闭</button>
      </div>
    </div>

    <div v-if="draftError" class="learn-error draft-result" role="alert">{{ draftError }}
      <button v-if="draft && questions.length" class="learn-link" :disabled="draftBusy" @click="saveDraft(true)">另存为新草稿</button>
    </div>
    <p v-if="draftBusy" role="status" class="learn-notice draft-result">正在同步私人草稿…</p>
    <fieldset v-if="questions.length" class="learn-panel proof-set" :disabled="draftBusy || uploadLoading"
      @pointerdown="timing.active" @focusin="timing.active" @input="timing.active" @wheel.passive="timing.active">
      <div class="learn-stack">
        <div class="learn-pair">
          <h2>校对 {{ questions.length }} 道题</h2>
          <span class="learn-small">{{ sourceName || '文件名未记录' }} · 仅本人可见</span>
        </div>
        <div class="learn-row">
          <input v-model="draftTitle" class="learn-field" placeholder="草稿名称" maxlength="200" aria-label="草稿名称" />
          <button class="learn-btn" :disabled="!draftTitle.trim() || processing" @click="saveDraft()">保存私人草稿</button>
          <span class="learn-small" v-if="changed">有未保存的修改</span>
          <span role="status" v-if="draftSaved" class="learn-kicker">{{ draftSaved }}</span>
        </div>
        <div v-if="draft?.expiresAt" class="learn-small">
          原件仅本人可见，保留至 {{ draft.expiresAt.slice(0,16).replace('T', ' ') }}。
          <router-link class="learn-link" to="/library?scope=drafts">管理原件</router-link>
        </div>
        <div v-else>
          <label v-if="source && source.size <= 20 * 1024 * 1024" class="learn-row learn-small">
            <input type="checkbox" v-model="retain" /> 同时私密保存这份原件 30 天，可随时删除。PDF 原件支持框选重识别。
          </label>
          <p v-else-if="source" class="learn-small">原件超过 20 MiB，只保存题目和题图。</p>
          <label v-else-if="sourceName" class="learn-small">原件未留存，可重新选择同名文件进行对照
            <input type="file" @change="attachFile" />
          </label>
        </div>
        <div class="learn-pair">
          <div class="learn-row">
            <button class="learn-link" @click="onlyIssues = !onlyIssues" :disabled="!flagged && !onlyIssues">
              {{ onlyIssues ? '显示全部题目' : '只看 ' + flagged + ' 道疑问题' }}
            </button>
            <button class="learn-link" @click="confirmClear" :disabled="unconfirmed === 0">确认已核对的无异常答案</button>
          </div>
          <div class="learn-row">
            <button class="learn-btn" @click="toggleEditMode">{{ editMode ? '预览' : '编辑' }}</button>
            <button class="learn-btn primary" @click="showUploadForm" :disabled="processing">上传题目</button>
          </div>
        </div>
        <p class="learn-small">还有 {{ unconfirmed }} 题没有确认答案。填空题用分号分隔各空，等价答案用 || 分隔。数值容差可写成 3.14 ± 0.01。</p>
      </div>
      <div v-for="(q, idx) in questions" :key="questionKey(q)" v-show="!onlyIssues || issues[idx].length" class="question-card">
        <ProofActions :question="q" :issues="issues[idx]" :comparing="comparing === idx"
          @compare="comparing = comparing === idx ? undefined : idx" @revert="revert(idx)" />
        <SourceCompare v-if="comparing === idx" :draft="draft" :original="originals[idx]" :current="q" :file="source"
          @replace="value => replace(idx, value)" />
        <label class="learn-row learn-small topic-input">知识点
          <input class="learn-field" v-model="q.topic" placeholder="可选，例如条件概率" maxlength="120"/>
        </label>
        <div class="question-header">
          <span class="question-number">第 {{ idx + 1 }} 题</span>
          <!-- 查看模式：显示题型 -->
          <template v-if="!editMode">
            <span class="question-type" :class="'type-' + q.questionType">
              {{ typeLabel(q.questionType) }}
            </span>
          </template>
          <!-- 编辑模式：选择题型 -->
          <template v-else>
            <select v-model="q.questionType" class="type-select">
              <option v-for="(label, code) in questionTypes" :key="code" :value="code">{{ label }}</option>
            </select>
          </template>
        </div>
        
        <!-- 题目内容 -->
        <template v-if="!editMode">
          <div class="question-text"><QuestionMath :text="q.question" /></div>
          <template v-if="q.resources?.length">
            <img v-for="img in getQuestionImages(q.resources)" :key="img.url" :src="img.url" class="question-image" />
          </template>
        </template>
        <div v-else class="form-group">
          <label class="form-label">题目内容</label>
          <textarea v-model="q.question" class="form-input" rows="3"></textarea>
          <div class="image-edit-area">
            <template v-if="getQuestionImages(q.resources).length">
              <div v-for="img in getQuestionImages(q.resources)" :key="img.url" class="image-edit-item">
                <img :src="img.url" class="question-image" />
                <div class="image-edit-actions">
                  <button class="img-action-btn replace" @click="triggerImageUpload(q, 'question_image', '')" title="替换图片">替换</button>
                  <button class="img-action-btn delete" @click="removeResource(q, 'question_image')" title="删除图片">删除</button>
                </div>
              </div>
            </template>
            <button v-else class="img-action-btn add" @click="triggerImageUpload(q, 'question_image', '')" title="添加图片">+ 添加题目图片</button>
          </div>
        </div>
        
        <!-- 选项 -->
        <div v-if="q.options && q.options.length" class="question-options">
          <template v-if="!editMode">
            <div v-for="(opt, oi) in q.options" :key="oi" class="option-item">
              <QuestionMath class="option-text" :text="opt" />
              <img v-if="getOptionImage(q.resources, String.fromCharCode(65 + oi))" :src="getOptionImage(q.resources, String.fromCharCode(65 + oi))!" class="option-image" />
            </div>
          </template>
          <template v-else>
            <div v-for="(_, oi) in q.options" :key="oi" class="option-edit-item">
              <span class="option-label">{{ String.fromCharCode(65 + oi) }}.</span>
              <input v-model="q.options![oi]" class="option-input" />
              <div class="image-edit-area">
                <template v-if="getOptionImage(q.resources, String.fromCharCode(65 + oi))">
                  <img :src="getOptionImage(q.resources, String.fromCharCode(65 + oi))!" class="option-image" />
                  <div class="image-edit-actions">
                    <button class="img-action-btn replace" @click="triggerImageUpload(q, 'option_image', String.fromCharCode(65 + oi))" title="替换图片">替换</button>
                    <button class="img-action-btn delete" @click="removeResource(q, 'option_image', String.fromCharCode(65 + oi))" title="删除图片">删除</button>
                  </div>
                </template>
                <button v-else class="img-action-btn add" @click="triggerImageUpload(q, 'option_image', String.fromCharCode(65 + oi))" title="添加图片">+ 图片</button>
              </div>
            </div>
          </template>
        </div>
        
        <div v-if="editMode && ['single_choice','multiple_choice'].includes(q.questionType)" class="learn-row">
          <button class="learn-link" :disabled="q.options.length >= 26" @click="q.options.push('')">＋ 添加选项</button>
          <button v-if="q.options.length" class="learn-link danger" @click="removeLastOption(q)">移除末项</button>
        </div>

        <!-- 计算题步骤 -->
        <div v-if="!editMode && q.questionType === 'calculation' && q.calculationSteps && q.calculationSteps.length" class="calculation-steps">
          <strong>计算步骤：</strong>
          <div v-for="(step, si) in q.calculationSteps" :key="si" class="step-item">
            {{ si + 1 }}. <QuestionMath :text="step" />
          </div>
        </div>
        <div v-else-if="editMode && q.questionType === 'calculation'" class="form-group">
          <label class="form-label">计算步骤（每行一步）</label>
          <textarea :value="q.calculationStepsText" @input="updateSteps(q, ($event.target as HTMLTextAreaElement).value)" class="form-input" rows="3" placeholder="步骤1&#10;步骤2&#10;步骤3"></textarea>
        </div>
        
        <!-- 答案 -->
        <div v-if="!editMode" class="question-answer">
          <strong>答案：</strong><QuestionMath :text="q.answer" />
          <img v-if="getAnswerImage(q.resources)" :src="getAnswerImage(q.resources)!" class="answer-image" />
        </div>
        <div v-else class="form-group">
          <label class="form-label">答案</label>
          <input v-model="q.answer" class="form-input" placeholder="如：A 或 A,B,C" />
        </div>
        
        <!-- 解析 -->
        <div v-if="!editMode && q.explanation" class="question-explanation">
          <strong>解析：</strong><QuestionMath :text="q.explanation" />
          <img v-if="getExplanationImage(q.resources)" :src="getExplanationImage(q.resources)!" class="explanation-image" />
        </div>
        <div v-else-if="editMode" class="form-group">
          <label class="form-label">解析</label>
          <textarea v-model="q.explanation" class="form-input" rows="2"></textarea>
        </div>
      </div>
    </fieldset>

    <!-- 上传题目弹窗 -->
    <div v-if="showUploadModal" class="modal-overlay" @click.self="showUploadModal = false">
      <div class="modal-content">
        <h3 style="font-size:18px;margin-bottom:20px">上传题目</h3>
        <!-- 模式切换 -->
        <div class="mode-switch">
          <button type="button" class="mode-btn" :class="{ active: uploadMode === 'new' }" @click="switchUploadMode('new')">新建试卷</button>
          <button type="button" class="mode-btn" :class="{ active: uploadMode === 'existing' }" @click="switchUploadMode('existing')">加入已有试卷</button>
        </div>

        <!-- 新建试卷模式 -->
        <template v-if="uploadMode === 'new'">
          <div class="form-group">
            <label class="form-label">试卷标题 *</label>
            <input v-model="rubricTitle" class="form-input" placeholder="请输入试卷标题" />
          </div>
          <div class="form-group">
            <label class="form-label">所属班级</label>
            <div class="form-input" aria-live="polite">{{ shareLabel }}</div>
          </div>
          <div class="form-group" style="display:flex;align-items:center;justify-content:space-between">
            <label class="form-label" style="margin-bottom:0">是否公开（班级可见）</label>
            <label class="toggle">
              <input :disabled="!shareClass || checkingClass" :checked="!rubricIsPrivate" @change="rubricIsPrivate = !($event.target as HTMLInputElement).checked" type="checkbox" />
              <span class="toggle-slider"></span>
            </label>
          </div>
        </template>

        <!-- 加入已有试卷模式 -->
        <template v-else>
          <div class="form-group">
            <label class="form-label">选择试卷 *（仅显示您创建的试卷）</label>
            <div v-if="myRubricsLoading" style="padding:8px 0;color:var(--text-muted);font-size:14px">加载中...</div>
            <select v-else-if="myRubrics.length" v-model="selectedRubricId" class="form-input">
              <option :value="null" disabled>请选择要加入的试卷</option>
              <option v-for="r in myRubrics" :key="r.id" :value="r.id">
                {{ r.title }}（{{ r.questionCount ?? 0 }}题）
              </option>
            </select>
            <p v-else class="no-rubric-tip">您还没有创建过试卷，请选择"新建试卷"</p>
          </div>
        </template>

        <label v-if="questions.length > 100" class="learn-row">
          本次发布范围
          <select v-model="chunk" class="learn-field">
            <option v-for="i in Math.ceil(questions.length / 100)" :key="i" :value="i-1">第 {{ (i-1)*100+1 }} 至 {{ Math.min(i*100, questions.length) }} 题</option>
          </select>
        </label>
        <div class="learn-notice">
          将在{{ publishScope }}发布 {{ batch.length }} 题，{{ batch.filter(q => !q.origin?.confirmed || !q.answer?.trim()).length }} 题暂按自评处理。发布内容包括题面、配图、选项、已确认的答案、解析和步骤。原件、草稿、私人笔记和未采纳的单题建议不随卷共享。
        </div>
        <div style="display:flex;gap:12px;margin-top:24px">
          <button class="btn btn-secondary" @click="showUploadModal = false">取消</button>
          <button class="btn btn-primary" @click="handleUploadRubric" :disabled="processing || !canSubmit">
            <span v-if="uploadLoading" class="spinner"></span><span v-else>确定上传</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 试卷列表弹窗 -->
    <div v-if="showExamListModal" class="modal-overlay" @click.self="showExamListModal = false">
      <div class="modal-content" style="max-width:500px">
        <h3 style="font-size:18px;margin-bottom:16px">📋 已有试卷列表</h3>
        <p style="color:var(--text-muted);margin-bottom:16px;font-size:14px">
          以下是您和班级公开的试卷，请确认是否已存在相同试卷，不要重复上传。如果不确定，请先查看一下
        </p>
        <div v-if="examListLoading" style="text-align:center;padding:20px;color:var(--text-muted)">
          加载中...
        </div>
        <div v-else-if="examList.length === 0" style="text-align:center;padding:20px;color:var(--text-muted)">
          暂无可用试卷
        </div>
        <div v-else style="max-height:300px;overflow-y:auto;margin-bottom:16px">
          <div v-for="exam in examList" :key="exam.id" class="exam-item">
            <span class="exam-title">{{ exam.title }}</span>
            <span class="exam-badge" :class="exam.isPrivate ? 'private' : 'public'">
              {{ exam.isPrivate ? '我的' : '公开' }}
            </span>
          </div>
        </div>
        <div style="display:flex;gap:12px">
          <button class="btn btn-secondary" @click="showExamListModal = false">取消</button>
          <button class="btn btn-primary" @click="proceedToParse">确认继续解析</button>
        </div>
      </div>
    </div>

    <!-- AI解析确认弹窗 -->
    <div v-if="showParseConfirm" class="modal-overlay" @click.self="showParseConfirm = false">
      <div class="modal-content">
        <h3 style="font-size:18px;margin-bottom:16px">⚠️ 确认解析</h3>
        <p style="color:var(--text-muted);margin-bottom:24px">
          将使用<strong>{{ pendingModelType === 2 ? '视觉模型' : '纯文本模型' }}</strong>解析，可能需要几分钟时间，请耐心等待。提交后可在近期任务中查看。视觉识别失败时会尝试文本解析，使用平台模型的任务计一次额度。
        </p>
        <div style="display:flex;gap:12px">
          <button class="btn btn-secondary" @click="showParseConfirm = false">取消</button>
          <button class="btn btn-primary" @click="showParseConfirm = false; handleFileParse()">开始解析</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import DocumentPicker from '@/components/DocumentPicker.vue'
import RecentUploads from '@/components/RecentUploads.vue'
import { useUploadTask } from '@/composables/useUploadTask'
import QuestionMath from '../components/QuestionMath.vue'
import { getTypeLabel as typeLabel, questionTypes, splitSteps } from '@/utils/questionTypes'
import { ref, computed, watch, onMounted, onScopeDispose, onActivated, onDeactivated } from 'vue'
import { usePaperDraft } from '@/composables/usePaperDraft'
import { cleanQuestion } from '@/utils/proofreading'
import ProofActions from '@/components/ProofActions.vue'
import SourceCompare from '@/components/SourceCompare.vue'
import { apiCreateRubric, apiAddRubricFileLocal, apiAppendRubricQuestions, apiGetMyRubrics, apiGetPublicRubrics, apiUploadResourceImage } from '@/api'
import { usePaperSharing } from '@/composables/usePaperSharing'
import { useUserStore } from '@/stores/user'
import type { QuestionItem, QuestionResource, RubricItem } from '@/types'
import { getQuestionImages, getOptionImage, getAnswerImage, getExplanationImage } from '@/composables/useQuestionResources'

const userStore = useUserStore()

const selectedFile = ref<File|null>(null)
const { recent, recentError, refreshing, refresh, busy: parsing, progress: parseProgress, run } = useUploadTask('PAPER')
const parsingLocal = ref(false)
const pendingImages = ref(0)
const parseResult = ref<{ success: boolean; message: string } | null>(null)
const props = defineProps<{ draftId?: string }>()
const { questions, originals, draft, timing, source, sourceName, title: draftTitle, retain, busy: draftBusy, changed,
  error: draftError, saved: draftSaved, onlyIssues, comparing, issues, flagged, unconfirmed, checkpoint, reset, begin,
  open: openDraft, save: saveDraft, revert, replace, confirmClear } = usePaperDraft()
const paperMode = ref(true)
const knowledgeMode = ref(false)
const indexResult = ref('')
const { busy: indexing, progress: indexProgress, run: indexFile } = useUploadTask('KNOWLEDGE', false)
const processing = computed(() => parsing.value || indexing.value || parsingLocal.value || uploadLoading.value || draftBusy.value || pendingImages.value > 0)
const ids = new WeakMap<QuestionItem, number>()
let counter = 0
function questionKey(q: QuestionItem) {
  if (!ids.has(q)) ids.set(q, ++counter)
  return ids.get(q)!
}
function attachFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (file.name !== sourceName.value || !file.size) { draftError.value = '请选择原来的同名文件'; return }
  draftError.value = ''
  source.value = file
  retain.value = false
}
function removeLastOption(q: QuestionItem) {
  if (!q.options.length) return
  const key = String.fromCharCode(64 + q.options.length)
  q.options.pop()
  removeResource(q, 'option_image', key)
  if (q.origin) q.origin.confirmed = false
}
async function indexSelected() {
  const file = selectedFile.value
  if (!knowledgeMode.value || !file || indexing.value) return
  indexResult.value = ''
  try {
    const result = await indexFile({file})
    if (result) indexResult.value = result.message || (result.status === 'SUCCESS' ? '索引已完成' : '索引失败，请稍后重试')
  } catch (e) { indexResult.value = (e as Error)?.message || '无法提交索引任务' }
}
function warn(event: BeforeUnloadEvent) {
  if (changed.value) { event.preventDefault(); event.returnValue = true }
}
function pauseWhenHidden() {
  if (document.hidden) timing.pause()
}
onMounted(() => {
  if (typeof window !== 'undefined') window.addEventListener?.('beforeunload', warn)
  if (typeof document !== 'undefined') document.addEventListener?.('visibilitychange', pauseWhenHidden)
})
onScopeDispose(() => {
  if (typeof window !== 'undefined') window.removeEventListener?.('beforeunload', warn)
  if (typeof document !== 'undefined') document.removeEventListener?.('visibilitychange', pauseWhenHidden)
})
let inactive = false
watch(() => props.draftId, id => {
  if (id && !inactive) void openDraft(id)
}, { immediate: true })
onDeactivated(() => {
  inactive = true
  timing.pause()
  showUploadModal.value = showParseConfirm.value = showExamListModal.value = false
  comparing.value = undefined
})
onActivated(() => {
  if (!inactive) return
  inactive = false
  if (questions.value.length) timing.active()
  const id = props.draftId || draft.value?.id
  if (id) void openDraft(id, true)
})
const editMode = ref(false)

// 上传题目表单相关
const showUploadModal = ref(false)
const showParseConfirm = ref(false)  // AI解析确认弹窗
const pendingModelType = ref<number>(2)  // 待解析的模型类型
const showExamListModal = ref(false)  // 试卷列表弹窗
const uploadLoading = ref(false)
const rubricTitle = ref('')
const { target: shareClass, loading: checkingClass, label: shareLabel, refresh: refreshClass } = usePaperSharing()
const rubricIsPrivate = ref(true)
const examList = ref<RubricItem[]>([])  // 试卷列表（公开+用户）
watch(() => props.draftId, () => {
  showUploadModal.value = showParseConfirm.value = showExamListModal.value = false
})
const examListLoading = ref(false)

// 上传模式：new=新建试卷，existing=加入已有试卷
const uploadMode = ref<'new' | 'existing'>('new')
const myRubrics = ref<RubricItem[]>([])
const myRubricsLoading = ref(false)
const selectedRubricId = ref<number | null>(null)

const chunk = ref(0)
watch(questions, () => { chunk.value = 0 })
const batch = computed(() => questions.value.slice(chunk.value * 100, (chunk.value + 1) * 100))
const publishScope = computed(() => {
  if (uploadMode.value === 'new') return rubricIsPrivate.value ? '个人空间（仅自己）' : '班级“' + shareLabel.value + '”'
  const target = myRubrics.value.find(p => p.id === selectedRubricId.value)
  if (!target) return '所选试卷'
  return target.isPrivate || !target.classId ? '个人试卷“' + target.title + '”' : '班级“' + target.className + '”的试卷“' + target.title + '”'
})
const canSubmit = computed(() =>
  uploadMode.value === 'new'
    ? rubricTitle.value.trim() !== '' && !checkingClass.value && (rubricIsPrivate.value || !!shareClass.value)
    : selectedRubricId.value !== null
)

function toggleEditMode() {
  editMode.value = !editMode.value
}

// 图片编辑相关
function removeResource(q: QuestionItem, type: string, label?: string) {
  if (!q.resources) return
  q.resources = q.resources.filter(r => !(r.type === type && (label === undefined || r.label === label)))
}

async function uploadImageToResource(q: QuestionItem, type: string, label: string, file: File) {
  const draft = checkpoint()
  const res = await apiUploadResourceImage(file)
  if (!draft.current() || !questions.value.includes(q)) return
  if (res.code === 200 && res.data?.url) {
    if (!q.resources) q.resources = []
    // 如果同 type+label 已存在，替换
    const existing = q.resources.find(r => r.type === type && r.label === label)
    if (existing) {
      existing.url = res.data.url
    } else {
      q.resources.push({ type: type as QuestionResource['type'], label, url: res.data.url })
    }
  } else {
    alert(res.message || '图片上传失败')
  }
}

function triggerImageUpload(q: QuestionItem, type: string, label: string) {
  const input = document.createElement('input')
  input.type = 'file'
  input.accept = 'image/*'
  input.onchange = async () => {
    const file = input.files?.[0]
    if (!file) return
    if (draftBusy.value || uploadLoading.value || !questions.value.includes(q)) return
    pendingImages.value++
    try { await uploadImageToResource(q, type, label, file) }
    catch (e) { if (questions.value.includes(q)) draftError.value = (e as Error).message || '图片上传失败' }
    finally { pendingImages.value-- }
  }
  input.click()
}

// 上传题目 - 显示弹窗
function showUploadForm() {
  rubricTitle.value = ''
  rubricIsPrivate.value = true
  void refreshClass()
  uploadMode.value = 'new'
  selectedRubricId.value = null
  showUploadModal.value = true
}

// 切换上传模式（首次切换到"加入已有试卷"时加载我的试卷列表）
async function switchUploadMode(mode: 'new' | 'existing') {
  uploadMode.value = mode
  if (mode === 'existing' && myRubrics.value.length === 0 && !myRubricsLoading.value) {
    myRubricsLoading.value = true
    try {
      const res = await apiGetMyRubrics()
      myRubrics.value = res.code === 200 && res.data ? res.data : []
    } catch {
      myRubrics.value = []
    } finally {
      myRubricsLoading.value = false
    }
  }
}

function updateSteps(q: QuestionItem, text: string) {
  q.calculationStepsText = text
  q.calculationSteps = splitSteps(text)
}

// 构造题目数据
function buildRubricsPayload() {
  return batch.value.map(cleanQuestion)
}

// 提交题目到后端
async function handleUploadRubric() {
  if (processing.value) return
  const current = checkpoint().current
  if (!batch.value.length || batch.value.some(q => !q.question?.trim())) {
    alert('请检查本次发布范围和题干，不能上传空白题目')
    return
  }
  // 加入已有试卷
  if (uploadMode.value === 'existing') {
    if (!selectedRubricId.value) {
      alert('请选择要加入的试卷')
      return
    }
    uploadLoading.value = true
    try {
      const res = await apiAppendRubricQuestions(selectedRubricId.value, buildRubricsPayload())
      if (!current()) return
      if (res.code === 200) {
        showUploadModal.value = false
        alert('题目已成功加入所选试卷！')
        resetForm()
      } else {
        alert(res.message || '上传失败')
      }
    } catch (e: unknown) {
      alert((e as Error).message || '上传失败')
    } finally {
      uploadLoading.value = false
    }
    return
  }

  // 新建试卷
  if (!canSubmit.value) {
    alert('请填写完整的试卷信息')
    return
  }
  uploadLoading.value = true
  try {
    const payload = {
      title: rubricTitle.value,
      className: shareClass.value?.className ?? '未关联班级',
      classId: shareClass.value?.id,
      createId: userStore.userId,
      createStudentNo: userStore.studentNo,
      isPrivate: rubricIsPrivate.value,
      rubrics: buildRubricsPayload()
    }
    
    const result = await apiCreateRubric(payload, batch.value.length === questions.value.length ? timing.seconds() : undefined)
    if (!current()) return

    if (result.code === 200) {
      showUploadModal.value = false
      alert('上传成功！')
      resetForm()
    } else {
      alert(result.message || '上传失败')
    }
  } catch (e: unknown) {
    alert((e as Error).message || '上传失败')
  } finally {
    uploadLoading.value = false
  }
}

function resetForm() {
  myRubrics.value = []
  if (questions.value.length > 100) {
    const start = chunk.value * 100 + 1
    const end = Math.min(start + 99, questions.value.length)
    parseResult.value = { success: true, message: '第 ' + start + ' 至 ' + end + ' 题已发布。校对稿已保留，可继续选择其他范围。' }
    if (end < questions.value.length) chunk.value++
    return
  }
  selectedFile.value = null
  reset()
  parseResult.value = null
  rubricTitle.value = ''
  rubricIsPrivate.value = true
  editMode.value = false
}

function applyParsedQuestions(questionsArr: QuestionItem[], serverMessage?: string, file?: File, name?: string) {
  begin(questionsArr, name, file)
  parseResult.value = {
    success: true,
    message: serverMessage && serverMessage !== 'success'
      ? serverMessage
      : `成功解析 ${questionsArr.length} 道题目`
  }
}

async function processPaper(input: { file: File; modelType: number } | { taskId: string }) {
  parseResult.value = null
  const current = checkpoint().current
  try {
    const status = await run(input)
    if (!current() || !status) return
    if (status.status === 'SUCCESS' && status.result?.length) {
      if (questions.value.length && !window.confirm('已有题目尚在页面中。用本次解析结果替换当前题目吗？')) return
      editMode.value = false
      applyParsedQuestions(status.result, status.message, 'file' in input ? input.file : undefined,
        recent.value.find(item => item.taskId === status.taskId)?.fileName)
    } else {
      parseResult.value = { success: false, message: status.message || '没有可恢复的题目' }
    }
  } catch (e: unknown) {
    if (current()) parseResult.value = { success: false, message: (e as Error).message || '解析失败，请查看近期任务' }
  }
}

function handleFileParse() {
  if (knowledgeMode.value) void indexSelected()
  if (!parsingLocal.value && selectedFile.value) return processPaper({ file: selectedFile.value, modelType: pendingModelType.value })
}

function resumeTask(taskId: string) {
  if (!parsingLocal.value && !uploadLoading.value) return processPaper({ taskId })
}

async function handleFileParseLocal() {
  if (parsing.value || parsingLocal.value || !selectedFile.value || !userStore.userId) return
  if (questions.value.length && !window.confirm('已有校对稿。使用本次解析结果替换当前内容？')) return
  if (knowledgeMode.value) void indexSelected()
  const file = selectedFile.value
  const context = checkpoint()
  parsingLocal.value = true
  parseResult.value = null
  try {
    const res = await apiAddRubricFileLocal(file)
    if (!context.current()) return
    if (res.code === 200 && res.data) {
      if (context.edited() && !window.confirm('等待解析期间你修改了校对稿。确认用解析结果替换吗？')) return
      // 后端直接返回数组对象，不需要再 JSON.parse
      const questionsArr = Array.isArray(res.data) ? res.data : []
      applyParsedQuestions(questionsArr, res.message, file)
    } else {
      parseResult.value = { success: false, message: res.message || '本地解析失败' }
    }
  } catch (e: unknown) {
    if (context.current()) parseResult.value = { success: false, message: (e as Error).message || '本地解析失败' }
  } finally { parsingLocal.value = false }
}

function confirmParse(modelType: number) {
  pendingModelType.value = modelType
  // 先获取试卷列表，显示弹窗让用户确认
  examListLoading.value = true
  showExamListModal.value = true
  
  Promise.all([
    apiGetMyRubrics(),
    apiGetPublicRubrics()
  ]).then(([myRes, publicRes]) => {
    const myList = myRes.code === 200 && myRes.data ? myRes.data : []
    const publicList = publicRes.code === 200 && publicRes.data ? publicRes.data : []
    // 合并并去重（按id）
    const allList = [...myList]
    const existingIds = new Set(allList.map(r => r.id))
    publicList.forEach((r: RubricItem) => {
      if (!existingIds.has(r.id)) {
        allList.push(r)
      }
    })
    examList.value = allList
  }).catch(() => {
    examList.value = []
  }).finally(() => {
    examListLoading.value = false
  })
}

// 用户确认继续解析
function proceedToParse() {
  showExamListModal.value = false
  showParseConfirm.value = true
}

function confirmParseLocal() {
  // 直接进行本地解析，不需要确认
  handleFileParseLocal()
}
</script>

<style scoped>
.page-header { display: flex; align-items: center; justify-content:space-between; margin-bottom: 24px; }
.page-title { font-size: 24px; font-weight: 700; color: var(--text-primary); }
.page-hint { font-size: 14px; color: var(--text-muted); }
.upload-result { margin-top: 24px; padding: 16px 20px; border-radius: 12px; display: flex; align-items: center; gap: 12px; }
.upload-result.success { background: rgba(34,197,94,0.1); border: 1px solid rgba(34,197,94,0.3); }
.upload-result.error { background: rgba(239,68,68,0.1); border: 1px solid rgba(239,68,68,0.3); }
.result-icon { font-size: 24px; }
.result-text { flex: 1; font-size: 14px; }

.result-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 20px; }
.result-actions { display: flex; gap: 12px; }

.question-card { border: 1px solid var(--border-color); border-radius: 12px; padding: 20px; margin-bottom: 16px; }
.question-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.question-number { font-weight: 600; color: var(--text-primary); }
.question-type { font-size: 12px; padding: 2px 10px; border-radius: 20px; font-weight: 500; }
.type-single_choice { background: rgba(59,130,246,0.1); color: #3b82f6; }
.type-multiple_choice { background: rgba(168,85,247,0.1); color: #a855f7; }
.type-true_false { background: rgba(34,197,94,0.1); color: #22c55e; }
.type-short_answer { background: rgba(249,115,22,0.1); color: #f97316; }
.type-calculation { background: rgba(236,72,153,0.1); color: #ec4899; }
.calculation-steps { padding: 8px 12px; background: rgba(236,72,153,0.05); border-radius: 8px; margin-bottom: 8px; font-size: 14px; color: #db2777; }
.calculation-steps strong { display: block; margin-bottom: 8px; }
.step-item { padding: 4px 0; }
.question-text { font-size: 15px; line-height: 1.7; color: var(--text-primary); margin-bottom: 12px; }
.question-image { max-width: 100%; max-height: 300px; border-radius: 8px; margin-top: 8px; }
.question-options { margin-bottom: 12px; }
.option-item { display: flex; align-items: flex-start; gap: 8px; padding: 6px 0; font-size: 14px; color: var(--text-primary); }
.option-label { font-weight: 600; flex-shrink: 0; }
.option-image { max-width: 200px; max-height: 150px; border-radius: 6px; margin-left: 4px; }
.question-answer { padding: 8px 12px; background: rgba(34,197,94,0.05); border-radius: 8px; margin-bottom: 8px; font-size: 14px; color: #16a34a; }
.answer-image { max-width: 100%; max-height: 200px; border-radius: 6px; margin-top: 6px; display: block; }
.question-explanation { padding: 8px 12px; background: rgba(59,130,246,0.05); border-radius: 8px; font-size: 14px; color: #2563eb; line-height: 1.6; }
.explanation-image { max-width: 100%; max-height: 200px; border-radius: 6px; margin-top: 6px; display: block; }

/* 编辑模式样式 */
.type-select { padding: 4px 8px; border-radius: 20px; border: 1px solid var(--border-color); background: var(--card-bg); color: var(--text-primary); font-size: 12px; cursor: pointer; }
.form-group { margin-bottom: 12px; }
.form-label { display: block; font-size: 13px; font-weight: 500; color: var(--text-muted); margin-bottom: 6px; }
.form-input { width: 100%; padding: 8px 12px; border: 1px solid var(--border-color); border-radius: 8px; background: var(--card-bg); color: var(--text-primary); font-size: 14px; font-family: inherit; resize: vertical; }
.form-input:focus { outline: none; border-color: var(--accent); }
.option-edit-item { display: flex; align-items: center; gap: 8px; padding: 6px 0; }
.option-input { flex: 1; padding: 6px 10px; border: 1px solid var(--border-color); border-radius: 6px; background: var(--card-bg); color: var(--text-primary); font-size: 14px; }
.option-input:focus { outline: none; border-color: var(--accent); }

/* 图片编辑样式 */
.image-edit-area { margin-top: 6px; }
.image-edit-item { display: inline-flex; flex-direction: column; align-items: flex-start; gap: 4px; margin-right: 8px; }
.image-edit-actions { display: flex; gap: 4px; }
.img-action-btn { padding: 2px 8px; border: 1px solid var(--border-color); border-radius: 4px; font-size: 12px; cursor: pointer; transition: all 0.2s; background: var(--card-bg); color: var(--text-primary); }
.img-action-btn.add { border-color: var(--accent); color: var(--accent); }
.img-action-btn.add:hover { background: var(--accent); color: #fff; }
.img-action-btn.replace { border-color: #f59e0b; color: #f59e0b; }
.img-action-btn.replace:hover { background: #f59e0b; color: #fff; }
.img-action-btn.delete { border-color: #ef4444; color: #ef4444; }
.img-action-btn.delete:hover { background: #ef4444; color: #fff; }

/* 模态框样式 */
.modal-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.6); display: flex; align-items: center; justify-content: center; z-index: 1000; }
.modal-content { background: var(--card-bg); border-radius: 16px; padding: 32px; width: 90%; max-width: 420px; border: 1px solid var(--border-color); }
.mode-switch { display: flex; gap: 8px; margin-bottom: 20px; background: rgba(127,127,127,0.08); border-radius: 10px; padding: 4px; }
.mode-btn { flex: 1; padding: 8px 0; border: none; border-radius: 8px; background: transparent; color: var(--text-muted); font-size: 14px; cursor: pointer; transition: all 0.2s; }
.mode-btn.active { background: var(--accent); color: #fff; font-weight: 500; }
.no-rubric-tip { padding: 8px 0; font-size: 13px; color: var(--text-muted); }
.toggle { position: relative; display: inline-block; width: 48px; height: 26px; cursor: pointer; }
.toggle input { opacity: 0; width: 0; height: 0; }
.toggle-slider { position: absolute; inset: 0; background: rgba(255,255,255,0.15); border: 1px solid rgba(255,255,255,0.2); border-radius: 26px; transition: 0.3s; }
.toggle-slider::before { content: ''; position: absolute; width: 20px; height: 20px; left: 3px; bottom: 3px; background: #888; border-radius: 50%; transition: 0.3s; }
.toggle input:checked + .toggle-slider { background: linear-gradient(135deg,#22c55e,#16a34a); border-color: transparent; }
.toggle input:checked + .toggle-slider::before { transform: translateX(22px); background: #4ade80; }

/* 试卷列表样式 */
.exam-item { display:flex;justify-content:space-between;align-items:center;padding:10px 12px;border-bottom:1px solid var(--border-color); }
.exam-item:last-child { border-bottom:none; }
.exam-title { font-size:14px;color:var(--text-primary); }
.exam-badge { font-size:12px;padding:2px 8px;border-radius:12px; }
.exam-badge.public { background:rgba(34,197,94,0.1);color:#22c55e; }
.exam-badge.private { background:rgba(59,130,246,0.1);color:#3b82f6; }
.proof-set { min-width: 0; margin-top: 22px; }
.import-options label { font-weight: 600; cursor: pointer; }
.proof-set input[type="checkbox"], .import-options input { width: 17px; height: 17px; vertical-align: middle; accent-color: var(--jade); }
.draft-result { margin-top: 16px; }
.proof-set .question-card { margin-block: 20px 0; overflow-wrap: anywhere; }
.topic-input { margin-bottom: 14px; }
.proof-set .question-header, .proof-set .option-edit-item { flex-wrap: wrap; }
.proof-set .option-input { min-width: 140px; }
@media (max-width: 660px) {
  .proof-set .question-card { padding: 14px; }
  .proof-set .option-edit-item { gap: 6px; }
  .proof-set .option-input { width: 70%; min-width: 0; }
  .modal-content { padding: 18px; }
}
</style>
