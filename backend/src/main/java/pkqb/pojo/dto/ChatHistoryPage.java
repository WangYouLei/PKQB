package pkqb.pojo.dto;

import java.util.List;

/**
 * 一页按时间正序排列的历史记录。加载更早记录时传回首项标识和下标，防止并发删除导致错页。
 * @param offset 本页首项在完整会话中的下标，从 0 开始，0 表示已到最早一条
 * @param messages 当前用户可见的消息，最多 40 条
 */
public record ChatHistoryPage(int offset, List<ChatHistoryMessage> messages) {
}
