package pkqb.documents;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.service.OssService;

import java.io.IOException;
import java.util.UUID;

import static pkqb.documents.PaperDrafts.now;

/** 本人主动保留的校对原件，默认不保存。上传、删除与到期回收均不依赖临时任务。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DraftSources {
    /** 校对原件单份上限，单位字节。 */
    private static final int MAX_BYTES = 20 * 1024 * 1024;
    /** 校对原件保留天数，续存草稿不会延长有效期。 */
    private static final int DAYS = 30;
    /** 私有原件的访问状态与回收凭据。 */
    private final JdbcTemplate jdbc;
    /** 私有对象存储，外部不可获取原始对象键。 */
    private final OssService storage;
    /** 只读取本人仍有效的草稿。 */
    private final PaperDrafts drafts;

    /**
     * 校对原件，仅供鉴权后的内部下载和页面渲染使用。
     * @param filename 原始文件名，不能作为存储路径
     * @param data 有长度上限的文件内容
     */
    public record Source(String filename, byte[] data) { }

    /** 先登记上传凭据，服务中断后未完成的对象也有到期回收入口。 */
    public DraftModels.Summary keep(long user, String id, long revision, MultipartFile file) {
        var info = drafts.read(user, id).draft();
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES || !DocumentPolicy.accepts(file.getOriginalFilename())
                || !file.getOriginalFilename().equals(info.sourceName())) {
            throw new IllegalArgumentException("请选择与草稿同名的原件，文件大小不超过 20 MiB");
        }
        String key = "private-drafts/" + user + "/" + UUID.randomUUID();
        if (jdbc.update("UPDATE paper_draft SET source_key=?,source_ready=0,source_expires_at=? "
                + "WHERE owner_id=? AND id=? AND revision=? AND deleted=0 AND source_key IS NULL",
                key, now().plusHours(1), user, id, revision) != 1) {
            throw new ConflictException("草稿已变化或已有原件，请重新打开后核对");
        }
        try (var stream = file.getInputStream()) {
            storage.upload(key, stream, "application/octet-stream", file.getSize());
        } catch (IOException | RuntimeException ex) {
            jdbc.update("UPDATE paper_draft SET source_expires_at=? WHERE id=? AND source_key=? AND source_ready=0", now(), id, key);
            throw new IllegalStateException("校对原件保存失败，题目草稿仍保留", ex);
        }
        if (jdbc.update("UPDATE paper_draft SET source_ready=1,source_expires_at=?,revision=revision+1,updated_at=? "
                + "WHERE id=? AND owner_id=? AND deleted=0 AND revision=? AND source_key=? AND source_ready=0 "
                + "AND source_expires_at>?", now().plusDays(DAYS), now(), id, user, revision, key, now()) != 1) {
            storage.delete(key);
            throw new ConflictException("草稿已更新，本次原件未附加");
        }
        return drafts.read(user, id).draft();
    }

    /** 每次读取均校验当前归属、草稿状态和原件期限，禁止用外部路径寻址。 */
    public Source read(long user, String id) {
        var objects = jdbc.query("SELECT source_name,source_key FROM paper_draft WHERE owner_id=? AND id=? "
                        + "AND deleted=0 AND source_ready=1 AND source_expires_at>?",
                (row, i) -> new Stored(row.getString(1), row.getString(2)), user, id, now());
        var file = objects.stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("原件未保存、已删除或已到期"));
        if (!file.key().startsWith("private-drafts/" + user + "/")) throw new ResourceNotFoundException("原件无效");
        return new Source(file.name(), storage.downloadLimited(file.key(), MAX_BYTES).getData());
    }

    /**
     * 内部查询结果，禁止直接作为接口返回。
     * @param name 原件文件名或清理时的草稿编号
     * @param key 私有原件对象键
     */
    private record Stored(String name, String key) { }

    /** 撤回原件时立即停止授权，清理失败保留凭据以便再次尝试。 */
    public void removeSource(long user, String id, long revision) {
        if (jdbc.update("UPDATE paper_draft SET source_ready=0,source_expires_at=?,revision=revision+1,updated_at=? "
                + "WHERE owner_id=? AND id=? AND revision=? AND deleted=0 AND source_ready=1",
                now(), now(), user, id, revision) != 1) throw new ConflictException("当前草稿没有可删除的原件或版本已变化");
        release(id);
    }

    /** 删除时先清空题面和文件名。已转存题图可能被已发布的试卷引用，不按临时原件删除。 */
    public void removeDraft(long user, String id, long revision) {
        if (jdbc.update("UPDATE paper_draft SET deleted=1,content_json='{}',title='',source_name=NULL,"
                + "source_expires_at=CASE WHEN source_ready=1 THEN ? ELSE source_expires_at END,source_ready=0 "
                + "WHERE owner_id=? AND id=? AND revision=? AND deleted=0", now(), user, id, revision) != 1) {
            throw new ConflictException("草稿已删除或被其他窗口修改");
        }
        release(id);
    }

    /** 每次清理一小批原件，包括中断的上传和用户主动撤回的草稿。 */
    @Scheduled(fixedDelay = 300_000)
    public void cleanup() {
        var ids = jdbc.queryForList("SELECT id FROM paper_draft WHERE source_expires_at<=? "
                + "OR (deleted=1 AND source_key IS NULL) ORDER BY source_expires_at,id LIMIT 50", String.class, now());
        ids.forEach(this::release);
    }

    /** 只删除已过期的私有原件，按对象键核对，避免回收掉后来关联的内容。 */
    private void release(String id) {
        var keys = jdbc.queryForList("SELECT source_key FROM paper_draft WHERE id=? AND source_key IS NOT NULL "
                + "AND source_expires_at<=?", String.class, id, now());
        for (String key : keys) {
            if (!key.startsWith("private-drafts/")) continue;
            try {
                storage.deleteOrThrow(key);
                jdbc.update("UPDATE paper_draft SET source_key=NULL,source_expires_at=NULL,source_ready=0 "
                        + "WHERE id=? AND source_key=? AND source_expires_at<=?", id, key, now());
            } catch (RuntimeException ex) {
                log.warn("校对原件清理未完成，稍后重试，草稿编号={}", id);
            }
        }
        jdbc.update("DELETE FROM paper_draft WHERE id=? AND deleted=1 AND source_key IS NULL", id);
    }
}
