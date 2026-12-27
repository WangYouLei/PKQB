package pkqb.enums;

/** 上传业务类型，名称同时用于任务表和近期任务查询。 */
public enum TaskKind {
    /** 将文档解析为试卷草稿。 */
    PAPER,
    /** 建立知识库文件和向量索引。 */
    KNOWLEDGE
}
