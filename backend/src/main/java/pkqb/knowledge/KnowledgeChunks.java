package pkqb.knowledge;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import pkqb.documents.DocumentPolicy;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 限制分词器单次处理量，并在任何向量写入之前确认整份文档能在任务预算内完成。 */
final class KnowledgeChunks {
    /** 每次提交给向量库的片段数。 */
    static final int BATCH_SIZE = 10;
    /** 为上传前的文档分类保留一次调用，其余预算用于嵌入。 */
    static final int MAX_CHUNKS = (DocumentPolicy.MAX_CALLS - 1) * BATCH_SIZE;
    /** 无换行的长文本按窗口分词，避免为全文同时分配大量 token 对象。 */
    private static final int WINDOW_CHARS = 12_000;
    /** 连续空行分隔自然段，统一换行格式后再匹配。 */
    private static final Pattern SEPARATOR = Pattern.compile("\\n{2,}");

    /** 仅提供无状态的切分入口。 */
    private KnowledgeChunks() { }

    /**
     * 保留较短的标题和公式，按原文顺序返回可索引片段。
     * @param content 已通过正文提取大小校验的文本
     * @throws TooManyChunks 片段超出任务预算，不返回部分结果
     */
    static List<String> split(String content) {
        List<String> result = new ArrayList<>();
        var splitter = TokenTextSplitter.builder().withMinChunkLengthToEmbed(0).build();
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        var paragraphs = SEPARATOR.splitAsStream(normalized).iterator();
        while (paragraphs.hasNext()) {
            String paragraph = paragraphs.next().strip();
            for (int start = 0; start < paragraph.length();) {
                int end = Math.min(start + WINDOW_CHARS, paragraph.length());
                if (end < paragraph.length()) {
                    int line = paragraph.lastIndexOf('\n', end - 1);
                    if (line > start + WINDOW_CHARS / 2) end = line + 1;
                    if (Character.isHighSurrogate(paragraph.charAt(end - 1))) end--;
                }
                String window = paragraph.substring(start, end).strip();
                start = end;
                if (window.isEmpty()) continue;
                if (window.length() <= 200) {
                    // 每个 UTF-16 代码单元最多占三个 UTF-8 字节，短段不会超过默认的 800 token。
                    append(result, window);
                } else {
                    for (Document part : splitter.split(List.of(new Document(window)))) {
                        if (part.getText() != null && !part.getText().isBlank()) append(result, part.getText());
                    }
                }
            }
        }
        return result;
    }

    /** 在收集阶段检查上限，避免先为过量的段落构造文档元数据。 */
    private static void append(List<String> result, String text) {
        if (result.size() >= MAX_CHUNKS) throw new TooManyChunks();
        result.add(text);
    }

    /** 可直接反馈给上传者的拆分提示。 */
    static final class TooManyChunks extends RuntimeException {
        /** 使用与实际批次预算一致的片段数上限。 */
        TooManyChunks() {
            super("知识库片段超过 " + MAX_CHUNKS + " 个，请拆分后上传");
        }
    }
}
