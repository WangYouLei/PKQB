package pkqb.documents;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pkqb.common.Result;
import pkqb.enums.FileProcessingStatus;
import pkqb.mapper.FileMapper;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.paper.PaperAccess;
import pkqb.pojo.dto.RubricGenerateRequest;
import pkqb.pojo.dto.RubricGenerateResponse;
import pkqb.pojo.entity.FileEntity;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.service.NotificationService;
import pkqb.service.OssService;
import pkqb.service.QuestionResourceService;
import pkqb.util.HtmlEscapeUtil;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 导出任务使用两个短事务，渲染、网络和通知均在事务之外执行。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaperExportService {
    /** 锁定原卷和读取授权信息。 */
    private final RubricMapper papers;
    /** 读取当时有效的全部题目。 */
    private final QuestionMapper questions;
    /** 通过唯一索引保留每人每卷一份的导出位置。 */
    private final FileMapper files;
    /** 获取导出人当前所属班级。 */
    private final UserMapper users;
    /** 批量加载题目资源，避免渲染时跨版本读取。 */
    private final QuestionResourceService resources;
    /** 受限的 HTML 渲染器。 */
    private final PaperHtmlRenderer renderer;
    /** 保存导出成品。 */
    private final OssService storage;
    /** 持久记录发布状态和未完成清理。 */
    private final FileLifecycle lifecycle;
    /** 成功提交后的通知通道。 */
    private final NotificationService notifications;
    /** 控制占位和条件发布的事务边界。 */
    private final TransactionTemplate transactions;

    /**
     * 同一版本的导出输入，生命周期仅限本次请求。
     * @param paper 原卷及当时的授权状态
     * @param items 带有完整配图列表的题目
     * @param file 当前生成标识，对应唯一的文件主键和对象键
     */
    private record Draft(RubricEntity paper, List<QuestionEntity> items, FileEntity file) {
    }

    /** 导出原卷。并发重复或导出期原卷变更时返回业务冲突，未完成的产物不会被列出。 */
    public Result<RubricGenerateResponse> export(RubricGenerateRequest request, Long userId) {
        Draft draft;
        try {
            draft = transactions.execute(tx -> reserve(request, userId));
        } catch (DuplicateKeyException conflict) {
            return Result.error(409, "本卷已导出或正在处理，请刷新文件列表");
        }
        if (draft == null) return Result.error(409, "本卷已导出或正在处理，请刷新文件列表");
        FileEntity file = draft.file();
        ExportImages images = new ExportImages(storage);
        try {
            byte[] html = renderer.render(draft.paper(), draft.items(), images).getBytes(StandardCharsets.UTF_8);
            storage.upload(file.getMinioKey(), new ByteArrayInputStream(html), "text/html", html.length);
            if (!Boolean.TRUE.equals(transactions.execute(tx -> publishCurrent(draft)))) {
                lifecycle.abandon(file);
                return Result.error(409, "导出期间原卷或权限已变化，请重新生成");
            }
        } catch (RuntimeException failure) {
            lifecycle.abandon(file);
            throw failure;
        }
        RubricGenerateResponse response = new RubricGenerateResponse();
        response.setFileId(file.getId());
        response.setFileName(file.getFileName());
        response.setDownloadUrl("/api/files/download/" + file.getId());
        response.setCreateTime(file.getCreateTime());
        try {
            notifications.notifyHtmlGenerateComplete(userId, HtmlEscapeUtil.unescape(draft.paper().getTitle()));
        } catch (RuntimeException ex) {
            log.warn("导出已发布，通知发送失败，fileId={}", file.getId(), ex);
        }
        return Result.success(images.completionMessage(), response);
    }

    /** 先锁原卷读取一致快照，插入不可见占位。已有占位时不再触发渲染和上传。 */
    private Draft reserve(RubricGenerateRequest request, Long userId) {
        RubricEntity paper = papers.lockActive(request.getRubricId());
        if (!PaperAccess.canRead(users.selectById(userId), paper)) {
            throw new IllegalArgumentException("试卷不存在或无权导出");
        }
        if (files.selectCount(new LambdaQueryWrapper<FileEntity>()
                .eq(FileEntity::getRubricId, paper.getId()).eq(FileEntity::getUserId, userId)
                .in(FileEntity::getProcessingStatus, FileProcessingStatus.INDEXING.code(),
                        FileProcessingStatus.READY.code())) != 0) return null;
        FileEntity file = new FileEntity();
        file.setUserId(userId);
        file.setRubricId(paper.getId());
        file.setSourceVersion(paper.getQuestionVersion());
        file.setFileName(request.getFileName() != null && !request.getFileName().isBlank()
                ? request.getFileName() : HtmlEscapeUtil.unescape(paper.getTitle()) + ".html");
        file.setMinioKey("rubric/" + userId + "/" + UUID.randomUUID() + ".html");
        file.setIsPrivate(!Boolean.FALSE.equals(paper.getIsPrivate()) || paper.getClassId() == null
                || Boolean.TRUE.equals(request.getIsPrivate()));
        file.setProcessingStatus(FileProcessingStatus.INDEXING.code());
        file.setCreateTime(LocalDateTime.now());
        files.insert(file);
        List<QuestionEntity> items = questions.selectList(new LambdaQueryWrapper<QuestionEntity>()
                .eq(QuestionEntity::getRubricId, paper.getId()).eq(QuestionEntity::getDeleted, 0)
                .orderByAsc(QuestionEntity::getOrderIndex));
        var images = resources.getByQuestionIds(items.stream().map(QuestionEntity::getId).toList());
        items.forEach(item -> item.setResources(images.getOrDefault(item.getId(), List.of())));
        return new Draft(paper, List.copyOf(items), file);
    }

    /** 元数据修改不会递增题目版本，发布前还须核对标题、班级、可见性和当前读者权限。 */
    private boolean publishCurrent(Draft draft) {
        RubricEntity original = draft.paper();
        RubricEntity current = papers.lockActive(original.getId());
        return PaperAccess.canRead(users.selectById(draft.file().getUserId()), current)
                && Objects.equals(current.getQuestionVersion(), original.getQuestionVersion())
                && Objects.equals(current.getTitle(), original.getTitle())
                && Objects.equals(current.getClassId(), original.getClassId())
                && Objects.equals(current.getIsPrivate(), original.getIsPrivate())
                && lifecycle.publish(draft.file().getId());
    }
}
