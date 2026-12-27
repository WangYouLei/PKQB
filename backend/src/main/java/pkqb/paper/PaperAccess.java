package pkqb.paper;

import pkqb.enums.FileProcessingStatus;
import pkqb.pojo.entity.FileEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.pojo.entity.UserEntity;

import java.util.Objects;

/** 原卷、关联 HTML 和练习入口共用的即时可见性规则，所有输入均来自服务端。 */
public final class PaperAccess {

    /** 仅提供静态方法，禁止实例化。 */
    private PaperAccess() {
    }

    /** 原作者可读自己的有效试卷。其他有效用户只可读绑定到本人当前班级的公开卷。 */
    public static boolean canRead(UserEntity reader, RubricEntity paper) {
        return reader != null && reader.getId() != null && paper != null
                && Integer.valueOf(0).equals(paper.getDeleted())
                && (reader.getId().equals(paper.getCreateId()) || sharedWith(reader, paper));
    }

    /** 校验班级共享范围，空班级之间不能建立共享关系。 */
    public static boolean sharedWith(UserEntity reader, RubricEntity paper) {
        return reader != null && reader.getClassId() != null && paper != null
                && Integer.valueOf(0).equals(paper.getDeleted())
                && Boolean.FALSE.equals(paper.getIsPrivate()) && reader.getClassId().equals(paper.getClassId());
    }

    /** 关联导出件只可收窄原卷权限。文件所有者转班、原卷撤回或删除后都要重新校验。 */
    public static boolean canDownload(UserEntity reader, RubricEntity paper, FileEntity file) {
        return file != null && file.getRubricId() != null && canRead(reader, paper)
                && file.getRubricId().equals(paper.getId())
                && Objects.equals(file.getProcessingStatus(), FileProcessingStatus.READY.code())
                && (reader.getId().equals(file.getUserId()) || Boolean.FALSE.equals(file.getIsPrivate()));
    }
}
