package pkqb.pojo.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * AI查询请求 DTO
 * 用于AI对话和知识库问答的请求参数
 */
@Data
public class QueryRequest {
    /** 当前问题，重新生成时须与原始提问相同。 */
    @NotBlank(message = "查询内容不能为空")
    private String query;
    /** 前端生成的会话标识，按登录用户和会话类型隔离。 */
    @NotBlank(message = "会话ID不能为空")
    private String sessionId;

    /** 要原位重新生成的助手消息标识，普通提问留空。 */
    private String replaceMessageId;

    /** 待替换回复在完整会话中的下标（从 0 开始），旧客户端未提供时按标识检索。 */
    private Integer replaceMessageIndex;

    /** 待替换版本的 UTC Unix 时间戳，单位毫秒，用于检测并发重新生成。 */
    private Long expectedTimestamp;

    /** true 时在持久化成功后追加流式回执，旧客户端省略时保持原响应。 */
    private boolean includeReceipt;
}
