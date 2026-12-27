package pkqb.util;

import pkqb.pojo.entity.FileEntity;
import java.util.Locale;
import java.util.Objects;

/** 根据原始存储后缀识别文件类型，重命名不会把知识库文档改成可执行的网页。 */
public final class FileMedia {
    private FileMedia() {
    }

    /** 仅允许试卷导出项作为 HTML 预览，其余返回文件原类型或通用二进制类型。 */
    public static String contentType(FileEntity file) {
        if (file.getRubricId() != null) {
            return "text/html";
        }
        String key = Objects.toString(file.getMinioKey(), "").toLowerCase(Locale.ROOT);
        String extension = key.substring(key.lastIndexOf('.') + 1);
        return switch (extension) {
            case "pdf" -> "application/pdf";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "xls" -> "application/vnd.ms-excel";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "txt" -> "text/plain";
            case "md" -> "text/markdown";
            case "png" -> "image/png";
            case "jpeg", "jpg" -> "image/jpeg";
            default -> "application/octet-stream";
        };
    }
}
