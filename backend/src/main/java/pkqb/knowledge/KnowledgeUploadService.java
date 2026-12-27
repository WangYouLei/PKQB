package pkqb.knowledge;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import pkqb.common.Result;
import pkqb.documents.FileLifecycle;
import pkqb.enums.FileProcessingStatus;
import pkqb.mapper.FileMapper;
import pkqb.pojo.entity.FileEntity;
import pkqb.service.OssService;
import pkqb.service.RagDataIsolationService;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** 知识库原件与向量的发布和失败补偿。数据库记录先隐藏，所有分片成功才发布。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class KnowledgeUploadService {
    /** 记录文件归属、可见性及处理状态。 */
    private final FileMapper fileMapper;
    /** 存放原始文档。 */
    private final OssService ossService;
    /** 文档片段向量存储。 */
    private final VectorStore vectorStore;
    /** 构建隔离元数据，按文件清理索引。 */
    private final RagDataIsolationService ragDataIsolationService;
    /** 文件的条件发布及持久清理。 */
    private final FileLifecycle lifecycle;

    /**
     * 先检查整份正文的片段数量，上传原件后按顺序写入索引。任何批次失败都会撤回中间记录。
     * @param file 已暂存的原件
     * @param userId 上传者主键
     * @param content 已提取的完整正文
     * @param beforeBatch 每次向量写入前检查租约和剩余额度，拒绝时抛出异常
     * @param publish 全部向量就绪后在同一事务中发布文件和任务结果
     * @return 写入结果或可展示的失败提示
     */
    public Result<String> publish(MultipartFile file, Long userId, String content, Runnable beforeBatch,
                                  BiConsumer<Long, String> publish) {
        if (content == null || content.isBlank()) return Result.error("文档内容为空");
        return publishPages(file, userId, List.of(content), beforeBatch, publish);
    }

    /**
     * 保留可验证的页码，不合并相邻 PDF 页。其他文档只标记片段序号。
     * @param file 用户提交的原始文档
     * @param userId 资料所有者账号
     * @param pages 按版面提取的正文，PDF 按页保留空位
     * @param beforeBatch 每批写入前检查授权和调用预算
     * @param publish 成功写入后原子发布文件和任务状态
     * @return 发布结果或失败提示
     */
    public Result<String> publishPages(MultipartFile file, Long userId, List<String> pages, Runnable beforeBatch,
                                       BiConsumer<Long, String> publish) {
        String filename = file.getOriginalFilename();
        if (filename == null || pages == null || pages.isEmpty()) return Result.error("文档内容为空");
        boolean pdf = filename.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf");
        List<Part> parts = new ArrayList<>();
        try {
            for (int i = 0; i < pages.size(); i++) {
                for (String text : KnowledgeChunks.split(pages.get(i))) {
                    if (parts.size() >= KnowledgeChunks.MAX_CHUNKS) throw new KnowledgeChunks.TooManyChunks();
                    parts.add(new Part(text, pdf ? i + 1 : null));
                }
            }
        } catch (KnowledgeChunks.TooManyChunks ex) {
            return Result.error(400, ex.getMessage());
        }
        if (parts.isEmpty()) return Result.error(400, "文档中没有可索引的内容");
        String extension = filename.contains(".") ? filename.substring(filename.lastIndexOf('.')) : "";
        FileEntity record = new FileEntity();
        record.setUserId(userId);
        record.setFileName(filename);
        record.setMinioKey("knowledge/" + userId + "/" + UUID.randomUUID() + extension);
        record.setIsPrivate(true);
        record.setProcessingStatus(FileProcessingStatus.INDEXING.code());
        record.setCreateTime(LocalDateTime.now());
        fileMapper.insert(record);
        try {
            try (InputStream input = file.getInputStream()) {
                ossService.upload(record.getMinioKey(), input, file.getContentType(), file.getSize());
            }
            writeBatches(parts, record, beforeBatch);
            Result<String> result = Result.success("成功上传文件并添加到向量数据库，共处理了 " + parts.size() + " 个文档片段");
            publish.accept(record.getId(), result.getData());
            return result;
        } catch (Exception ex) {
            log.warn("知识库写入失败，开始清理 fileId={}，异常类型={}", record.getId(), ex.getClass().getSimpleName());
            lifecycle.abandon(record);
            return Result.error("知识库写入失败，文件未发布，请重新上传");
        }
    }

    /**
     * 单条索引原文。
     * @param text 切分后的原文
     * @param page PDF 页码，从 1 开始，无法定位页码的文档为空
     */
    private record Part(String text, Integer page) { }

    /** 逐批创建带文件归属和原文序号的文档，避免一次性构造所有片段的元数据。 */
    private void writeBatches(List<Part> parts, FileEntity file, Runnable beforeBatch) {
        var common = new HashMap<>(ragDataIsolationService.buildUploadMetadata(file.getUserId(), file.getId()));
        common.put(KnowledgeRetrieval.SOURCE, file.getFileName());
        common.put(KnowledgeRetrieval.VERSION, MaterialVersion.of(file));
        for (int start = 0; start < parts.size(); start += KnowledgeChunks.BATCH_SIZE) {
            int end = Math.min(start + KnowledgeChunks.BATCH_SIZE, parts.size());
            List<Document> batch = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                var metadata = new HashMap<>(common);
                metadata.put(KnowledgeRetrieval.CHUNK, index + 1);
                var part = parts.get(index);
                if (part.page() != null) metadata.put(KnowledgeRetrieval.PAGE, part.page());
                batch.add(new Document(part.text(), metadata));
            }
            beforeBatch.run();
            vectorStore.add(batch);
            log.debug("知识库已写入 fileId={}，进度={}/{}", file.getId(), end, parts.size());
        }
    }
}
