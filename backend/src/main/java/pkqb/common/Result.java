package pkqb.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

/**
 * 统一响应封装
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Result<T> {

    private int code;
    private String message;
    private T data;

    /**
     * 私有构造函数，防止直接实例化
     */
    private Result() {}

    /**
     * 成功响应（带数据）
     */
    public static <T> Result<T> success(T data) {
        Result<T> result = new Result<>();
        result.setCode(200);
        result.setMessage("success");
        result.setData(data);
        return result;
    }

    /**
     * 成功响应（带消息和数据）
     */
    public static <T> Result<T> success(String message, T data) {
        Result<T> result = new Result<>();
        result.setCode(200);
        result.setMessage(message);
        result.setData(data);
        return result;
    }

    /**
     * 错误响应（带状态码）
     */
    public static <T> Result<T> error(int code, String message) {
        Result<T> result = new Result<>();
        result.setCode(code);
        result.setMessage(message);
        return result;
    }

    /**
     * 错误响应（默认500）
     */
    public static <T> Result<T> error(String message) {
        return error(500, message);
    }

    /** 只转换非空业务数据，完整保留已有业务码、提示和空结果语义。 */
    public <R> Result<R> map(java.util.function.Function<? super T, ? extends R> converter) {
        Result<R> result = new Result<>();
        result.setCode(code);
        result.setMessage(message);
        if (data != null) result.setData(converter.apply(data));
        return result;
    }
}
