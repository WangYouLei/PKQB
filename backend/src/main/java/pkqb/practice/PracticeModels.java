package pkqb.practice;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import pkqb.pojo.vo.QuestionResourceView;
import pkqb.pojo.dto.QuestionOrigin;

import java.time.LocalDateTime;
import java.util.List;

/** 在线练习的请求和响应契约。未作答时不返回答案或解析。 */
public final class PracticeModels {
    /** 仅容纳类型定义。 */
    private PracticeModels() { }

    /** 一次练习的持久状态，数据库保存枚举名称。 */
    public enum State {
        /** 允许续做与正式提交。 */
        ACTIVE,
        /** 每题均已提交或已明确放弃作答。 */
        FINISHED,
        /** 主动放弃的旧轮次，保留原记录。 */
        ARCHIVED
    }

    /** 使用提示的最高等级。对外保持 0 至 3 的整数编码。 */
    public enum Help {
        /** 未看提示。 */
        NONE(0),
        /** 已看解题方向。 */
        IDEA(1),
        /** 已看关键步骤。 */
        STEP(2),
        /** 已查看完整答案。 */
        REVEALED(3);

        /** 写入草稿及提交记录的固定编码。 */
        public final int code;

        /** 保存既有等级编码。 */
        Help(int code) { this.code = code; }
    }

    /**
     * 进入个人练习或被分配的班级作业，重复打开恢复现有进度。
     * @param rubricId 来源试卷主键
     * @param assignmentId 作业编号，个人练习可不传
     */
    public record Start(@Positive long rubricId, @Pattern(regexp = "[a-f0-9-]{36}") String assignmentId) { }

    /**
     * 保存草稿或切换题目。切换前的草稿与目标位置在同一事务内更新。
     * @param revision 浏览器加载时的进度版本
     * @param position 当前题号，从一开始
     * @param target 下一次打开的题号，从一开始
     * @param answer 尚未正式提交的作答原文
     * @param hintLevel 本题请求的提示级别，见 Help
     */
    public record Progress(@PositiveOrZero long revision, @Positive int position, @Positive int target,
                           @NotNull @Size(max = 2000) String answer, @Min(0) @Max(3) int hintLevel) { }

    /**
     * 交卷时只接受学生输入，不接受客户端提供的分数。
     * @param revision 客户端读取到的进度版本
     * @param position 卷内题号，从一开始
     * @param attemptId 网络重试复用的同一提交编号
     * @param answer 学生作答原文
     * @param skipped 是否明确选择放弃本题
     */
    public record Submit(@PositiveOrZero long revision, @Positive int position,
                         @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String attemptId,
                         @NotNull @Size(max = 2000) String answer, boolean skipped) { }

    /**
     * 对尚未自动判定的作答给出个人评价。
     * @param position 本轮题号，从一开始
     * @param correct true 个人认为已会，false 需继续复习
     */
    public record Assessment(@Positive int position, @NotNull Boolean correct) { }

    /** @param revision 用户确认结束的轮次版本，其他设备有新进度时拒绝覆盖 */
    public record Archive(@PositiveOrZero long revision) { }

    /**
     * 答题区展示的原题，不含答案。
     * @param id 本卷题目编号
     * @param revisionId 能复用的独立题目版本标识
     * @param topic 当前题目的知识点或未标注时的试卷标题
     * @param tagged 题目是否有明确的知识点标签
     * @param questionType 见 pkqb.enums.RubricQuestionTypeEnum
     * @param questionText 本版题干
     * @param optionsJson 有序文字选项 JSON
     * @param resources 仅含题图和选项图
     */
    public record Prompt(long id, String revisionId, String topic, boolean tagged, String questionType, String questionText,
                         String optionsJson, List<QuestionResourceView> resources) { }

    /**
     * 揭晓后的参考内容。
     * @param answer 参考答案
     * @param explanation 原卷解析或作者修改后的解析
     * @param calculationStepsJson 解题步骤字符串数组的 JSON
     * @param origin 仅试卷作者本人可见的原卷定位和答案校对记录
     * @param resources 答案图和解析图
     */
    public record Solution(String answer, String explanation, String calculationStepsJson,
                           List<QuestionResourceView> resources, QuestionOrigin origin) { }

    /**
     * 单题状态用于题号导航，不包含其他题的答案。
     * @param position 题序，从一开始
     * @param verdict 自动判断结果，见 Grading.Verdict
     * @param hintLevel 最高提示等级，见 Help
     * @param selfCorrect 学生自评，未自评时为空
     * @param attemptId 本人首次有效提交的回执编号，断网恢复时据此确认，无须暴露其他题的答案
     * @param correctedVersion 原判错误后按同题新版答案核对为正确的版本号，未更正为空
     */
    public record Mark(int position, Grading.Verdict verdict, int hintLevel, Boolean selfCorrect, String attemptId,
                       Long correctedVersion) { }

    /**
     * 自愿核对原判错答的结果。只记录同题更正，不向外发送新版本答案或改变原始成绩。
     * @param correctedVersion 认定为正确时使用的试卷版本，未更正时为空
     * @param message 本次核对的结论或无法自动核对的原因
     */
    public record Recheck(Long correctedVersion, String message) { }

    /**
     * 个人学习小结，互斥分类之和等于已交题数。
     * @param independent 独立答对数量
     * @param assisted 经提示后答对数量
     * @param wrong 未看完整答案且答错的数量
     * @param pending 规则无法确定的数量
     * @param revealed 直接看答案或放弃的数量
     */
    public record Counts(int independent, int assisted, int wrong, int pending, int revealed) { }

    /**
     * 单次练习的当前页面。
     * @param id 练习编号
     * @param rubricId 所属试卷主键
     * @param paperVersion 使用的试卷版本
     * @param own 是否为试卷作者，可收藏当前版本题目
     * @param latestVersion 当前原卷版本，变化时允许明确选择继续原版
     * @param assignmentId 班级作业编号，个人练习为空串
     * @param readOnly 是否已归档或超过作业截止日，只能查阅
     * @param title 开始时的标题
     * @param state 练习状态，见 State
     * @param revision 进度版本
     * @param total 总题数
     * @param position 当前页题号，从一开始
     * @param prompt 未揭晓的题目数据
     * @param answer 当前自己的草稿或正式作答
     * @param hintLevel 已使用的最高提示等级，见 Help
     * @param grade 正式交卷后的判分结果
     * @param solution 仅在答题或主动揭晓后提供
     * @param marks 本轮已交题目的状态
     * @param counts 本轮练习小结
     * @param updatedAt 上次同步时间，Asia/Shanghai 本地 ISO 格式
     */
    public record View(String id, long rubricId, long paperVersion, boolean own, long latestVersion, String assignmentId,
                       boolean readOnly, String title, State state, long revision, int total, int position, Prompt prompt, String answer,
                       int hintLevel, Grading.Grade grade, Solution solution, List<Mark> marks, Counts counts,
                       LocalDateTime updatedAt) { }

    /**
     * 持久化会话，只在本模块内使用。
     * @param id 会话编号
     * @param userId 所属账号主键
     * @param rubricId 来源试卷主键
     * @param version 卷版本号
     * @param assignment 关联作业编号，个人练习为空串
     * @param title 发起时的标题
     * @param state 见 State
     * @param revision 当前进度版本号
     * @param total 总题数
     * @param position 已保存的题号
     * @param updatedAt 上次同步时间，Asia/Shanghai 本地 ISO 格式
     */
    record Session(String id, long userId, long rubricId, long version, String assignment, String title,
                   State state, long revision, int total, int position, LocalDateTime updatedAt) { }
}
