package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import pkqb.common.SqlLocks;
import pkqb.pojo.entity.RubricEntity;

/**
 * 试卷 Mapper 接口
 */
@Mapper
public interface RubricMapper extends BaseMapper<RubricEntity> {
    /** 在写事务中锁定有效试卷行，序号分配、版本检查与变更共用同一把行锁。 */
    @Select("SELECT * FROM rubric WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    RubricEntity lockActive(@Param("id") Long id);

    /** 对已冻结练习使用共享读锁。改卷和撤回仍需等本次写入提交，不阻塞其他学生答题。 */
    @Select("SELECT * FROM rubric WHERE id = #{id} AND deleted = 0" + SqlLocks.FOR_SHARE)
    RubricEntity shareActive(@Param("id") Long id);
}
