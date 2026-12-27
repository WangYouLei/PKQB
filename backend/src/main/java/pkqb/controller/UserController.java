package pkqb.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import pkqb.common.Result;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.pojo.dto.UpdatePasswordRequest;
import pkqb.service.UserService;

@Slf4j
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
@Tag(name = "用户管理", description = "用户信息修改接口")
public class UserController {

    private final UserService userService;

    @PutMapping("/username")
    @Operation(summary = "修改用户名", description = "修改用户的昵称/用户名")
    public Result<Void> updateUsername(
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId,
            @Parameter(description = "新用户名") @RequestParam String username) {
        try {
            userService.updateUsername(userId, username);
            return Result.success("用户名修改成功", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    @PutMapping("/password")
    @Operation(summary = "修改密码", description = "校验原密码并修改密码，成功后全部设备需重新登录")
    public Result<Void> updatePassword(
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId,
            @Valid @RequestBody UpdatePasswordRequest request) {
        try {
            userService.updatePassword(userId, request.getOldPassword(), request.getNewPassword());
            return Result.success("密码修改成功", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (PermissionDeniedException e) {
            return Result.error(e.getMessage());
        } catch (ResourceNotFoundException e) {
            return Result.error(e.getMessage());
        }
    }
}
