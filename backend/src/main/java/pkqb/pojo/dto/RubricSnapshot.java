package pkqb.pojo.dto;

import pkqb.pojo.entity.QuestionEntity;
import java.util.List;

/**
 * 同一次一致性读取获得的试卷编辑快照，空试卷也有版本号。
 * @param version 试卷题目修订号，每次保存或追加后递增
 * @param questions 按卷内顺序排列的题目及资源
 */
public record RubricSnapshot(long version, List<QuestionEntity> questions) {
}
