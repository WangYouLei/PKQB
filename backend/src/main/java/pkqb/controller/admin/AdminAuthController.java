package pkqb.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pkqb.auth.LoginSessions;
import pkqb.common.Result;
import pkqb.pojo.dto.admin.AdminLoginRequest;
import pkqb.pojo.dto.admin.AdminLoginResponse;
import pkqb.service.AdminAuthService;

/**
 * 管理端认证控制器
 * 提供管理员独立登录接口（不与学生端 /api/auth/login 复用）
 */
@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
@Tag(name = "管理端-认证", description = "管理员登录接口")
public class AdminAuthController {

    /** 管理员身份和密码校验。 */
    private final AdminAuthService adminAuthService;
    /** 管理端和学生端共享退出标记存储，每次只撤销一个会话。 */
    private final LoginSessions sessions;

    /** 使用管理员账号和密码登录，返回独立凭证，不写入学生端 Cookie。 */
    @PostMapping("/login")
    @Operation(summary = "管理员登录", description = "管理员账号登录，仅 role=1 的账号可登录")
    public Result<AdminLoginResponse> login(@Valid @RequestBody AdminLoginRequest request) {
        return Result.success(adminAuthService.login(request));
    }

    /**
     * 退出当前管理会话，允许重复退出，保留同浏览器的学生登录态。
     * @param token 仅取管理端请求头中的令牌，不能回退到通知订阅使用的 Cookie 或查询参数
     * @return 退出成功，已过期或缺失的令牌无需重复处理
     */
    @PostMapping("/logout")
    @Operation(summary = "管理员退出", description = "撤销当前管理端请求头令牌，不影响其他设备及学生端登录")
    public Result<Void> logout(@RequestHeader(value = "token", defaultValue = "") String token) {
        sessions.revokeToken(token);
        return Result.success(null);
    }
}
