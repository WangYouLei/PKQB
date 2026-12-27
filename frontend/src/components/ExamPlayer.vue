<template>
  <div v-if="showRubricDetail" class="exam-overlay">
    <div class="exam-container">
      <!-- 顶部导航 -->
      <div class="exam-header">
        <button class="back-btn" :disabled="saveAllLoading" @click="showRubricDetail = false">&#8592; 返回</button>
        <h2 class="exam-title">{{ currentRubric?.title }}</h2>
        <div class="mode-switch">
          <button v-if="currentRubric" class="mode-btn" :disabled="saveAllLoading"
            @click="$router.push('/practice/' + currentRubric.id)">进入练习</button>
          <button
            class="mode-btn"
            :class="{ active: examMode === 'review' }"
            :disabled="saveAllLoading"
            @click="examMode = 'review'"
          >
            背题模式
          </button>
          <button
            v-if="canEdit"
            class="mode-btn edit-mode-btn"
            :class="{ active: examMode === 'edit' }"
            :disabled="saveAllLoading"
            @click="examMode = 'edit'"
          >
            修改题目
          </button>
        </div>
      </div>

      <!-- 加载状态 -->
      <div v-if="questionsLoading" class="loading-center"><div class="spinner"></div></div>

      <!-- 空题目 -->
      <div v-else-if="questions.length === 0" class="empty-state">
        <div class="empty-state-icon">&#128220;</div>
        <div class="empty-state-text">该试卷暂无题目</div>
        <div class="empty-state-hint">请先为试卷添加题目</div>
      </div>

      <!-- 背题模式 -->
      <div v-else-if="examMode === 'review'" class="review-mode">
        <div class="questions-list">
          <div v-for="(q, idx) in questions" :key="q.id" class="question-item">
            <div class="question-header">
              <span class="question-num">第 {{ idx + 1 }} 题</span>
              <span class="question-type">{{ getTypeLabel(q.questionType) }}</span>
            </div>
            <div class="question-text"><QuestionMath :text="q.questionText" /></div>
            <template v-if="q.resources?.length">
              <img v-for="img in getQuestionImages(q.resources)" :key="img.url" :src="img.url" class="question-image" />
            </template>
            <div v-if="hasOptions(q)" class="question-options">
              <div v-for="(opt, oi) in getOptions(q)" :key="oi" class="option">
                {{ String.fromCharCode(65 + oi) }}. <QuestionMath :text="optionDisplayText(opt, oi)" />
                <img v-if="getOptionImage(q.resources, String.fromCharCode(65 + oi))" :src="getOptionImage(q.resources, String.fromCharCode(65 + oi))!" class="option-image" />
              </div>
            </div>
            <div class="question-answer">答案: <QuestionMath :text="formatAnswer(q)" /></div>
            <div v-if="q.explanation" class="question-explanation">解析: <QuestionMath :text="q.explanation" /></div>
            <SolutionImages :resources="q.resources" />
            <div v-if="q.calculationStepsJson" class="question-steps">
              <div>计算步骤:</div>
              <div v-for="(step, si) in getSteps(q)" :key="si">{{ si + 1 }}. <QuestionMath :text="step" /></div>
            </div>
          </div>
        </div>
      </div>

      <!-- 修改题目模式 -->
      <div v-else-if="canEdit && examMode === 'edit'" class="edit-mode" :inert="saveAllLoading || undefined">
        <div class="questions-list">
          <div v-for="(q, idx) in questions" :key="q.id" class="question-item editable">
            <div class="question-header">
              <span class="question-num">第 {{ idx + 1 }} 题</span>
              <select v-model="q.questionType" @change="invalidateSolution(q)" class="form-select type-select">
                <option v-for="(label, code) in questionTypes" :key="code" :value="code">{{ label }}</option>
              </select>
            </div>
            <div class="edit-field">
              <label>题目内容：</label>
              <textarea v-model="q.questionText" @input="invalidateSolution(q)" class="edit-textarea" rows="3"></textarea>
            </div>
            <template v-if="q.resources?.length">
              <img v-for="img in getQuestionImages(q.resources)" :key="img.url" :src="img.url" class="question-image" />
            </template>
            <div v-if="needsOptions(q.questionType)" class="edit-field">
              <label>选项：</label>
              <div v-for="(_, oi) in getOptionsForEdit(q)" :key="oi" class="option-edit-row">
                <span class="option-label">{{ String.fromCharCode(65 + oi) }}.</span>
                <input :value="getOptionsForEdit(q)[oi]" @input="updateOption(q, oi, ($event.target as HTMLInputElement).value)" class="edit-input" :disabled="q.questionType === 'true_false'" />
                <img v-if="getOptionImage(q.resources, String.fromCharCode(65 + oi))" :src="getOptionImage(q.resources, String.fromCharCode(65 + oi))!" class="option-image" alt="选项配图" />
                <button
                  v-if="q.questionType !== 'true_false' && getOptionsForEdit(q).length > 2"
                  class="option-action-btn delete"
                  @click="removeOption(q, oi)"
                  title="删除选项"
                >×</button>
              </div>
              <button
                v-if="q.questionType !== 'true_false' && getOptionsForEdit(q).length < 26"
                class="add-option-btn"
                @click="addOption(q)"
              >+ 添加选项</button>
            </div>
            <div class="edit-field">
              <label>答案：</label>
              <select v-if="q.questionType === 'true_false'" :value="formatAnswer(q)" @change="q.answer = ($event.target as HTMLSelectElement).value" class="edit-input">
                <option value="">请选择答案</option>
                <option value="正确">正确</option>
                <option value="错误">错误</option>
              </select>
              <input v-else v-model="q.answer" class="edit-input" />
            </div>
            <div v-if="aiResults[questionKey(q)]?.answer" class="ai-result-box">
              <label>AI生成答案：</label>
              <textarea v-model="aiResults[questionKey(q)].answer" class="edit-textarea ai-textarea" rows="2"></textarea>
              <div class="ai-btn-row">
                <button class="btn-use" @click="useAiAnswer(idx)">使用此答案</button>
                <button class="btn-delete" @click="clearAiAnswer(idx)">删除</button>
              </div>
            </div>
            <div class="edit-field">
              <label>解析：</label>
              <textarea v-model="q.explanation" class="edit-textarea" rows="2"></textarea>
              <SolutionImages :resources="q.resources" />
            </div>
            <div v-if="aiResults[questionKey(q)]?.explanation" class="ai-result-box">
              <label>AI生成解析：</label>
              <textarea v-model="aiResults[questionKey(q)].explanation" class="edit-textarea ai-textarea" rows="3"></textarea>
              <div class="ai-btn-row">
                <button class="btn-use" @click="useAiExplanation(idx)">使用此解析</button>
                <button class="btn-delete" @click="clearAiExplanation(idx)">删除</button>
              </div>
            </div>
            <div v-if="q.questionType === 'calculation'" class="edit-field">
              <label>计算步骤：</label>
              <textarea :value="getSteps(q).join('\n')" @input="updateSteps(q, ($event.target as HTMLTextAreaElement).value)" class="edit-textarea" rows="3" placeholder="每行一个步骤"></textarea>
            </div>
            <div v-if="aiResults[questionKey(q)]?.steps" class="ai-result-box">
              <label>AI生成步骤：</label>
              <textarea v-model="aiResults[questionKey(q)].steps" class="edit-textarea ai-textarea" rows="4"></textarea>
              <div class="ai-btn-row">
                <button class="btn-use" @click="useAiSteps(idx)">使用此步骤</button>
                <button class="btn-delete" @click="clearAiSteps(idx)">删除</button>
              </div>
            </div>

            <!-- AI解答按钮 -->
            <div class="ai-actions">
              <button class="ai-btn primary" @click="generateAiAll(idx)" :disabled="aiLoading[questionKey(q)]">
                {{ aiLoading[questionKey(q)] ? 'AI解答中...' : 'AI解答' }}
              </button>
              <button class="ai-btn success" @click="addQuestionAfter(idx)">此后添加题目</button>
              <button class="ai-btn danger" @click="deleteQuestion(idx)">删除题目</button>
            </div>
          </div>
        </div>

        <!-- 底部统一保存按钮 -->
        <div class="save-all-actions">
          <button class="btn btn-primary btn-lg" @click="saveAllQuestions" :disabled="saveAllLoading">
            <span v-if="saveAllLoading" class="spinner"></span>
            <span v-else>保存所有修改</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import QuestionMath from './QuestionMath.vue'
import SolutionImages from './SolutionImages.vue'
import type { useExamPlayer } from '@/composables/useExamPlayer'
import { questionTypes } from '@/utils/questionTypes'
import { optionDisplayText } from '@/utils/questionMath'
import { getQuestionImages, getOptionImage } from '@/composables/useQuestionResources'

const props = defineProps<{ player: ReturnType<typeof useExamPlayer>; canEdit: boolean }>()
const {
  showRubricDetail, currentRubric, questions, questionsLoading, examMode,
  aiLoading, aiResults, saveAllLoading,
  hasOptions, needsOptions, getOptions, getOptionsForEdit,
  invalidateSolution, updateOption, getSteps, updateSteps, addOption, removeOption, formatAnswer,
  getTypeLabel, generateAiAll, useAiAnswer, useAiExplanation, useAiSteps, clearAiAnswer,
  clearAiExplanation, clearAiSteps, addQuestionAfter, deleteQuestion, saveAllQuestions,
  questionKey
} = props.player
</script>

<style scoped>
.loading-center { display: flex; justify-content: center; padding: 80px 0; }
.exam-overlay { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: var(--bg-primary); z-index: 1000; overflow-y: auto; }
.exam-container { max-width: 800px; margin: 0 auto; padding: 32px; }
.exam-header { display: flex; align-items: center; gap: 16px; margin-bottom: 28px; padding-bottom: 20px; border-bottom: 1px solid var(--border-glass); }
.back-btn { padding: 10px 20px; border: 1px solid var(--border-glass); border-radius: 12px; background: var(--bg-glass); cursor: pointer; color: var(--text-secondary); transition: all 0.3s ease; font-size: 14px; }
.back-btn:hover { background: var(--accent-light); border-color: var(--accent-border); color: var(--accent); }
.exam-title { flex: 1; font-size: 22px; font-weight: 600; text-align: center; }
.mode-switch { display: flex; gap: 8px; }
.mode-btn { padding: 10px 20px; border: 1px solid var(--border-glass); border-radius: 12px; background: var(--bg-glass); cursor: pointer; font-size: 14px; transition: all 0.3s ease; color: var(--text-secondary); }
.mode-btn:hover { color: var(--text-primary); border-color: var(--accent-border); }
.mode-btn.active { background: var(--accent-gradient); color: #fff; border-color: transparent; box-shadow: 0 4px 16px rgba(99,102,241,0.3); }

.question-header { display: flex; justify-content: space-between; margin-bottom: 20px; }
.question-num { font-weight: 600; font-size: 17px; }
.question-type { font-size: 12px; padding: 6px 14px; background: var(--accent-light); color: var(--accent); border-radius: 20px; border: 1px solid var(--accent-border); }
.question-text { font-size: 18px; line-height: 1.8; margin-bottom: 24px; }
.question-image { max-width: 100%; max-height: 300px; border-radius: 8px; margin-top: 8px; }

.question-options { display: flex; flex-direction: column; gap: 12px; margin-bottom: 24px; }
.option-image { max-width: 200px; max-height: 150px; border-radius: 6px; margin-left: 4px; }
.review-mode .questions-list { display: flex; flex-direction: column; gap: 24px; }
.review-mode .question-item { padding: 24px; border: 1px solid var(--border-glass); border-radius: 16px; background: var(--card-bg); }
.review-mode .question-header { margin-bottom: 16px; }
.review-mode .question-text { margin-bottom: 20px; }
.review-mode .question-options { margin-bottom: 16px; }
.review-mode .option { padding: 8px 0; }
.review-mode .question-answer { padding: 12px 16px; background: var(--success-light); border-radius: 10px; margin-bottom: 10px; color: var(--success); border: 1px solid rgba(16,185,129,0.2); }
.review-mode .question-explanation { padding: 12px 16px; background: rgba(59,130,246,0.08); border-radius: 10px; color: #3b82f6; margin-bottom: 10px; border: 1px solid rgba(59,130,246,0.15); }
.review-mode .question-steps { padding: 12px 16px; background: rgba(236,72,153,0.08); border-radius: 10px; color: var(--secondary); border: 1px solid rgba(236,72,153,0.15); }

/* 修改题目模式 */
.edit-mode-btn { background: linear-gradient(135deg, #f59e0b 0%, #d97706 100%) !important; border-color: transparent !important; }
.edit-mode-btn.active { box-shadow: 0 4px 16px rgba(245,158,11,0.4) !important; }

.edit-mode .questions-list { display: flex; flex-direction: column; gap: 24px; }
.edit-mode .question-item.editable { padding: 24px; border: 1px solid var(--border-glass); border-radius: 16px; background: var(--card-bg); }
.edit-mode .question-header { margin-bottom: 16px; }
.edit-mode .question-text { margin-bottom: 20px; }
.edit-mode .question-options { margin-bottom: 16px; }
.edit-mode .option { padding: 8px 0; }
.edit-mode .question-answer { padding: 12px 16px; background: var(--success-light); border-radius: 10px; margin-bottom: 10px; color: var(--success); border: 1px solid rgba(16,185,129,0.2); }
.edit-mode .question-explanation { padding: 12px 16px; background: rgba(59,130,246,0.08); border-radius: 10px; color: #3b82f6; margin-bottom: 10px; border: 1px solid rgba(59,130,246,0.15); }
.edit-mode .question-steps { padding: 12px 16px; background: rgba(236,72,153,0.08); border-radius: 10px; color: var(--secondary); border: 1px solid rgba(236,72,153,0.15); margin-bottom: 16px; }

.ai-actions { display: flex; gap: 12px; flex-wrap: wrap; margin-top: 16px; padding-top: 16px; border-top: 1px dashed var(--border-glass); }
.ai-btn { padding: 10px 20px; border: 1px solid var(--accent-border); border-radius: 10px; background: var(--accent-light); color: var(--accent); cursor: pointer; transition: all 0.3s ease; font-size: 13px; font-weight: 500; }
.ai-btn:hover:not(:disabled) { background: var(--accent-gradient); color: #fff; border-color: transparent; transform: translateY(-2px); box-shadow: 0 4px 12px rgba(99,102,241,0.3); }
.ai-btn:disabled { opacity: 0.5; cursor: not-allowed; transform: none; }
.ai-btn.primary { background: var(--accent-gradient); color: #fff; border-color: transparent; }
.ai-btn.success { background: linear-gradient(135deg, #10b981 0%, #059669 100%); color: #fff; border-color: transparent; }
.ai-btn.danger { background: linear-gradient(135deg, #ef4444 0%, #dc2626 100%); color: #fff; border-color: transparent; }

.save-all-actions { display: flex; justify-content: center; padding: 24px 0; margin-top: 16px; border-top: 1px solid var(--border-glass); }
.btn-lg { padding: 14px 40px; font-size: 16px; font-weight: 600; }

.type-select { padding: 6px 12px; border: 1px solid var(--border-glass); border-radius: 8px; background: var(--card-bg); color: var(--text-primary); font-size: 12px; cursor: pointer; }
.type-select option { background: var(--card-bg); color: var(--text-primary); }
.edit-field { margin-bottom: 16px; }
.edit-field label { display: block; font-size: 13px; color: var(--text-muted); margin-bottom: 6px; font-weight: 500; }
.edit-textarea { width: 100%; padding: 12px; border: 1px solid var(--border-glass); border-radius: 10px; background: var(--bg-glass); color: var(--text-primary); font-size: 14px; font-family: inherit; resize: vertical; line-height: 1.6; }
.edit-textarea:focus { outline: none; border-color: var(--accent); box-shadow: 0 0 0 3px rgba(99,102,241,0.1); }
.edit-input { width: 100%; padding: 10px 12px; border: 1px solid var(--border-glass); border-radius: 10px; background: var(--bg-glass); color: var(--text-primary); font-size: 14px; }
.edit-input:focus { outline: none; border-color: var(--accent); box-shadow: 0 0 0 3px rgba(99,102,241,0.1); }
.option-edit-row { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.option-edit-row .option-label { font-weight: 600; color: var(--text-secondary); min-width: 24px; }
.option-edit-row input:disabled { background: var(--bg-glass); color: var(--text-muted); cursor: not-allowed; }
.option-action-btn { width: 28px; height: 28px; border: none; border-radius: 6px; cursor: pointer; display: flex; align-items: center; justify-content: center; font-size: 16px; transition: all 0.2s; }
.option-action-btn.delete { background: rgba(239,68,68,0.1); color: #ef4444; }
.option-action-btn.delete:hover { background: rgba(239,68,68,0.2); }
.add-option-btn { margin-top: 8px; padding: 8px 16px; border: 1px dashed var(--border-glass); border-radius: 8px; background: transparent; color: var(--accent); font-size: 13px; cursor: pointer; transition: all 0.2s; }
.add-option-btn:hover { background: var(--accent-light); border-color: var(--accent); }

.ai-result-box { margin-bottom: 16px; padding: 12px; border: 1px dashed var(--accent-border); border-radius: 10px; background: rgba(99,102,241,0.05); }
.ai-result-box label { display: block; font-size: 13px; color: var(--accent); margin-bottom: 6px; font-weight: 600; }
.ai-textarea { border-color: var(--accent-border) !important; background: rgba(255,255,255,0.5) !important; }
.ai-btn-row { display: flex; gap: 8px; margin-top: 8px; }
.btn-use { padding: 6px 16px; border: none; border-radius: 8px; background: var(--accent-gradient); color: #fff; font-size: 12px; cursor: pointer; transition: all 0.3s ease; }
.btn-use:hover { transform: translateY(-1px); box-shadow: 0 4px 12px rgba(99,102,241,0.3); }
.btn-delete { padding: 6px 16px; border: 1px solid #ef4444; border-radius: 8px; background: transparent; color: #ef4444; font-size: 12px; cursor: pointer; transition: all 0.3s ease; }
.btn-delete:hover { background: #ef4444; color: #fff; }
@media (max-width: 640px) {
  .exam-container { padding: 16px; }
  .exam-header { flex-wrap: wrap; }
  .exam-title { font-size: 18px; overflow-wrap: anywhere; }
  .mode-switch { width: 100%; flex-wrap: wrap; }
}
@media (max-width: 660px) {
  .exam-header { flex-wrap: wrap; }
  .exam-container { padding: 18px 14px; }
  .mode-switch { flex-wrap: wrap; }
  .mode-btn { padding: 8px 10px; }
  .exam-title { font-size: 17px; overflow-wrap: anywhere; min-width: 80px; }
  .review-mode .question-item, .edit-mode .question-item.editable { padding: 16px; }
}
</style>
