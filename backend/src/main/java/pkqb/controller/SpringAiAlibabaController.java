package pkqb.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import pkqb.common.RateLimitConstants;
import pkqb.common.Result;
import pkqb.documents.DocumentPolicy;
import pkqb.enums.TaskKind;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.AiUsageResponse;
import pkqb.pojo.dto.ChatHistoryMessage;
import pkqb.pojo.dto.ChatHistoryPage;
import pkqb.pojo.dto.QueryRequest;
import pkqb.pojo.dto.RecentUpload;
import pkqb.pojo.dto.SolutionRequest;
import pkqb.pojo.dto.SolutionResponse;
import pkqb.service.RateLimitService;
import pkqb.service.SpringAiAlibabaService;
import reactor.core.publisher.Flux;

import java.util.List;

@RestController
@Slf4j
@RequestMapping("/api/ai")
@Tag(name = "AI服务", description = "AI对话、知识库管理、题库解析接口")
public class SpringAiAlibabaController {

  private final SpringAiAlibabaService saaService;
  private final RateLimitService rateLimitService;

    public SpringAiAlibabaController(SpringAiAlibabaService saaService, RateLimitService rateLimitService) {
        this.saaService = saaService;
        this.rateLimitService = rateLimitService;
    }

    @PostMapping(value = "/add-documentsFile")
    @Operation(summary = "上传知识库文档", description = "上传文档到向量知识库")
    public Result<String> addDocumentsFile(
            @Parameter(description = "文档文件") @RequestParam("file") MultipartFile file,
            @Parameter(description = "上传请求号，网络重试时复用") @RequestParam(required = false) String requestId,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        // 文件类型白名单
        return saaService.addDocuments(file, userId, requestId);
    }

    /** 支持刷新后找回上传进度或查看限时草稿。 */
    @GetMapping("/tasks/recent")
    @Operation(summary = "查看本人近期上传任务")
    public Result<List<RecentUpload>> recentUploads(HttpServletRequest request,
            @Parameter(description = "PAPER 试卷解析、KNOWLEDGE 知识库上传") @RequestParam TaskKind kind) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) return Result.error(401, "请先登录");
        return saaService.recentUploads(userId, kind);
    }

    @GetMapping("/kb-upload-task/{taskId}")
    @Operation(summary = "查询知识库上传任务状态", description = "轮询获取异步上传任务的进度与结果：RUNNING进行中、SUCCESS成功、FAILED失败")
    public Result<pkqb.pojo.dto.RubricParseTaskStatus> getKbUploadTask(
            @Parameter(description = "任务ID") @PathVariable("taskId") String taskId,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return saaService.getKbUploadTask(taskId, userId);
    }

    @PostMapping("/handle-rubricFile")
    @Operation(summary = "解析题目文件（AI，异步）", description = "上传题目文件提交后台AI解析任务，立即返回任务ID，通过查询接口获取进度和结果")
    public Result<String> handleRubricFile(
            @Parameter(description = "题目文件") @RequestParam("file") MultipartFile file,
            HttpServletRequest httpRequest,
            @Parameter(description = "模型类型：2=视觉模型，1=纯文本，不传则自动选择") @RequestParam(value = "modelType", required = false) Integer modelType,
            @Parameter(description = "上传请求号，网络重试时复用") @RequestParam(required = false) String requestId) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        // 文件类型白名单
        return saaService.submitRubricFileParse(file, userId, modelType, requestId);
    }

    @GetMapping("/rubric-parse-task/{taskId}")
    @Operation(summary = "查询题目解析任务状态", description = "轮询获取异步解析任务的进度与结果：RUNNING进行中（message为进度描述）、SUCCESS成功（result为题目列表）、FAILED失败")
    public Result<pkqb.pojo.dto.RubricParseTaskStatus> getRubricParseTask(
            @Parameter(description = "任务ID") @PathVariable("taskId") String taskId,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return saaService.getRubricParseTask(taskId, userId);
    }

    @PostMapping("/handle-rubricFile-local")
    @Operation(summary = "解析题目文件（本地）", description = "上传题目文件并使用本地算法解析为结构化题目数据")
    public Result<List<AiRubric>> handleRubricFileLocal(
            @Parameter(description = "题目文件") @RequestParam("file") MultipartFile file,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        // 文件类型白名单
        if (file == null || file.isEmpty()) return Result.error(400, "请上传非空文件");
        if (!DocumentPolicy.accepts(file.getOriginalFilename())) return Result.error(400, "文件名过长或格式不支持");
        return saaService.handleRubricFileLocal(file, userId);
    }

    @PostMapping(value = "/query", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "AI对话", description = "普通AI对话（流式返回）")
    public Flux<String> query(
            @Valid @RequestBody QueryRequest request,
            HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Flux.error(new RuntimeException("未登录或登录已过期"));
        }
        return saaService.query(request, userId);
    }

    @PostMapping(value = "/rag-query", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "知识库问答", description = "基于RAG的向量知识库问答（流式返回）")
    public Flux<String> ragQuery(
            @Valid @RequestBody QueryRequest request,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Flux.error(new RuntimeException("未登录或登录已过期"));
        }
        return saaService.ragQuery(request, userId);
    }

    @GetMapping(value = "/get-historyList")
    @Operation(summary = "获取历史会话列表", description = "获取用户的历史会话列表")
    public Result<List<String>> getHistory(
            HttpServletRequest httpRequest,
            @Parameter(description = "会话类型：rag或chat") @RequestParam(value = "type") String type){
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (!"rag".equals(type) && !"chat".equals(type)) {
            return Result.error("type参数必须为rag或chat");
        }
        return saaService.getHistory(userId.toString(), type);
    }

    /** 首页返回最后四十条，每次向前翻页需同时提供当前位置和首条消息标识。 */
    @GetMapping("/history/page")
    @Operation(summary = "向前分页查看本人会话记录")
    public Result<ChatHistoryPage> historyPage(HttpServletRequest request,
            @Parameter(description = "会话类型，chat 对话或 rag 知识库") @RequestParam String type,
            @Parameter(description = "会话标识") @RequestParam String sessionId,
            @Parameter(description = "当前首条消息在完整会话中的下标") @RequestParam(required = false) Integer before,
            @Parameter(description = "当前首条消息标识") @RequestParam(required = false) String anchor) {
        return saaService.historyPage((Long) request.getAttribute("userId"), type, sessionId, before, anchor);
    }

    @GetMapping(value = "/get-history-by-sessionId")
    @Operation(summary = "获取会话历史详情", description = "获取指定会话的聊天记录")
    public Result<List<ChatHistoryMessage>> getHistoryById(
            @Parameter(description = "会话ID") @RequestParam(value = "sessionId") String sessionId,
            HttpServletRequest httpRequest,
            @Parameter(description = "会话类型") @RequestParam(value = "type") String type){
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (!"rag".equals(type) && !"chat".equals(type)) {
            return Result.error("type参数必须为rag或chat");
        }
        return saaService.getHistoryBySessionId(sessionId, userId.toString(), type);
    }

    @DeleteMapping("/delete-history")
    @Operation(summary = "删除会话", description = "删除指定的聊天会话记录（AI对话或知识库问答）")
    public Result<Boolean> deleteHistory(
            @Parameter(description = "会话ID") @RequestParam String sessionId,
            HttpServletRequest httpRequest,
            @Parameter(description = "会话类型：rag或chat") @RequestParam String type) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (!"rag".equals(type) && !"chat".equals(type)) {
            return Result.error("type参数必须为rag或chat");
        }
        return saaService.deleteHistory(sessionId, userId, type);
    }

    @DeleteMapping("/delete-messages")
    @Operation(summary = "删除消息", description = "删除会话中的指定消息")
    public Result<Boolean> deleteMessages(
            @Parameter(description = "会话ID") @RequestParam String sessionId,
            HttpServletRequest httpRequest,
            @Parameter(description = "会话类型：rag或chat") @RequestParam String type,
            @Parameter(description = "消息索引列表") @RequestParam List<Integer> messageIndices,
            @Parameter(description = "与下标一一对应的消息标识") @RequestParam(required = false) List<String> messageIds) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (!"rag".equals(type) && !"chat".equals(type)) {
            return Result.error("type参数必须为rag或chat");
        }
        if (messageIndices != null && messageIndices.size() > 100) {
            return Result.error("删除消息数量不能超过100条");
        }
        return saaService.deleteMessages(sessionId, userId, type, messageIndices, messageIds);
    }

    @GetMapping("/usage")
    @Operation(summary = "获取使用次数", description = "获取用户今日AI功能使用次数")
    public Result<AiUsageResponse> getUsage(
            HttpServletRequest httpRequest,
            @Parameter(description = "功能类型：chat或rag") @RequestParam String type) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (!"rag".equals(type) && !"chat".equals(type)) {
            return Result.error("type参数必须为rag或chat");
        }
        if (!rateLimitService.shouldRateLimit(userId)) {
            return Result.success(new AiUsageResponse(true, 0, -1, -1));
        }
        long used = rateLimitService.getTodayUsage(userId, type);
        int limit = RateLimitConstants.FEATURE_CHAT.equals(type)
                ? RateLimitConstants.CHAT_LIMIT : RateLimitConstants.RAG_LIMIT;
        return Result.success(new AiUsageResponse(false, used, limit, Math.max(0, limit - used)));
    }

    /** 用请求体传递题目和选项，返回可直接展示的结构化解答。 */
    @PostMapping("/solutions")
    @Operation(summary = "生成整题答案、解析与计算步骤")
    public Result<SolutionResponse> solve(@Valid @RequestBody SolutionRequest request, HttpServletRequest http) {
        Long userId = (Long) http.getAttribute("userId");
        if (userId == null) return Result.error(401, "请先登录");
        return saaService.solve(request, userId);
    }

    @PostMapping("/ai-solve")
    @Operation(summary = "AI解答题目", description = "使用AI生成题目的答案、解析或计算步骤")
    public Result<String> aiSolveQuestion(
            @Parameter(description = "题目内容") @RequestParam("questionText") String questionText,
            @Parameter(description = "题目类型") @RequestParam("questionType") String questionType,
            @Parameter(description = "选项JSON") @RequestParam(value = "optionsJson", required = false) String optionsJson,
            @Parameter(description = "生成类型：answer 答案、explanation 解析、steps 计算步骤、all 全部") @RequestParam("generateType") String generateType,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (questionText == null || questionText.isBlank()) {
            return Result.error("题目内容不能为空");
        }
        if (questionType == null || questionType.isBlank()) {
            return Result.error("题目类型不能为空");
        }
        if (generateType == null || generateType.isBlank()) {
            return Result.error("生成类型不能为空");
        }
        return saaService.aiSolveQuestion(questionText, questionType, optionsJson, generateType, userId);
    }
}
