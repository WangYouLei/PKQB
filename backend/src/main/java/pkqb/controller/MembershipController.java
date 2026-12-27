package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pkqb.classroom.MembershipService;
import pkqb.common.Result;

import java.util.List;

/** 班级入班申请、管理员审批和教师授权接口。管理端路径由现有管理员拦截器保护。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MembershipController {
    /** 账号身份与审批规则。 */
    private final MembershipService memberships;

    /** 查询自己的班级、教师权限和最近一次入班申请。 */
    @GetMapping("/membership")
    public Result<MembershipService.Membership> mine(@RequestAttribute("userId") long userId) {
        return Result.success(memberships.mine(userId));
    }

    /** 申请入班，待审期间仍限于个人空间。 */
    @PostMapping("/membership/applications")
    public Result<Void> apply(@RequestAttribute("userId") long userId, @Valid @RequestBody MembershipService.Apply body) {
        memberships.apply(userId, body.className());
        return Result.success(null);
    }

    /** 撤销本人未处理的入班申请。 */
    @DeleteMapping("/membership/applications/{id}")
    public Result<Void> cancel(@RequestAttribute("userId") long userId, @PathVariable String id) {
        memberships.cancel(userId, id);
        return Result.success(null);
    }

    /** 管理员按提交顺序查看待处理名单。 */
    @GetMapping("/admin/membership/applications")
    public Result<List<MembershipService.Application>> pending(@RequestAttribute("userId") long userId) {
        return Result.success(memberships.pending(userId));
    }

    /** 批准或拒绝指定申请。 */
    @PutMapping("/admin/membership/applications/{id}")
    public Result<Void> decide(@RequestAttribute("userId") long adminId, @PathVariable String id,
                               @Valid @RequestBody MembershipService.Decision body) {
        memberships.decide(adminId, id, body.approve());
        return Result.success(null);
    }

    /** 管理员查看有效的教师授权名册。 */
    @GetMapping("/admin/membership/teachers")
    public Result<List<MembershipService.Teacher>> teachers(@RequestAttribute("userId") long adminId) {
        return Result.success(memberships.teachers(adminId));
    }

    /** 设置指定班级的教学权限，不改变全站角色。 */
    @PutMapping("/admin/membership/teachers")
    public Result<Void> teaching(@RequestAttribute("userId") long adminId,
                                 @Valid @RequestBody MembershipService.Teaching body) {
        memberships.teaching(adminId, body);
        return Result.success(null);
    }
}
