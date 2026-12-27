package pkqb.documents;

import lombok.RequiredArgsConstructor;
import pkqb.paper.QuestionImages;
import pkqb.service.OssService;

import java.util.Base64;

/** 单次导出的图片读取预算，避免不同导出共享可变计数。在数据库事务之外使用。 */
@RequiredArgsConstructor
public class ExportImages {
    /** 从配置的存储桶读取题图。 */
    private final OssService ossService;
    /** 本次尚可内嵌的原始图片字节数，初始为 24 MiB。 */
    private int remaining = 24 * 1024 * 1024;
    /** 缺失或超出预算的图片数。 */
    private int skipped;
    /** 模板不可用时是否生成了只读版本。 */
    private boolean readOnly;

    /** 只从当前存储桶的题图前缀读取，不跟随外部 URL 或重定向，单图和总量分别限流。 */
    String dataUri(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank() || remaining <= 0) return missing();
        String key = ossService.extractObjectKeyFromUrl(imageUrl);
        if (!QuestionImages.accepts(key)) return missing();
        try {
            var data = ossService.downloadLimited(key, Math.min(QuestionImages.MAX_BYTES, remaining));
            byte[] bytes = data.getData();
            if (bytes == null || bytes.length == 0 || bytes.length > remaining
                    || bytes.length > QuestionImages.MAX_BYTES) return missing();
            remaining -= bytes.length;
            return "data:" + QuestionImages.mimeType(key) + ";base64," + Base64.getEncoder().encodeToString(bytes);
        } catch (RuntimeException ex) {
            return missing();
        }
    }

    /** 缺图数量会在导出完成提示中明确展示。 */
    private String missing() {
        skipped++;
        return null;
    }

    /** 记录模板降级，使提示与实际产物保持一致。 */
    void markReadOnly() {
        readOnly = true;
    }

    /** 返回导出成功信息，明确提示缺图或只读降级。 */
    String completionMessage() {
        String result = readOnly ? "交互模板不可用，已导出只读版本" : "HTML生成成功";
        return skipped == 0 ? result : result + "，" + skipped + " 张图片未能内嵌，请核对原卷";
    }
}
