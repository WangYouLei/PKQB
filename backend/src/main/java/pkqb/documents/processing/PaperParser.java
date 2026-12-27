package pkqb.documents.processing;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pkqb.common.Result;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.entity.ProcessingTaskEntity;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** 决定试卷解析路径。视觉和文本适配器独立，仅此处允许降级一次，终态由任务执行器提交。 */
@Service
@RequiredArgsConstructor
class PaperParser {
    private final RubricVisionParser vision;
    private final RubricTextParser text;

    /** PDF 自动选择视觉模型，显式文本模式跳过视觉，非 PDF 文件直接提取文本。 */
    Result<List<AiRubric>> parse(StagedDocument file, ProcessingTaskEntity row, TaskBudget budget, Consumer<String> progress) {
        boolean pdf = file.filename().toLowerCase(Locale.ROOT).endsWith(".pdf");
        if (pdf && !Integer.valueOf(1).equals(row.getModelType())) {
            var attempt = vision.parse(file, row.getUserId(), budget, progress);
            if (!attempt.fallback()) return attempt.result();
            budget.check();
            progress.accept("视觉识别未获得题目，正在尝试文本解析");
            var result = text.parse(file, row.getUserId(), budget, progress);
            if (result.getCode() == 200) result.setMessage("视觉解析未成功，已转为" + result.getMessage());
            return result;
        }
        return text.parse(file, row.getUserId(), budget, progress);
    }
}
