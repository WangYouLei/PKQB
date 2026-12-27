package pkqb.paper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import pkqb.common.Result;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.service.OssService;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 先将临时题图转存，再用短事务保存试卷。已知回滚时仅清理本次创建的副本，保留原图供重试。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaperImageWriter {
    private final OssService storage;
    private final TransactionTemplate transactions;

    /** 单次保存中的原始图片地址，以及将持久地址写回请求资源的操作。 */
    private record Reference(String url, Consumer<String> replace) { }

    /** 创建或追加解析题目。相同图片即便被多个选项引用也只转存一次。 */
    public <T> Result<T> saveParsed(Long userId, List<AiRubric> questions, Supplier<Result<T>> save) {
        List<Reference> refs = new ArrayList<>();
        if (questions != null) {
            for (var item : questions) {
                if (item == null) return Result.error(400, "试题内容不能为空");
                if (item.getResources() == null) continue;
                for (var resource : item.getResources()) {
                    if (resource == null) return Result.error(400, "图片信息不能为空");
                    refs.add(new Reference(resource.getUrl(), resource::setUrl));
                }
            }
        }
        return write(userId, refs, save);
    }

    /** 批量修改已有试题。没有提交资源集合时沿用已有图片关联。 */
    public Result<String> saveEdited(Long userId, List<QuestionEntity> questions, Supplier<Result<String>> save) {
        List<Reference> refs = new ArrayList<>();
        for (var item : questions) {
            if (item.getResources() == null) continue;
            for (var resource : item.getResources()) {
                if (resource == null) return Result.error(400, "图片信息不能为空");
                refs.add(new Reference(resource.getUrl(), resource::setUrl));
            }
        }
        return write(userId, refs, save);
    }

    /** 外部存储读写均在行锁之外执行。提交结果不明时保留副本，避免误删可能已经引用的图片。 */
    private <T> Result<T> write(Long userId, List<Reference> refs, Supplier<Result<T>> save) {
        Map<String, String> copies = new HashMap<>();
        List<String> created = new ArrayList<>();
        try {
            for (Reference ref : refs) {
                if (ref.url() == null || ref.url().isBlank()) throw new IllegalArgumentException("请补充题图地址");
                String key = storage.extractObjectKeyFromUrl(ref.url());
                // 外部历史地址仅按原文保留，服务器不向外部地址发起请求。
                if (key == null) continue;
                if (!QuestionImages.accepts(key)) throw new IllegalArgumentException("题图路径或格式无效");
                if (key.startsWith(QuestionImages.SAVED)) continue;
                if (!key.startsWith(QuestionImages.TEMPORARY + userId + "/")) {
                    throw new IllegalArgumentException("只能保存本人上传的临时题图");
                }
                ref.replace().accept(copies.computeIfAbsent(key, source -> copy(source, created)));
            }
        } catch (RuntimeException ex) {
            discard(refs, created);
            if (ex instanceof IllegalArgumentException) return Result.error(400, "题图地址、格式或大小无效，请重新上传图片");
            log.warn("试卷题图未完成转存，userId={}，异常类型={}", userId, ex.getClass().getSimpleName());
            return Result.error(503, "题图转存失败，试卷未保存，请稍后重试或重新上传图片");
        }
        return transactions.execute(tx -> {
            if (!created.isEmpty()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    /** 外层事务也可能回滚，仅在明确回滚时撤销本次转存。 */
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) discard(refs, created);
                    }
                });
            }
            Result<T> result = save.get();
            if (result.getCode() != 200 && !created.isEmpty()) tx.setRollbackOnly();
            return result;
        });
    }

    /** 限量读取临时图片，使用新对象名，避免覆盖旧试卷或错题快照。 */
    private String copy(String key, List<String> created) {
        var file = storage.downloadLimited(key, QuestionImages.MAX_BYTES);
        byte[] bytes = file.getData();
        if (bytes.length == 0 || bytes.length > QuestionImages.MAX_BYTES) throw new IllegalArgumentException("题图大小无效");
        String target = QuestionImages.SAVED + UUID.randomUUID() + key.substring(key.lastIndexOf('.'));
        created.add(target);
        storage.upload(target, new ByteArrayInputStream(bytes), QuestionImages.mimeType(key), bytes.length);
        String url = storage.getPublicUrl(target);
        if (url == null || url.isBlank()) throw new IllegalStateException("无法生成题图地址");
        return url;
    }

    /** 恢复调用方的原始引用，删除仅由本次失败操作产生的持久对象。 */
    private void discard(List<Reference> refs, List<String> created) {
        refs.forEach(ref -> ref.replace().accept(ref.url()));
        created.forEach(storage::delete);
    }
}
