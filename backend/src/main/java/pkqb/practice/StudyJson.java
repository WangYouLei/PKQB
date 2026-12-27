package pkqb.practice;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 统一读写学习记录中的有类型 JSON 列，不向调用方回显题目或学生作答内容。 */
@Component
@RequiredArgsConstructor
public class StudyJson {
    /** 共用应用的时间和枚举序列化配置。 */
    private final ObjectMapper json;

    /** 将内部快照序列化为数据库 JSON，失败时抛出异常让事务回滚。 */
    public String write(Object item) {
        try {
            return json.writeValueAsString(item);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("学习快照写入失败", ex);
        }
    }

    /** 按存储时约定的具体快照类型解析，数据缺失不可替换成新版原题。 */
    public <T> T read(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("历史学习快照无法读取", ex);
        }
    }
}
