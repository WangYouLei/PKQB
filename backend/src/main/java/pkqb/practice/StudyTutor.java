package pkqb.practice;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pkqb.ai.AiQuestionSolver;
import pkqb.common.Result;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.SolutionRequest;
import pkqb.pojo.dto.SolutionResponse;

import java.util.Arrays;
import java.util.List;

/** 题内答疑从服务端读取同版题面，只在正式提交后开放，模型调用完全位于提交事务之外。 */
@Service
@RequiredArgsConstructor
public class StudyTutor {
    /** 练习归属、试卷与作业的实时访问校验。 */
    private final PracticeSessions sessions;
    /** 不携带聊天历史或无关题目的解题服务。 */
    private final AiQuestionSolver solver;
    /** 已冻结选项的 JSON 编解码。 */
    private final StudyJson json;

    /**
     * 本次讲解范围。题目与学生答案均由服务端按练习位置确定。
     * @param useKnowledge 是否允许检索本人当前可见的资料
     * @param verify 是否另行调用模型做独立复核
     */
    public record Scope(boolean useKnowledge, boolean verify) { }

    /** 初次调用与模型返回后都核对当前用户的试卷、作业权限。 */
    private PracticeModels.View submitted(long user, String session, int position) {
        var view = sessions.read(user, session, position);
        if (view.grade() == null || view.solution() == null) throw new ConflictException("请先提交本题再查看 AI 讲解");
        return view;
    }

    /** 只发送冻结的题干、题型、选项和使用者同意的检索选项。 */
    private SolutionRequest prompt(PracticeModels.View view, Scope scope) {
        var q = view.prompt();
        if (!q.resources().isEmpty()) throw new IllegalArgumentException("本题含图，文字解题不能完整核对图中条件，请对照原图");
        List<String> options = q.optionsJson() == null || q.optionsJson().isBlank() ? List.of()
                : Arrays.asList(json.read(q.optionsJson(), String[].class));
        return new SolutionRequest(q.questionText(), q.questionType(), options, scope.useKnowledge(), scope.verify());
    }

    /** 结合本人已提交的原始答案，输出评分点建议、资料引用和可能错因。 */
    public Result<SolutionResponse> explain(long user, String session, int position, Scope scope) {
        var view = submitted(user, session, position);
        boolean corrected = view.marks().stream().anyMatch(m -> m.position() == position && m.correctedVersion() != null);
        var reply = solver.solveAttempt(prompt(view, scope), user, view.answer(), corrected ? null : view.solution().answer());
        if (reply.getData() != null) submitted(user, session, position);
        return reply;
    }

    /** 生成一份未采纳的同类题候选，绝不自动写入题库或影响练习统计。 */
    public Result<AiRubric> variant(long user, String session, int position) {
        var view = submitted(user, session, position);
        var reply = solver.variant(user, prompt(view, new Scope(false, false)), view.prompt().topic());
        if (reply.getData() != null) submitted(user, session, position);
        return reply;
    }
}
