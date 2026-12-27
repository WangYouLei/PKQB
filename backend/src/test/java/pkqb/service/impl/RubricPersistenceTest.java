package pkqb.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pkqb.common.StudyTime;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.documents.FileLifecycle;
import pkqb.documents.PaperExportService;
import pkqb.documents.PaperHtmlRenderer;
import pkqb.mapper.*;
import pkqb.pojo.dto.*;
import pkqb.pojo.dto.admin.AdminClassRequest;
import pkqb.pojo.dto.admin.AdminUserUpdateRequest;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.WrongQuestionEntity;
import pkqb.service.NotificationService;
import pkqb.service.OssService;
import pkqb.service.QuestionResourceService;
import pkqb.service.RagDataIsolationService;
import pkqb.support.DatabaseFixture;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证试卷、题目资源、错题本的联合读写及并发保护。 */
class RubricPersistenceTest extends DatabaseFixture {

    /** 模拟对象存储，禁止发起真实上传。 */
    private final OssService storage = mock(OssService.class);
    /** 试卷服务。 */
    private RubricServiceImpl rubrics;
    /** 可控向量清理替身。 */
    private final RagDataIsolationService isolation = mock(RagDataIsolationService.class);
    /** 发布和撤回的真实规则。 */
    private FileLifecycle lifecycle;
    /** 真实文件查询与下载鉴权。 */
    private FileServiceImpl files;
    /** 错题服务。 */
    private WrongQuestionServiceImpl mistakes;

    /** 只替换外部依赖，使用真实的数据库访问和资源同步逻辑。 */
    @BeforeEach
    void setUpServices() {
        QuestionResourceService images = new QuestionResourceService(mapper(QuestionResourceMapper.class));
        lifecycle = new FileLifecycle(mapper(FileMapper.class), storage, isolation);
        files = new FileServiceImpl(mapper(FileMapper.class), mapper(UserMapper.class), storage,
                isolation, mapper(RubricMapper.class), lifecycle);
        PaperExportService exports = new PaperExportService(mapper(RubricMapper.class), mapper(QuestionMapper.class),
                mapper(FileMapper.class), mapper(UserMapper.class), images, new PaperHtmlRenderer(new ObjectMapper()),
                storage, lifecycle, mock(NotificationService.class), transactions);
        rubrics = new RubricServiceImpl(mapper(RubricMapper.class), mapper(QuestionMapper.class),
                mapper(UserMapper.class), mapper(ClassMapper.class), new pkqb.paper.PaperImageWriter(storage, transactions),
                new ObjectMapper(), images, exports, lifecycle);
        mistakes = new WrongQuestionServiceImpl(mapper(WrongQuestionMapper.class), mapper(QuestionMapper.class),
                mapper(UserMapper.class), mapper(RubricMapper.class), images,
                new pkqb.practice.PracticeSnapshot(new ObjectMapper().findAndRegisterModules()));
    }

    /** 创建带数学符号的单选题。 */
    private AiRubric question(int index) {
        AiRubric item = new AiRubric();
        item.setQuestion("第" + index + "题：x < 2");
        item.setQuestionType("single_choice");
        item.setAnswer("B");
        item.setOptions(new String[]{"红色", "蓝色"});
        return item;
    }

    /** 为甲创建一份试卷并返回其主键。 */
    private long create(boolean isPrivate, List<AiRubric> items) {
        RubricRequest request = new RubricRequest();
        request.setTitle("数学");
        request.setClassName("一班");
        request.setCreateId(1L);
        request.setIsPrivate(isPrivate);
        request.setRubrics(items);
        assertEquals(200, rubrics.addRubric(request).getCode());
        return jdbc.queryForObject("SELECT MAX(id) FROM rubric", Long.class);
    }

    /** 读取一次作答使用的题目和版本号。 */
    private RubricSnapshot snapshot(long id) {
        return inTransaction(() -> rubrics.getSnapshot(id, 1L)).getData();
    }

    /** 修改标题和公开状态时可省略班级，改班名不影响范围。 */
    @Test
    void partialUpdateAndClassRenamePreserveVisibility() {
        long id = create(true, List.of(question(1)));
        RubricUpdateRequest patch = new RubricUpdateRequest();
        patch.setId(id);
        patch.setTitle("新数学");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertTrue(factory.getValidator().validate(patch).isEmpty());
            RubricRequest create = new RubricRequest();
            create.setTitle("标题");
            assertFalse(factory.getValidator().validate(create).isEmpty());
        }
        assertEquals(200, inTransaction(() -> rubrics.updateRubric(patch, 1L)).getCode());
        assertThrows(IllegalArgumentException.class, () -> rubrics.getSnapshot(id, 2L));
        patch.setTitle(null);
        patch.setIsPrivate(false);
        inTransaction(() -> rubrics.updateRubric(patch, 1L));
        AdminClassRequest rename = new AdminClassRequest();
        rename.setClassName("新一班");
        ClassServiceImpl classes = new ClassServiceImpl(mapper(ClassMapper.class),
                mapper(RubricMapper.class), mapper(UserMapper.class));
        inTransaction(() -> classes.update(1, rename));
        var visible = rubrics.getPublicRubrics(2L).getData();
        assertEquals(1, visible.size());
        assertEquals("新数学", visible.get(0).getTitle());
        assertEquals("新一班", visible.get(0).getClassName());
        assertEquals(200, rubrics.getSnapshot(id, 2L).getCode());
        assertThrows(IllegalArgumentException.class, () -> rubrics.getSnapshot(id, 3L));
        assertThrows(IllegalArgumentException.class, () -> rubrics.updateRubric(patch, 2L));
    }

    /** 构造同一用户再次答错的提交，答案包含需安全转义的数学符号。 */
    private WrongQuestionRequest wrong(QuestionEntity item) {
        WrongQuestionRequest request = new WrongQuestionRequest();
        request.setQuestionId(item.getId());
        request.setRubricId(item.getRubricId());
        request.setUserAnswer("x < 2，y > 3，z ≤ 4");
        return request;
    }

    /** 编辑和调序保留原题与图片主键，删除的题仅作软删除，新增题获得新主键。 */
    @Test
    void saveKeepsLinkedImagesAndRejectsStaleOrForeignQuestions() {
        AiRubric first = question(1);
        var image = new AiRubric.AiResource();
        image.setType("question_image");
        image.setUrl("https://example.invalid/q.png");
        first.setResources(List.of(image));
        long id = create(true, List.of(first, question(2), question(3)));
        RubricSnapshot initial = snapshot(id);
        QuestionEntity kept = initial.questions().get(0);
        Long questionId = kept.getId();
        Long imageId = kept.getResources().get(0).getId();
        WrongQuestionRequest request = wrong(kept);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertTrue(factory.getValidator().validate(request).isEmpty());
        }
        assertEquals(403, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        assertEquals(200, inTransaction(() -> mistakes.addWrongQuestion(request, 1L)).getCode());
        kept.setExplanation("解：2 < 3");
        QuestionEntity added = new QuestionSaveRequest(null, id, "新题", "calculation", null, "1", null,
                "[\"0+1\"]", List.of()).toEntity();
        List<QuestionEntity> edited = List.of(initial.questions().get(2), kept, added);
        assertEquals(200, rubrics.batchSaveQuestions(id, edited, 1L, initial.version()).getCode());
        RubricSnapshot saved = snapshot(id);
        assertEquals(1L, saved.version());
        assertEquals(questionId, saved.questions().get(1).getId());
        assertEquals("解：2 < 3", saved.questions().get(1).getExplanation());
        assertEquals("第1题：x < 2", saved.questions().get(1).getQuestionText());
        assertEquals(imageId, saved.questions().get(1).getResources().get(0).getId());
        assertNotNull(saved.questions().get(2).getId());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM question WHERE deleted=1", Integer.class));
        assertEquals(200, inTransaction(() -> mistakes.addWrongQuestion(request, 1L)).getCode());
        var page = mistakes.getWrongQuestions(1L, 1, 20).getData();
        assertEquals(1, page.getTotal());
        WrongQuestionEntity entry = page.getList().get(0);
        assertEquals(2, entry.getWrongCount());
        assertEquals(request.getUserAnswer(), entry.getUserAnswer());
        assertEquals(imageId, entry.getResources().get(0).getId());

        assertEquals(409, rubrics.batchSaveQuestions(id, initial.questions(), 1L, initial.version()).getCode());
        long other = create(true, List.of(question(9)));
        var foreign = snapshot(other).questions().get(0);
        assertEquals(400, rubrics.batchSaveQuestions(id, List.of(foreign), 1L, saved.version()).getCode());
        foreign.setRubricId(id);
        assertEquals(409, rubrics.batchSaveQuestions(id, List.of(foreign), 1L, saved.version()).getCode());
        assertEquals(400, rubrics.batchSaveQuestions(id, List.of(kept, kept), 1L, saved.version()).getCode());
        assertEquals(saved.version(), snapshot(id).version());
    }

    /** 单次新增上限在创建、追加和保存时一致，历史大卷仍能修改。 */
    @Test
    void limitAppliesToNewQuestionsOnly() {
        List<AiRubric> hundred = IntStream.rangeClosed(1, 100).mapToObj(this::question).toList();
        long id = create(false, hundred);
        assertEquals(200, rubrics.appendQuestions(id, List.of(question(101)), 1L).getCode());
        RubricSnapshot snapshot = snapshot(id);
        assertEquals(101, snapshot.questions().size());
        snapshot.questions().get(100).setAnswer("A");
        assertEquals(200, rubrics.batchSaveQuestions(id, snapshot.questions(), 1L, snapshot.version()).getCode());
        assertEquals("A", snapshot(id).questions().get(100).getAnswer());
        RubricRequest invalid = new RubricRequest();
        invalid.setRubrics(IntStream.rangeClosed(1, 101).mapToObj(this::question).toList());
        assertEquals(400, rubrics.addRubric(invalid).getCode());
        assertEquals(400, rubrics.appendQuestions(id, invalid.getRubrics(), 1L).getCode());
        List<QuestionEntity> many = IntStream.rangeClosed(1, 101).mapToObj(i -> new QuestionEntity()).toList();
        assertEquals(400, rubrics.batchSaveQuestions(id, many, 1L, snapshot(id).version()).getCode());
        assertEquals(101, mapper(RubricMapper.class).selectById(id).getQuestionCount());
    }

    /** 两个线程同时追加后，题号连续，计数和版本均没有丢失更新。 */
    @Test
    void parallelAppendsAreSerializedByRubric() throws Exception {
        long id = create(false, List.of(question(1)));
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var tasks = IntStream.rangeClosed(2, 3).mapToObj(i -> pool.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return rubrics.appendQuestions(id, List.of(question(i)), 1L).getCode();
            })).toList();
            start.countDown();
            for (var task : tasks) {
                assertEquals(200, task.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        RubricSnapshot snapshot = snapshot(id);
        assertEquals(2, snapshot.version());
        assertEquals(List.of(1, 2, 3), snapshot.questions().stream().map(QuestionEntity::getOrderIndex).toList());
        assertEquals(3, mapper(RubricMapper.class).selectById(id).getQuestionCount());
    }

    /** 同批后续写入失败时，前面的题目修改及版本号必须整体回滚。 */
    @Test
    void failedInsertDoesNotPartiallyReplacePaper() {
        long id = create(true, List.of(question(1)));
        var original = snapshot(id);
        var first = original.questions().get(0);
        first.setQuestionText("不应提交");
        QuestionEntity invalid = new QuestionEntity();
        invalid.setQuestionType("x".repeat(100));
        assertThrows(org.springframework.dao.DataAccessException.class, () ->
                rubrics.batchSaveQuestions(id, List.of(first, invalid), 1L, original.version()));
        assertEquals("第1题：x < 2", snapshot(id).questions().get(0).getQuestionText());
        assertEquals(original.version(), snapshot(id).version());
    }

    /** 导出继承私有属性，空选项不会触发降级，选项正文独立于判题标识。 */
    @Test
    void privateExportUsesStableOptionKeysAndEscapesText() throws Exception {
        AiRubric choice = question(1);
        choice.setOptions(new String[]{"红色", "蓝色", "", "<蓝色>"});
        AiRubric missing = question(2);
        missing.setAnswer(null);
        AiRubric byContent = question(3);
        byContent.setAnswer("蓝色");
        AiRubric bool = question(4);
        bool.setQuestionType("true_false");
        bool.setAnswer("错");
        bool.setOptions(null);
        AiRubric multi = question(5);
        multi.setQuestionType("multiple_choice");
        multi.setOptions(new String[]{"A. 红色", "B. 蓝色", "C. 黄色"});
        multi.setAnswer("b、A");
        AiRubric imageOnly = question(6);
        imageOnly.setOptions(null);
        var picture = new AiRubric.AiResource();
        picture.setType("option_image");
        picture.setLabel("B");
        picture.setUrl("https://example.invalid/question-image-persistent/q.png");
        when(storage.extractObjectKeyFromUrl(picture.getUrl())).thenReturn("question-image-persistent/q.png");
        when(storage.downloadLimited(eq("question-image-persistent/q.png"), anyInt()))
                .thenReturn(new OssService.OssFileData(new byte[]{1, 2, 3}, "image/png"));
        imageOnly.setResources(List.of(picture));
        long id = create(true, List.of(choice, missing, byContent, bool, multi, imageOnly));
        RubricGenerateRequest export = new RubricGenerateRequest();
        export.setRubricId(id);
        export.setIsPrivate(false);
        var result = rubrics.generateHtml(export, 1L);
        assertEquals(200, result.getCode());
        var file = mapper(FileMapper.class).selectById(result.getData().getFileId());
        assertTrue(file.getIsPrivate());
        assertEquals(1, file.getProcessingStatus());
        ArgumentCaptor<InputStream> content = ArgumentCaptor.forClass(InputStream.class);
        verify(storage).upload(anyString(), content.capture(), eq("text/html"), anyLong());
        String html = new String(content.getValue().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(html.contains("data-option=\"B\""));
        assertTrue(html.contains("B. 蓝色"));
        assertTrue(html.contains("data-question-index=\"2\" data-answer=\"B\""));
        assertTrue(html.contains("data-question-index=\"3\" data-answer=\"B\""));
        assertTrue(html.contains("data-question-index=\"4\" data-answer=\"BA\""));
        assertTrue(html.contains("data-question-index=\"5\" data-answer=\"B\""));
        assertTrue(html.contains("data:image/png;base64,AQID"));
        assertTrue(html.contains("&lt;蓝色&gt;"));
        assertTrue(html.contains("暂无标准答案"));
        assertFalse(html.contains("{{questions}}"));
    }

    /** 没有参考答案时不收录，分页顺序固定且第 21 条以后也能取到。 */
    @Test
    void wrongQuestionPagesIncludeOnlyGradableQuestions() {
        List<AiRubric> questions = IntStream.rangeClosed(1, 26).mapToObj(this::question).toList();
        questions.get(25).setAnswer("  ");
        long id = create(false, questions);
        for (var q : snapshot(id).questions()) {
            int status = inTransaction(() -> mistakes.addWrongQuestion(wrong(q), 2L)).getCode();
            assertEquals(q.getOrderIndex() == 26 ? 400 : 200, status);
        }
        var first = mistakes.getWrongQuestions(2L, 1, 20).getData();
        var second = mistakes.getWrongQuestions(2L, 2, 20).getData();
        assertEquals(25, first.getTotal());
        assertEquals(20, first.getList().size());
        assertEquals(5, second.getList().size());
        assertEquals(25, java.util.stream.Stream.concat(first.getList().stream(), second.getList().stream())
                .map(WrongQuestionEntity::getId).distinct().count());
        assertEquals(0, mistakes.getWrongQuestions(1L, 1, 20).getData().getTotal());
    }

    /** 重复提交同一次复习只计一次，多次答错后仍能通过连续答对恢复掌握。 */
    @Test
    void reviewIsIdempotentAndMasteryCanRecover() {
        long rubric = create(true, List.of(question(1)));
        var request = wrong(snapshot(rubric).questions().get(0));
        for (int i = 0; i < 5; i++) {
            inTransaction(() -> mistakes.addWrongQuestion(request, 1L));
        }
        var row = mapper(WrongQuestionMapper.class).selectOne(null);
        assertTrue(row.getEaseFactor() < 2);
        ReviewResultRequest review = new ReviewResultRequest();
        review.setWrongQuestionId(row.getId());
        review.setNextReviewDate(StudyTime.today());
        review.setCorrect(true);
        assertEquals(409, inTransaction(() -> mistakes.submitReviewResult(review, 1L)).getCode());
        for (int i = 1; i <= 5; i++) {
            jdbc.update("UPDATE wrong_question SET next_review_date=? WHERE id=?", StudyTime.today(), row.getId());
            assertEquals(200, inTransaction(() -> mistakes.submitReviewResult(review, 1L)).getCode());
            assertEquals(409, inTransaction(() -> mistakes.submitReviewResult(review, 1L)).getCode());
            var updated = mapper(WrongQuestionMapper.class).selectById(row.getId());
            assertEquals(i, updated.getCorrectCount());
            assertEquals(i, updated.getConsecutiveCorrect());
            assertTrue(updated.getIntervalDays() > 0 && updated.getIntervalDays() <= 30);
            if (i == 5) {
                assertEquals(3, updated.getMasteryLevel());
            }
        }
        inTransaction(() -> mistakes.addWrongQuestion(request, 1L));
        var again = mapper(WrongQuestionMapper.class).selectById(row.getId());
        assertEquals(0, again.getConsecutiveCorrect());
        assertEquals(5, again.getCorrectCount());
        assertEquals(0, again.getMasteryLevel());
    }

    /** 历史客户端按唯一题干识别调序，拒绝无法归属的覆盖和未读到的并发追加。 */
    @Test
    void legacySaveCannotReassignExistingQuestionsByPosition() {
        long id = create(false, List.of(question(1), question(2)));
        var before = snapshot(id).questions();
        var ids = before.stream().map(QuestionEntity::getId).toList();
        before.forEach(q -> q.setId(null));
        assertEquals(200, rubrics.batchSaveQuestions(id, List.of(before.get(1), before.get(0)), 1L, null).getCode());
        var saved = snapshot(id);
        assertEquals(ids.get(1), saved.questions().get(0).getId());
        assertEquals(ids.get(0), saved.questions().get(1).getId());
        assertEquals(409, rubrics.batchSaveQuestions(id, List.of(saved.questions().get(0)), 1L, null).getCode());
        var unrelated = new QuestionEntity();
        unrelated.setQuestionText("另一张卷子的题");
        assertEquals(409, rubrics.batchSaveQuestions(id, List.of(unrelated), 1L, null).getCode());
        assertEquals(2, snapshot(id).questions().size());
        assertEquals(saved.version(), snapshot(id).version());
    }

    /** 生成已关联试卷的 HTML 文件，返回导出记录编号。 */
    private Long export(long paper) {
        RubricGenerateRequest request = new RubricGenerateRequest();
        request.setRubricId(paper);
        request.setIsPrivate(false);
        var result = rubrics.generateHtml(request, 1L);
        assertEquals(200, result.getCode());
        return result.getData().getFileId();
    }

    /** 构造模拟图片，只允许在测试中作为数据标识。 */
    private AiRubric withDiagram() {
        AiRubric item = question(1);
        var picture = new AiRubric.AiResource();
        picture.setType("question_image");
        picture.setUrl("https://example.invalid/question-image-persistent/v1.png");
        item.setResources(List.of(picture));
        return item;
    }

    /** 转班不能转移旧导出，原卷转私有后所有在线入口同步收窄。 */
    @Test
    void onlineExportsFollowPaperWhenCreatorChangesClassOrWithdraws() {
        long id = create(false, List.of(question(1)));
        long file = export(id);
        var admin = new AdminUserServiceImpl(mapper(UserMapper.class), mapper(ClassMapper.class));
        var move = new AdminUserUpdateRequest();
        move.setClassId(2);
        inTransaction(() -> { admin.update(1L, move); return null; });
        assertEquals(List.of(file), files.getClassPublicFiles(2L).stream().map(FileResponse::getId).toList());
        assertTrue(files.getClassPublicFiles(3L).isEmpty());
        assertNotNull(files.downloadFile(file, 2L));
        assertThrows(PermissionDeniedException.class, () -> files.downloadFile(file, 3L));
        var change = new RubricUpdateRequest();
        change.setId(id);
        change.setIsPrivate(true);
        assertEquals(200, inTransaction(() -> rubrics.updateRubric(change, 1L)).getCode());
        assertTrue(files.getClassPublicFiles(2L).isEmpty());
        assertThrows(PermissionDeniedException.class, () -> files.downloadFile(file, 2L));
        assertThrows(IllegalArgumentException.class, () -> files.updateFile(file, 1L, null, false));
        var hidden = files.getUserFiles(1L).get(0);
        assertTrue(hidden.getIsPrivate());
        assertTrue(hidden.isSharingRestricted());
        assertTrue(files.updateFile(file, 1L, "个人备份.html", null).getIsPrivate());
        assertNotNull(files.downloadFile(file, 1L));
        verify(storage, never()).openStream(anyString());
        inTransaction(() -> rubrics.deleteRubric(id, 1L));
        assertThrows(ResourceNotFoundException.class, () -> files.downloadFile(file, 1L));
        lifecycle.retryIncomplete();
        assertNull(mapper(FileMapper.class).selectById(file));
        verify(isolation, never()).purgeFragments(anyLong());
    }

    /** 导出时先占位，后台上传期间不可见，并发请求不能创建第二个对象。 */
    @Test
    void exportReservesOneHiddenSlotAndPublishesOnce() throws Exception {
        long id = create(false, List.of(question(1)));
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            assertTrue(resume.await(10, TimeUnit.SECONDS));
            return null;
        }).when(storage).upload(anyString(), any(InputStream.class), eq("text/html"), anyLong());
        var request = new RubricGenerateRequest();
        request.setRubricId(id);
        var pool = Executors.newSingleThreadExecutor();
        try {
            var first = pool.submit(() -> rubrics.generateHtml(request, 1L));
            assertTrue(started.await(10, TimeUnit.SECONDS));
            assertTrue(files.getUserFiles(1L).isEmpty());
            assertTrue(files.getClassPublicFiles(2L).isEmpty());
            assertEquals(409, rubrics.generateHtml(request, 1L).getCode());
            resume.countDown();
            var published = first.get(10, TimeUnit.SECONDS);
            assertEquals(200, published.getCode());
            assertEquals("/api/files/download/" + published.getData().getFileId(), published.getData().getDownloadUrl());
            assertEquals(1, files.getUserFiles(1L).size());
            assertEquals(1, files.getClassPublicFiles(2L).size());
            verify(storage, times(1)).upload(anyString(), any(InputStream.class), eq("text/html"), anyLong());
        } finally {
            resume.countDown();
            pool.shutdownNow();
        }
    }

    /** 上传期间修改试卷，旧导出不得发布，清理失败保留待办，再次扫描后可导出新版。 */
    @Test
    void changedPaperCancelsInFlightExportAndRetriesCleanup() {
        long id = create(false, List.of(question(1)));
        var request = new RubricGenerateRequest();
        request.setRubricId(id);
        doAnswer(call -> {
            assertEquals(200, rubrics.appendQuestions(id, List.of(question(2)), 1L).getCode());
            return null;
        }).doNothing().when(storage).upload(anyString(), any(InputStream.class), eq("text/html"), anyLong());
        doThrow(new IllegalStateException("模拟对象清理超时")).doNothing().when(storage).deleteOrThrow(anyString());
        assertEquals(409, rubrics.generateHtml(request, 1L).getCode());
        assertTrue(files.getUserFiles(1L).isEmpty());
        assertEquals(2, jdbc.queryForObject("SELECT processing_status FROM file", Integer.class));
        // 清理暂时失败时允许重新生成，较晚完成的清理不能删除新文件。
        long replacement = export(id);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM file", Integer.class));
        assertEquals(replacement, files.getUserFiles(1L).get(0).getId());
        lifecycle.retryIncomplete();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM file", Integer.class));
        assertEquals(replacement, jdbc.queryForObject("SELECT id FROM file", Long.class));
        assertEquals(1L, jdbc.queryForObject("SELECT source_version FROM file", Long.class));
    }

    /** 普通文件仍按所有者当前班级授权。撤回立即生效，失败清理可重试且不掺入 HTML。 */
    @Test
    void originalsKeepOwnerClassAndManualDeletionRetries() {
        jdbc.update("INSERT INTO file(id,user_id,file_name,minio_key) VALUES "
                + "(41,1,'a.pdf','test/41'),(42,1,'b.pdf','test/42'),(43,2,'c.pdf','test/43')");
        assertEquals(2, files.getClassPublicFiles(2L).size());
        assertTrue(files.getClassPublicFiles(3L).isEmpty());
        doThrow(new IllegalStateException("模拟向量清理失败")).doNothing().when(isolation).purgeFragments(41L);
        files.deleteFile(41L, 1L);
        assertEquals(1, inTransaction(() -> files.batchDeleteFiles(List.of(42L, 42L, 43L), 1L)));
        assertTrue(files.getClassPublicFiles(2L).isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> files.downloadFile(41L, 1L));
        lifecycle.retryIncomplete();
        assertNotNull(mapper(FileMapper.class).selectById(41L));
        assertNull(mapper(FileMapper.class).selectById(42L));
        assertNotNull(mapper(FileMapper.class).selectById(43L));
        lifecycle.retryIncomplete();
        verify(isolation, times(2)).purgeFragments(41L);
        assertNull(mapper(FileMapper.class).selectById(41L));
    }

    /** 并发改为同一学号只允许一个成功。注销后可多次复用同一个学号和用户名。 */
    @Test
    void activeStudentNumberIsUniqueThroughConcurrentEditsAndReuse() throws Exception {
        var admin = new AdminUserServiceImpl(mapper(UserMapper.class), mapper(ClassMapper.class));
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var results = List.of(1L, 2L).stream().map(user -> pool.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                var request = new AdminUserUpdateRequest();
                request.setStudentNo("shared-number");
                try {
                    return inTransaction(() -> { admin.update(user, request); return 1; });
                } catch (IllegalArgumentException conflict) {
                    assertTrue(conflict.getMessage().contains("学号"));
                    return 0;
                }
            })).toList();
            start.countDown();
            assertEquals(1, results.get(0).get(12, TimeUnit.SECONDS) + results.get(1).get(12, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user WHERE student_no='shared-number'", Integer.class));
        for (int i = 0; i < 2; i++) {
            jdbc.update("UPDATE user SET deleted=1 WHERE student_no='003'");
            jdbc.update("INSERT INTO user(username,password_hash,student_no) VALUES('丙','test','003')");
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user WHERE active_student_no='003'", Integer.class));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM user WHERE student_no='003'", Integer.class));
    }

    /** 作答使用打开时的版本，网络重试不重复计数。后续改题不能混入历史图片和答案。 */
    @Test
    void practiceAttemptsAreIdempotentAndKeepTheWholeSnapshot() throws Exception {
        long id = create(false, List.of(withDiagram()));
        var initial = snapshot(id);
        var item = initial.questions().get(0);
        var request = wrong(item);
        request.setUserAnswer("A");
        request.setVersion(initial.version());
        request.setAttemptId("first-attempt");
        assertEquals(200, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        assertEquals(200, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        request.setUserAnswer("B");
        assertEquals(409, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        request.setUserAnswer("A");
        item.setQuestionText("第二版题目");
        item.setAnswer("A");
        item.getResources().get(0).setUrl("https://example.invalid/question-image-persistent/v2.png");
        assertEquals(200, rubrics.batchSaveQuestions(id, initial.questions(), 1L, initial.version()).getCode());
        assertEquals(200, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        request.setAttemptId("another-attempt");
        assertEquals(409, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        var card = mistakes.getWrongQuestions(2L, 1, 20).getData().getList().get(0);
        assertEquals(1, card.getWrongCount());
        assertEquals("第1题：x < 2", card.getQuestionText());
        assertEquals("B", card.getAnswer());
        assertEquals(0L, card.getSourceVersion());
        assertTrue(card.getResources().get(0).getUrl().endsWith("/v1.png"));
        assertFalse(new ObjectMapper().findAndRegisterModules().writeValueAsString(card).contains("resourceSnapshotJson"));
        request.setVersion(1L);
        assertEquals(400, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        request.setUserAnswer("B");
        assertEquals(200, inTransaction(() -> mistakes.addWrongQuestion(request, 2L)).getCode());
        card = mistakes.getWrongQuestions(2L, 1, 20).getData().getList().get(0);
        assertEquals(2, card.getWrongCount());
        assertEquals("第二版题目", card.getQuestionText());
        assertEquals(1L, card.getSourceVersion());
        assertTrue(card.getResources().get(0).getUrl().endsWith("/v2.png"));
        jdbc.update("UPDATE wrong_question SET resource_snapshot_json=NULL,source_version=NULL");
        assertTrue(mistakes.getWrongQuestions(2L, 1, 20).getData().getList().get(0).getResources().isEmpty());
    }

    /** 和前端同一题库样本对照，两个选项正文相同时检查 HTML 能否唯一判分。 */
    @Test
    void htmlDisablesAmbiguousChoice() throws Exception {
        AiRubric item = question(1);
        item.setOptions(new String[]{"A. 蓝色", "B. 蓝色"});
        item.setAnswer("蓝色");
        long id = create(false, List.of(item));
        export(id);
        var submission = wrong(snapshot(id).questions().get(0));
        submission.setUserAnswer("A");
        submission.setVersion(0L);
        assertEquals(400, inTransaction(() -> mistakes.addWrongQuestion(submission, 1L)).getCode());
        var payload = org.mockito.ArgumentCaptor.forClass(InputStream.class);
        verify(storage).upload(anyString(), payload.capture(), eq("text/html"), anyLong());
        String html = new String(payload.getValue().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("data-question-index=\"0\" data-answer=\"\""));
        assertTrue(html.contains("参考答案无法匹配选项"));
    }

    /** 当前班级编号优先于旧名称，禁止把其他班级名称或编号作为共享凭据。 */
    @Test
    void omittedVisibilityKeepsPapersPrivate() {
        RubricRequest request = new RubricRequest();
        request.setTitle("个人练习");
        request.setClassName("一班");
        request.setCreateId(1L);
        assertEquals(200, rubrics.addRubric(request).getCode());
        assertTrue(rubrics.getPublicRubrics(2L).getData().isEmpty());
        assertEquals(1, jdbc.queryForObject("SELECT is_private FROM rubric", Integer.class));
    }

    /** 主动发布时必须核对当前班级主键。 */
    @Test
    void newSharesAcceptStableMembershipAndRejectMisdirectedNames() {
        RubricRequest request = new RubricRequest();
        request.setTitle("数学 & 物理");
        request.setClassName("二班");
        request.setIsPrivate(false);
        request.setCreateId(1L);
        assertEquals(409, rubrics.addRubric(request).getCode());
        request.setClassId(2);
        assertEquals(409, rubrics.addRubric(request).getCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM rubric", Integer.class));
        request.setClassId(1);
        request.setClassName("改名前的名称");
        assertEquals(200, rubrics.addRubric(request).getCode());
        var saved = rubrics.getPublicRubrics(2L).getData().get(0);
        assertEquals("一班", saved.getClassName());
        assertEquals("数学 & 物理", pkqb.pojo.vo.RubricView.from(saved).title());
        assertTrue(rubrics.getPublicRubrics(3L).getData().isEmpty());
        assertEquals(1, rubrics.shareClass(1L).getId());
    }

    /** 旧版私有卷允许保留未匹配名称。再次公开时必须明确绑定本班。 */
    @Test
    void unpublishedLegacyPapersRequireValidClassWhenShared() {
        RubricRequest request = new RubricRequest();
        request.setTitle("私人资料");
        request.setClassName("历史班级");
        request.setIsPrivate(true);
        request.setCreateId(1L);
        assertEquals(200, rubrics.addRubric(request).getCode());
        var saved = rubrics.getRubricsByUserId(1L).getData().get(0);
        assertNull(saved.getClassId());
        RubricUpdateRequest change = new RubricUpdateRequest();
        change.setId(saved.getId());
        change.setIsPrivate(false);
        assertEquals(409, inTransaction(() -> rubrics.updateRubric(change, 1L)).getCode());
        change.setClassId(2);
        assertEquals(409, inTransaction(() -> rubrics.updateRubric(change, 1L)).getCode());
        change.setClassId(1);
        assertEquals(200, inTransaction(() -> rubrics.updateRubric(change, 1L)).getCode());
        assertEquals(1, rubrics.getPublicRubrics(2L).getData().size());
        jdbc.update("UPDATE user SET class_id=NULL WHERE id=1");
        assertNull(rubrics.shareClass(1L));
    }

    /** 一次保存中的同图仅转存一次，失败不发布临时地址，也不修改原图。 */
    @Test
    void paperImagesAreDurableDeduplicatedAndRetryable() {
        var first = question(1);
        var a = new AiRubric.AiResource();
        var b = new AiRubric.AiResource();
        a.setType("question_image");
        b.setType("explanation_image");
        String key = "question-image/1/draft.png";
        String url = "https://example.invalid/" + key;
        a.setUrl(url);
        b.setUrl(url);
        first.setResources(List.of(a, b));
        when(storage.extractObjectKeyFromUrl(url)).thenReturn(key);
        when(storage.downloadLimited(eq(key), anyInt())).thenThrow(new IllegalStateException("存储不可用"))
                .thenReturn(new OssService.OssFileData(new byte[]{1, 2}, "image/png"));
        when(storage.getPublicUrl(startsWith("question-image-persistent/")))
                .thenAnswer(invocation -> "https://example.invalid/" + invocation.getArgument(0));
        var request = new RubricRequest();
        request.setTitle("图文题");
        request.setClassName("一班");
        request.setCreateId(1L);
        request.setRubrics(List.of(first));
        assertEquals(503, rubrics.addRubric(request).getCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM rubric", Integer.class));
        assertEquals(url, a.getUrl());
        assertEquals(200, rubrics.addRubric(request).getCode());
        assertEquals(a.getUrl(), b.getUrl());
        assertTrue(a.getUrl().contains("question-image-persistent/"));
        var saved = snapshot(jdbc.queryForObject("SELECT MAX(id) FROM rubric", Long.class));
        assertEquals(2, saved.questions().get(0).getResources().size());
        verify(storage, times(2)).downloadLimited(eq(key), eq(8 * 1024 * 1024));
        verify(storage).upload(startsWith("question-image-persistent/"), any(InputStream.class), eq("image/png"), eq(2L));
        verify(storage, never()).delete(anyString());
    }

    /** 资源已转存但共享条件冲突时，清理本次新副本，保留原始请求以便用户改为私有后重试。 */
    @Test
    void rolledBackImageWritesCleanOnlyNewObjects() {
        var first = question(1);
        var pic = new AiRubric.AiResource();
        pic.setType("question_image");
        pic.setUrl("https://example.invalid/original.png");
        first.setResources(List.of(pic));
        when(storage.extractObjectKeyFromUrl(pic.getUrl())).thenReturn("question-image/2/q.png", "question-image/1/q.png");
        when(storage.downloadLimited(eq("question-image/1/q.png"), anyInt()))
                .thenReturn(new OssService.OssFileData(new byte[]{1, 2}, "image/png"));
        when(storage.getPublicUrl(anyString())).thenReturn("https://example.invalid/new.png");
        var request = new RubricRequest();
        request.setTitle("图文题");
        request.setClassName("二班");
        request.setIsPrivate(false);
        request.setCreateId(1L);
        request.setRubrics(List.of(first));
        assertEquals(400, rubrics.addRubric(request).getCode());
        verify(storage, never()).downloadLimited(anyString(), anyInt());
        assertEquals(409, rubrics.addRubric(request).getCode());
        verify(storage).delete(startsWith("question-image-persistent/"));
        assertEquals("https://example.invalid/original.png", pic.getUrl());
    }

    /** 历史外部图片仍可随原卷查看，导出不在服务器请求外部地址，并向用户报告缺图。 */
    @Test
    void externalMediaDoesNotTriggerRemoteReadsDuringExport() {
        var item = question(1);
        var pic = new AiRubric.AiResource();
        pic.setType("explanation_image");
        pic.setUrl("https://example.invalid/legacy.png");
        item.setResources(List.of(pic));
        long id = create(true, List.of(item));
        var request = new RubricGenerateRequest();
        request.setRubricId(id);
        var result = rubrics.generateHtml(request, 1L);
        assertEquals(200, result.getCode());
        assertTrue(result.getMessage().contains("1 张图片"));
        verify(storage, never()).downloadLimited(anyString(), anyInt());
    }

    /** 已确认头像重复提交不误删，回滚保留旧对象，提交后仅清理本人曾经使用的头像。 */
    @Test
    void avatarCleanupIsIdempotentAndRunsOnlyAfterCommit() {
        var service = new UserServiceImpl(mapper(UserMapper.class), mapper(ClassMapper.class), null, storage, null);
        String last = "avatar/1/12345";
        String next = "avatar/1/new-image";
        jdbc.update("UPDATE user SET avatar_url=? WHERE id=1", last);
        when(storage.getPublicUrl(anyString())).thenAnswer(invocation -> "https://example.invalid/" + invocation.getArgument(0));
        assertTrue(inTransaction(() -> service.updateAvatar(1L, last)).endsWith(last));
        assertThrows(IllegalArgumentException.class, () -> service.updateAvatar(1L, "avatar/2/1234"));
        transactions.executeWithoutResult(tx -> {
            service.updateAvatar(1L, next);
            tx.setRollbackOnly();
        });
        assertEquals(last, mapper(UserMapper.class).selectById(1L).getAvatarUrl());
        verify(storage, never()).delete(anyString());
        inTransaction(() -> service.updateAvatar(1L, next));
        inTransaction(() -> service.updateAvatar(1L, next));
        verify(storage).delete(last);
        verify(storage, never()).delete(next);
    }
}
