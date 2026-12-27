package pkqb.service;

import pkqb.common.Result;
import pkqb.pojo.dto.WrongQuestionStats;
import pkqb.pojo.dto.ReviewResultRequest;
import pkqb.pojo.dto.WrongQuestionPageDTO;
import pkqb.pojo.dto.WrongQuestionRequest;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import pkqb.pojo.entity.WrongQuestionEntity;

import java.util.List;

/**
 * 错题本服务接口
 */
public interface WrongQuestionService {

    /**
     * 添加错题（做题时答错自动添加）
     * @param request 错题请求
     * @param userId 用户ID
     * @return 结果
     */
    Result<String> addWrongQuestion(WrongQuestionRequest request, Long userId);

    /**
     * 将已鉴权且由服务端判错的冻结题写入本人的复习计划。仅供内部事务调用。
     * @param userId 当前作答人主键
     * @param question 本轮原始持久化版本，包含本卷题号
     * @param images 该版本的题目配图
     * @param version 本次练习固定的试卷版本号
     * @param answer 作答原文
     * @return 写入结果，任何异常交由外层事务回滚
     */
    Result<String> recordSnapshot(Long userId, QuestionEntity question, List<QuestionResourceEntity> images,
                                  Long version, String answer);

    /**
     * 分页获取用户错题列表
     * @param userId 用户ID
     * @param page 页码（从1开始，默认1）
     * @param pageSize 每页条数（默认20，范围1-100）
     * @return 分页错题列表
     */
    default Result<WrongQuestionPageDTO> getWrongQuestions(Long userId, Integer page, Integer pageSize) {
        return getWrongQuestions(userId, page, pageSize, Filter.ALL, null);
    }

    /** 错题本的查询范围，仅用于展示，不改变复习安排。 */
    enum Filter {
        /** 本人的全部错题。 */
        ALL,
        /** 包含练习和复习中累计答错至少两次的题目。 */
        REPEATED,
        /** 已主动暂停或标注原题有疑问的题目。 */
        PAUSED
    }

    /**
     * 在分页前按当前账号、错题类别和来源试卷过滤，返回符合条件的总数和本页记录。
     * @param userId 当前用户编号
     * @param page 页码，从 1 开始
     * @param pageSize 每页题数，最大为 100
     * @param filter 见 Filter 枚举，缺省为全部
     * @param rubricId 原试卷编号，可空
     * @return 本人错题快照和分页信息
     */
    Result<WrongQuestionPageDTO> getWrongQuestions(Long userId, Integer page, Integer pageSize,
                                                   Filter filter, Long rubricId);

    /**
     * 获取今日待复习的错题
     * @param userId 用户ID
     * @return 待复习错题列表
     */
    Result<List<WrongQuestionEntity>> getTodayReviewQuestions(Long userId);

    /**
     * 提交复习结果，更新 SM-2 间隔复习参数
     * @param request 复习结果请求
     * @param userId 用户ID
     * @return 结果
     */
    Result<String> submitReviewResult(ReviewResultRequest request, Long userId);

    /**
     * 删除错题记录
     * @param wrongQuestionId 错题ID
     * @param userId 用户ID
     * @return 结果
     */
    Result<String> deleteWrongQuestion(Long wrongQuestionId, Long userId);

    /**
     * 批量删除错题记录
     * @param ids 错题ID列表
     * @param userId 用户ID
     * @return 结果
     */
    Result<String> batchDeleteWrongQuestions(List<Long> ids, Long userId);

    /**
     * 获取错题统计信息
     * @param userId 用户ID
     * @return 统计信息
     */
    Result<WrongQuestionStats> getWrongQuestionStats(Long userId);
}
