package pkqb.documents.processing;

import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pkqb.common.Result;
import pkqb.documents.DocumentPolicy;
import pkqb.documents.DraftModels;
import pkqb.documents.DraftSources;
import pkqb.documents.UploadIntake;
import pkqb.enums.TaskKind;
import pkqb.pojo.dto.QuestionOrigin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/** 对已获授权的私有 PDF 渲染一页，局部重识别只向原任务队列提交用户圈选的像素。 */
@Service
@RequiredArgsConstructor
public class DraftPages {
    /** 读取原件时再次核验本人和有效期。 */
    private final DraftSources sources;
    /** 共用现有接收容量、去重、模型预算和结果恢复。 */
    private final UploadIntake intake;
    /** 与常规视觉识别共用上传页数上限。 */
    @Value(DocumentPolicy.PDF_PAGE_LIMIT)
    private int maxPages = 300;

    /** 生成不含脚本、批注、链接等可执行内容的单页预览。 */
    public byte[] preview(long user, String id, int page) {
        return render(user, id, page, null);
    }

    /** 只提交一页裁剪后的图片，不在请求中传递可由外部指定的文件路径。 */
    public Result<String> recognize(long user, String id, DraftModels.Crop crop) {
        if (!crop.region().valid()) throw new IllegalArgumentException("请在原卷内选择有效的题目区域");
        byte[] file = render(user, id, crop.page(), crop.region());
        try (var staged = StagedDocument.copy("局部校对-第" + crop.page() + "页.pdf", "application/pdf", file.length,
                new ByteArrayInputStream(file))) {
            return intake.submit(staged, user, TaskKind.PAPER, 2, crop.requestId());
        } catch (IOException ex) {
            throw new IllegalStateException("局部识别文件暂存失败", ex);
        }
    }

    /** 同时限制原件大小、PDF 页数、图片像素及并发渲染数。 */
    private byte[] render(long user, String id, int number, QuestionOrigin.Region region) {
        if (!PdfImageStager.RENDERERS.tryAcquire()) throw new IllegalArgumentException("页面渲染繁忙，请稍后重试");
        try {
            var source = sources.read(user, id);
            if (!source.filename().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                throw new IllegalArgumentException("只有 PDF 原件支持分页对照");
            }
            try (PDDocument file = Loader.loadPDF(source.data())) {
                if (file.getNumberOfPages() > maxPages || number < 1 || number > file.getNumberOfPages()) {
                    throw new IllegalArgumentException("页码超出原件范围或文档页数过多");
                }
                PDFRenderer renderer = new PDFRenderer(file);
                renderer.setSubsamplingAllowed(true);
                var page = PdfImageStager.render(renderer, file.getPage(number - 1), number - 1);
                try {
                    if (region != null) return cropPdf(page, region);
                    var output = new ByteArrayOutputStream();
                    if (!ImageIO.write(page, "jpg", output)) throw new IOException("页面编码失败");
                    return output.toByteArray();
                } finally { page.flush(); }
            } catch (IOException ex) {
                throw new IllegalArgumentException("无法读取这一页，请检查 PDF 是否损坏或加密", ex);
            }
        } finally { PdfImageStager.RENDERERS.release(); }
    }

    /** 将图像选区单独绘制到全新的 PDF，避免在裁剪框外保留未授权的原件内容。 */
    static byte[] cropPdf(BufferedImage page, QuestionOrigin.Region region) throws IOException {
        int x = page.getWidth() * region.left() / 1000;
        int y = page.getHeight() * region.top() / 1000;
        int width = page.getWidth() * region.right() / 1000 - x;
        int height = page.getHeight() * region.bottom() / 1000 - y;
        if (!region.valid() || width < 8 || height < 8) throw new IllegalArgumentException("选区太小，请重新框选");
        var output = new ByteArrayOutputStream();
        try (var result = new PDDocument()) {
            // PDFBox 默认用当前时间生成文件标识。相同的圈选请求必须能复用上传去重凭据。
            result.setDocumentId(0L);
            var target = new PDPage(new PDRectangle(width, height));
            result.addPage(target);
            var part = page.getSubimage(x, y, width, height);
            var image = JPEGFactory.createFromImage(result, part, .92f);
            try (var stream = new PDPageContentStream(result, target)) {
                stream.drawImage(image, 0, 0, width, height);
            }
            result.save(output);
        }
        return output.toByteArray();
    }
}
