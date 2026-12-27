package pkqb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pkqb.enums.FileProcessingStatus;
import pkqb.knowledge.KnowledgeRetrieval;
import pkqb.mapper.FileMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.entity.FileEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.service.RagDataIsolationService;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.json.Path2;
import redis.clients.jedis.search.FTSearchParams;
import redis.clients.jedis.search.SearchResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 知识库检索与文件状态隔离。
 * <p>Redis 向量索引按 userId、isPrivate 预筛选，fileId 用于分片清理和结果复核。
 * ID 按字符串写入 TAG 字段，classId 只记录上传时的班级，不参与当前权限判断。
 * <p>检索结果在重排和构建模型上下文前必须通过 {@link #filterAvailable}。
 * 该方法批量核对文件是否已发布、账号是否有效、上传者与请求者当前是否同班。
 * 权限变更尚未同步、文件删除或写入失败留下的片段都不允许进入回答。
 * 缺少文件或用户标识的历史数据需要从原文件重新索引。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagDataIsolationServiceImpl implements RagDataIsolationService {

    public static final String META_USER_ID = "userId";
    public static final String META_CLASS_ID = "classId";
    public static final String META_IS_PRIVATE = "isPrivate";
    public static final String META_FILE_ID = "fileId";

    /** 隐私同步时按 fileId 定位片段的分页大小 */
    private static final int SEARCH_PAGE_SIZE = 100;

    private final UserMapper userMapper;
    /** 检索后以实时文件状态为准，排除删除或未发布的文件。 */
    private final FileMapper fileMapper;
    private final JedisPooled jedisPooled;

    @Value("${spring.ai.vectorstore.redis.index-name:spring-ai-index}")
    private String indexName;

    @Override
    public Map<String, Object> buildUploadMetadata(Long userId, Long fileId) {
        UserEntity user = userId != null ? userMapper.selectById(userId) : null;
        Map<String, Object> metadata = new HashMap<>();
        // RediSearch TAG 不索引 JSON 数字，ID 类字段统一存字符串，等值过滤才能命中
        metadata.put(META_USER_ID, String.valueOf(userId));
        if (user != null && user.getClassId() != null) {
            metadata.put(META_CLASS_ID, String.valueOf(user.getClassId()));
        }
        // 默认只对所有者召回，班级共享后再同步索引。关系库仍是最终权限依据。
        metadata.put(META_IS_PRIVATE, Boolean.TRUE);
        metadata.put(META_FILE_ID, String.valueOf(fileId));
        return metadata;
    }

    @Override
    public String buildFilterExpression(Long userId) {
        if (userId == null) {
            // 不应发生（调用方已做身份校验），防御性返回不匹配任何文档的表达式
            return META_USER_ID + " == -1";
        }
        UserEntity user = userMapper.selectById(userId);
        if (user == null || user.getClassId() == null) {
            return META_USER_ID + " == " + userId;
        }
        // 运行时取当前同班成员集合（@TableLogic 自动过滤已删除用户），换班即时生效
        LambdaQueryWrapper<UserEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(UserEntity::getId)
               .eq(UserEntity::getClassId, user.getClassId());
        List<Long> classUserIds = userMapper.selectList(wrapper).stream()
                .map(UserEntity::getId)
                .toList();
        if (classUserIds.size() <= 1) {
            // 班级无其他成员，仅本人文档可见
            return META_USER_ID + " == " + userId;
        }
        String inList = classUserIds.stream().map(String::valueOf).collect(Collectors.joining(", "));
        // 本人全部文档（含私有）+ 当前同班成员的非私有文档，语义与 getClassPublicFiles 实时对齐
        return META_USER_ID + " == " + userId
                + " || (" + META_IS_PRIVATE + " == false && " + META_USER_ID + " in [" + inList + "])";
    }

    @Override
    public List<Document> filterAvailable(Long userId, List<Document> candidates) {
        if (userId == null || candidates == null || candidates.isEmpty()) return List.of();
        List<Long> ids = candidates.stream().map(this::fileId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return List.of();
        UserEntity reader = userMapper.selectById(userId);
        if (reader == null) return List.of();
        List<FileEntity> files = fileMapper.selectBatchIds(ids);
        List<Long> owners = files.stream().map(FileEntity::getUserId).filter(Objects::nonNull).distinct().toList();
        if (owners.isEmpty()) return List.of();
        Map<Long, UserEntity> users = userMapper.selectBatchIds(owners).stream()
                .collect(Collectors.toMap(UserEntity::getId, user -> user));
        Map<Long, FileEntity> allowed = new HashMap<>();
        for (FileEntity file : files) {
            UserEntity owner = users.get(file.getUserId());
            if (owner == null || file.getRubricId() != null
                    || !Objects.equals(file.getProcessingStatus(), FileProcessingStatus.READY.code())) continue;
            if (userId.equals(owner.getId()) || Boolean.FALSE.equals(file.getIsPrivate())
                    && reader.getClassId() != null && reader.getClassId().equals(owner.getClassId())) {
                allowed.put(file.getId(), file);
            }
        }
        return candidates.stream().filter(document -> {
            FileEntity file = allowed.get(fileId(document));
            if (file == null || !file.getUserId().toString().equals(String.valueOf(document.getMetadata().get(META_USER_ID)))) {
                return false;
            }
            Object version = document.getMetadata().get(KnowledgeRetrieval.VERSION);
            return version == null || pkqb.knowledge.MaterialVersion.of(file).equals(version);
        }).map(document -> {
            FileEntity file = allowed.get(fileId(document));
            // 不信任旧索引中的文件名。复制元数据，避免一次查询污染向量仓库返回的原始对象。
            Map<String, Object> metadata = new HashMap<>(document.getMetadata());
            metadata.put(KnowledgeRetrieval.SOURCE, file.getFileName());
            metadata.put(KnowledgeRetrieval.VERSION, pkqb.knowledge.MaterialVersion.of(file));
            return new Document(document.getId(), document.getText(), metadata);
        }).toList();
    }

    /** 兼容历史数字和字符串类型的文件主键，缺失或非法时跳过该片段。 */
    private Long fileId(Document document) {
        if (document == null || document.getMetadata() == null) return null;
        try {
            return Long.valueOf(String.valueOf(document.getMetadata().get(META_FILE_ID)));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @Override
    public void updateDocumentsPrivacy(Long fileId, boolean isPrivate) {
        if (fileId == null) {
            return;
        }
        try {
            // 先分页收集该文件全部片段的 key（文档 id 即带前缀的完整 Redis key）
            String query = "@" + META_FILE_ID + ":{" + fileId + "}";
            List<String> docKeys = new ArrayList<>();
            int offset = 0;
            while (true) {
                SearchResult result = jedisPooled.ftSearch(indexName, query,
                        FTSearchParams.searchParams().limit(offset, SEARCH_PAGE_SIZE));
                result.getDocuments().forEach(d -> docKeys.add(d.getId()));
                if (result.getDocuments().size() < SEARCH_PAGE_SIZE) {
                    break;
                }
                offset += SEARCH_PAGE_SIZE;
            }
            // 再统一改写元数据（两阶段，避免边遍历边修改索引字段）
            // 路径为根级 $.isPrivate：Spring AI 写入时 metadata 平铺在文档根级
            for (String key : docKeys) {
                jedisPooled.jsonSet(key, Path2.of("$." + META_IS_PRIVATE), isPrivate);
            }
            log.info("[RAG数据隔离] 已同步文件隐私状态到向量片段, fileId={}, isPrivate={}, 片段数={}",
                    fileId, isPrivate, docKeys.size());
        } catch (Exception e) {
            // 尽力而为：失败不阻断文件更新，元数据保持旧值，可重新切换一次隐私状态触发重试
            log.warn("[RAG数据隔离] 隐私状态同步向量片段失败, fileId={}, isPrivate={}: {}",
                    fileId, isPrivate, e.getMessage());
        }
    }

    @Override
    public void deleteDocumentsByFileId(Long fileId) {
        if (fileId != null) {
            deleteDocumentsByFileIds(List.of(fileId));
        }
    }

    @Override
    public void deleteDocumentsByFileIds(List<Long> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) {
            return;
        }
        for (Long fileId : fileIds) {
            try {
                purgeFragments(fileId);
            } catch (RuntimeException e) {
                log.warn("[RAG数据隔离] 文件已删除，未完成向量清理，fileId={}", fileId, e);
            }
        }
    }

    @Override
    public void purgeFragments(Long fileId) {
        Objects.requireNonNull(fileId, "必须指定文件主键");
        String query = "@" + META_FILE_ID + ":{" + fileId + "}";
        // 直接按已建立的 fileId TAG 检索。每次删除后从第一页继续，不会因偏移变化跳过文档。
        while (true) {
            SearchResult page = jedisPooled.ftSearch(indexName, query,
                    FTSearchParams.searchParams().noContent().limit(0, SEARCH_PAGE_SIZE));
            if (page.getDocuments().isEmpty()) return;
            String[] keys = page.getDocuments().stream().map(redis.clients.jedis.search.Document::getId)
                    .toArray(String[]::new);
            if (jedisPooled.del(keys) == 0) {
                throw new IllegalStateException("向量索引尚未同步，请稍后重试");
            }
        }
    }
}
