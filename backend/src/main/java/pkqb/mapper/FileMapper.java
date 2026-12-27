package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import pkqb.pojo.entity.FileEntity;

import java.util.List;

/**
 * 文件 Mapper 接口
 */
@Mapper
public interface FileMapper extends BaseMapper<FileEntity> {
    /**
     * 批量筛选班级内的文件。知识库原件依据所有者当前班级，导出件依据原卷绑定班级。
     * 不向本人重复展示自己的文件，条件与 PaperAccess 的共享规则保持一致。
     */
    @Select("""
            SELECT f.* FROM `file` f
            JOIN `user` owner ON owner.id = f.user_id AND owner.deleted = 0
            LEFT JOIN rubric r ON r.id = f.rubric_id
            WHERE f.processing_status = #{ready} AND f.is_private = 0 AND f.user_id <> #{readerId}
              AND ((f.rubric_id IS NULL AND owner.class_id = #{classId})
                  OR (f.rubric_id IS NOT NULL AND r.deleted = 0 AND r.is_private = 0 AND r.class_id = #{classId}))
            ORDER BY f.create_time DESC, f.id DESC
            """)
    List<FileEntity> findClassFiles(@Param("readerId") Long readerId, @Param("classId") Integer classId,
                                    @Param("ready") int ready);
}
