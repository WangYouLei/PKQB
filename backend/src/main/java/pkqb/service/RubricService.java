package pkqb.service;

import pkqb.common.Result;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.RubricGenerateRequest;
import pkqb.pojo.dto.RubricGenerateResponse;
import pkqb.pojo.dto.RubricRequest;
import pkqb.pojo.dto.RubricSnapshot;
import pkqb.pojo.dto.RubricUpdateRequest;
import pkqb.pojo.entity.ClassEntity;
import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.RubricEntity;

import java.util.List;

/** 负责试卷可见性、内容版本、题目和导出文件管理。 */
public interface RubricService {

    /** 单次允许新增的最大题数，编辑已有题目不消耗额度。 */
    int MAX_NEW_QUESTIONS = 100;

    /** 查询当前账号允许新建共享试卷的班级，尚未分班时返回空。 */
    ClassEntity shareClass(Long userId);

    /** 获取同一次读取的题目与版本，供编辑器做冲突检测。 */
    Result<RubricSnapshot> getSnapshot(Long rubricId, Long userId);
    
    /**
     * 添加试卷
     * @param rubricRequest 试卷请求
     * @return 结果
     */
    Result<String> addRubric(RubricRequest rubricRequest);
    
    /**
     * 向已有试卷追加题目（仅创建者可操作）
     * @param rubricId 试卷ID
     * @param rubrics 题目列表
     * @param userId 当前用户ID
     * @return 结果
     */
    Result<String> appendQuestions(Long rubricId, List<AiRubric> rubrics, Long userId);
    
    /**
     * 根据用户ID获取所有Rubric
     * @param userId 用户ID
     * @return 结果
     */
    Result<List<RubricEntity>> getRubricsByUserId(Long userId);
    
    /**
     * 获取所有公开的Rubric（排除当前用户）
     * @param userId 当前用户ID（用于排除自己的）
     * @return 结果
     */
    Result<List<RubricEntity>> getPublicRubrics(Long userId);
    
    /**
     * 根据RubricID获取所有题目
     * @param rubricId RubricID
     * @param userId 当前用户ID（用于权限校验）
     * @return 结果
     */
    Result<List<QuestionEntity>> getQuestionsByRubricId(Long rubricId, Long userId);
    
    /**
     * 修改Rubric (只有创建者可以修改)
     * @param rubricRequest 修改请求
     * @param userId 当前用户ID
     * @return 结果
     */
    Result<String> updateRubric(RubricUpdateRequest rubricRequest, Long userId);
    
    /**
     * 删除Rubric (只有创建者可以删除)
     * @param rubricId RubricID
     * @param userId 当前用户ID
     * @return 结果
     */
    Result<String> deleteRubric(Long rubricId, Long userId);
    
    /**
     * 根据Rubric生成HTML文件并保存到OSS，同时保存记录到file表
     * @param request 生成请求（包含rubricId）
     * @param userId 当前用户ID
     * @return 结果（包含文件信息）
     */
    Result<RubricGenerateResponse> generateHtml(RubricGenerateRequest request, Long userId);

    /**
     * 按主键增量保存题目，冲突时保留已有内容
     * @param version 打开试卷时取得的版本号，旧客户端可省略
     * @param rubricId 试卷ID
     * @param questions 题目列表
     * @param userId 当前用户ID
     * @return 结果
     */
    Result<String> batchSaveQuestions(Long rubricId, List<QuestionEntity> questions, Long userId, Long version);

    /**
     * 批量删除试卷（仅创建者可删除）
     * @param rubricIds 试卷ID列表
     * @param userId 当前用户ID
     * @return 结果
     */
    Result<String> batchDeleteRubrics(List<Long> rubricIds, Long userId);
}
