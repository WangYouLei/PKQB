package pkqb.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import pkqb.common.Result;
import pkqb.enums.ModelChannel;
import pkqb.enums.ModelType;
import pkqb.pojo.dto.ApiKeyStatusResponse;
import pkqb.pojo.dto.SaveApiKeyRequest;
import pkqb.service.UserApiKeyService;

@RestController
@Slf4j
@RequestMapping("/api/apikey")
@Tag(name = "API Key 管理", description = "用户 API Key 配置接口")
public class UserApiKeyController {

    private final UserApiKeyService userApiKeyService;
    /** 模型配置、校验及缓存失效由配置服务统一管理。 */
    public UserApiKeyController(UserApiKeyService userApiKeyService) {
        this.userApiKeyService = userApiKeyService;
    }

    @PostMapping
    @Operation(summary = "保存 API Key", description = "保存或更新用户指定模型渠道的 API Key")
    public Result<String> saveApiKey(
            HttpServletRequest httpRequest,
            @Valid @RequestBody SaveApiKeyRequest request) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        String apiKey = request.getApiKey().trim();
        ModelChannel channel;
        try {
            channel = resolveChannel(request.getChannel());
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        }
        try {
            userApiKeyService.saveApiKey(userId, channel, apiKey);
            return Result.success(channel.getDescription() + " API Key 保存成功");
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("[API Key管理] 保存 API Key 失败: {}", e.getClass().getSimpleName());
            return Result.error("保存 API Key 失败，请稍后重试");
        }
    }

    @DeleteMapping
    @Operation(summary = "删除 API Key", description = "删除指定渠道及其模型，删除全部须显式传入 all=true")
    public Result<String> deleteApiKey(
            HttpServletRequest httpRequest,
            @Parameter(description = "模型渠道") @RequestParam(required = false) String channel,
            @Parameter(description = "是否明确删除所有渠道和关联模型") @RequestParam(defaultValue = "false") boolean all) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        try {
            if (all && channel != null && !channel.isBlank()) {
                return Result.error(400, "删除全部时不能同时指定渠道");
            }
            if (!all && (channel == null || channel.isBlank())) {
                return Result.error(400, "请选择要删除的渠道");
            }
            if (all) {
                userApiKeyService.deleteApiKey(userId);
                return Result.success("所有 API Key 已删除，将使用平台 API Key");
            }
            ModelChannel modelChannel = resolveChannel(channel);
            userApiKeyService.deleteApiKey(userId, modelChannel);
            return Result.success(modelChannel.getDescription() + " API Key 已删除，该渠道下的模型同时删除");
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("[API Key管理] 删除 API Key 失败: {}", e.getClass().getSimpleName());
            return Result.error("删除 API Key 失败，请稍后重试");
        }
    }

    @GetMapping("/status")
    @Operation(summary = "获取 API Key 状态", description = "获取用户当前的 API Key 配置状态")
    public Result<ApiKeyStatusResponse> getApiKeyStatus(HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        // 聚合到服务层一次性构建：此前控制器串行发起8+次服务调用（各自查库/查缓存）
        return Result.success(userApiKeyService.getApiKeyStatusView(userId));
    }

    @PostMapping("/model")
    @Operation(summary = "添加模型", description = "为用户添加新的AI模型（最多4个：1个主模型 + 2个辅助模型 + 1个视觉模型）")
    public Result<String> addModel(
            HttpServletRequest httpRequest,
            @Parameter(description = "模型名称") @RequestParam String modelName,
            @Parameter(description = "模型类型：0=主模型，1=辅助模型，2=视觉模型") @RequestParam(defaultValue = "1") int modelType,
            @Parameter(description = "模型渠道：dashscope=阿里云百炼，openai=OpenAI兼容接口") @RequestParam(required = false) String modelChannel) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        try {
            ModelType type = ModelType.fromCode(modelType);
            userApiKeyService.addUserModel(userId, modelName, type, resolveChannel(modelChannel));
            return Result.success(type.getDescription() + "添加成功");
        } catch (java.util.ConcurrentModificationException e) {
            return Result.error(409, e.getMessage());
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("[模型管理] 添加模型失败: {}", e.getClass().getSimpleName());
            return Result.error("添加模型失败，请稍后重试");
        }
    }

    @DeleteMapping("/model")
    @Operation(summary = "删除模型", description = "删除用户的指定模型")
    public Result<String> deleteModel(
            HttpServletRequest httpRequest,
            @Parameter(description = "模型ID") @RequestParam Long modelId) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        try {
            userApiKeyService.deleteUserModel(modelId, userId);
            return Result.success("模型删除成功");
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("[模型管理] 删除模型失败: {}", e.getClass().getSimpleName());
            return Result.error("删除模型失败，请稍后重试");
        }
    }

    @PutMapping("/model")
    @Operation(summary = "修改模型", description = "修改用户指定模型的名称和渠道（模型不存在时不进行修改）")
    public Result<String> updateModel(
            HttpServletRequest httpRequest,
            @Parameter(description = "模型ID") @RequestParam Long modelId,
            @Parameter(description = "新模型名称") @RequestParam String modelName,
            @Parameter(description = "新模型渠道，不传则保持原渠道") @RequestParam(required = false) String modelChannel) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        try {
            ModelChannel channel = modelChannel == null || modelChannel.isBlank() ? null : resolveChannel(modelChannel);
            userApiKeyService.updateUserModel(modelId, userId, modelName, channel);
            return Result.success("模型修改成功");
        } catch (java.util.ConcurrentModificationException e) {
            return Result.error(409, e.getMessage());
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("[模型管理] 修改模型失败: {}", e.getClass().getSimpleName());
            return Result.error("修改模型失败，请稍后重试");
        }
    }

    @PutMapping("/model/main")
    @Operation(summary = "设置主模型", description = "将指定模型设置为主模型（用于单模型操作）")
    public Result<String> setMainModel(
            HttpServletRequest httpRequest,
            @Parameter(description = "模型ID") @RequestParam Long modelId) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error(401, "未登录或登录已过期");
        }
        try {
            userApiKeyService.setMainModel(modelId, userId);
            return Result.success("主模型设置成功");
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("[模型管理] 设置主模型失败: {}", e.getClass().getSimpleName());
            return Result.error("设置主模型失败，请稍后重试");
        }
    }

    /**
     * 解析渠道编码：空值默认阿里云百炼，非法值抛出异常
     */
    private ModelChannel resolveChannel(String channel) {
        if (channel == null || channel.trim().isEmpty()) {
            return ModelChannel.DASHSCOPE;
        }
        String code = channel.trim();
        for (ModelChannel modelChannel : ModelChannel.values()) {
            if (modelChannel.getCode().equalsIgnoreCase(code)) {
                return modelChannel;
            }
        }
        throw new IllegalArgumentException("不支持的模型渠道: " + code);
    }
}
