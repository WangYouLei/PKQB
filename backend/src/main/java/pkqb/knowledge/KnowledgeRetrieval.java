package pkqb.knowledge;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import pkqb.service.DashScopeRerankService;
import pkqb.service.RagDataIsolationService;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 知识库问答和解题共用的检索流程。只有通过当前文件权限检查的片段可以交给精排服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeRetrieval {
    /** 已核验的文件名元数据，历史向量在权限检查时补齐。 */
    public static final String SOURCE = "source";
    /** 文件内从 1 开始的片段序号，老索引可能不存在。 */
    public static final String CHUNK = "chunkNumber";
    /** 上传时实际提取到的 PDF 页码。 */
    public static final String PAGE = "pageNumber";
    /** 文件原件的稳定版本，避免引用被后来的文件替换。 */
    public static final String VERSION = "materialVersion";
    /** 向量召回上限。 */
    private static final int CANDIDATES = 20;
    /** 最终提供给模型的证据条数上限。 */
    private static final int RESULTS = 5;
    /** 向量相似度阈值。 */
    private static final double THRESHOLD = 0.5;

    private final VectorStore vectorStore;
    private final RagDataIsolationService isolation;
    private final DashScopeRerankService reranker;

    /**
     * 通过权限核验的知识片段。
     * @param fileId 源文件主键
     * @param source 数据库中的当前文件名
     * @param chunk 文件内片段序号，历史数据可能为空
     * @param page 原始 PDF 页码，非分页文本或旧索引为空
     * @param version 检索时实际可访问的原件版本
     * @param text 文本片段原文
     */
    public record Evidence(long fileId, String source, Integer chunk, String text, Integer page, String version) {
        /** 将单个片段转为带来源的上下文，文件名不能引入额外行。 */
        String format() {
            String name = source.replace('\n', ' ').replace('\r', ' ');
            return "【来源: " + name + (page == null ? "" : " · 第 " + page + " 页")
                    + (chunk == null ? "" : " · 片段 " + chunk) + "】\n" + text;
        }
    }

    /** 召回、验证并精排同一批资料，检索服务不可用时仍允许模型根据题干作答。 */
    public List<Evidence> search(Long userId, String query) {
        if (userId == null || query == null || query.isBlank()) return List.of();
        try {
            SearchRequest request = SearchRequest.builder().query(query).topK(CANDIDATES)
                    .similarityThreshold(THRESHOLD).filterExpression(isolation.buildFilterExpression(userId)).build();
            List<Document> found = vectorStore.similaritySearch(request);
            if (found == null || found.isEmpty()) {
                log.info("[知识检索] 未命中，userId={}", userId);
                return List.of();
            }
            List<Document> allowed = isolation.filterAvailable(userId, found);
            if (allowed.isEmpty()) {
                log.info("[知识检索] 无可见片段，userId={}，候选数={}", userId, found.size());
                return List.of();
            }
            List<Evidence> result = reranker.rerank(query, allowed, RESULTS).stream().limit(RESULTS)
                    .map(this::evidence).filter(Objects::nonNull).toList();
            log.debug("知识检索 candidates={} visible={} returned={}", found.size(), allowed.size(), result.size());
            return result;
        } catch (RuntimeException ex) {
            log.warn("[知识检索] 检索失败，userId={}，异常类型={}", userId, ex.getClass().getSimpleName());
            return List.of();
        }
    }

    /** 统一读取新旧索引，无法识别的序号不参与定位。 */
    private Evidence evidence(Document document) {
        var meta = document.getMetadata();
        String text = document.getText();
        if (text == null || text.isBlank()) return null;
        long fileId = Long.parseLong(meta.get("fileId").toString());
        String name = Objects.toString(meta.get(SOURCE), "资料 " + fileId);
        Object number = meta.get(CHUNK);
        Integer chunk = number instanceof Number n && n.intValue() > 0 ? n.intValue() : null;
        Integer page = meta.get(PAGE) instanceof Number n && n.intValue() > 0 ? n.intValue() : null;
        return new Evidence(fileId, name, chunk, text, page, Objects.toString(meta.get(VERSION), ""));
    }

    /** 组装同一格式的带来源上下文，未命中时返回空串。 */
    public String context(Long userId, String query) {
        return search(userId, query).stream().map(Evidence::format).collect(Collectors.joining("\n\n---\n\n"));
    }
}
