package pkqb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pkqb.common.StudyTime;
import pkqb.common.Result;
import pkqb.enums.MasteryLevel;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.mapper.WrongQuestionMapper;
import pkqb.paper.PaperAccess;
import pkqb.pojo.dto.ReviewResultRequest;
import pkqb.pojo.dto.WrongQuestionPageDTO;
import pkqb.pojo.dto.WrongQuestionRequest;
import pkqb.pojo.dto.WrongQuestionStats;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.pojo.entity.WrongQuestionEntity;
import pkqb.practice.PracticeSnapshot;
import pkqb.service.QuestionResourceService;
import pkqb.service.WrongQuestionService;
import pkqb.util.HtmlEscapeUtil;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 错题本服务实现
 * 包含 SM-2 间隔复习算法
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WrongQuestionServiceImpl implements WrongQuestionService {

    private final WrongQuestionMapper wrongQuestionMapper;
    private final QuestionMapper questionMapper;
    private final UserMapper userMapper;
    private final RubricMapper rubricMapper;
    private final QuestionResourceService questionResourceService;
    /** 生成同一版本的题图快照，核对客观题与重试请求。 */
    private final PracticeSnapshot snapshots;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> addWrongQuestion(WrongQuestionRequest request, Long userId) {
        // 与整卷编辑保持先卷后题的加锁顺序，读到的文字、答案和图片必须属于同一版本。
        RubricEntity rubric = rubricMapper.lockActive(request.getRubricId());
        String attempt = request.getAttemptId();
        String digest = attempt == null ? null : snapshots.digest(request);
        if (attempt != null) {
            String previous = wrongQuestionMapper.findReceipt(userId, attempt);
            if (previous != null) {
                return previous.equals(digest) ? Result.success("该次错题已记录")
                        : Result.error(409, "作答标识已用于其他内容，请重新作答");
            }
        }
        if (rubric == null) return Result.error(400, "题目所属试卷不存在");
        if (!PaperAccess.canRead(userMapper.selectById(userId), rubric)) {
            return Result.error(403, "无权将该题目加入错题本");
        }
        if (request.getVersion() != null && !request.getVersion().equals(rubric.getQuestionVersion())) {
            log.info("作答版本冲突 rubricId={} submitted={} current={}",
                    rubric.getId(), request.getVersion(), rubric.getQuestionVersion());
            return Result.error(409, "题目已修改，本次未计入错题，请重新打开试卷核对");
        }
        QuestionEntity question = questionMapper.selectOne(new LambdaQueryWrapper<QuestionEntity>()
                .eq(QuestionEntity::getId, request.getQuestionId()).eq(QuestionEntity::getDeleted, 0)
                .eq(QuestionEntity::getRubricId, rubric.getId()).last("FOR UPDATE"));
        if (question == null) return Result.error(400, "题目不存在或所属试卷不匹配");
        if (question.getAnswer() == null || question.getAnswer().isBlank()) {
            return Result.error(400, "暂无标准答案，无法自动记录错题");
        }
        List<QuestionResourceEntity> images = questionResourceService.getByQuestionId(question.getId());
        if (request.getVersion() != null) {
            String rejection = snapshots.rejection(question, images, request.getUserAnswer());
            if (rejection != null) return Result.error(400, rejection);
        }
        if (attempt != null) {
            try {
                wrongQuestionMapper.insertReceipt(userId, attempt, digest);
            } catch (org.springframework.dao.DuplicateKeyException conflict) {
                return Result.error(409, "该作答标识已被使用，请核对作答结果");
            }
        }
        // 检查是否已存在该错题
        return recordSnapshot(userId, question, images, rubric.getQuestionVersion(), request.getUserAnswer());
    }

    /** 新旧练习入口共用同一个排期写入点，冻结题不会读取原卷的后续修改。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> recordSnapshot(Long userId, QuestionEntity question, List<QuestionResourceEntity> images,
                                         Long version, String answer) {
        LambdaQueryWrapper<WrongQuestionEntity> existWrapper = new LambdaQueryWrapper<>();
        existWrapper.eq(WrongQuestionEntity::getUserId, userId)
                    .eq(WrongQuestionEntity::getQuestionId, question.getId())
                    .last("LIMIT 1 FOR UPDATE");
        List<WrongQuestionEntity> existingList = wrongQuestionMapper.selectList(existWrapper);
        WrongQuestionEntity existing = existingList.isEmpty() ? null : existingList.get(0);

        if (existing != null) {
            // 已存在，增加错误次数，重置复习参数
            existing.setUserAnswer(HtmlEscapeUtil.escapeBasic(answer));
            copyQuestion(existing, question, images, version);
            schedule(existing, false, StudyTime.today());
            existing.setUpdateTime(StudyTime.now());
            // 明确写入可空字段，题型变更或删除解析时也能清掉上一版遗留内容。
            wrongQuestionMapper.update(null, new LambdaUpdateWrapper<WrongQuestionEntity>()
                    .eq(WrongQuestionEntity::getId, existing.getId())
                    .set(WrongQuestionEntity::getQuestionText, existing.getQuestionText())
                    .set(WrongQuestionEntity::getQuestionType, existing.getQuestionType())
                    .set(WrongQuestionEntity::getOptionsJson, existing.getOptionsJson())
                    .set(WrongQuestionEntity::getAnswer, existing.getAnswer())
                    .set(WrongQuestionEntity::getExplanation, existing.getExplanation())
                    .set(WrongQuestionEntity::getCalculationStepsJson, existing.getCalculationStepsJson())
                    .set(WrongQuestionEntity::getUserAnswer, existing.getUserAnswer())
                    .set(WrongQuestionEntity::getResourceSnapshotJson, existing.getResourceSnapshotJson())
                    .set(WrongQuestionEntity::getSourceVersion, existing.getSourceVersion())
                    .set(WrongQuestionEntity::getWrongCount, existing.getWrongCount())
                    .set(WrongQuestionEntity::getConsecutiveCorrect, existing.getConsecutiveCorrect())
                    .set(WrongQuestionEntity::getEaseFactor, existing.getEaseFactor())
                    .set(WrongQuestionEntity::getIntervalDays, existing.getIntervalDays())
                    .set(WrongQuestionEntity::getNextReviewDate, existing.getNextReviewDate())
                    .set(WrongQuestionEntity::getMasteryLevel, existing.getMasteryLevel())
                    .set(WrongQuestionEntity::getUpdateTime, existing.getUpdateTime()));
            log.info("[添加错题] 更新已有错题, userId={}, questionId={}, wrongCount={}",
                    userId, question.getId(), existing.getWrongCount());
            return Result.success("错题记录已更新");
        }

        // 创建新错题记录
        WrongQuestionEntity entity = new WrongQuestionEntity();
        entity.setUserId(userId);
        entity.setQuestionId(question.getId());
        entity.setRubricId(question.getRubricId());
        copyQuestion(entity, question, images, version);
        entity.setUserAnswer(HtmlEscapeUtil.escapeBasic(answer));
        entity.setWrongCount(1);
        entity.setCorrectCount(0);
        entity.setConsecutiveCorrect(0);
        entity.setEaseFactor(2.5);  // SM-2 默认易度因子
        entity.setIntervalDays(1);  // 初始间隔1天
        entity.setNextReviewDate(StudyTime.today().plusDays(1));  // 明天复习
        entity.setMasteryLevel(MasteryLevel.NEW.code());
        entity.setCreateTime(StudyTime.now());
        entity.setUpdateTime(StudyTime.now());

        wrongQuestionMapper.insert(entity);
        log.info("[添加错题] 新增错题, userId={}, questionId={}", userId, question.getId());
        return Result.success("已添加到错题本");
    }

    /** 再次答错时按原题主键刷新题目快照，并保留已有复习记录。 */
    private void copyQuestion(WrongQuestionEntity target, QuestionEntity source,
                              List<QuestionResourceEntity> images, Long version) {
        target.setSourceVersion(version);
        target.setResourceSnapshotJson(snapshots.encode(images));
        target.setQuestionText(source.getQuestionText());
        target.setQuestionType(source.getQuestionType());
        target.setOptionsJson(source.getOptionsJson());
        target.setAnswer(source.getAnswer());
        target.setExplanation(source.getExplanation());
        target.setCalculationStepsJson(source.getCalculationStepsJson());
    }

    /**
     * 计算下一次复习日。连续答对 5 次达到完全掌握，答错仅清零连续次数。
     * @param item 待更新的错题记录
     * @param correct 是否答对
     * @param today 服务器本地复习日期
     */
    static void schedule(WrongQuestionEntity item, boolean correct, LocalDate today) {
        int streak = Objects.requireNonNullElse(item.getConsecutiveCorrect(), 0);
        double ease = Objects.requireNonNullElse(item.getEaseFactor(), 2.5);
        int interval = 1;
        if (correct) {
            streak++;
            item.setCorrectCount(item.getCorrectCount() + 1);
            ease = Math.min(2.5, ease + 0.1);
            if (streak == 2) {
                interval = 3;
            } else if (streak > 2) {
                interval = Math.min(30, (int) Math.ceil(Math.max(1, item.getIntervalDays()) * ease));
            }
        } else {
            streak = 0;
            item.setWrongCount(item.getWrongCount() + 1);
            ease = Math.max(1.3, ease - 0.2);
        }
        item.setConsecutiveCorrect(streak);
        item.setEaseFactor(ease);
        item.setMasteryLevel(MasteryLevel.fromStreak(streak).code());
        item.setIntervalDays(interval);
        item.setNextReviewDate(today.plusDays(interval));
    }

    @Override
    public Result<WrongQuestionPageDTO> getWrongQuestions(Long userId, Integer page, Integer pageSize,
                                                          Filter filter, Long rubricId) {
        try {
            // 分页参数钳制：page 下限1；pageSize 范围1-100，默认20
            long currentPage = (page == null || page < 1) ? 1 : page;
            long size = (pageSize == null || pageSize < 1) ? 20 : Math.min(pageSize, 100);

            Page<WrongQuestionEntity> pageParam = new Page<>(currentPage, size);
            LambdaQueryWrapper<WrongQuestionEntity> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(WrongQuestionEntity::getUserId, userId)
                   .eq(rubricId != null, WrongQuestionEntity::getRubricId, rubricId)
                   .ge(filter == Filter.REPEATED, WrongQuestionEntity::getWrongCount, 2)
                   .exists(filter == Filter.PAUSED, "SELECT 1 FROM review_note n WHERE n.wrong_id=wrong_question.id AND n.paused=1")
                   .orderByDesc(WrongQuestionEntity::getCreateTime, WrongQuestionEntity::getId);
            Page<WrongQuestionEntity> result = wrongQuestionMapper.selectPage(pageParam, wrapper);

            // 只对当前页数据补齐视图信息
            List<WrongQuestionEntity> records = result.getRecords();
            enrichWrongQuestions(records);

            WrongQuestionPageDTO dto = new WrongQuestionPageDTO();
            dto.setList(records);
            dto.setTotal(result.getTotal());
            dto.setPage(result.getCurrent());
            dto.setPageSize(result.getSize());
            return Result.success(dto);
        } catch (Exception e) {
            log.error("[获取错题] 获取失败", e);
            return Result.error("获取错题列表失败");
        }
    }

    @Override
    public Result<List<WrongQuestionEntity>> getTodayReviewQuestions(Long userId) {
        try {
            LocalDate today = StudyTime.today();
            LambdaQueryWrapper<WrongQuestionEntity> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(WrongQuestionEntity::getUserId, userId)
                   .notExists("SELECT 1 FROM review_note n WHERE n.wrong_id=wrong_question.id AND n.paused=1")
                    .le(WrongQuestionEntity::getNextReviewDate, today)  // 复习日期 <= 今天
                   .lt(WrongQuestionEntity::getMasteryLevel, MasteryLevel.MASTERED.code())       // 未完全掌握
                   .orderByAsc(WrongQuestionEntity::getNextReviewDate);
            List<WrongQuestionEntity> list = wrongQuestionMapper.selectList(wrapper);

            enrichWrongQuestions(list);

            return Result.success(list);
        } catch (Exception e) {
            log.error("[获取今日复习] 获取失败", e);
            return Result.error("获取复习题目失败");
        }
    }

    /**
     * 统一补齐错题视图数据：反转义历史HTML实体、批量填充试卷标题与题目资源
     * 错题列表与今日复习两个接口原本各自重复同一段填充逻辑，抽出后避免后续改动漏改
     *
     * @param list 待补齐的错题列表
     */
    private void enrichWrongQuestions(List<WrongQuestionEntity> list) {
        if (list == null || list.isEmpty()) {
            return;
        }

        // 批量获取试卷标题
        List<Long> rubricIds = list.stream()
                .map(WrongQuestionEntity::getRubricId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, String> rubricTitleMap = Map.of();
        if (!rubricIds.isEmpty()) {
            List<RubricEntity> rubrics = rubricMapper.selectBatchIds(rubricIds);
            rubricTitleMap = rubrics.stream()
                    .collect(Collectors.toMap(RubricEntity::getId, RubricEntity::getTitle, (a, b) -> a));
        }

        for (WrongQuestionEntity wq : list) {
            // 历史数据入库时被HTML转义（数学符号变成&deg;等实体），反转义恢复后再返回前端
            wq.setQuestionText(HtmlEscapeUtil.unescape(wq.getQuestionText()));
            wq.setAnswer(HtmlEscapeUtil.unescape(wq.getAnswer()));
            wq.setExplanation(HtmlEscapeUtil.unescape(wq.getExplanation()));
            wq.setUserAnswer(HtmlEscapeUtil.unescape(wq.getUserAnswer()));
            if (wq.getRubricId() != null) {
                wq.setRubricTitle(rubricTitleMap.get(wq.getRubricId()));
            }
            wq.setResources(snapshots.decode(wq.getResourceSnapshotJson()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> submitReviewResult(ReviewResultRequest request, Long userId) {
        WrongQuestionEntity wq = wrongQuestionMapper.lockForReview(request.getWrongQuestionId(), userId);
        if (wq == null) {
            throw new IllegalArgumentException("错题记录不存在或无权操作");
        }
        LocalDate today = StudyTime.today();
        if (wrongQuestionMapper.isPaused(wq.getId()) > 0 || wq.getNextReviewDate() == null || wq.getNextReviewDate().isAfter(today)
                || Objects.equals(wq.getMasteryLevel(), MasteryLevel.MASTERED.code())
                || request.getNextReviewDate() != null && !request.getNextReviewDate().equals(wq.getNextReviewDate())) {
            return Result.error(409, "该次复习已经提交或计划已变更，请刷新复习列表");
        }
        boolean correct = request.getCorrect();
        if (request.getAnswer() != null) {
            if (request.getAnswer().isBlank() || request.getNextReviewDate() == null) {
                return Result.error(400, "请填写答案并提交本次复习日期");
            }
            var grade = snapshots.review(wq, request.getAnswer());
            if (grade.verdict() != pkqb.practice.Grading.Verdict.PENDING
                    && correct != (grade.verdict() == pkqb.practice.Grading.Verdict.CORRECT)) {
                return Result.error(409, "判分依据已变更，请重新核对");
            }
            wrongQuestionMapper.logReview(wq.getId(), wq.getNextReviewDate(), request.getAnswer(),
                    grade.verdict().name(), correct);
        }
        wq.setLastReviewTime(StudyTime.now());
        schedule(wq, correct, today);

        wq.setUpdateTime(StudyTime.now());
        wrongQuestionMapper.updateById(wq);

        log.info("[复习结果] userId={}, wrongQuestionId={}, correct={}, nextReview={}, mastery={}",
                userId, request.getWrongQuestionId(), correct, wq.getNextReviewDate(), wq.getMasteryLevel());
        return Result.success(correct ? "答对了！继续保持" : "答错了，已重新安排复习");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> deleteWrongQuestion(Long wrongQuestionId, Long userId) {
        WrongQuestionEntity wq = wrongQuestionMapper.lockForReview(wrongQuestionId, userId);
        if (wq == null) {
            throw new IllegalArgumentException("错题记录不存在");
        }
        if (!wq.getUserId().equals(userId)) {
            throw new IllegalArgumentException("无权删除");
        }
        wrongQuestionMapper.clearReviews(wrongQuestionId);
        wrongQuestionMapper.clearNote(wrongQuestionId);
        wrongQuestionMapper.deleteById(wrongQuestionId);
        log.info("[删除错题] userId={}, wrongQuestionId={}", userId, wrongQuestionId);
        return Result.success("删除成功");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> batchDeleteWrongQuestions(List<Long> ids, Long userId) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("请选择要删除的错题");
        }
        LambdaQueryWrapper<WrongQuestionEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(WrongQuestionEntity::getUserId, userId)
               .in(WrongQuestionEntity::getId, ids);
        if (ids.size() > 500) throw new IllegalArgumentException("每次最多删除 500 道错题");
        var locked = wrongQuestionMapper.selectList(new LambdaQueryWrapper<WrongQuestionEntity>()
                .select(WrongQuestionEntity::getId).eq(WrongQuestionEntity::getUserId, userId)
                .in(WrongQuestionEntity::getId, ids).orderByAsc(WrongQuestionEntity::getId).last("FOR UPDATE"));
        if (locked.isEmpty()) return Result.success("成功删除0条错题");
        List<Long> owned = locked.stream().map(WrongQuestionEntity::getId).toList();
        wrongQuestionMapper.clearReviewBatch(owned);
        wrongQuestionMapper.clearNoteBatch(owned);
        int deleted = wrongQuestionMapper.delete(wrapper);
        log.info("[批量删除错题] userId={}, count={}", userId, deleted);
        return Result.success("成功删除" + deleted + "条错题");
    }

    @Override
    public Result<WrongQuestionStats> getWrongQuestionStats(Long userId) {
        try {
            LambdaQueryWrapper<WrongQuestionEntity> allWrapper = new LambdaQueryWrapper<>();
            allWrapper.eq(WrongQuestionEntity::getUserId, userId);
            long totalCount = wrongQuestionMapper.selectCount(allWrapper);

            LocalDate today = StudyTime.today();
            LambdaQueryWrapper<WrongQuestionEntity> todayWrapper = new LambdaQueryWrapper<>();
            todayWrapper.eq(WrongQuestionEntity::getUserId, userId)
                        .notExists("SELECT 1 FROM review_note n WHERE n.wrong_id=wrong_question.id AND n.paused=1")
                    .le(WrongQuestionEntity::getNextReviewDate, today)
                        .lt(WrongQuestionEntity::getMasteryLevel, MasteryLevel.MASTERED.code());
            long todayReviewCount = wrongQuestionMapper.selectCount(todayWrapper);

            LambdaQueryWrapper<WrongQuestionEntity> masteredWrapper = new LambdaQueryWrapper<>();
            masteredWrapper.eq(WrongQuestionEntity::getUserId, userId)
                           .eq(WrongQuestionEntity::getMasteryLevel, MasteryLevel.MASTERED.code());
            long masteredCount = wrongQuestionMapper.selectCount(masteredWrapper);

            return Result.success(new WrongQuestionStats(totalCount, todayReviewCount, masteredCount,
                    totalCount - masteredCount));
        } catch (Exception e) {
            log.error("[错题统计] 获取失败", e);
            return Result.error("获取统计信息失败");
        }
    }
}
