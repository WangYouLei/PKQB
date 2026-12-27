package pkqb.ai;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pkqb.knowledge.KnowledgeRetrieval;
import pkqb.knowledge.MaterialVersion;
import pkqb.pojo.dto.SolutionResponse.Reference;
import pkqb.service.FileService;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 把本次实际授权的检索片段编号，模型只能返回编号，不能决定原文、文件和页码。 */
@Service
@RequiredArgsConstructor
public class SolutionEvidence {
    /** 限制每条片段的上下文长度，单位 Unicode 码点。 */
    private static final int MAX_CHARS = 1800;
    /** 检索和精排沿用现有资料权限过滤。 */
    private final KnowledgeRetrieval retrieval;
    /** 完成解答后重新校验所有已发送给模型的片段权限和版本。 */
    private final FileService files;

    /** 不在请求中提交历史对话或其他试卷正文。未允许资料检索时完全跳过向量调用。 */
    public List<Reference> search(long user, String query, boolean enabled) {
        if (!enabled) return List.of();
        List<Reference> result = new ArrayList<>();
        for (var source : retrieval.search(user, query)) {
            if (source.version() == null || source.version().isBlank() || source.text().isBlank()) continue;
            String text = source.text();
            int length = Math.min(MAX_CHARS, text.codePointCount(0, text.length()));
            result.add(new Reference(result.size() + 1, source.fileId(), source.source(), source.version(),
                    source.page(), source.chunk(), text.substring(0, text.offsetByCodePoints(0, length))));
        }
        return List.copyOf(result);
    }

    /** 权限或对象版本变化时整次响应作废，避免移除引用后仍泄露生成的摘要。 */
    public boolean current(long user, List<Reference> context) {
        try {
            for (Reference source : context) {
                var file = files.downloadFile(source.fileId(), user).entity();
                if (file.getRubricId() != null || !Objects.equals(MaterialVersion.of(file), source.version())) return false;
            }
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** 只将编号和原文交给模型，不提供内部文件编号、存储位置或文件名。 */
    static String prompt(List<Reference> sources) {
        var text = new StringBuilder();
        for (var source : sources) {
            text.append("\n[资料 ").append(source.number()).append("]\n").append(source.text()).append('\n');
        }
        return text.toString();
    }
}
