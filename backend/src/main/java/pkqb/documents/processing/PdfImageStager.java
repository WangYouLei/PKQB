package pkqb.documents.processing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;
import pkqb.paper.QuestionImages;
import pkqb.service.OssService;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;

/** PDF 页面和嵌入图片的临时存储。只在当前窗口保留图片字节，识别时只传递页码和地址。 */
@Component
@Slf4j
@RequiredArgsConstructor
final class PdfImageStager {
    /** 临时图片使用独立对象键，清理时严格限制到本次上传账号。 */
    private final OssService ossService;
    /** 与其他文档处理任务共用的有界执行器。 */
    private final ParserExecutor executor;

    /** 每次最多保留两页 JPEG。 */
    private static final int PAGE_WINDOW = 2;
    /** 单页渲染的像素上限，避免异常页面尺寸导致巨型位图。 */
    private static final int MAX_PIXELS = 4_000_000;
    /** 每次只允许两个任务同时展开 PDF 图片。 */
    static final java.util.concurrent.Semaphore RENDERERS = new java.util.concurrent.Semaphore(2, true);

    /** 有界窗口处理页面。页号从 0 开始，空白页跳过，渲染及二次上传均失败的页保留在提示中。 */
    void renderAndUpload(PDDocument document, Long userId, Map<Integer, String> pages,
                         List<ExtractedImage> images, List<Integer> failures,
                         java.util.function.Consumer<String> progress) throws InterruptedException {
        PDFRenderer renderer = new PDFRenderer(document);
        renderer.setSubsamplingAllowed(true);
        Set<String> hashes = new HashSet<>();
        int count = document.getNumberOfPages();
        for (int start = 0; start < count; start += PAGE_WINDOW) {
            int end = Math.min(count, start + PAGE_WINDOW);
            progress.accept("正在处理 PDF 第 " + (start + 1) + "–" + end + " 页，共 " + count + " 页");
            RENDERERS.acquire();
            try {
                List<PageImage> window = new ArrayList<>(PAGE_WINDOW);
                for (int page = start; page < end; page++) {
                    PDPage pdfPage = document.getPage(page);
                    try {
                        BufferedImage image = render(renderer, pdfPage, page);
                        try {
                            if (isNearlyBlank(image)) continue;
                            window.add(new PageImage(page, writeJpeg(image, 0.7f)));
                        } finally {
                            image.flush();
                        }
                    } catch (Exception ex) {
                        failures.add(page);
                        log.warn("PDF 第 {} 页渲染失败", page + 1);
                        continue;
                    }
                    extractAndUpload(pdfPage, page, userId, hashes, images);
                }
                pages.putAll(uploadPages(window, userId));
                retryMissingPages(window, pages, failures, userId, progress);
            } finally {
                RENDERERS.release();
            }
        }
    }

    /** 视觉解析、草稿预览和局部重试共用相同的尺寸限制与坐标基准。 */
    static BufferedImage render(PDFRenderer renderer, PDPage pdfPage, int page) throws IOException {
        var box = pdfPage.getCropBox();
        double pixels = (double) box.getWidth() * box.getHeight();
        if (!Double.isFinite(pixels) || pixels <= 0) throw new IOException("无效页面尺寸");
        float scale = (float) Math.min(115d / 72, Math.sqrt(MAX_PIXELS / pixels));
        scale = Math.min(scale, 4096f / Math.max(box.getWidth(), box.getHeight()));
        return renderer.renderImage(page, scale);
    }

    /**
     * 判断渲染页是否几乎全白：按网格抽样 100x100 个点，99.5% 以上为白色才认定为空白页。
     * 扫描件通常带有噪点/底灰，不会被误判。
     */
    private boolean isNearlyBlank(BufferedImage image) {
        int stepX = Math.max(1, image.getWidth() / 100);
        int stepY = Math.max(1, image.getHeight() / 100);
        long total = 0;
        long white = 0;
        for (int y = 0; y < image.getHeight(); y += stepY) {
            for (int x = 0; x < image.getWidth(); x += stepX) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 0xff;
                int g = (rgb >> 8) & 0xff;
                int b = rgb & 0xff;
                int luminance = (r * 299 + g * 587 + b * 114) / 1000;
                total++;
                if (luminance >= 248) {
                    white++;
                }
            }
        }
        return total > 0 && white * 1000L / total >= 995;
    }

    /**
     * 将 BufferedImage 写入 JPEG 字节数组。
     * 自动把带 alpha 通道的图片转为白底 RGB，避免 JPEG 编码异常/背景变黑。
     */
    private byte[] writeJpeg(BufferedImage image, float quality) throws IOException {
        BufferedImage rgb = flattenToRgb(image);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (var output = ImageIO.createImageOutputStream(baos)) {
            if (output == null) throw new IOException("无法创建 JPEG 输出流");
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(output);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
            if (rgb != image) rgb.flush();
        }
        return baos.toByteArray();
    }

    /** 将透明区域铺成白底，保留不透明原图以减少重复分配。 */
    private BufferedImage flattenToRgb(BufferedImage src) {
        if (!src.getColorModel().hasAlpha()) {
            return src;
        }
        BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, src.getWidth(), src.getHeight());
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    /**
     * 若图片最长边超过 maxEdge，等比缩小到 maxEdge；否则原样返回。
     * 视觉模型内部会把输入图缩到自身工作分辨率，超限像素只增加传输耗时。
     */
    private BufferedImage scaleDownToMaxEdge(BufferedImage src, int maxEdge) {
        int w = src.getWidth();
        int h = src.getHeight();
        int longest = Math.max(w, h);
        if (longest <= maxEdge) {
            return src;
        }
        double scale = (double) maxEdge / longest;
        int nw = (int) Math.max(1, Math.round(w * scale));
        int nh = (int) Math.max(1, Math.round(h * scale));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    /**
     * 待上传的已渲染页面。
     * @param pageIndex 原始 PDF 的页序号，从 0 开始
     * @param imageBytes 当前页面的 JPEG 字节
     */
    record PageImage(int pageIndex, byte[] imageBytes) {
    }

    /**
     * 图片字节不进入模型等待队列。
     * @param index 全文题图编号，从 0 开始
     * @param url 用户临时题图地址
     * @param pageIndex 所在 PDF 页序号，从 0 开始
     */
    record ExtractedImage(int index, String url, int pageIndex) { }

    /** 逐张降采样并上传嵌入图片，避免一页大量高清图片同时常驻。 */
    private void extractAndUpload(PDPage page, int pageIndex, Long userId,
                                  Set<String> uploadedHashes, List<ExtractedImage> images) {
        PDResources resources = page.getResources();
        if (resources == null) return;
        for (COSName name : resources.getXObjectNames()) {
            try {
                PDXObject item = resources.getXObject(name);
                if (!(item instanceof PDImageXObject image) || image.getWidth() < 50 || image.getHeight() < 50) continue;
                int sample = Math.max(1, (int) Math.ceil(Math.max(image.getWidth(), image.getHeight()) / 1600d));
                BufferedImage decoded = image.getImage(null, sample);
                try {
                    byte[] jpeg = writeJpeg(scaleDownToMaxEdge(decoded, 1600), 0.8f);
                    String hash = DigestUtils.md5Hex(jpeg);
                    if (uploadedHashes.contains(hash)) continue;
                    String key = QuestionImages.TEMPORARY + userId + "/" + UUID.randomUUID() + ".jpg";
                    String url = ossService.upload(key, jpeg, "image/jpeg");
                    if (url != null && !url.isBlank()) {
                        images.add(new ExtractedImage(images.size(), url, pageIndex));
                        uploadedHashes.add(hash);
                    }
                } finally {
                    decoded.flush();
                }
            } catch (Exception ex) {
                log.warn("PDF 第 {} 页有一张嵌入图片未能提取或上传", pageIndex + 1);
            }
        }
    }

    /**
     * 仅补传未获得有效地址的页面，不重复发送成功页或嵌入图片。
     * 重试成功后补全地址表，将最终失败页的原始序号追加到失败列表。
     */
    void retryMissingPages(List<PageImage> rendered, Map<Integer, String> uploaded, List<Integer> failures,
                           Long userId, java.util.function.Consumer<String> progress) {
        List<PageImage> missing = missingUploads(rendered, uploaded);
        if (missing.isEmpty()) return;
        if (progress != null) progress.accept("正在重试 " + missing.size() + " 页上传失败的图片");
        uploaded.putAll(uploadPages(missing, userId));
        missingUploads(missing, uploaded).forEach(page -> failures.add(page.pageIndex));
    }

    /** 比较实际渲染结果与上传成功页码，不将主动跳过的空白页算作失败。 */
    private List<PageImage> missingUploads(List<PageImage> rendered, Map<Integer, String> uploaded) {
        return rendered.stream().filter(page -> !org.springframework.util.StringUtils.hasText(uploaded.get(page.pageIndex))).toList();
    }

    /** 并行上传当前小窗口内的页面，返回页码到临时地址的映射。 */
    private Map<Integer, String> uploadPages(List<PageImage> pageImages, Long userId) {
        List<CompletableFuture<Map.Entry<Integer, String>>> pageFutures = new ArrayList<>();
        for (PageImage pi : pageImages) {
            String objectKey = QuestionImages.TEMPORARY + userId + "/page-" + pi.pageIndex + "-" + UUID.randomUUID() + ".jpg";
            pageFutures.add(CompletableFuture.supplyAsync(
                    () -> ossService.upload(objectKey, pi.imageBytes, "image/jpeg"), executor)
                    .thenApply(url -> Map.entry(pi.pageIndex, url))
                    .exceptionally(ex -> {
                        log.warn("[OSS并行上传] 页面图片上传失败, pageIndex={}, error={}", pi.pageIndex, ex.getClass().getSimpleName());
                        return null;
                    }));
        }
        CompletableFuture.allOf(pageFutures.toArray(new CompletableFuture[0])).join();
        Map<Integer, String> urlByPageIndex = new TreeMap<>();
        for (CompletableFuture<Map.Entry<Integer, String>> f : pageFutures) {
            Map.Entry<Integer, String> entry = f.join();
            if (entry != null && entry.getValue() != null && !entry.getValue().isBlank()) {
                urlByPageIndex.put(entry.getKey(), entry.getValue());
            }
        }
        return urlByPageIndex;
    }

    /**
     * 释放本次任务的临时图片。识别结束后页面截图始终删除，仅保留草稿实际引用的嵌入图片。
     * @param userId 本次提交的用户主键
     * @param pageUrls 已上传的整页图片地址
     * @param extracted 已上传的题图
     * @param retained 草稿中仍被引用的题图地址，失败时为空
     */
    void release(Long userId, Collection<String> pageUrls, List<ExtractedImage> extracted, Set<String> retained) {
        Set<String> urls = new HashSet<>(pageUrls);
        for (ExtractedImage image : extracted) {
            if (!retained.contains(image.url())) urls.add(image.url());
        }
        String prefix = QuestionImages.TEMPORARY + userId + "/";
        for (String url : urls) {
            String key = ossService.extractObjectKeyFromUrl(url);
            if (key != null && key.startsWith(prefix)) ossService.delete(key);
        }
    }
}
