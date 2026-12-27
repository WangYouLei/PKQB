package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import pkqb.common.Result;
import pkqb.insights.LearningMeasures;
import pkqb.practice.PracticeSessions;

import java.util.concurrent.TimeUnit;

import static pkqb.practice.PracticeModels.*;

/** 个人练习和班级作业使用同一套版本、进度和判分接口。 */
@RestController
@RequestMapping("/api/practice/sessions")
@RequiredArgsConstructor
public class PracticeController {
    /** 账号范围内的练习事务服务。 */
    private final PracticeSessions sessions;
    /** 只记录恢复操作是否成功及其时长。 */
    private final LearningMeasures measures;
    /** 已交卷题目的学习建议和同类题生成。 */
    private final pkqb.practice.StudyTutor tutor;

    /** 读取本轮已提交的题目和作答，按本次允许的范围请求讲解。 */
    @PostMapping("/{id}/questions/{position}/explain")
    public Result<pkqb.pojo.dto.SolutionResponse> explain(@RequestAttribute("userId") long user,
            @PathVariable String id, @PathVariable int position, @RequestBody pkqb.practice.StudyTutor.Scope scope) {
        return tutor.explain(user, id, position, scope);
    }

    /** 只返回同类题预览，不生成试卷、不修改已提交的练习。 */
    @PostMapping("/{id}/questions/{position}/variant")
    public Result<pkqb.pojo.dto.AiRubric> variant(@RequestAttribute("userId") long user,
            @PathVariable String id, @PathVariable int position) {
        return tutor.variant(user, id, position);
    }

    /** 发起练习，已有进行中轮次时续做。 */
    @PostMapping
    public Result<View> start(@RequestAttribute("userId") long user, @Valid @RequestBody Start request) {
        return Result.success(sessions.start(user, request));
    }

    /** 回看指定题号或读取上次同步位置。 */
    @GetMapping("/{id}")
    public Result<View> read(@RequestAttribute("userId") long user, @PathVariable String id,
                             @RequestParam(required = false) Integer position) {
        if (position != null) return Result.success(sessions.read(user, id, position));
        long start = System.nanoTime();
        boolean success = false;
        try {
            var result = sessions.read(user, id, null);
            success = true;
            return Result.success(result);
        } finally {
            measures.resume(success, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
    }

    /** 同步当前草稿、阅读提示的最高级别以及下一题位置。 */
    @PutMapping("/{id}/progress")
    public Result<View> progress(@RequestAttribute("userId") long user, @PathVariable String id,
                                 @Valid @RequestBody Progress request) {
        return Result.success(sessions.progress(user, id, request));
    }

    /** 提交答案并返回服务端判分与原卷解答。 */
    @PostMapping("/{id}/attempts")
    public Result<View> submit(@RequestAttribute("userId") long user, @PathVariable String id,
                               @Valid @RequestBody Submit request) {
        return Result.success(sessions.submit(user, id, request));
    }

    /** 提交一次个人自评，记录在自动判分之外。 */
    @PostMapping("/{id}/assessment")
    public Result<View> assess(@RequestAttribute("userId") long user, @PathVariable String id,
                               @Valid @RequestBody Assessment request) {
        return Result.success(sessions.assess(user, id, request));
    }

    /** 用同题新版参考答案重新核对本人的原始错答，保留首次作答和原始判分。 */
    @PostMapping("/{id}/questions/{position}/recheck")
    public Result<Recheck> recheck(@RequestAttribute("userId") long user, @PathVariable String id,
                                   @PathVariable int position) {
        return Result.success(sessions.recheck(user, id, position));
    }

    /** 确认放弃未完成的个人轮次，为新轮次释放名额。 */
    @PostMapping("/{id}/archive")
    public Result<Void> archive(@RequestAttribute("userId") long user, @PathVariable String id,
                                @Valid @RequestBody Archive request) {
        sessions.archive(user, id, request);
        return Result.success(null);
    }
}
