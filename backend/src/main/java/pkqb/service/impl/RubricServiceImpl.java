package pkqb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;
import pkqb.common.Result;
import pkqb.documents.FileLifecycle;
import pkqb.documents.PaperExportService;
import pkqb.mapper.ClassMapper;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.paper.PaperAccess;
import pkqb.paper.PaperImageWriter;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.RubricGenerateRequest;
import pkqb.pojo.dto.RubricGenerateResponse;
import pkqb.pojo.dto.RubricRequest;
import pkqb.pojo.dto.RubricSnapshot;
import pkqb.pojo.dto.RubricUpdateRequest;
import pkqb.pojo.entity.ClassEntity;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.service.QuestionResourceService;
import pkqb.service.RubricService;
import pkqb.util.HtmlEscapeUtil;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class RubricServiceImpl implements RubricService {

    private final RubricMapper rubricMapper;
    private final QuestionMapper questionMapper;
    private final UserMapper userMapper;
    private final ClassMapper classMapper;
    /** 负责转存题图和提交试卷的短事务。 */
    private final PaperImageWriter imageWriter;
    private final ObjectMapper objectMapper;
    private final QuestionResourceService questionResourceService;
    /** 独立编排 HTML 导出与条件发布。 */
    private final PaperExportService exports;
    /** 删除试卷时同步撤回在线导出件。 */
    private final FileLifecycle lifecycle;

    /**
     * 规范化资源类型：将旧的非标准 type（如 "image"/"img"）统一为前端期望的类型
     */
    private void normalizeResourceType(QuestionResourceEntity res) {
        if (res.getType() == null) return;
        String type = res.getType().toLowerCase();
        switch (type) {
            case "question_image": res.setType("question_image"); break;
            case "option_image": res.setType("option_image"); break;
            case "answer_image": res.setType("answer_image"); break;
            case "explanation_image": res.setType("explanation_image"); break;
            case "image":
            case "img":
                // 未分类图片，根据 label 推断类型
                if (res.getLabel() != null && res.getLabel().matches("^[A-Da-d]$")) {
                    res.setType("option_image");
                    res.setLabel(res.getLabel().toUpperCase());
                } else {
                    res.setType("question_image");
                }
                break;
            default: res.setType("question_image"); break;
        }
    }

    @Override
    public Result<String> addRubric(RubricRequest rubricRequest) {
        if (rubricRequest.getRubrics() != null && rubricRequest.getRubrics().size() > MAX_NEW_QUESTIONS) {
            return Result.error(400, "每次最多新增100道题目");
        }
        // 事务外先完成OSS临时图片转存持久前缀（网络IO），事务内只做DB写入，避免长事务占死数据库连接
        Long userId = rubricRequest.getCreateId();
        if (userId == null) return Result.error(403, "账号不可用");
        return imageWriter.saveParsed(userId, rubricRequest.getRubrics(), () -> {
            UserEntity author = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                    .eq(UserEntity::getId, userId).last("FOR UPDATE"));
            if (author == null) return Result.error(403, "账号不可用");
            RubricEntity rubricEntity = new RubricEntity();
            rubricEntity.setTitle(HtmlUtils.htmlEscape(rubricRequest.getTitle()));
            rubricEntity.setIsPrivate(!Boolean.FALSE.equals(rubricRequest.getIsPrivate()));
            if (!bindClass(rubricEntity, author, rubricRequest.getClassId(), rubricRequest.getClassName())) {
                return Result.error(409, "班级信息已变化，试卷只能共享给本人当前班级，请重新选择或设为私有");
            }
            rubricEntity.setQuestionVersion(0L);
            rubricEntity.setCreateId(rubricRequest.getCreateId());
            rubricEntity.setCreateStudentNo(author.getStudentNo());
            rubricEntity.setQuestionCount(rubricRequest.getRubrics() != null ? rubricRequest.getRubrics().size() : 0);
            rubricEntity.setDeleted(0);

            rubricMapper.insert(rubricEntity);

            // 2. 保存题目
            insertQuestions(rubricEntity.getId(), 1, rubricRequest.getRubrics());
            return Result.success("试卷添加成功");
        });
    }

    @Override
    public Result<String> appendQuestions(Long rubricId, List<AiRubric> rubrics, Long userId) {
        RubricEntity rubric = rubricMapper.selectById(rubricId);
        if (rubric == null || (rubric.getDeleted() != null && rubric.getDeleted() == 1)) {
            throw new IllegalArgumentException("试卷不存在");
        }
        if (!rubric.getCreateId().equals(userId)) {
            throw new IllegalArgumentException("只有创建者可以向试卷添加题目");
        }
        if (rubrics == null || rubrics.isEmpty()) {
            throw new IllegalArgumentException("题目列表不能为空");
        }

        if (rubrics.size() > MAX_NEW_QUESTIONS) {
            return Result.error(400, "每次最多新增100道题目");
        }
        return imageWriter.saveParsed(userId, rubrics, () -> {
            RubricEntity locked = lockOwned(rubricId, userId);
            int maxOrder = questionMapper.maxOrderIndex(rubricId);
            int count = Math.toIntExact(questionMapper.selectCount(activeQuestions(rubricId)));
            insertQuestions(rubricId, maxOrder + 1, rubrics);
            updateRevision(locked, count + rubrics.size());
            return Result.success("题目添加成功");
        });
    }

    /** 每个账号只有一个当前班级，直接从库中取得有效归属。 */
    @Override
    public ClassEntity shareClass(Long userId) {
        return userId == null ? null : currentClass(userMapper.selectById(userId));
    }

    /** 未分班或所属班级已失效时视为没有共享范围。 */
    private ClassEntity currentClass(UserEntity author) {
        return author == null || author.getClassId() == null ? null : classMapper.selectById(author.getClassId());
    }

    /** 编号优先，兼容旧客户端传入的班级名称。私有试卷允许保留未绑定的历史名称。 */
    private boolean bindClass(RubricEntity paper, UserEntity author, Integer classId, String name) {
        ClassEntity current = currentClass(author);
        String label = name == null ? "" : name.strip();
        boolean matches = current != null && (classId == null
                ? current.getClassName().equals(label) : current.getId().equals(classId));
        if (!matches && (!Boolean.TRUE.equals(paper.getIsPrivate()) || classId != null)) return false;
        paper.setClassId(matches ? current.getId() : null);
        paper.setClassName(HtmlUtils.htmlEscape(matches ? current.getClassName() : label));
        return true;
    }

    /** 写入前重新检查归属和删除状态，锁持续至当前事务结束。 */
    private RubricEntity lockOwned(Long rubricId, Long userId) {
        RubricEntity current = rubricMapper.lockActive(rubricId);
        if (current == null || !Objects.equals(current.getCreateId(), userId)) {
            throw new IllegalArgumentException("试卷不存在或无权修改");
        }
        return current;
    }

    /** 按试卷主键过滤未删除题目。 */
    private LambdaQueryWrapper<QuestionEntity> activeQuestions(Long rubricId) {
        return new LambdaQueryWrapper<QuestionEntity>().eq(QuestionEntity::getRubricId, rubricId)
                .eq(QuestionEntity::getDeleted, 0);
    }

    /** 只更新题量和题目版本，避免覆盖试卷标题等独立属性。 */
    private void updateRevision(RubricEntity rubric, int count) {
        RubricEntity patch = new RubricEntity();
        patch.setId(rubric.getId());
        patch.setQuestionCount(count);
        patch.setQuestionVersion(rubric.getQuestionVersion() + 1);
        patch.setUpdateTime(LocalDateTime.now());
        rubricMapper.updateById(patch);
    }

    /**
     * 插入题目列表（从 startOrderIndex 开始编号）
     */
    private void insertQuestions(Long rubricId, int startOrderIndex, List<AiRubric> rubrics) {
        if (rubrics == null || rubrics.isEmpty()) {
            return;
        }
        for (int i = 0; i < rubrics.size(); i++) {
            AiRubric aiRubric = rubrics.get(i);
            QuestionEntity questionEntity = new QuestionEntity();
            questionEntity.setRubricId(rubricId);
            questionEntity.setOrderIndex(startOrderIndex + i);
            questionEntity.setQuestionText(HtmlEscapeUtil.escapeBasic(aiRubric.getQuestion()));
            questionEntity.setQuestionType(aiRubric.getQuestionType());
            // 未确认答案只进入作者的来源记录，旧判题和导出入口也不能误用。
            var origin = aiRubric.getOrigin();
            questionEntity.setAnswer(origin != null && !origin.confirmed() ? "" : HtmlEscapeUtil.escapeBasic(aiRubric.getAnswer()));
            questionEntity.setExplanation(HtmlEscapeUtil.escapeBasic(aiRubric.getExplanation()));
            questionEntity.setDeleted(0);

            // 数组转JSON
            try {
                if (aiRubric.getOptions() != null) {
                    questionEntity.setOptionsJson(objectMapper.writeValueAsString(aiRubric.getOptions()));
                }
                if (aiRubric.getCalculationSteps() != null) {
                    questionEntity.setCalculationStepsJson(objectMapper.writeValueAsString(aiRubric.getCalculationSteps()));
                }
            } catch (JsonProcessingException e) {
                log.error("[添加试卷] JSON序列化失败", e);
                throw new RuntimeException("题目数据序列化失败", e);
            }

            questionMapper.insert(questionEntity);
            if (origin != null) {
                try {
                    questionMapper.addOrigin(questionEntity.getId(), objectMapper.writeValueAsString(origin));
                } catch (JsonProcessingException e) {
                    throw new IllegalStateException("题目校对来源写入失败", e);
                }
            }
            if (aiRubric.getTopic() != null && !aiRubric.getTopic().isBlank()) {
                questionMapper.addTopic(questionEntity.getId(), aiRubric.getTopic().strip());
            }

            if (aiRubric.getResources() != null && !aiRubric.getResources().isEmpty()) {
                int sortOrder = 0;
                for (AiRubric.AiResource resource : aiRubric.getResources()) {
                    // 图片持久化转存已在事务外完成（migrateAiRubricResources），此处直接使用替换后的URL
                    questionResourceService.saveResource(
                            questionEntity.getId(),
                            resource.getType(),
                            resource.getLabel(),
                            resource.getUrl(),
                            null,
                            sortOrder++
                    );
                }
            }
        }
    }

    @Override
    public Result<List<RubricEntity>> getRubricsByUserId(Long userId) {
        try {
            LambdaQueryWrapper<RubricEntity> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(RubricEntity::getCreateId, userId)
                   .eq(RubricEntity::getDeleted, 0)
                   .orderByDesc(RubricEntity::getCreateTime);
            List<RubricEntity> rubrics = rubricMapper.selectList(wrapper);
            
            // 填充创建者昵称
            UserEntity creator = userMapper.selectById(userId);
            if (creator != null) {
                for (RubricEntity rubric : rubrics) {
                    rubric.setCreatorName(creator.getUsername());
                }
            }
            
            return Result.success(rubrics);
        } catch (Exception e) {
            log.error("[获取用户试卷] 获取失败", e);
            return Result.error("获取试卷失败");
        }
    }

    @Override
    public Result<List<RubricEntity>> getPublicRubrics(Long userId) {
        try {
            // 先获取用户的班级信息
            UserEntity user = userMapper.selectById(userId);
            if (user == null || user.getClassId() == null) {
                return Result.success(List.of());
            }
            
            // 通过classId获取班级名称
            ClassEntity classEntity = classMapper.selectById(user.getClassId());
            if (classEntity == null) {
                return Result.success(List.of());
            }
            
            LambdaQueryWrapper<RubricEntity> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(RubricEntity::getIsPrivate, false)  // 公开试卷 isPrivate=false
                   .eq(RubricEntity::getClassId, classEntity.getId())  // 班级改名不影响可见性
                   .ne(RubricEntity::getCreateId, userId)  // 排除当前用户
                   .eq(RubricEntity::getDeleted, 0)
                   .orderByDesc(RubricEntity::getCreateTime);
            List<RubricEntity> rubrics = rubricMapper.selectList(wrapper);
            
            // 填充创建者昵称 - 批量查询
            List<Long> creatorIds = rubrics.stream()
                    .map(RubricEntity::getCreateId)
                    .distinct()
                    .collect(Collectors.toList());
            if (!creatorIds.isEmpty()) {
                List<UserEntity> creators = userMapper.selectBatchIds(creatorIds);
                Map<Long, String> creatorNameMap = creators.stream()
                        .collect(Collectors.toMap(UserEntity::getId, UserEntity::getUsername, (a, b) -> a));
                for (RubricEntity rubric : rubrics) {
                    rubric.setCreatorName(creatorNameMap.get(rubric.getCreateId()));
                }
            }
            
            return Result.success(rubrics);
        } catch (Exception e) {
            log.error("[获取公开试卷] 获取失败", e);
            return Result.error("获取公开试卷失败");
        }
    }

    /** 创建者可查看自己的试卷，其他用户仅能查看所属班级的公开试卷。 */
    private RubricEntity readableRubric(Long rubricId, Long userId) {
        RubricEntity rubric = rubricMapper.selectById(rubricId);
        if (rubric == null || Integer.valueOf(1).equals(rubric.getDeleted())) {
            throw new IllegalArgumentException("试卷不存在");
        }
        if (!PaperAccess.canRead(userMapper.selectById(userId), rubric)) {
            throw new IllegalArgumentException("无权查看该试卷的题目");
        }
        return rubric;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result<RubricSnapshot> getSnapshot(Long rubricId, Long userId) {
        RubricEntity rubric = readableRubric(rubricId, userId);
        Result<List<QuestionEntity>> result = readQuestions(rubricId);
        if (result.getCode() != 200) {
            return Result.error(result.getCode(), result.getMessage());
        }
        return Result.success(new RubricSnapshot(rubric.getQuestionVersion(), result.getData()));
    }

    @Override
    public Result<List<QuestionEntity>> getQuestionsByRubricId(Long rubricId, Long userId) {
        readableRubric(rubricId, userId);
        return readQuestions(rubricId);
    }

    /** 读取有效题目及其资源，兼容历史 HTML 实体和图片标识。 */
    private Result<List<QuestionEntity>> readQuestions(Long rubricId) {
        try {
            LambdaQueryWrapper<QuestionEntity> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(QuestionEntity::getRubricId, rubricId)
                   .eq(QuestionEntity::getDeleted, 0)
                   .orderByAsc(QuestionEntity::getOrderIndex);
            List<QuestionEntity> questions = questionMapper.selectList(wrapper);

            if (!questions.isEmpty()) {
                List<Long> questionIds = questions.stream().map(QuestionEntity::getId).collect(Collectors.toList());
                Map<Long, List<QuestionResourceEntity>> resourceMap = questionResourceService.getByQuestionIds(questionIds);
                for (QuestionEntity question : questions) {
                    // 旧数据经HtmlUtils.htmlEscape入库，数学符号被转成&deg;等实体，反转义恢复后再返回前端
                    question.setQuestionText(HtmlEscapeUtil.unescape(question.getQuestionText()));
                    question.setAnswer(HtmlEscapeUtil.unescape(question.getAnswer()));
                    question.setExplanation(HtmlEscapeUtil.unescape(question.getExplanation()));
                    List<QuestionResourceEntity> resources = resourceMap.getOrDefault(question.getId(), List.of());
                    // 规范化 type 字段：旧数据可能存的是 "image"，统一为前端期望的类型
                    for (QuestionResourceEntity res : resources) {
                        normalizeResourceType(res);
                    }
                    question.setResources(resources);
                }
            }
            return Result.success(questions);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("[获取题目] 获取失败", e);
            return Result.error("获取题目失败");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> updateRubric(RubricUpdateRequest rubricRequest, Long userId) {
        RubricEntity rubric = lockOwned(rubricRequest.getId(), userId);
        if (rubricRequest.getTitle() != null) {
            rubric.setTitle(HtmlUtils.htmlEscape(rubricRequest.getTitle().strip()));
        }
        boolean publishing = Boolean.TRUE.equals(rubric.getIsPrivate()) && Boolean.FALSE.equals(rubricRequest.getIsPrivate());
        if (rubricRequest.getIsPrivate() != null) rubric.setIsPrivate(rubricRequest.getIsPrivate());
        boolean memberChanged = rubricRequest.getClassId() != null || rubricRequest.getClassName() != null;
        if (memberChanged || publishing) {
            Integer requestedId = memberChanged ? rubricRequest.getClassId() : rubric.getClassId();
            String label = memberChanged ? rubricRequest.getClassName() : HtmlUtils.htmlUnescape(rubric.getClassName());
            if (!bindClass(rubric, userMapper.selectById(userId), requestedId, label)) {
                return Result.error(409, "当前班级与原记录不一致，请确认新的共享班级后再公开");
            }
        }
        rubricMapper.update(null, new LambdaUpdateWrapper<RubricEntity>()
                .eq(RubricEntity::getId, rubric.getId())
                .set(RubricEntity::getTitle, rubric.getTitle())
                .set(RubricEntity::getClassName, rubric.getClassName())
                .set(RubricEntity::getClassId, rubric.getClassId())
                .set(RubricEntity::getIsPrivate, rubric.getIsPrivate())
                .set(RubricEntity::getUpdateTime, LocalDateTime.now()));

        return Result.success("修改成功");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> deleteRubric(Long rubricId, Long userId) {
        RubricEntity rubric = rubricMapper.lockActive(rubricId);
        if (rubric == null) {
            throw new IllegalArgumentException("试卷不存在");
        }
        if (!rubric.getCreateId().equals(userId)) {
            throw new IllegalArgumentException("只有创建者可以删除");
        }

        // 软删除试卷
        rubric.setDeleted(1);
        rubric.setUpdateTime(LocalDateTime.now());
        rubricMapper.updateById(rubric);
        lifecycle.withdrawExports(List.of(rubricId));

        // 软删除试卷下的所有题目
        LambdaQueryWrapper<QuestionEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(QuestionEntity::getRubricId, rubricId)
               .eq(QuestionEntity::getDeleted, 0);
        List<QuestionEntity> questions = questionMapper.selectList(wrapper);

        if (!questions.isEmpty()) {
            List<Long> questionIds = questions.stream().map(QuestionEntity::getId).collect(Collectors.toList());
            // 批量软删资源
            questionResourceService.softDeleteByQuestionIds(questionIds);
            // 批量软删题目
            QuestionEntity updateEntity = new QuestionEntity();
            updateEntity.setDeleted(1);
            updateEntity.setUpdateTime(LocalDateTime.now());
            LambdaQueryWrapper<QuestionEntity> updateWrapper = new LambdaQueryWrapper<>();
            updateWrapper.in(QuestionEntity::getId, questionIds);
            questionMapper.update(updateEntity, updateWrapper);
        }

        return Result.success("删除成功");
    }

    @Override
    public Result<String> batchSaveQuestions(Long rubricId, List<QuestionEntity> questions, Long userId, Long version) {
        RubricEntity rubric = rubricMapper.selectById(rubricId);
        if (rubric == null) {
            throw new IllegalArgumentException("试卷不存在");
        }
        if (!rubric.getCreateId().equals(userId)) {
            throw new IllegalArgumentException("只有创建者可以修改题目");
        }
        if (questions == null || questions.isEmpty()) {
            throw new IllegalArgumentException("题目列表不能为空");
        }

        if (version != null && !version.equals(rubric.getQuestionVersion())) {
            return Result.error(409, "试卷已在其他窗口修改，请重新打开后再编辑");
        }
        Set<Long> submittedIds = new HashSet<>();
        for (QuestionEntity question : questions) {
            if (question == null || question.getRubricId() != null && !question.getRubricId().equals(rubricId)
                    || question.getId() != null && !submittedIds.add(question.getId())) {
                return Result.error(400, "题目重复或与当前试卷不匹配");
            }
        }
        if (version != null && questions.size() - submittedIds.size() > MAX_NEW_QUESTIONS) {
            return Result.error(400, "每次最多新增100道题目");
        }
        // 事务外：先将题目资源中的OSS临时图片转存到持久前缀（网络IO），事务内只做DB写入
        return imageWriter.saveEdited(userId, questions, () -> {
            RubricEntity locked = lockOwned(rubricId, userId);
            if (version != null && !version.equals(locked.getQuestionVersion())) {
                return Result.error(409, "试卷已在其他窗口修改，请重新打开后再编辑");
            }
            List<QuestionEntity> existing = questionMapper.selectList(activeQuestions(rubricId)
                    .orderByAsc(QuestionEntity::getOrderIndex));
            Map<Long, QuestionEntity> remaining = existing.stream()
                    .collect(Collectors.toMap(QuestionEntity::getId, q -> q));
            if (!remaining.keySet().containsAll(submittedIds)) {
                return Result.error(409, "题目已被移除或不属于该试卷，请重新打开");
            }
            if (version == null) {
                // 旧页面无法证明准备移除的是已读过的题目，禁止无版本提交覆盖并发追加。
                if (submittedIds.isEmpty() && !matchLegacyQuestions(existing, questions)) {
                    return Result.error(409, "旧版题目无法唯一匹配，请重新打开试卷后再保存");
                }
                if (!submittedIds.isEmpty() && !submittedIds.containsAll(remaining.keySet())) {
                    return Result.error(409, "删除题目需要当前试卷版本，请重新打开试卷");
                }
            }
            if (questions.stream().filter(q -> q.getId() == null).count() > MAX_NEW_QUESTIONS) {
                return Result.error(400, "每次最多新增100道题目");
            }
            Map<Long, List<QuestionResourceEntity>> resources =
                    questionResourceService.getByQuestionIds(List.copyOf(remaining.keySet()));
            int position = 0;
            for (QuestionEntity question : questions) {
                QuestionEntity old = question.getId() == null ? null : remaining.remove(question.getId());
                saveQuestion(rubricId, ++position, question, old);
                if (question.getResources() != null) {
                    questionResourceService.syncResources(question.getId(),
                            resources.getOrDefault(question.getId(), List.of()), question.getResources());
                }
            }
            if (!remaining.isEmpty()) {
                List<Long> removed = List.copyOf(remaining.keySet());
                questionResourceService.softDeleteByQuestionIds(removed);
                questionMapper.update(null, new LambdaUpdateWrapper<QuestionEntity>()
                        .in(QuestionEntity::getId, removed).eq(QuestionEntity::getRubricId, rubricId)
                        .set(QuestionEntity::getDeleted, 1).set(QuestionEntity::getUpdateTime, LocalDateTime.now()));
            }
            updateRevision(locked, questions.size());
            return Result.success("保存成功");
        });
    }

    /**
     * 兼容既没有题目 ID 也没有版本号的旧请求。
     * 唯一题干可以在调序后复用主键，重复题干或旧题缺失时拒绝猜测对应关系。
     * @return 是否能确认原有每道题的身份，成功时回填原主键
     */
    private boolean matchLegacyQuestions(List<QuestionEntity> existing, List<QuestionEntity> submitted) {
        if (existing.isEmpty()) return true;
        Map<String, Long> byText = new HashMap<>();
        for (QuestionEntity item : existing) {
            String text = HtmlEscapeUtil.unescape(item.getQuestionText());
            if (text == null || text.isBlank() || byText.put(text, item.getId()) != null) return false;
        }
        Set<Long> matched = new HashSet<>();
        for (QuestionEntity item : submitted) {
            Long id = byText.get(item.getQuestionText());
            if (id != null && !matched.add(id)) return false;
            item.setId(id);
        }
        return matched.size() == existing.size();
    }

    /** 仅修改可编辑字段，保留原题主键、创建时间及错题本关联。显式设置空值以支持清空解析。 */
    private void saveQuestion(Long rubricId, int position, QuestionEntity question, QuestionEntity old) {
        question.setRubricId(rubricId);
        question.setOrderIndex(position);
        question.setQuestionText(HtmlEscapeUtil.escapeBasic(question.getQuestionText()));
        question.setAnswer(HtmlEscapeUtil.escapeBasic(question.getAnswer()));
        question.setExplanation(HtmlEscapeUtil.escapeBasic(question.getExplanation()));
        if (old == null) {
            question.setDeleted(0);
            questionMapper.insert(question);
            return;
        }
        if (Objects.equals(old.getOrderIndex(), position)
                && Objects.equals(old.getQuestionType(), question.getQuestionType())
                && Objects.equals(old.getQuestionText(), question.getQuestionText())
                && Objects.equals(old.getAnswer(), question.getAnswer())
                && Objects.equals(old.getExplanation(), question.getExplanation())
                && Objects.equals(old.getOptionsJson(), question.getOptionsJson())
                && Objects.equals(old.getCalculationStepsJson(), question.getCalculationStepsJson())) {
            return;
        }
        questionMapper.update(null, new LambdaUpdateWrapper<QuestionEntity>()
                .eq(QuestionEntity::getId, old.getId()).eq(QuestionEntity::getRubricId, rubricId)
                .set(QuestionEntity::getOrderIndex, position)
                .set(QuestionEntity::getQuestionType, question.getQuestionType())
                .set(QuestionEntity::getQuestionText, question.getQuestionText())
                .set(QuestionEntity::getAnswer, question.getAnswer())
                .set(QuestionEntity::getExplanation, question.getExplanation())
                .set(QuestionEntity::getOptionsJson, question.getOptionsJson())
                .set(QuestionEntity::getCalculationStepsJson, question.getCalculationStepsJson())
                .set(QuestionEntity::getUpdateTime, LocalDateTime.now()));
    }

    @Override
    public Result<RubricGenerateResponse> generateHtml(RubricGenerateRequest request, Long userId) {
        return exports.export(request, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<String> batchDeleteRubrics(List<Long> rubricIds, Long userId) {
        if (rubricIds == null || rubricIds.isEmpty()) {
            throw new IllegalArgumentException("请选择要删除的试卷");
        }

        // 批量查询所有待删除的试卷
        List<RubricEntity> rubrics = rubricMapper.selectBatchIds(rubricIds);
        List<RubricEntity> validRubrics = rubrics.stream()
                .filter(r -> r.getDeleted() == 0 && r.getCreateId().equals(userId))
                .collect(Collectors.toList());

        if (validRubrics.isEmpty()) {
            throw new IllegalArgumentException("没有可删除的试卷（不存在或无权限）");
        }

        List<Long> validRubricIds = validRubrics.stream().map(RubricEntity::getId).collect(Collectors.toList());

        // 批量软删除试卷
        RubricEntity rubricUpdate = new RubricEntity();
        rubricUpdate.setDeleted(1);
        rubricUpdate.setUpdateTime(LocalDateTime.now());
        LambdaQueryWrapper<RubricEntity> rubricWrapper = new LambdaQueryWrapper<>();
        rubricWrapper.in(RubricEntity::getId, validRubricIds);
        rubricMapper.update(rubricUpdate, rubricWrapper);
        lifecycle.withdrawExports(validRubricIds);

        // 查询所有待删除的题目
        LambdaQueryWrapper<QuestionEntity> questionQueryWrapper = new LambdaQueryWrapper<>();
        questionQueryWrapper.in(QuestionEntity::getRubricId, validRubricIds)
                            .eq(QuestionEntity::getDeleted, 0);
        List<QuestionEntity> questions = questionMapper.selectList(questionQueryWrapper);

        if (!questions.isEmpty()) {
            List<Long> questionIds = questions.stream().map(QuestionEntity::getId).collect(Collectors.toList());
            // 批量软删资源
            questionResourceService.softDeleteByQuestionIds(questionIds);
            // 批量软删题目
            QuestionEntity questionUpdate = new QuestionEntity();
            questionUpdate.setDeleted(1);
            questionUpdate.setUpdateTime(LocalDateTime.now());
            LambdaQueryWrapper<QuestionEntity> questionUpdateWrapper = new LambdaQueryWrapper<>();
            questionUpdateWrapper.in(QuestionEntity::getId, questionIds);
            questionMapper.update(questionUpdate, questionUpdateWrapper);
        }

        int failCount = rubricIds.size() - validRubrics.size();
        log.info("[批量删除试卷] userId={}, 总数={}, 成功={}, 失败={}", userId, rubricIds.size(), validRubrics.size(), failCount);

        if (failCount > 0) {
            return Result.success(String.format("删除完成，成功 %d 个，失败 %d 个（不存在或无权限）", validRubrics.size(), failCount));
        }
        return Result.success(String.format("成功删除 %d 个试卷", validRubrics.size()));
    }
}
