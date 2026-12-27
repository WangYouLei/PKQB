package pkqb.pojo.vo;

import pkqb.pojo.dto.RubricSnapshot;

import java.util.List;

/**
 * 同一版本下的整卷只读响应。
 * @param version 题目修订号，保存和登记错题时传回
 * @param questions 题目及对应资源，按卷内顺序排列
 */
public record RubricSnapshotView(long version, List<QuestionView> questions) {
    /** 保留版本及原始顺序，空试卷返回空数组。 */
    public static RubricSnapshotView from(RubricSnapshot snapshot) {
        return new RubricSnapshotView(snapshot.version(), snapshot.questions().stream().map(QuestionView::from).toList());
    }
}
