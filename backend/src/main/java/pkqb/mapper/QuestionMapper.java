package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import pkqb.pojo.entity.QuestionEntity;

/**
 * 题目 Mapper 接口
 */
@Mapper
public interface QuestionMapper extends BaseMapper<QuestionEntity> {
    /** 保存导入时的题目来源，页面和答案校对信息与题目一起提交。 */
    @Insert("INSERT INTO question_origin(question_id,origin_json) VALUES(#{id},#{json})")
    int addOrigin(@Param("id") long id, @Param("json") String json);

    /** 保存已由使用者确认的知识点，不根据题面猜测分类。 */
    @Insert("INSERT INTO question_topic(question_id,topic) VALUES(#{id},#{topic})")
    int addTopic(@Param("id") long id, @Param("topic") String topic);

    /** 在所属试卷加锁后查询最大有效题号，空试卷返回 0。 */
    @Select("SELECT COALESCE(MAX(order_index), 0) FROM question WHERE rubric_id = #{id} AND deleted = 0")
    int maxOrderIndex(@Param("id") Long id);
}
