package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import pkqb.pojo.entity.WrongQuestionEntity;

/**
 * 错题本 Mapper 接口
 */
@Mapper
public interface WrongQuestionMapper extends BaseMapper<WrongQuestionEntity> {
    /** 查询本用户已成功提交的作答摘要，旧请求没有标识时不参与去重。 */
    @Select("SELECT request_digest FROM wrong_attempt WHERE user_id=#{userId} AND attempt_id=#{attemptId}")
    String findReceipt(@Param("userId") Long userId, @Param("attemptId") String attemptId);

    /** 记录错题回执。主键冲突时同一用户的同一次作答不可重复累计。 */
    @Insert("INSERT INTO wrong_attempt(user_id,attempt_id,request_digest) VALUES(#{userId},#{attemptId},#{digest})")
    int insertReceipt(@Param("userId") Long userId, @Param("attemptId") String attemptId,
                      @Param("digest") String digest);

    /** 复习评定前锁定该用户的错题，防止两个请求同日重复计数。 */
    @Select("SELECT * FROM wrong_question WHERE id = #{id} AND user_id = #{userId} FOR UPDATE")
    WrongQuestionEntity lockForReview(@Param("id") Long id, @Param("userId") Long userId);

    /** 核对暂停状态，旧客户端也不能越过暂停写入排期。 */
    @Select("SELECT COUNT(*) FROM review_note WHERE wrong_id=#{id} AND paused=1")
    int isPaused(Long id);

    /** 删除已确认归属的错题时同步清理个人复习日志。 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM review_history WHERE wrong_id=#{id}")
    void clearReviews(Long id);

    /** 删除错题个人备注，避免遗留不再使用的私有内容。 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM review_note WHERE wrong_id=#{id}")
    void clearNote(Long id);

    /** 批量清理已按本人身份锁定的复习记录，参数不允许为空。 */
    @org.apache.ibatis.annotations.Delete("<script>DELETE FROM review_history WHERE wrong_id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    void clearReviewBatch(@Param("ids") java.util.List<Long> ids);

    /** 批量清理已授权账号的错题备注。 */
    @org.apache.ibatis.annotations.Delete("<script>DELETE FROM review_note WHERE wrong_id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    void clearNoteBatch(@Param("ids") java.util.List<Long> ids);

    /** 保留复习时的输入和最终判定，与排期更新属于同一事务。 */
    @Insert("INSERT INTO review_history(wrong_id,due_date,answer_text,verdict,correct) "
            + "VALUES(#{id},#{due},#{answer},#{verdict},#{correct})")
    void logReview(@Param("id") Long id, @Param("due") java.time.LocalDate due, @Param("answer") String answer,
                   @Param("verdict") String verdict, @Param("correct") boolean correct);
}
