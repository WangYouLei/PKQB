package pkqb.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pkqb.common.Result;
import pkqb.config.GlobalExceptionHandler;
import pkqb.enums.ModelChannel;
import pkqb.pojo.dto.ChatHistoryMessage;
import pkqb.pojo.dto.RubricSnapshot;
import pkqb.service.*;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 在模拟 Servlet 环境验证 JSON、参数绑定与校验规则，不启动 Web 服务。 */
class ApiContractTest {

    /** 题库写入边界。 */
    private final RubricService papers = mock(RubricService.class);
    /** 图片对象存储边界。 */
    private final OssService storage = mock(OssService.class);
    /** 密钥变更边界。 */
    private final UserApiKeyService keys = mock(UserApiKeyService.class);
    /** 会话读取边界。 */
    private final SpringAiAlibabaService chat = mock(SpringAiAlibabaService.class);
    /** 只注册待验证的控制器和生产异常处理器。 */
    private MockMvc mvc;

    /** 使用真实 HTTP 参数解析器和校验器，不访问远端基础设施。 */
    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(
                new RubricController(papers, storage, mock(pkqb.insights.LearningMeasures.class)),
                new UserApiKeyController(keys),
                new SpringAiAlibabaController(chat, mock(RateLimitService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** 修改允许缺省班级，创建仍要求填写，空白标题拒绝。 */
    @Test
    void metadataHasIndependentCreateAndUpdateValidation() throws Exception {
        when(papers.updateRubric(any(), eq(7L))).thenReturn(Result.success("已保存"));
        mvc.perform(put("/api/rubric/update").requestAttr("userId", 7L)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":1,\"title\":\"新名\",\"isPrivate\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        verify(papers).updateRubric(argThat(data -> data.getClassName() == null
                && Boolean.FALSE.equals(data.getIsPrivate()) && "新名".equals(data.getTitle())), eq(7L));
        mvc.perform(put("/api/rubric/update").requestAttr("userId", 7L)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":1,\"title\":\" \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/rubric/add-rubric").requestAttr("userId", 7L)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"试卷\"}"))
                .andExpect(status().isBadRequest());
    }

    /** 快照中的版本号和题目主键可往返，旧客户端多传的只读字段不会覆盖数据库。 */
    @Test
    void snapshotAndSaveAcceptExistingJsonNamesAndNestedResources() throws Exception {
        when(papers.getSnapshot(8L, 7L)).thenReturn(Result.success(new RubricSnapshot(12L, List.of())));
        mvc.perform(get("/api/rubric/8/questions/snapshot").requestAttr("userId", 7L))
                .andExpect(jsonPath("$.data.version").value(12)).andExpect(jsonPath("$.data.questions").isArray());
        when(papers.batchSaveQuestions(eq(8L), anyList(), eq(7L), eq(12L))).thenReturn(Result.success("已保存"));
        mvc.perform(post("/api/rubric/8/questions/batch").requestAttr("userId", 7L).param("version", "12")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                [{"id":42,"rubricId":8,"questionText":"x < 2","questionType":"calculation",
                                  "orderIndex":3,"deleted":1,"resources":[{"id":15,"type":"question_image",
                                  "url":"https://example.invalid/image.png","sortOrder":1}]}]
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        verify(papers).batchSaveQuestions(eq(8L), argThat(items -> items.size() == 1
                && items.get(0).getId() == 42L && items.get(0).getDeleted() == null
                && "x < 2".equals(items.get(0).getQuestionText())
                && "question_image".equals(items.get(0).getResources().get(0).getType())), eq(7L), eq(12L));
    }

    /** 单渠道保存和删除均携带选定渠道，缺少范围时没有删除副作用。 */
    @Test
    void keyOperationsRequireExplicitDeletionScope() throws Exception {
        mvc.perform(post("/api/apikey").requestAttr("userId", 7L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"apiKey\":\"example\",\"channel\":\"deepseek\"}"))
                .andExpect(jsonPath("$.code").value(200));
        verify(keys).saveApiKey(7L, ModelChannel.DEEPSEEK, "example");
        mvc.perform(delete("/api/apikey").requestAttr("userId", 7L))
                .andExpect(jsonPath("$.code").value(400));
        verify(keys, never()).deleteApiKey(7L);
        mvc.perform(delete("/api/apikey").requestAttr("userId", 7L).param("channel", "deepseek"))
                .andExpect(jsonPath("$.code").value(200));
        verify(keys).deleteApiKey(7L, ModelChannel.DEEPSEEK);
        mvc.perform(delete("/api/apikey").requestAttr("userId", 7L).param("all", "true"))
                .andExpect(jsonPath("$.code").value(200));
        verify(keys).deleteApiKey(7L);
    }

    /** 类型化结果保留上传地址、历史消息、用量和原来的字段类型。 */
    @Test
    void typedResultsPreserveUrlHistoryAndUsageFields() throws Exception {
        var file = new MockMultipartFile("file", "demo.png", "image/png", new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10});
        when(storage.getPublicUrl(startsWith("question-image/7/"))).thenReturn("https://example.invalid/demo");
        mvc.perform(multipart("/api/rubric/upload-image").file(file).requestAttr("userId", 7L))
                .andExpect(jsonPath("$.data.url").value("https://example.invalid/demo"));
        when(chat.getHistoryBySessionId("abc", "7", "chat")).thenReturn(Result.success(
                List.of(new ChatHistoryMessage("id1", "user", "x < 2", 15L))));
        mvc.perform(get("/api/ai/get-history-by-sessionId").requestAttr("userId", 7L)
                        .param("type", "chat").param("sessionId", "abc"))
                .andExpect(jsonPath("$.data[0].id").value("id1"))
                .andExpect(jsonPath("$.data[0].role").value("user"))
                .andExpect(jsonPath("$.data[0].timestamp").value(15))
                .andExpect(jsonPath("$.data[0].content").value("x < 2"));
        mvc.perform(get("/api/ai/usage").requestAttr("userId", 7L).param("type", "chat"))
                .andExpect(jsonPath("$.data.hasOwnApiKey").value(true))
                .andExpect(jsonPath("$.data.limit").value(-1))
                .andExpect(jsonPath("$.data.remaining").value(-1))
                .andExpect(jsonPath("$.data.used").value(0));
    }

    /** 新版使用请求体传递题干和空选项，旧版字符串接口继续保持原始 JSON 层级。 */
    @Test
    void solutionContractsCoexist() throws Exception {
        when(chat.solve(any(), eq(7L))).thenReturn(Result.success(
                new pkqb.pojo.dto.SolutionResponse("B", "代入", List.of("第一步", "第二步"))));
        mvc.perform(post("/api/ai/solutions").requestAttr("userId", 7L).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"questionText":"x < 3","questionType":"single_choice","options":["", "蓝色"]}
                    """)).andExpect(jsonPath("$.data.answer").value("B"))
                .andExpect(jsonPath("$.data.steps[1]").value("第二步"));
        verify(chat).solve(argThat(q -> q.options().get(0).isEmpty() && "x < 3".equals(q.questionText())), eq(7L));
        when(chat.aiSolveQuestion(anyString(), anyString(), isNull(), eq("all"), eq(7L)))
                .thenReturn(Result.success("{\"answer\":\"B\"}"));
        mvc.perform(post("/api/ai/ai-solve").requestAttr("userId", 7L).param("questionText", "x < 3")
                .param("questionType", "single_choice").param("generateType", "all"))
                .andExpect(jsonPath("$.data").isString()).andExpect(jsonPath("$.data").value("{\"answer\":\"B\"}"));
    }

    /** 文件名与实际头部不一致时不把内容转发给对象存储。 */
    @Test
    void invalidImageIsRejectedBeforeStorage() throws Exception {
        var file = new MockMultipartFile("file", "demo.png", "image/png", new byte[]{1, 2});
        mvc.perform(multipart("/api/rubric/upload-image").file(file).requestAttr("userId", 7L))
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(storage);
    }

    /** 下载仅在实际写响应时打开对象流，正常结束和客户端断开都要释放存储连接。 */
    @Test
    void downloadsAreLazyPrivateAndClosedOnDisconnect() throws Exception {
        var files = mock(FileService.class);
        var controller = new FileController(files);
        var entity = new pkqb.pojo.entity.FileEntity();
        entity.setFileName("课堂 讲义.pdf");
        entity.setMinioKey("knowledge/7/document.pdf");
        var source = spy(new java.io.ByteArrayInputStream(new byte[]{5, 6, 7}));
        when(files.downloadFile(9L, 7L)).thenReturn(new FileService.FileDownload(entity,
                () -> storage.openStream(entity.getMinioKey())));
        when(storage.openStream(entity.getMinioKey())).thenReturn(source);
        var response = controller.downloadFile(9L, 7L);
        verify(storage, never()).openStream(anyString());
        org.junit.jupiter.api.Assertions.assertEquals("private, no-store", response.getHeaders().getCacheControl());
        org.junit.jupiter.api.Assertions.assertEquals(MediaType.APPLICATION_PDF, response.getHeaders().getContentType());
        org.junit.jupiter.api.Assertions.assertTrue(response.getHeaders().getFirst("Content-Disposition").contains("%20"));
        var output = new java.io.ByteArrayOutputStream();
        response.getBody().writeTo(output);
        verify(source).close();
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[]{5, 6, 7}, output.toByteArray());

        var interrupted = spy(new java.io.ByteArrayInputStream(new byte[]{8, 9}));
        when(storage.openStream(entity.getMinioKey())).thenReturn(interrupted);
        var broken = new java.io.OutputStream() {
            /** 模拟浏览器中途取消文件接收。 */
            @Override public void write(int value) throws java.io.IOException { throw new java.io.IOException("连接已断开"); }
        };
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> controller.downloadFile(9L, 7L).getBody().writeTo(broken));
        verify(interrupted).close();
    }
}
