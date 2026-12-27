package pkqb.documents;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import pkqb.common.StudyTime;
import pkqb.common.Result;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.paper.PaperImageWriter;
import pkqb.paper.QuestionImages;
import pkqb.pojo.dto.AiRubric;
import pkqb.practice.StudyJson;
import pkqb.service.OssService;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static pkqb.documents.DraftModels.*;

/** 个人校对稿使用独立的存储和版本控制，不依赖临时解析任务的存活时间。 */
@Service
@RequiredArgsConstructor
public class PaperDrafts {
    /** 从实际保存的题目上限和 MEDIUMTEXT 容量中预留编码余量。 */
    private static final int MAX_CONTENT_BYTES = 8 * 1024 * 1024;
    /** 摘要只返回原件是否仍可读取及其到期时间，不返回对象键。 */
    private static final String FIELDS = "id,revision,title,source_name,source_ready,source_expires_at,updated_at";
    /** 草稿的归属、版本及内容均以关系库为准。 */
    private final JdbcTemplate jdbc;
    /** 转存草稿原图和用户替换的新图。 */
    private final PaperImageWriter images;
    /** 仅接受平台上传的图片，禁止把任意临时地址当作持久资源。 */
    private final OssService storage;
    /** 校对内容的有类型序列化。 */
    private final StudyJson json;

    /** 所有保留期和校对时间使用北京时间。 */
    static LocalDateTime now() {
        return StudyTime.now().withNano(0);
    }

    /** 对列表及详情统一计算当前原件可用性。 */
    private Summary summary(ResultSet row, int index) throws SQLException {
        var expiry = row.getTimestamp("source_expires_at");
        var until = expiry == null ? null : expiry.toLocalDateTime();
        return new Summary(row.getString("id"), row.getLong("revision"), row.getString("title"),
                row.getString("source_name"), row.getBoolean("source_ready") && until != null
                && until.isAfter(now()) ? until : null, row.getTimestamp("updated_at").toLocalDateTime());
    }

    /** 只列本人草稿，列表不反序列化整卷。 */
    public List<Summary> list(long user) {
        return jdbc.query("SELECT " + FIELDS + " FROM paper_draft WHERE owner_id=? AND deleted=0 "
                + "ORDER BY updated_at DESC,id DESC", this::summary, user);
    }

    /** 按账号和草稿编号联合查找，撤回后立即不可见。 */
    public Detail read(long user, String id) {
        return jdbc.query("SELECT " + FIELDS + ",content_json FROM paper_draft WHERE owner_id=? AND id=? AND deleted=0",
                (r, i) -> {
                    var content = json.read(r.getString("content_json"), Content.class);
                    return new Detail(summary(r, i), content.items(), content.proofSeconds());
                },
                user, id).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("草稿已删除或不存在"));
    }

    /** 校验本次保存引用的每张题图，旧临时链接只允许由上传者本人转存。 */
    private void validate(AiRubric question) {
        if (question == null) throw new IllegalArgumentException("校对题目不能为空");
        if (question.getResources() == null) return;
        if (question.getResources().size() > 100) throw new IllegalArgumentException("单题配图数量过多");
        for (var image : question.getResources()) {
            if (image == null || !QuestionImages.accepts(storage.extractObjectKeyFromUrl(image.getUrl()))) {
                throw new IllegalArgumentException("发现无法保留的题图，请先替换对应图片");
            }
        }
    }

    /** 先转存原始及当前两份题图，再在同一短事务内校验归属和编辑版本并写入草稿。 */
    public Result<Detail> save(long user, Save cmd) {
        var previous = cmd.id() == null ? null : read(user, cmd.id());
        if (previous != null && cmd.revision() != previous.draft().revision()) {
            throw new ConflictException("草稿已被其他窗口修改，请重新打开后核对");
        }
        List<AiRubric> all = new ArrayList<>();
        for (Item pair : cmd.items()) {
            validate(pair.original());
            validate(pair.current());
            all.add(pair.original());
            all.add(pair.current());
        }
        return images.saveParsed(user, all, () -> {
            Long duration = cmd.proofSeconds();
            if (previous != null && previous.proofSeconds() != null
                    && (duration == null || duration < previous.proofSeconds())) duration = previous.proofSeconds();
            String text = json.write(new Content(cmd.items(), duration));
            if (text.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
                return Result.error(413, "校对内容过大，请拆分试卷后再保存");
            }
            String id = cmd.id();
            if (id == null) {
                id = UUID.randomUUID().toString();
                jdbc.update("INSERT INTO paper_draft(id,owner_id,title,source_name,content_json,updated_at) "
                                + "VALUES(?,?,?,?,?,?)", id, user, cmd.title().strip(),
                        Objects.toString(cmd.sourceName(), ""), text, now());
            } else if (jdbc.update("UPDATE paper_draft SET title=?,content_json=?,revision=revision+1,updated_at=? "
                    + "WHERE owner_id=? AND id=? AND revision=? AND deleted=0",
                    cmd.title().strip(), text, now(), user, id, cmd.revision()) != 1) {
                throw new ConflictException("草稿已更新，本次修改未覆盖其他窗口的内容");
            }
            return Result.success(read(user, id));
        });
    }
}
