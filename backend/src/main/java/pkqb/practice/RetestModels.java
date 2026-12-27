package pkqb.practice;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.LocalDate;
import java.util.List;

/** 延迟复测的公开契约。题面和答案分开返回，所有日期均以中国标准时间计算。 */
public final class RetestModels {
    /** 仅提供类型定义。 */
    private RetestModels() { }

    /**
     * 复测索引，打开前隐藏具体情境和答案。
     * @param id 本人本知识点的唯一复测编号
     * @param topic 首次自动错答时明确标注的知识点
     * @param start 可作答的首日，Asia/Shanghai，yyyy-MM-dd
     * @param end 可作答的最后一天，Asia/Shanghai，yyyy-MM-dd
     * @param started 是否已展示过固定的新题
     */
    public record Entry(String id, String topic, LocalDate start, LocalDate end, boolean started) { }

    /**
     * 满三天的知识点统计，按学生和知识点去重。覆盖率、参与率和独立正确率需分别使用对应分母。
     * @param eligible 首错后已满三天的知识点数，含无题和仍在窗口中的知识点
     * @param covered 其中有合格新题的知识点数
     * @param opened 窗口内至少打开一次复测题的知识点数
     * @param submitted 在窗口内正式提交选项的知识点数
     * @param independent 未看提示和答案时正式作答的有效样本数
     * @param correct 有效样本内独立答对的知识点数
     * @param assisted 作答前查看过提示的正式提交数
     * @param revealed 未提交直接揭晓答案的知识点数
     * @param closed 已结束且有合格新题的窗口数
     * @param absent 已结束且有题，窗口内未回到今日学习或复测页的知识点数
     */
    public record Stats(long eligible, long covered, long opened, long submitted, long independent, long correct,
                        long assisted, long revealed, long closed, long absent) { }

    /**
     * 本人的复测安排和累计结果。
     * @param today 服务端业务日期，Asia/Shanghai，yyyy-MM-dd
     * @param due 今天仍能作答的复测，按截止日期排序
     * @param upcoming 三天内即将开始的复测
     * @param recent 最近已提交或揭晓、仍可回顾的复测题
     * @param stats 满三天的复测整体情况
     */
    public record Overview(LocalDate today, List<Entry> due, List<Entry> upcoming, List<Entry> recent, Stats stats) { }

    /**
     * 请求下一步帮助，请求前先核对版本。
     * @param revision 本人当前复测进度版本
     * @param level 查看级别，1 思路、2 步骤、3 揭晓后结束本次复测
     */
    public record Hint(@PositiveOrZero long revision, @Min(1) @Max(3) int level) { }

    /**
     * 提交第一份有效选项。网络重试时复用原标识和内容。
     * @param revision 当前进度版本
     * @param attemptId 客户端生成并在重试期间保持稳定的提交编号
     * @param answer 选择的选项字母，A 至 D
     */
    public record Submit(@PositiveOrZero long revision, @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String attemptId,
                         @NotBlank @Pattern(regexp = "[A-D]") String answer) { }

    /**
     * 提交或主动揭晓后的最终解答。
     * @param selection 学生第一次正式提交的选项，直接揭晓时为空
     * @param verdict 首次客观判定，见 Grading.Verdict，直接揭晓时为空
     * @param answer 正确选项字母
     * @param explanation 已校核的推导与结论
     */
    public record Solution(String selection, Grading.Verdict verdict, String answer, String explanation) { }

    /**
     * 单道复测题。同一账号跨端打开相同的题面和提示状态。
     * @param entry 知识点与时间范围
     * @param revision 当前进度版本，提示、揭晓、提交时均递增
     * @param text 完整题干
     * @param options 按 A 至 D 排列的单选文字
     * @param hints 本人已经主动查看的提示
     * @param solution 正式提交或揭晓前为空
     */
    public record View(Entry entry, long revision, String text, List<String> options, List<String> hints,
                       Solution solution) { }
}
