package pkqb.documents.processing;

import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.tika.Tika;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import pkqb.documents.DocumentPolicy;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 提取用于本地解析、模型分片和知识库索引的正文，超限即终止，不发布截断的内容。 */
@Service
@Slf4j
class DocumentTextReader {
    /** PDFBox 在整页排版前会保留每个字形的位置，限制极端密集页面的中间对象数。 */
    private static final int MAX_GLYPHS_PER_PAGE = 100_000;
    /** 整份文档允许提取的 UTF-16 代码单元数。 */
    private final int maxChars;
    /** 单份 PDF 的页数上限，含空白页。 */
    private final int maxPages;

    /** 为 Tika 额外读取一个字符，区分恰好达到上限和正文被截断。 */
    DocumentTextReader(@Value("${pkqb.ai.parse.max-text-chars:2000000}") int maxChars,
                       @Value(DocumentPolicy.PDF_PAGE_LIMIT) int maxPages) {
        if (maxChars < 1 || maxChars == Integer.MAX_VALUE || maxPages < 1) {
            throw new IllegalArgumentException("文档正文和页数上限配置无效");
        }
        this.maxChars = maxChars;
        this.maxPages = maxPages;
    }

    /**
     * 读取完整正文。PDF 每个有内容的页面对应一段，其余文档返回一段。
     * @param file 已通过上传类型校验的原件，调用方持有原件的生命周期
     * @return 顺序与原文一致的正文段
     * @throws ReadFailure 文档超限、受保护或损坏时返回可展示的提示
     */
    List<String> read(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null) throw new ReadFailure("文件名不能为空");
        try (var input = new BufferedInputStream(file.getInputStream())) {
            input.mark(5);
            String header = new String(input.readNBytes(5), StandardCharsets.ISO_8859_1);
            input.reset();
            if (name.toLowerCase(Locale.ROOT).endsWith(".pdf") || header.startsWith("%PDF-")) {
                if (file instanceof StagedDocument staged) return readPdf(staged);
                try (var local = StagedDocument.copy(name, file.getContentType(), file.getSize(), input)) {
                    return readPdf(local);
                }
            }
            var metadata = new Metadata();
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
            String text = new Tika().parseToString(input, metadata, maxChars + 1);
            if (text.length() > maxChars) throw tooLong();
            return List.of(text);
        } catch (ReadFailure ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("文档提取失败，异常类型={}", ex.getClass().getSimpleName());
            throw new ReadFailure("读取文档失败，请检查文件格式、完整性及加密状态");
        }
    }

    /** 使用文件随机读取和单次遍历，限制单页排版和整份正文这两处内存开销。 */
    private List<String> readPdf(StagedDocument file) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(file.path().toFile())) {
            if (pdf.getNumberOfPages() > maxPages) {
                throw new ReadFailure("PDF 超过 " + maxPages + " 页，请拆分后上传");
            }
            var pages = new PageWriter();
            new PDFTextStripper() {
                /** 当前页已经处理的字形数。 */
                private int glyphs;

                /** 在 PDFBox 缓存位置之前限制字形数量。 */
                @Override
                protected void processTextPosition(TextPosition position) {
                    if (++glyphs > MAX_GLYPHS_PER_PAGE) throw new ReadFailure("PDF 单页文字过多，请拆分后上传");
                    super.processTextPosition(position);
                }

                /** 按页收集结果，防止跨页题干直接粘连。 */
                @Override
                protected void endPage(PDPage page) throws IOException {
                    super.endPage(page);
                    pages.finishPage(getCurrentPageNo());
                    glyphs = 0;
                }
            }.writeText(pdf, pages);
            return pages.texts;
        }
    }

    /** 生成不包含文档内容和第三方错误信息的超限提示。 */
    private ReadFailure tooLong() {
        return new ReadFailure("文档正文超过 " + maxChars + " 个字符，请拆分后上传");
    }

    /** PDFBox 的同步输出目标。分页只清空当前缓冲，整份文档共用剩余配额。 */
    private final class PageWriter extends Writer {
        /** 依次保存已完成页的文本。 */
        private final List<String> texts = new ArrayList<>();
        /** 正在写入的一页。 */
        private final StringBuilder page = new StringBuilder();
        /** 尚未使用的正文字符数。 */
        private int remaining = maxChars;

        /** 写入前校验，超出预算时丢弃整次提取结果。 */
        @Override
        public void write(char[] buffer, int offset, int length) {
            if (length > remaining) throw tooLong();
            remaining -= length;
            page.append(buffer, offset, length);
        }

        /** 保存当前页，空白页不作为文本片段进入后续分段。 */
        void finishPage(int number) {
            // 空白页可能不触发 endPage，补齐空位，防止后续引用向前错页。
            while (texts.size() < number - 1) texts.add("");
            texts.add(page.toString());
            page.setLength(0);
        }

        /** 文本已同步写入内存，无底层流需要刷新。 */
        @Override public void flush() { }

        /** PDF 文档由外层关闭，写入器没有独立资源。 */
        @Override public void close() { }
    }

    /** 允许直接作为本地解析错误或异步任务失败原因的消息。 */
    static final class ReadFailure extends RuntimeException {
        /** 只接收应用定义的中文提示。 */
        ReadFailure(String message) {
            super(message);
        }
    }
}
