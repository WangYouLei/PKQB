package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import pkqb.pojo.entity.ClassEntity;

/**
 * 班级 Mapper 接口
 */
@Mapper
public interface ClassMapper extends BaseMapper<ClassEntity> {

    /** 删除班级前锁住主键，与入班审批按同一行串行化。 */
    @org.apache.ibatis.annotations.Select("SELECT id FROM class WHERE id=#{id} FOR UPDATE")
    Integer lockClass(Integer id);

    /** 班级删除后关联的待审申请自动失效。 */
    @org.apache.ibatis.annotations.Update("UPDATE class_application SET state='CANCELLED',decided_at=CURRENT_TIMESTAMP "
            + "WHERE class_id=#{id} AND state='PENDING'")
    int cancelApplications(Integer id);
}
