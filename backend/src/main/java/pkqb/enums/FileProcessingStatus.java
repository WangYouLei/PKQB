package pkqb.enums;

/** 文件处理阶段。只有可用文件会显示在列表、下载和知识库检索结果中。 */
public enum FileProcessingStatus {
    /** 原件上传或分批向量化进行中。 */
    INDEXING(0),
    /** 全部写入成功，或为可用的历史文件及试卷导出。 */
    READY(1),
    /** 写入失败，等待清除向量及存储对象。 */
    CLEANUP_PENDING(2);

    /** 数据库 file.processing_status 编码。 */
    private final int code;

    FileProcessingStatus(int code) {
        this.code = code;
    }

    /** 获取持久化使用的原始业务编码。 */
    public int code() {
        return code;
    }
}
