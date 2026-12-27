package pkqb.pojo.dto;

import java.util.List;

/**
 * 整题解答建议。所有结论供使用者核对，不代替已确认的标准答案。
 * @param answer 建议答案，结构无效时为空
 * @param explanation 解题思路和解析
 * @param steps 按计算顺序排列的步骤，非计算题允许为空数组
 * @param status 一致性检查结果，见 Status
 * @param checks 可展示的冲突或待核对原因
 * @param references 本次检索中模型实际选用、经服务端再次鉴权的片段
 * @param diagnosis 结合本人作答生成的可能错因或下一步建议，非诊断请求为空
 * @param covered 已展示的评分要点，不作为自动评分依据
 * @param missing 建议补充的评分要点
 * @param verification 用户另行请求的独立复核结果，未复核时为空
 * @param receipt 可自愿确认采纳的解答回执，未核验、冲突或无法统计时为空
 */
public record SolutionResponse(String answer, String explanation, List<String> steps, Status status,
                               List<String> checks, List<Reference> references, String diagnosis,
                               List<String> covered, List<String> missing, Verification verification, String receipt) {
    /** 生成建议或复核时尚无回执，只有最终结果可确认采纳。 */
    public SolutionResponse(String answer, String explanation, List<String> steps, Status status,
                            List<String> checks, List<Reference> references, String diagnosis,
                            List<String> covered, List<String> missing, Verification verification) {
        this(answer, explanation, steps, status, checks, references, diagnosis, covered, missing, verification, null);
    }

    /** 仅为最终通过一致性检查的响应附上当前用户的回执。 */
    public SolutionResponse withReceipt(String id) {
        return new SolutionResponse(answer, explanation, steps, status, checks, references,
                diagnosis, covered, missing, verification, id);
    }

    /** 兼容已有整题解答调用方。 */
    public SolutionResponse(String answer, String explanation, List<String> steps) {
        this(answer, explanation, steps, Status.SUGGESTION, List.of(), List.of(), "", List.of(), List.of(), null);
    }

    /** 解题建议的一致性检查状态，无法自动证明答案正确。 */
    public enum Status {
        /** 可供使用者核对的候选结论。 */
        SUGGESTION,
        /** 模型结论与选项、步骤、原卷或第二次推理不一致。 */
        CONFLICT,
        /** 缺少可用的结构化结论，禁止直接采用。 */
        UNVERIFIED
    }

    /**
     * 服务器映射的引用。文件名、页码与正文均不取自模型生成的字符串。
     * @param number 本次调用内的引用序号，从 1 开始
     * @param fileId 可重新鉴权下载的文件编号
     * @param source 源文件当前名称
     * @param version 检索时的不可变原件版本
     * @param page PDF 源页号，从 1 开始，无法核实时为空
     * @param chunk 文件片段号，从 1 开始，旧索引可能为空
     * @param text 本次提供给模型的实际原文摘录
     */
    public record Reference(int number, long fileId, String source, String version, Integer page,
                            Integer chunk, String text) { }

    /**
     * 同一次请求内可选的独立求解结果，不替换首轮结论。
     * @param answer 复核建议
     * @param explanation 独立解析与已配置辅助模型给出的观点
     * @param status 复核结果自身的一致性状态，见 Status
     */
    public record Verification(String answer, String explanation, Status status) { }
}
