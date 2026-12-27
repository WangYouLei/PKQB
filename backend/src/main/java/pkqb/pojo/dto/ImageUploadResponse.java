package pkqb.pojo.dto;

/**
 * 试题图片上传结果。
 * @param url 供预览及保存题目时转存的临时图片地址
 */
public record ImageUploadResponse(String url) {
}
