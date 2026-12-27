package pkqb.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import pkqb.ai.AiQuestionSolver;
import pkqb.chat.ChatSessions;
import pkqb.common.Result;
import pkqb.documents.TaskLedger;
import pkqb.documents.UploadIntake;
import pkqb.documents.processing.RubricTextParser;
import pkqb.enums.TaskKind;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.ChatHistoryMessage;
import pkqb.pojo.dto.ChatHistoryPage;
import pkqb.pojo.dto.QueryRequest;
import pkqb.pojo.dto.RecentUpload;
import pkqb.pojo.dto.RubricParseTaskStatus;
import pkqb.pojo.dto.SolutionRequest;
import pkqb.pojo.dto.SolutionResponse;
import pkqb.service.SpringAiAlibabaService;
import reactor.core.publisher.Flux;

import java.util.List;

/** 兼容现有 AI 接口，委托上传登记、历史存储、解析与解题各自的业务用例。 */
@Service
@RequiredArgsConstructor
public class SpringAiAlibabaServiceImpl implements SpringAiAlibabaService {
    /** 会话的模型选择、流式输出和历史管理。 */
    private final ChatSessions chat;
    /** 题目解答及结构化结果。 */
    private final AiQuestionSolver aiQuestionSolver;
    private final UploadIntake intake;
    private final TaskLedger ledger;
    private final RubricTextParser textParser;

    /** 登记知识库上传，返回可恢复的任务标识。 */
    @Override
    public Result<String> addDocuments(MultipartFile file, Long userId, String requestId) {
        return intake.submit(file, userId, TaskKind.KNOWLEDGE, null, requestId);
    }

    /** 登记试卷解析，重复提交复用原任务。 */
    @Override
    public Result<String> submitRubricFileParse(MultipartFile file, Long userId, Integer modelType, String requestId) {
        return intake.submit(file, userId, TaskKind.PAPER, modelType, requestId);
    }

    /** 只查询当前用户的知识库任务。 */
    @Override
    public Result<RubricParseTaskStatus> getKbUploadTask(String taskId, Long userId) {
        return ledger.find(taskId, userId, TaskKind.KNOWLEDGE);
    }

    /** 只查询当前用户的试卷草稿。 */
    @Override
    public Result<RubricParseTaskStatus> getRubricParseTask(String taskId, Long userId) {
        return ledger.find(taskId, userId, TaskKind.PAPER);
    }

    /** 查询本人最近十条未过期的同类任务。 */
    @Override
    public Result<List<RecentUpload>> recentUploads(Long userId, TaskKind kind) {
        return Result.success(ledger.recent(userId, kind));
    }

    /** 本地规则解析不占用外部模型额度。 */
    @Override
    public Result<List<AiRubric>> handleRubricFileLocal(MultipartFile file, Long userId) {
        return textParser.local(file, userId);
    }

    /** 使用知识库证据进行流式应答。 */
    @Override
    public Flux<String> ragQuery(QueryRequest request, Long userId) {
        return chat.ragQuery(request, userId);
    }

    /** 获取当前账号对应类型的会话列表。 */
    @Override
    public Result<List<String>> getHistory(String userId, String type) {
        return chat.getHistory(userId, type);
    }

    /** 发送常规对话请求并返回流式正文。 */
    @Override
    public Flux<String> query(QueryRequest request, Long userId) {
        return chat.query(request, userId);
    }

    /** 依据当前首条消息向前加载历史。 */
    @Override
    public Result<ChatHistoryPage> historyPage(Long userId, String type, String sessionId, Integer before, String anchor) {
        return chat.historyPage(userId, type, sessionId, before, anchor);
    }

    /** 兼容老客户端的完整历史接口。 */
    @Override
    public Result<List<ChatHistoryMessage>> getHistoryBySessionId(String sessionId, String userId, String type) {
        return chat.getHistoryBySessionId(sessionId, userId, type);
    }

    /** 同步清理会话内容和最近访问列表。 */
    @Override
    public Result<Boolean> deleteHistory(String sessionId, Long userId, String type) {
        return chat.deleteHistory(sessionId, userId, type);
    }

    /** 按绝对位置及消息标识删除历史消息。 */
    @Override
    public Result<Boolean> deleteMessages(String sessionId, Long userId, String type,
                                          List<Integer> messageIndices, List<String> messageIds) {
        return chat.deleteMessages(sessionId, userId, type, messageIndices, messageIds);
    }

    /** 兼容旧版单项解答与字符串结果。 */
    @Override
    public Result<String> aiSolveQuestion(String questionText, String questionType, String optionsJson, String generateType, Long userId) {
        // AI 解题全链路已拆分至 AiQuestionSolver，此处仅作接口委托
        return aiQuestionSolver.aiSolveQuestion(questionText, questionType, optionsJson, generateType, userId);
    }

    /** 新版整题解答与旧接口共享同一解题过程。 */
    @Override
    public Result<SolutionResponse> solve(SolutionRequest request, Long userId) {
        return aiQuestionSolver.solve(request, userId);
    }
}
