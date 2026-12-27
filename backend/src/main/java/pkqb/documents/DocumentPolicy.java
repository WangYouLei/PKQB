package pkqb.documents;

import java.util.Locale;
import java.util.Set;

/** 本地提取、上传登记、模型分片与向量写入共同遵循的文档处理约束。 */
public final class DocumentPolicy {
    /** 单次任务最多发起的模型请求及向量写入批次总数，包含重试和降级。 */
    public static final int MAX_CALLS = 400;
    /** 视觉和文本路径读取同一 PDF 页数上限配置。 */
    public static final String PDF_PAGE_LIMIT = "${pkqb.ai.parse.max-pdf-pages:300}";
    /** 正文提取器支持的文档扩展名，不含点号。 */
    private static final Set<String> EXTENSIONS = Set.of("pdf", "doc", "docx", "txt", "md", "ppt", "pptx", "xls", "xlsx");

    /** 格式校验无状态。 */
    private DocumentPolicy() { }

    /** 文件名必须包含有效主名和扩展名，长度沿用任务表的字符上限。 */
    public static boolean accepts(String filename) {
        if (filename == null || filename.length() > 255) return false;
        int dot = filename.lastIndexOf('.');
        return dot > 0 && EXTENSIONS.contains(filename.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
}
