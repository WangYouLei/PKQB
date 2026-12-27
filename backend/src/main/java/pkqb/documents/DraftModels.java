package pkqb.documents;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.QuestionOrigin;

import java.time.LocalDateTime;
import java.util.List;

/** 试卷校对草稿的保存、恢复与局部重新识别契约。 */
public final class DraftModels {
    /** 仅声明契约，不创建实例。 */
    private DraftModels() { }

    /**
     * 同一道题的首次识别和当前编辑内容。AI 解题建议记录在当前题的 origin 中。
     * @param original 首次识别的原始文字和配图，用于恢复
     * @param current 人工修改后的题目及其确认状态
     */
    public record Item(@NotNull @Valid AiRubric original, @NotNull @Valid AiRubric current) { }

    /**
     * 仅由服务端编码的持久题目集合。
     * @param items 按试卷题序排列的校对记录
     * @param proofSeconds 已累计的活跃校对秒数，旧草稿为空
     */
    public record Content(List<Item> items, Long proofSeconds) { }

    /**
     * 保存草稿，修订旧稿必须使用读取时的版本。
     * @param id 草稿编号，新建时为空
     * @param revision 读取时的编辑版本，从 0 开始
     * @param title 本人可见的草稿名称
     * @param sourceName 本地上传时的文件名，不包含文件内容和对象存储位置
     * @param items 已识别的题目与编辑结果
     * @param proofSeconds 当前稿件累计活跃校对时间，单位秒，未计时可省略
     */
    public record Save(@Pattern(regexp = "[a-f0-9-]{36}") String id, @PositiveOrZero long revision,
                       @NotBlank @Size(max = 200) String title, @Size(max = 255) String sourceName,
                       @NotEmpty @Size(max = 500) List<@NotNull @Valid Item> items,
                       @Min(0) @Max(604800) Long proofSeconds) {
        /** 兼容不记录校对时长的旧调用方。 */
        public Save(String id, long revision, String title, String sourceName, List<Item> items) {
            this(id, revision, title, sourceName, items, null);
        }
    }

    /**
     * 草稿摘要，不包含任何可直接读取存储对象的地址。
     * @param id 私有草稿编号
     * @param revision 当前版本，从 0 开始
     * @param title 草稿标题
     * @param sourceName 原始文件名
     * @param expiresAt 可用原件的到期时间，Asia/Shanghai 本地 ISO 格式，未留存时为空
     * @param updatedAt 最后编辑时间，Asia/Shanghai 本地 ISO 格式
     */
    public record Summary(String id, long revision, String title, String sourceName, LocalDateTime expiresAt,
                          LocalDateTime updatedAt) { }

    /**
     * 读取本人草稿的结果。
     * @param draft 草稿名称、来源及版本
     * @param items 校对前后的题目内容，配图已转存
     * @param proofSeconds 本稿累计活跃校对时间，单位秒，旧草稿为空
     */
    public record Detail(Summary draft, List<Item> items, Long proofSeconds) { }

    /**
     * 请求将给定区域作为单独一份扫描件重新解析。
     * @param page 原件 PDF 页码，从 1 开始
     * @param region 当前页需要重新识别的千分位矩形
     * @param requestId 用户本次操作的请求编号，网络重试不重复创建解析任务
     */
    public record Crop(@Positive int page, @NotNull @Valid QuestionOrigin.Region region,
                       @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestId) { }
}
