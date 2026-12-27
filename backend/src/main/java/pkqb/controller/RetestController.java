package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import pkqb.common.Result;
import pkqb.practice.RetestModels.*;
import pkqb.practice.TopicRetests;

/** 个人延迟复测。身份只取自认证拦截器，网址中不携带答案或本人的具体错因。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/learning/retests")
public class RetestController {
    /** 复测题选择、窗口校验、首次作答和统计。 */
    private final TopicRetests retests;

    /** 记录本次返回，查询本人当前可做及接下来开放的复测。 */
    @PostMapping("/visit")
    public Result<Overview> visit(@RequestAttribute("userId") long user) {
        return Result.success(retests.visit(user));
    }

    /** 首次打开时锁定一题，之后跨端返回同一份进度。 */
    @PostMapping("/{id}/open")
    public Result<View> open(@RequestAttribute("userId") long user, @PathVariable String id) {
        return retests.open(user, id);
    }

    /** 查看提示或提前揭晓，服务端提交帮助记录后返回相应内容。 */
    @PostMapping("/{id}/hint")
    public Result<View> hint(@RequestAttribute("userId") long user, @PathVariable String id,
                             @Valid @RequestBody Hint cmd) {
        return Result.success(retests.hint(user, id, cmd));
    }

    /** 正式提交单选答案，首次有效作答后只能回顾。 */
    @PostMapping("/{id}/submit")
    public Result<View> submit(@RequestAttribute("userId") long user, @PathVariable String id,
                               @Valid @RequestBody Submit cmd) {
        return Result.success(retests.submit(user, id, cmd));
    }
}
