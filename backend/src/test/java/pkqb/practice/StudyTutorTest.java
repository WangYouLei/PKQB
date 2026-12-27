package pkqb.practice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pkqb.ai.AiQuestionSolver;
import pkqb.common.Result;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.pojo.dto.SolutionRequest;
import pkqb.pojo.dto.SolutionResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实练习存储验证题内讲解授权，模型调用替换为本地桩。 */
class StudyTutorTest extends LearningFixture {
    /** 统计传给模型的上下文，避免任何网络调用。 */
    private final AiQuestionSolver solver = mock(AiQuestionSolver.class);
    /** 不额外发送资料或要求独立复核。 */
    private final StudyTutor.Scope minimal = new StudyTutor.Scope(false, false);
    /** 被测服务沿用真实的权限、快照和提交记录。 */
    private StudyTutor tutor;

    /** 在隔离数据库建立练习后绑定答疑服务。 */
    @BeforeEach
    void prepareTutor() {
        tutor = new StudyTutor(practice, solver, codec);
    }

    /** 未交卷、伪造用户、提前揭晓和带图题都不会触发文字模型。 */
    @Test
    void neverSendsUnsubmittedOrIncompleteQuestions() {
        var view = start();
        assertThrows(ConflictException.class, () -> tutor.explain(2, view.id(), 1, minimal));
        assertThrows(ResourceNotFoundException.class, () -> tutor.variant(1, view.id(), 1));
        var revealed = inTransaction(() -> practice.progress(2, view.id(), new PracticeModels.Progress(0, 1, 1, "", 3)));
        assertThrows(ConflictException.class, () -> tutor.variant(2, view.id(), 1));
        submit(revealed, "seen", "0.5");
        assertThrows(IllegalArgumentException.class, () -> tutor.explain(2, view.id(), 1, minimal));
        verifyNoInteractions(solver);
    }

    /** 采用同版快照和本人已交答案。答疑和出题都不重计分。 */
    @Test
    void usesFrozenQuestionAndSubmittedAnswer() {
        jdbc.update("DELETE FROM question_resource WHERE question_id=101");
        var view = submit(start(), "answer", "0.25");
        jdbc.update("UPDATE question SET question_text='另一道题',answer='1' WHERE id=101");
        var expected = new SolutionRequest("一半等于多少？", "calculation", List.of(), true, true);
        when(solver.solveAttempt(expected, 2L, "0.25", "0.5"))
                .thenReturn(Result.success(new SolutionResponse("1/2", "折半", List.of())));
        assertEquals("1/2", tutor.explain(2, view.id(), 1, new StudyTutor.Scope(true, true)).getData().answer());
        when(solver.variant(2, new SolutionRequest("一半等于多少？", "calculation", List.of(), false, false),
                view.prompt().topic())).thenReturn(Result.error(429, "额度不足"));
        assertEquals(429, tutor.variant(2, view.id(), 1).getCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM practice_attempt", Integer.class));
    }

    /** 模型处理中撤回班级试卷时，禁止返回原卷讲解。 */
    @Test
    void rechecksAccessBeforeDelivery() {
        jdbc.update("DELETE FROM question_resource WHERE question_id=101");
        var view = submit(start(), "answer", "50%");
        when(solver.solveAttempt(any(), eq(2L), anyString(), anyString())).thenAnswer(call -> {
            jdbc.update("UPDATE rubric SET is_private=1 WHERE id=10");
            return Result.success(new SolutionResponse("0.5", "推导", List.of()));
        });
        assertThrows(PermissionDeniedException.class, () -> tutor.explain(2, view.id(), 1, minimal));
        assertThrows(PermissionDeniedException.class, () -> tutor.variant(2, view.id(), 1));
        verify(solver, never()).variant(anyLong(), any(), any());
    }
}
