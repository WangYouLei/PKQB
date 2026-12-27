package pkqb.documents.processing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import pkqb.ai.QuestionModelRouter;
import pkqb.common.Result;
import pkqb.documents.processing.PdfImageStager.PageImage;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.entity.ProcessingTaskEntity;
import pkqb.service.OssService;
import pkqb.service.strategy.QuestionExtractContext;
import pkqb.service.strategy.impl.*;
import pkqb.util.LatexMathCleaner;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 确保解析链路保留数学含义、选项边界和 PDF 原始页码。 */
class QuestionParsingTest {
    private final ParserExecutor executor = new ParserExecutor();

    /** 释放本用例的分片执行器，不影响其他解析测试。 */
    @org.junit.jupiter.api.AfterEach
    void releaseWorkers() {
        executor.shutdown();
    }

    /** 原文清洗仅统一换行，不丢失幂次、分母范围、根号、货币或成对定界符。 */
    @Test
    void preservesMathematicalStructure() {
        String formula = "\\(x^{10} + \\frac{a+b}{c+d} + \\sqrt{x+1}\\) 与 $2^{n+1}$，价格 $50";
        assertEquals(formula + "\n解", LatexMathCleaner.clean(formula + "\r\n解"));
        assertNull(LatexMathCleaner.clean(null));
    }

    /** 同行、跨行及中英文标点能得到相同的四个选项并识别下一道填空题。 */
    @Test
    void extractsInlineAndMultilineOptions() {
        var parser = new QuestionExtractContext(List.of(new TrueFalseQuestionStrategy(),
                new FillBlankQuestionStrategy(), new MultipleChoiceQuestionStrategy(),
                new SingleChoiceQuestionStrategy(), new ShortAnswerQuestionStrategy(),
                new CalculationQuestionStrategy()));
        for (String options : List.of("A. 1 B. 2 C. 3 D. 4", "A. 1\nB. 2\nC. 3\nD. 4",
                "A．1　B、2 C：3 D）4")) {
            var rows = parser.extractQuestions("1. 1+1等于几？\n" + options + "\n答案：B\n2. 2+2=___\n答案：4");
            assertEquals(2, rows.size());
            assertEquals(List.of("A. 1", "B. 2", "C. 3", "D. 4"), rows.get(0).get("options"));
            assertEquals("fill_in_the_blanks", rows.get(1).get("questionType"));
        }
        var inline = parser.extractQuestions("1. 选颜色？ A. 蓝色 B. 红色\n\nC. 绿色\n答案：A").get(0);
        assertEquals("选颜色？", inline.get("question"));
        assertEquals(List.of("A. 蓝色", "B. 红色", "C. 绿色"), inline.get("options"));
        var row = parser.extractQuestions("1. 请选择？\nA. Paris B. New York C. Point A. D. 3.14\n答案：A").get(0);
        assertEquals(List.of("A. Paris", "B. New York", "C. Point A.", "D. 3.14"), row.get("options"));
    }

    /** 三页中仅第二页缺失，只重试这一页，仍失败时展示从 1 开始的原始页码。 */
    @Test
    void retriesAndReportsOnlyUnresolvedPages() {
        var oss = mock(OssService.class);
        var stager = new PdfImageStager(oss, executor);
        var parser = new RubricVisionParser(new ObjectMapper(), mock(QuestionModelRouter.class), stager, executor);
        List<PageImage> pages = List.of(new PageImage(0, new byte[]{1}), new PageImage(1, new byte[]{2}),
                new PageImage(2, new byte[]{3}));
        Map<Integer, String> urls = new HashMap<>(Map.of(0, "page1", 2, "page3"));
        List<Integer> failed = new ArrayList<>();
        when(oss.upload(contains("/page-1-"), any(byte[].class), eq("image/jpeg")))
                .thenThrow(new IllegalStateException("模拟失败")).thenReturn("page2");
        stager.retryMissingPages(pages, urls, failed, 1L, null);
        assertEquals(List.of(1), failed);
        var warning = parser.buildSuccessResult(List.of(new AiRubric()), failed).getMessage();
        assertTrue(warning.contains("第 2 页解析失败"));
        failed.clear();
        stager.retryMissingPages(pages, urls, failed, 1L, null);
        assertTrue(failed.isEmpty());
        assertEquals("page2", urls.get(1));
        verify(oss, times(2)).upload(contains("/page-1-"), any(byte[].class), eq("image/jpeg"));
        verifyNoMoreInteractions(oss);
    }

    /** 验证渲染只保留当前两页，空白页不送模型，重复素材只上传一次。 */
    @Test
    void rendersInWindowsAndReleasesImageBytes() throws Exception {
        var oss = mock(OssService.class);
        var stager = new PdfImageStager(oss, executor);
        var pages = new java.util.TreeMap<Integer, String>();
        var images = new ArrayList<PdfImageStager.ExtractedImage>();
        var failures = new ArrayList<Integer>();
        var completedUploads = new AtomicInteger();
        var beforeWindow = new ArrayList<Integer>();
        when(oss.upload(anyString(), any(byte[].class), eq("image/jpeg"))).thenAnswer(call -> {
            byte[] jpeg = call.getArgument(1);
            assertTrue(jpeg.length > 0);
            try (var input = new java.io.ByteArrayInputStream(jpeg)) {
                var decoded = javax.imageio.ImageIO.read(input);
                assertNotNull(decoded);
                assertTrue((long) decoded.getWidth() * decoded.getHeight() <= 4_000_000);
                decoded.flush();
            }
            String key = call.getArgument(0);
            if (key.contains("/page-")) completedUploads.incrementAndGet();
            return "https://example.invalid/" + key;
        });
        try (var doc = new PDDocument()) {
            var picture = LosslessFactory.createFromImage(doc, new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB));
            for (int i = 0; i < 6; i++) {
                var page = new PDPage(new PDRectangle(200, 220));
                doc.addPage(page);
                if (i == 2) continue;
                try (var content = new PDPageContentStream(doc, page)) {
                    content.drawImage(picture, 20, 30, 80, 80);
                }
            }
            stager.renderAndUpload(doc, 1L, pages, images, failures, msg -> beforeWindow.add(completedUploads.get()));
        }
        assertEquals(List.of(0, 2, 3), beforeWindow);
        assertEquals(List.of(0, 1, 3, 4, 5), new ArrayList<>(pages.keySet()));
        assertTrue(failures.isEmpty());
        assertEquals(1, images.size());
        assertEquals(0, images.get(0).index());
        assertEquals(0, images.get(0).pageIndex());
        verify(oss, times(6)).upload(anyString(), any(byte[].class), eq("image/jpeg"));
    }

    /** 只有明确可降级的视觉失败进入文本解析，一次任务最多降级一次。 */
    @Test
    void fallbackIsOwnedByOrchestrator() {
        var vision = mock(RubricVisionParser.class);
        var text = mock(RubricTextParser.class);
        var parser = new PaperParser(vision, text);
        var task = new ProcessingTaskEntity();
        task.setUserId(1L);
        var file = new StagedDocument(java.nio.file.Path.of("unused"), "a.pdf", "application/pdf", 1);
        var budget = mock(TaskBudget.class);
        when(vision.parse(eq(file), eq(1L), eq(budget), any()))
                .thenReturn(new RubricVisionParser.Attempt(Result.error("未识别"), true))
                .thenReturn(new RubricVisionParser.Attempt(Result.error("超过上限"), false));
        when(text.parse(eq(file), eq(1L), eq(budget), any())).thenReturn(Result.success("文本完成", List.of(new AiRubric())));
        assertTrue(parser.parse(file, task, budget, ignored -> { }).getMessage().contains("转为文本"));
        assertEquals("超过上限", parser.parse(file, task, budget, ignored -> { }).getMessage());
        verify(text).parse(eq(file), eq(1L), eq(budget), any());
    }

    /** 长材料题、不同选项和不同配图均保留，分段重复题只保存第一份。 */
    @Test
    void overlappingChunksKeepDistinctQuestions() {
        String stem = "材料中的实验现象。".repeat(15);
        var first = new AiRubric();
        first.setQuestion(stem + "原因是什么？");
        var next = new AiRubric();
        next.setQuestion(stem + "影响是什么？");
        var overlap = new AiRubric();
        overlap.setQuestion("  " + first.getQuestion() + "\n");
        var changed = new AiRubric();
        changed.setQuestion(first.getQuestion());
        changed.setOptions(new String[]{"A", "B"});
        var figure = new AiRubric();
        figure.setQuestion(first.getQuestion());
        var image = new AiRubric.AiResource();
        image.setType("question_image");
        image.setUrl("image-one");
        figure.setResources(List.of(image));
        assertEquals(List.of(first, next, changed, figure),
                RubricTextParser.dedupeRubrics(List.of(first, next, overlap, changed, figure)));
    }
    /** 清理归属本任务的截图和未引用题图，保留草稿引用、其他用户图片和持久对象。 */
    @Test
    void releasesOnlyUnusedImagesFromThisUpload() {
        var storage = mock(OssService.class);
        var stager = new PdfImageStager(storage, executor);
        when(storage.extractObjectKeyFromUrl(anyString())).thenAnswer(call -> call.getArgument(0));
        var images = List.of(new PdfImageStager.ExtractedImage(0, "question-image/1/keep.jpg", 0),
                new PdfImageStager.ExtractedImage(1, "question-image/1/drop.jpg", 0));
        stager.release(1L, List.of("question-image/1/page.jpg", "question-image/10/page.jpg",
                "question-image-persistent/keep.jpg"), images, java.util.Set.of("question-image/1/keep.jpg"));
        verify(storage).delete("question-image/1/page.jpg");
        verify(storage).delete("question-image/1/drop.jpg");
        verify(storage, times(2)).delete(anyString());
        stager.release(1L, List.of(), images, java.util.Set.of());
        verify(storage).delete("question-image/1/keep.jpg");
    }
}
