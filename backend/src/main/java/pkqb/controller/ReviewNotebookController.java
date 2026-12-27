package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import pkqb.common.Result;
import pkqb.practice.Grading;
import pkqb.practice.ReviewNotebook;

/** 仅本人可用的错题复盘接口，保留已有的排期提交接口。 */
@RestController
@RequestMapping("/api/wrong-question")
@RequiredArgsConstructor
public class ReviewNotebookController {
    /** 本人笔记和复习历史服务。 */
    private final ReviewNotebook notebook;

    /** 查询未自评的题目，只有本人且仍有权查看原卷的作答可见。 */
    @GetMapping("/pending")
    public Result<java.util.List<ReviewNotebook.Pending>> pending(@RequestAttribute("userId") long user,
            @RequestParam(required = false) Long rubricId, @RequestParam(defaultValue = "1") int page) {
        return Result.success(notebook.pending(user, rubricId, page));
    }

    /** 揭晓前按同版题目判断，预览不会提前写入复习结果。 */
    @PostMapping("/{id}/check")
    public Result<Grading.Grade> check(@RequestAttribute("userId") long user, @PathVariable long id,
                                       @Valid @RequestBody ReviewNotebook.Check input) {
        return Result.success(notebook.check(user, id, input));
    }

    /** 查询本人单题错因与近期复习记录。 */
    @GetMapping("/{id}/notebook")
    public Result<ReviewNotebook.Detail> detail(@RequestAttribute("userId") long user, @PathVariable long id) {
        return Result.success(notebook.detail(user, id));
    }

    /** 保存或恢复用户的复习安排。 */
    @PutMapping("/{id}/notebook")
    public Result<ReviewNotebook.Note> save(@RequestAttribute("userId") long user, @PathVariable long id,
                                            @Valid @RequestBody ReviewNotebook.Note note) {
        return Result.success(notebook.save(user, id, note));
    }
}
