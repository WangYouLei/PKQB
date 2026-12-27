package pkqb.paper;

import java.util.Locale;

/** 仅识别本系统题图目录及允许的位图类型，供上传、转存、导出和识图工具共用。 */
public final class QuestionImages {
    /** 单张图片上限，单位字节。 */
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    /** 上传和解析阶段的临时目录，按账号隔离。 */
    public static final String TEMPORARY = "question-image/";
    /** 已入库题目的持久图片目录。 */
    public static final String SAVED = "question-image-persistent/";

    /** 仅提供静态方法，禁止实例化。 */
    private QuestionImages() { }

    /** 只允许题目用图，禁止通过图片处理入口读取其他业务原件。 */
    public static boolean accepts(String key) {
        return key != null && (key.startsWith(TEMPORARY) || key.startsWith(SAVED))
                && !key.contains("..") && !key.contains("\\") && mimeType(key) != null;
    }

    /** 使用已核准的扩展名生成 MIME 类型，不直接采用请求提供的类型。 */
    public static String mimeType(String filename) {
        if (filename == null || filename.lastIndexOf('.') < 1) return null;
        return switch (filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "bmp" -> "image/bmp";
            default -> null;
        };
    }

    /** 检查常见位图文件头与扩展名是否一致，不为校验而解码整张大图。 */
    public static boolean matchesHeader(String mime, byte[] header) {
        if (header.length < 2) return false;
        return switch (mime) {
            case "image/png" -> startsWith(header, 0, 137, 80, 78, 71, 13, 10, 26, 10);
            case "image/jpeg" -> startsWith(header, 0, 255, 216, 255);
            case "image/gif" -> startsWith(header, 0, 'G', 'I', 'F', '8') && header.length >= 6
                    && (header[4] == '7' || header[4] == '9') && header[5] == 'a';
            case "image/webp" -> startsWith(header, 0, 'R', 'I', 'F', 'F') && startsWith(header, 8, 'W', 'E', 'B', 'P');
            case "image/bmp" -> startsWith(header, 0, 'B', 'M');
            default -> false;
        };
    }

    /** 按无符号字节比较指定位置的文件标记。 */
    private static boolean startsWith(byte[] data, int offset, int... marker) {
        if (data.length - offset < marker.length) return false;
        for (int i = 0; i < marker.length; i++) {
            if (Byte.toUnsignedInt(data[offset + i]) != marker[i]) return false;
        }
        return true;
    }
}
