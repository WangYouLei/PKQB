package pkqb.knowledge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.mock.web.MockMultipartFile;
import pkqb.documents.FileLifecycle;
import pkqb.enums.FileProcessingStatus;
import pkqb.knowledge.KnowledgeRetrieval;
import pkqb.mapper.FileMapper;
import pkqb.mapper.UserMapper;
import pkqb.service.DashScopeRerankService;
import pkqb.service.OssService;
import pkqb.service.impl.RagDataIsolationServiceImpl;
import pkqb.support.DatabaseFixture;
import pkqb.util.FileMedia;
import redis.clients.jedis.JedisPooled;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证上传任务的暂存、分批写入、失败补偿和检索权限。 */
class KnowledgeUploadTest extends DatabaseFixture {

    /** 向量库边界，仅记录写入批次。 */
    private final VectorStore vectors = mock(VectorStore.class);
    /** 模拟对象存储，不使用外部账号。 */
    private final OssService storage = mock(OssService.class);
    /** 模拟知识库原文件，保留 PDF 文件名、类型和字节。 */
    private final MockMultipartFile file = new MockMultipartFile("file", "lecture.pdf", "application/pdf",
            new byte[]{1, 2, 3, 4});
    /** 文件可用性过滤，使用实际数据库。 */
    private RagDataIsolationServiceImpl isolation;
    /** 文档发布和补偿逻辑。 */
    private KnowledgeUploadService publisher;
    /** 主动删除与失败发布共用的清理流程。 */
    private FileLifecycle lifecycle;

    /** 使用真实分词、文档分组和权限查询，模拟 Redis 和向量写入。 */
    @BeforeEach
    void configureUpload() {
        isolation = spy(new RagDataIsolationServiceImpl(mapper(UserMapper.class), mapper(FileMapper.class),
                mock(JedisPooled.class)));
        lifecycle = new FileLifecycle(mapper(FileMapper.class), storage, isolation);
        publisher = new KnowledgeUploadService(mapper(FileMapper.class), storage, vectors, isolation, lifecycle);
    }

    /** 测试发布回调，只在全部批次已写入后将文件改为可见。 */
    private pkqb.common.Result<String> publish(String content) {
        return publisher.publish(file, 1L, content, () -> { }, (id, message) -> assertTrue(lifecycle.publish(id)));
    }

    /** 题头、短公式和不同系统的换行均不丢失，长段窗口不会切断补充平面字符。 */
    @Test
    void keepsShortParagraphsAndBoundsTokenizerInput() {
        assertEquals(List.of("题头", "A", "答案"), KnowledgeChunks.split("题头\r\n\r\nA\r\r答案"));
        String text = "a".repeat(11_999) + "📘" + "b".repeat(501);
        assertEquals(text, String.join("", KnowledgeChunks.split(text)));
    }

    /** 总批次超限时，在申请对象、建立文件记录和调用向量模型之前返回。 */
    @Test
    void rejectsExcessiveFragmentsBeforeSideEffects() {
        String input = "标题\n\n".repeat(KnowledgeChunks.MAX_CHUNKS);
        assertEquals(KnowledgeChunks.MAX_CHUNKS, KnowledgeChunks.split(input).size());
        var result = publish(input + "尾部");
        assertEquals(400, result.getCode());
        assertTrue(result.getMessage().contains("拆分"));
        verifyNoInteractions(storage, vectors);
        assertEquals(0, mapper(FileMapper.class).selectCount(null));
    }

    /** 首批之后失去任务租约时不能发出第二批，也不能把已有片段发布给检索端。 */
    @Test
    void lostLeaseAbortsBeforeNextBatch() {
        var checkpoint = mock(Runnable.class);
        doNothing().doThrow(new IllegalStateException("租约已过期")).when(checkpoint).run();
        doNothing().when(isolation).purgeFragments(anyLong());
        var result = publisher.publish(file, 1L, "小节\n\n".repeat(11), checkpoint,
                (id, message) -> fail("已失去租约的任务不能发布"));
        assertNotEquals(200, result.getCode());
        verify(checkpoint, times(2)).run();
        verify(vectors).add(anyList());
        verify(isolation).purgeFragments(anyLong());
        assertEquals(0, mapper(FileMapper.class).selectCount(null));
    }

    /** 即使中间有空白页也保留真实页码，替换对象后旧片段不能继续引用。 */
    @Test
    void pageNumbersPrivateIndexAndReplacedObject() {
        List<Document> items = new ArrayList<>();
        doAnswer(call -> { items.addAll(call.getArgument(0)); return null; }).when(vectors).add(anyList());
        var result = publisher.publishPages(file, 1L, List.of("第一道练习题", "", "第三页解析"),
                () -> { }, (id, message) -> assertTrue(lifecycle.publish(id)));
        assertEquals(200, result.getCode());
        assertEquals(2, items.size());
        assertEquals(3, items.get(1).getMetadata().get(KnowledgeRetrieval.PAGE));
        assertEquals(true, items.get(0).getMetadata().get("isPrivate"));
        assertEquals(2, isolation.filterAvailable(1L, items).size());
        jdbc.update("UPDATE file SET minio_key='knowledge/1/replacement.pdf'");
        assertTrue(isolation.filterAvailable(1L, items).isEmpty());
    }

    /** 第 2 批写入失败且首次清理失败时，残留文件不可检索，补偿成功后移除记录。 */
    @Test
    void secondBatchFailureIsHiddenAndRetriedByFileId() {
        List<Document> partial = new ArrayList<>();
        doAnswer(call -> {
            List<Document> batch = call.getArgument(0);
            if (!partial.isEmpty()) throw new IllegalStateException("模拟第二批失败");
            partial.addAll(batch);
            assertEquals("lecture.pdf", batch.get(0).getMetadata().get("source"));
            assertEquals(1, batch.get(0).getMetadata().get("chunkNumber"));
            assertTrue(isolation.filterAvailable(1L, batch).isEmpty());
            return null;
        }).when(vectors).add(anyList());
        doThrow(new IllegalStateException("模拟索引延时")).doNothing().when(isolation).purgeFragments(anyLong());
        var result = publish("这一段有足够多的字符可用于切分并进入向量索引。\n\n".repeat(12));
        assertNotEquals(200, result.getCode());
        assertEquals(10, partial.size());
        var record = mapper(FileMapper.class).selectOne(null);
        assertEquals(FileProcessingStatus.CLEANUP_PENDING.code(), record.getProcessingStatus());
        verify(vectors, times(2)).add(anyList());
        verify(isolation).purgeFragments(record.getId());
        verify(storage).deleteOrThrow(record.getMinioKey());
        assertTrue(isolation.filterAvailable(1L, partial).isEmpty());
        assertTrue(isolation.filterAvailable(2L, partial).isEmpty());
        lifecycle.retryIncomplete();
        assertNull(mapper(FileMapper.class).selectById(record.getId()));
        verify(isolation, times(2)).purgeFragments(record.getId());
        assertTrue(isolation.filterAvailable(1L, partial).isEmpty());
    }

    /** 片段必须与当前文件、所属账号、班级及可见性匹配，原件与导出文件不能混淆。 */
    @Test
    void onlyPublishedCurrentClassDocumentsAreReadable() {
        assertEquals(200, publish("一份可供同班同学检索的课堂资料，测试文档已完整写入。").getCode());
        var record = mapper(FileMapper.class).selectOne(null);
        assertEquals("lecture.pdf", record.getFileName());
        assertEquals("application/pdf", FileMedia.contentType(record));
        var valid = new Document("片段", isolation.buildUploadMetadata(1L, record.getId()));
        var candidates = List.of(valid, new Document("错误归属", isolation.buildUploadMetadata(2L, record.getId())),
                new Document("已删除", isolation.buildUploadMetadata(1L, 888L)),
                new Document("无元数据"), new Document("损坏", Map.of("fileId", "x")));
        assertTrue(record.getIsPrivate());
        assertTrue(isolation.filterAvailable(2L, candidates).isEmpty());
        jdbc.update("UPDATE file SET is_private=0");
        var visible = isolation.filterAvailable(2L, candidates);
        assertEquals(List.of(valid.getId()), visible.stream().map(Document::getId).toList());
        assertEquals("lecture.pdf", visible.get(0).getMetadata().get("source"));
        assertFalse(valid.getMetadata().containsKey("source"));
        assertTrue(isolation.filterAvailable(3L, candidates).isEmpty());
        jdbc.update("UPDATE file SET is_private=1");
        assertTrue(isolation.filterAvailable(2L, candidates).isEmpty());
        assertEquals(List.of(valid.getId()), isolation.filterAvailable(1L, candidates).stream().map(Document::getId).toList());
        jdbc.update("UPDATE file SET is_private=0, rubric_id=42");
        assertTrue(isolation.filterAvailable(1L, candidates).isEmpty());
        assertEquals("text/html", FileMedia.contentType(mapper(FileMapper.class).selectById(record.getId())));
    }

    /** 旧向量随文件改名展示新名称，无权的片段不进入精排服务。 */
    @Test
    void retrievalRechecksVisibilityAndUsesCurrentSource() {
        assertEquals(200, publish("含有足够字符、可以分段的课程讲义资料，用于测试。").getCode());
        var record = mapper(FileMapper.class).selectOne(null);
        var old = new Document("片段", isolation.buildUploadMetadata(1L, record.getId()));
        var stale = new Document("旧记录", isolation.buildUploadMetadata(1L, 999L));
        var rank = mock(DashScopeRerankService.class);
        when(vectors.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(old, stale));
        when(rank.rerank(eq("提问"), anyList(), eq(5))).thenAnswer(call -> {
            List<Document> allowed = call.getArgument(1);
            assertEquals(1, allowed.size());
            return allowed;
        });
        var search = new KnowledgeRetrieval(vectors, isolation, rank);
        jdbc.update("UPDATE file SET file_name='新版讲义.pdf',is_private=0");
        assertEquals("【来源: 新版讲义.pdf】\n片段", search.context(2L, "提问"));
        jdbc.update("UPDATE file SET is_private=1");
        assertTrue(search.search(2L, "提问").isEmpty());
        verify(rank, times(1)).rerank(anyString(), anyList(), anyInt());
        when(vectors.similaritySearch(any(SearchRequest.class))).thenThrow(new IllegalStateException());
        assertEquals("", search.context(1L, "提问"));
    }
}
