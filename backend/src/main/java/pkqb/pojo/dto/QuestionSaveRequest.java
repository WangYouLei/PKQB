package pkqb.pojo.dto;

import pkqb.pojo.entity.QuestionEntity;
import pkqb.pojo.entity.QuestionResourceEntity;
import java.util.List;

/**
 * 整卷编辑中的单道题目。排序取列表顺序，时间和删除标记由服务端管理。
 * @param id 已有题目主键，新增题目留空
 * @param rubricId 题目所属试卷，若提供须与路径一致
 * @param questionText 题干，保留数学公式原文
 * @param questionType 题型编码，见 {@link pkqb.enums.RubricQuestionTypeEnum}
 * @param optionsJson 按选项顺序排列的 JSON 字符串数组
 * @param answer 标准答案，待补充时可为空
 * @param explanation 解题说明
 * @param calculationStepsJson 按步骤顺序排列的 JSON 字符串数组
 * @param resources 资源列表，省略时保留已有资源，空列表表示清除
 */
public record QuestionSaveRequest(Long id, Long rubricId, String questionText, String questionType,
                                  String optionsJson, String answer, String explanation,
                                  String calculationStepsJson, List<Resource> resources) {
    /**
     * 题目插图。
     * @param type 题干、选项、答案、解析图片分别使用 question_image、option_image、answer_image、explanation_image
     * @param label 选项序号等资源标识
     * @param url 图片存储地址
     * @param mimeType 媒体类型，如 image/png
     */
    public record Resource(String type, String label, String url, String mimeType) {
        /** 构造待比较的图片内容，忽略客户端的资源主键和关联主键。 */
        QuestionResourceEntity toEntity() {
            QuestionResourceEntity image = new QuestionResourceEntity();
            image.setType(type);
            image.setLabel(label);
            image.setUrl(url);
            image.setMimeType(mimeType);
            return image;
        }
    }

    /** 仅映射允许编辑的业务字段，防止覆盖题目归属、时间和删除标记。 */
    public QuestionEntity toEntity() {
        QuestionEntity question = new QuestionEntity();
        question.setId(id);
        question.setRubricId(rubricId);
        question.setQuestionText(questionText);
        question.setQuestionType(questionType);
        question.setOptionsJson(optionsJson);
        question.setAnswer(answer);
        question.setExplanation(explanation);
        question.setCalculationStepsJson(calculationStepsJson);
        if (resources != null) {
            if (resources.stream().anyMatch(java.util.Objects::isNull)) {
                throw new IllegalArgumentException("题目资源不能为空");
            }
            question.setResources(resources.stream().map(Resource::toEntity).toList());
        }
        return question;
    }
}
