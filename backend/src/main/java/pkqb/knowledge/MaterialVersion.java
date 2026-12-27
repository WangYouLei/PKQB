package pkqb.knowledge;

import pkqb.pojo.entity.FileEntity;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 知识库原件版本标识。对象键按次新建，重命名保持同版，替换对象会生成另一版本。 */
public final class MaterialVersion {
    /** 仅提供纯函数，不持有用户状态。 */
    private MaterialVersion() { }

    /** 对外只传稳定的文件版本标识，不传存储路径。是否允许读取仍由文件服务检查。 */
    public static String of(FileEntity file) {
        if (file == null || file.getId() == null || file.getMinioKey() == null) return "";
        String name = file.getId() + "/" + file.getMinioKey();
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
