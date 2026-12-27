package pkqb.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pkqb.common.Result;
import pkqb.insights.LearningReport;

/** 管理员只读学习报表，不返回学生身份、试卷、作答或解题正文。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/learning")
public class AdminLearningController {
    /** 在报表查询中再次核对管理员身份和时间范围。 */
    private final LearningReport reports;

    /** 读取近 7、30 或 90 天的练习、已结束复测、校对和 AI 解题指标。 */
    @GetMapping("/overview")
    public Result<LearningReport.Report> overview(@RequestAttribute("userId") long user,
                                                  @RequestParam(defaultValue = "30") int days) {
        return Result.success(reports.overview(user, days));
    }
}
