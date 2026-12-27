package pkqb.documents.processing;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.QuestionOrigin;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 对真实 PDFBox 输出做回读，证明选区不会连带传出页面其余部分。 */
class DraftPagesTest {
    /** 左半页裁剪后，只能得到红色区域。重试时文件内容稳定，上传回执可以安全复用。 */
    @Test
    void areaOnlyAndStableRetry() throws Exception {
        var image = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(Color.RED);
            graphics.fillRect(0, 0, 100, 100);
            graphics.setColor(Color.BLUE);
            graphics.fillRect(100, 0, 100, 100);
        } finally { graphics.dispose(); }
        var region = new QuestionOrigin.Region(0, 0, 500, 1000);
        var content = DraftPages.cropPdf(image, region);
        assertArrayEquals(content, DraftPages.cropPdf(image, region));
        try (var pdf = Loader.loadPDF(content)) {
            assertEquals(1, pdf.getNumberOfPages());
            var restored = new PDFRenderer(pdf).renderImage(0, 1);
            assertEquals(100, restored.getWidth());
            assertEquals(100, restored.getHeight());
            assertTrue(new Color(restored.getRGB(95, 50)).getRed() > 240);
            assertTrue(new Color(restored.getRGB(95, 50)).getBlue() < 10);
        }
        assertThrows(IllegalArgumentException.class, () ->
                DraftPages.cropPdf(image, new QuestionOrigin.Region(1, 1, 1, 20)));
    }

    /** 非本次所见页码和越界框全部丢弃，模型无权声明已核对。 */
    @Test
    void onlyAcceptLocationsWithinActualChunk() {
        var q = new AiRubric();
        q.setAnswer("A");
        var box = new QuestionOrigin.Region(10, 10, 400, 800);
        q.setOrigin(new QuestionOrigin(99, box, "伪造", "B", "C", true));
        RubricVisionParser.locate(List.of(q), List.of(2, 3));
        assertEquals("第 3 至 4 页", q.getOrigin().locator());
        assertNull(q.getOrigin().page());
        assertNull(q.getOrigin().region());
        assertEquals("A", q.getOrigin().originalAnswer());
        assertFalse(q.getOrigin().confirmed());
        q.setOrigin(new QuestionOrigin(4, box, "", "", null, true));
        RubricVisionParser.locate(List.of(q), List.of(2, 3));
        assertEquals(box, q.getOrigin().region());
        assertEquals(4, q.getOrigin().page());
        q.setOrigin(new QuestionOrigin(4, new QuestionOrigin.Region(-5, 0, 10, 10), "", "", null, true));
        RubricVisionParser.locate(List.of(q), List.of(3));
        assertNull(q.getOrigin().region());
    }
}
