package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import pkqb.common.Result;
import pkqb.practice.LearningOverview;
import pkqb.practice.QuestionBank;

import java.util.List;

/** 学生学习首页、个人题库与组卷。所有身份均取自本次登录。 */
@RestController
@RequestMapping("/api/learning")
@RequiredArgsConstructor
public class LearningController {
    /** 当日计划和最近记录。 */
    private final LearningOverview overview;
    /** 只允许收藏及复用本人的题目。 */
    private final QuestionBank bank;
    /** 只允许本人报告可用解答的采纳情况。 */
    private final pkqb.insights.SolutionMeasures solutions;

    /** 标记一条本人近期收到的模型建议已经采纳，重复确认不增加次数。 */
    @PostMapping("/solutions/{receipt}/adopt")
    public Result<Void> adopt(@RequestAttribute("userId") long user, @PathVariable String receipt) {
        solutions.adopt(user, receipt);
        return Result.success(null);
    }

    /** 获取可继续练习的试卷、复习、作业和最近 30 天的知识点表现。 */
    @GetMapping("/today")
    public Result<LearningOverview.Today> today(@RequestAttribute("userId") long user) {
        return Result.success(overview.today(user));
    }

    /** 首次创建或重新打开本人的免费体验卷。 */
    @PostMapping("/sample")
    public Result<QuestionBank.Created> sample(@RequestAttribute("userId") long user) {
        return Result.success(bank.sample(user));
    }

    /** 每次返回最多 40 道个人题目，允许按知识点精确筛选。 */
    @GetMapping("/bank")
    public Result<List<QuestionBank.Choice>> list(@RequestAttribute("userId") long user,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(required = false) String topic) {
        return Result.success(bank.list(user, page, topic));
    }

    /** 收藏本人卷内的指定版本题目。 */
    @PostMapping("/bank")
    public Result<String> save(@RequestAttribute("userId") long user, @Valid @RequestBody QuestionBank.Save input) {
        return Result.success(bank.save(user, input));
    }

    /** 取消本人收藏，不删除历史试卷和练习。 */
    @DeleteMapping("/bank/{id}")
    public Result<Void> remove(@RequestAttribute("userId") long user, @PathVariable String id) {
        bank.remove(user, id);
        return Result.success(null);
    }

    /** 按选中顺序复用独立题目生成私有试卷。 */
    @PostMapping("/bank/compose")
    public Result<QuestionBank.Created> compose(@RequestAttribute("userId") long user,
                                                 @Valid @RequestBody QuestionBank.Compose input) {
        return Result.success(bank.compose(user, input));
    }

    /** 原作者复制整卷，副本以私人范围创建，并可独立修改。 */
    @PostMapping("/papers/{paperId}/copy")
    public Result<QuestionBank.Created> copy(@RequestAttribute("userId") long user, @PathVariable long paperId) {
        return Result.success(bank.copy(user, paperId));
    }
}
