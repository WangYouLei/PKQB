package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import pkqb.classroom.Assignments;
import pkqb.common.Result;

import java.util.List;

/** 当前班级作业发布、撤回和学情汇总。每个请求都在业务层校验教师和班级归属。 */
@RestController
@RequestMapping("/api/teaching/assignments")
@RequiredArgsConstructor
public class TeachingController {
    /** 本班作业与统计服务。 */
    private final Assignments assignments;

    /** 查看本人发布的作业。 */
    @GetMapping
    public Result<List<Assignments.Assignment>> list(@RequestAttribute("userId") long user) {
        return Result.success(assignments.teaching(user));
    }

    /** 布置已共享的本人试卷。 */
    @PostMapping
    public Result<Assignments.Assignment> create(@RequestAttribute("userId") long user,
                                                  @Valid @RequestBody Assignments.Create input) {
        return Result.success(assignments.publish(user, input));
    }

    /** 按学生和题目两个维度查看完成情况。 */
    @GetMapping("/{id}")
    public Result<Assignments.Report> report(@RequestAttribute("userId") long user, @PathVariable String id) {
        return Result.success(assignments.report(user, id));
    }

    /** 撤回后学生无法再查看或提交这份作业。 */
    @DeleteMapping("/{id}")
    public Result<Void> withdraw(@RequestAttribute("userId") long user, @PathVariable String id) {
        assignments.withdraw(user, id);
        return Result.success(null);
    }
}
