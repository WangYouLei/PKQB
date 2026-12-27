package pkqb.documents.processing;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import pkqb.documents.DocumentPolicy;
import pkqb.documents.processing.DocumentTextReader.ReadFailure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 使用真实 PDF、Office 和纯文本验证正文上限、分页顺序与临时副本生命周期。 */
class DocumentTextReaderTest {
    /** PDF 在一次遍历中保留页序，内容配额属于整份文件。 */
    @Test
    void readsPagesAndRejectsCumulativeOverflow() throws Exception {
        var file = pdf();
        var pages = new DocumentTextReader(256, 2).read(file);
        assertEquals(List.of("alpha", "beta"), pages.stream().map(String::strip).toList());
        int characters = pages.stream().mapToInt(String::length).sum();
        assertEquals(pages, new DocumentTextReader(characters, 2).read(file));
        assertThrows(ReadFailure.class, () -> new DocumentTextReader(characters - 1, 2).read(file));
        assertTrue(assertThrows(ReadFailure.class, () -> new DocumentTextReader(256, 1).read(file))
                .getMessage().contains("1 页"));
    }

    /** 工作线程负责释放原件，失败时也可继续使用，改扩展名不能绕过 PDF 页数限制。 */
    @Test
    void stagedFileRemainsOwnedByCaller() throws Exception {
        var source = pdf();
        var staged = StagedDocument.copy("renamed.txt", "text/plain", source.getSize(), source.getInputStream());
        try (staged) {
            assertThrows(ReadFailure.class, () -> new DocumentTextReader(256, 1).read(staged));
            assertTrue(Files.isRegularFile(staged.path()));
            assertEquals(2, new DocumentTextReader(256, 2).read(staged).size());
        }
        assertFalse(Files.exists(staged.path()));
    }

    /** 文本到达上限时完整保留，超过一个字符即拒绝，不能将 Tika 的前缀当作全文。 */
    @Test
    void distinguishesExactTextFromTruncatedPrefix() {
        var file = new MockMultipartFile("file", "tasks.txt", "text/plain", "a".repeat(100).getBytes(StandardCharsets.UTF_8));
        var result = new DocumentTextReader(256, 1).read(file);
        int size = result.get(0).length();
        assertTrue(size >= 100);
        assertEquals(result, new DocumentTextReader(size, 1).read(file));
        var reader = new DocumentTextReader(size - 1, 1);
        assertThrows(ReadFailure.class, () -> reader.read(file));
        var local = new RubricTextParser(reader, null, null, null, null).local(file, 1L);
        assertEquals(400, local.getCode());
        assertTrue(local.getMessage().contains("拆分"));
    }

    /** 实际读取包含中文的 Office 文档，验证上传入口对格式的约束一致。 */
    @Test
    void readsWordAndValidatesNames() throws Exception {
        try (var document = new XWPFDocument(); var bytes = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText("解析样本甲乙丙");
            document.write(bytes);
            var file = new MockMultipartFile("file", "试卷.DOCX", null, bytes.toByteArray());
            assertTrue(DocumentPolicy.accepts(file.getOriginalFilename()));
            assertTrue(new DocumentTextReader(512, 2).read(file).get(0).contains("解析样本甲乙丙"));
            assertThrows(ReadFailure.class, () -> new DocumentTextReader(3, 2).read(file));
        }
        assertFalse(DocumentPolicy.accepts("file.xls.exe"));
        assertFalse(DocumentPolicy.accepts(".pdf"));
        assertFalse(DocumentPolicy.accepts("a".repeat(252) + ".pdf"));
    }

    /** 创建两页包含可提取文本的 PDF，不依赖本地文件或系统字体。 */
    private MockMultipartFile pdf() throws IOException {
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String line : List.of("alpha", "beta")) {
                var page = new PDPage();
                document.addPage(page);
                try (var stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(font, 12);
                    stream.newLineAtOffset(20, 720);
                    stream.showText(line);
                    stream.endText();
                }
            }
            document.save(bytes);
            return new MockMultipartFile("file", "试卷.PDF", "application/pdf", bytes.toByteArray());
        }
    }
}
