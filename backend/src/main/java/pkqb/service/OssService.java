package pkqb.service;

import com.aliyun.oss.HttpMethod;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.CannedAccessControlList;
import com.aliyun.oss.model.GeneratePresignedUrlRequest;
import com.aliyun.oss.model.LifecycleRule;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.SetBucketLifecycleRequest;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 阿里云OSS服务
 * 系统唯一的对象存储：文件、头像、试卷HTML走持久前缀（无生命周期限制），
 * 题目解析图片走 question-image/ 前缀（1天自动清理，保存时转存持久前缀）
 */
@Slf4j
@Service
public class OssService {

    private final OSS ossClient;
    private final String bucketName;
    private final String endpoint;

    /** 图片过期天数，超过后OSS自动清理 */
    private static final int EXPIRATION_DAYS = 1;

    public OssService(
            @Value("${aliyun-oss.endpoint}") String endpoint,
            @Value("${aliyun-oss.access-key-id}") String accessKeyId,
            @Value("${aliyun-oss.access-key-secret}") String accessKeySecret,
            @Value("${aliyun-oss.bucket-name}") String bucketName) {
        this.endpoint = endpoint;
        this.bucketName = bucketName;
        this.ossClient = new OSSClientBuilder().build(endpoint, accessKeyId, accessKeySecret);
        log.info("[OSS] 初始化完成, endpoint: {}, bucket: {}", endpoint, bucketName);
    }

    /** 暂存上传任务原件，随写入显式设置私有对象权限，不生成公开地址。 */
    public void stagePrivate(String objectKey, InputStream input, long size) {
        if (!objectKey.startsWith("private-tasks/")) throw new IllegalArgumentException("暂存对象路径不正确");
        upload(objectKey, input, "application/octet-stream", size);
    }

    /**
     * 初始化时设置 bucket 生命周期规则，自动清理过期图片
     * 注意：SetBucketLifecycle 为全量替换语义，必须把桶上已有的其他规则一并带上，
     * 否则会静默清除他人配置的规则
     */
    @PostConstruct
    public void initLifecycle() {
        try {
            String ruleId = "question-image-expiration";
            String prefix = "question-image/";

            List<LifecycleRule> existingRules = ossClient.getBucketLifecycle(bucketName);
            if (existingRules != null) {
                for (LifecycleRule rule : existingRules) {
                    if (ruleId.equals(rule.getId())) {
                        log.info("[OSS] 生命周期规则已存在，跳过创建");
                        return;
                    }
                }
            }

            LifecycleRule rule = new LifecycleRule();
            rule.setId(ruleId);
            rule.setPrefix(prefix);
            rule.setStatus(LifecycleRule.RuleStatus.Enabled);
            rule.setExpirationDays(EXPIRATION_DAYS);

            // 保留桶上已有的其他规则，仅追加自己的规则
            List<LifecycleRule> rulesToSet = new ArrayList<>(existingRules != null ? existingRules : List.of());
            rulesToSet.add(rule);

            SetBucketLifecycleRequest request = new SetBucketLifecycleRequest(bucketName);
            request.setLifecycleRules(rulesToSet);
            ossClient.setBucketLifecycle(request);
            log.info("[OSS] 已设置生命周期规则：{}/ 下文件 {} 天后自动删除（保留已有规则 {} 条）",
                    prefix, EXPIRATION_DAYS, rulesToSet.size() - 1);
        } catch (Exception e) {
            log.warn("[OSS] 设置生命周期规则失败（不影响功能）: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * 上传字节数组到OSS
     *
     * @param objectKey  对象Key（路径）
     * @param data       字节数据
     * @param contentType 内容类型
     * @return 公网可访问的URL
     */
    public String upload(String objectKey, byte[] data, String contentType) {
        String url = getPublicUrl(objectKey);
        upload(objectKey, new ByteArrayInputStream(data), contentType, data.length);
        return url;
    }

    /** 这些对象必须通过服务端按当前用户和共享范围校验后读取。 */
    private static boolean protectedObject(String key) {
        return key.startsWith("private-tasks/") || key.startsWith("private-drafts/") || key.startsWith("rubric/") || key.startsWith("knowledge/");
    }

    /** 所有写入入口统一设置内容长度、类型和对象权限，避免继承桶的公共读权限。 */
    static ObjectMetadata uploadMetadata(String objectKey, String type, long size) {
        ObjectMetadata metadata = new ObjectMetadata();
        if (type != null) metadata.setContentType(type);
        metadata.setContentLength(size);
        if (protectedObject(objectKey)) metadata.setObjectAcl(CannedAccessControlList.Private);
        return metadata;
    }

    /**
     * 以流方式上传文件到OSS（知识库文件、试卷HTML等持久内容）
     */
    public void upload(String objectKey, InputStream inputStream, String contentType, long size) {
        try {
            ossClient.putObject(bucketName, objectKey, inputStream, uploadMetadata(objectKey, contentType, size));
        } catch (Exception e) {
            throw new IllegalStateException("上传存储对象失败", e);
        }
    }

    /**
     * 生成临时上传地址（预签名 PUT）
     * 注意：OSS 签名包含 Content-Type，客户端 PUT 时必须携带与签名一致的 Content-Type 头，
     * 否则会报 SignatureDoesNotMatch
     *
     * @param objectKey     对象Key（路径）
     * @param contentType   客户端上传时携带的 Content-Type，可为 null（客户端则不能带该头）
     * @param expirySeconds 有效期（秒）
     * @return 预签名上传URL
     */
    public String generatePresignedPutUrl(String objectKey, String contentType, int expirySeconds) {
        GeneratePresignedUrlRequest request =
                new GeneratePresignedUrlRequest(bucketName, objectKey, HttpMethod.PUT);
        request.setExpiration(new Date(System.currentTimeMillis() + expirySeconds * 1000L));
        if (contentType != null && !contentType.isEmpty()) {
            request.setContentType(contentType);
        }
        return ossClient.generatePresignedUrl(request).toString();
    }

    /**
     * 获取对象的永久URL（通过OSS公共读bucket的直链格式）
     * 格式：https://{bucketName}.{endpoint}/{objectKey}
     */
    public String getPublicUrl(String objectKey) {
        if (protectedObject(objectKey)) throw new IllegalArgumentException("请通过文件下载接口访问");
        String ep = endpoint.replaceFirst("^https?://", "").replaceFirst("/+$", "");
        return "https://" + bucketName + "." + ep + "/" + objectKey;
    }

    /**
     * 从URL中提取objectKey
     * URL格式：https://{bucketName}.{endpoint}/{objectKey}
     */
    public String extractObjectKeyFromUrl(String url) {
        if (url == null || url.isBlank()) return null;
        try {
            var uri = java.net.URI.create(url);
            String host = bucketName + "." + endpoint.replaceFirst("^https?://", "").replaceFirst("/+$", "");
            if (!host.equalsIgnoreCase(uri.getHost()) || uri.getUserInfo() != null || uri.getPort() != -1
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) return null;
            String path = uri.getPath();
            if (path == null || path.length() < 2 || !path.startsWith("/") || path.contains("..")) return null;
            String key = path.substring(1);
            // 上传原件为内部私有资料，禁止把客户端提交的地址转换成暂存区读取请求。
            return protectedObject(key) ? null : key;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** 只在满足单次读取预算时返回图片数据，超出预算时关闭流并抛出异常。 */
    public OssFileData downloadLimited(String objectKey, int maxBytes) {
        if (maxBytes < 1 || maxBytes == Integer.MAX_VALUE) throw new IllegalArgumentException("图片读取上限无效");
        OSSObject object = ossClient.getObject(bucketName, objectKey);
        try (InputStream input = object.getObjectContent()) {
            byte[] data = input.readNBytes(maxBytes + 1);
            if (data.length > maxBytes) throw new IllegalArgumentException("图片超过导出上限");
            return new OssFileData(data, object.getObjectMetadata().getContentType());
        } catch (java.io.IOException e) {
            throw new IllegalStateException("图片读取失败", e);
        }
    }

    /** 打开指定存储对象的流，由调用方使用 try-with-resources 关闭。 */
    public InputStream openStream(String objectKey) {
        return ossClient.getObject(bucketName, objectKey).getObjectContent();
    }

    /**
     * 删除OSS文件
     */
    public void delete(String objectKey) {
        try {
            deleteOrThrow(objectKey);
        } catch (Exception e) {
            log.warn("OSS 清理未完成，异常类型={}", e.getClass().getSimpleName());
        }
    }

    /**
     * 清理失败的上传任务。保留异常，使调用方能记录待重试状态。
     * @param objectKey 当前任务创建的唯一对象键
     * @throws RuntimeException OSS 删除失败
     */
    public void deleteOrThrow(String objectKey) {
        ossClient.deleteObject(bucketName, objectKey);
    }

    /**
     * OSS文件数据
     */
    public static class OssFileData {
        private final byte[] data;
        private final String contentType;

        public OssFileData(byte[] data, String contentType) {
            this.data = data;
            this.contentType = contentType;
        }

        public byte[] getData() { return data; }
        public String getContentType() { return contentType; }
    }

    @PreDestroy
    public void destroy() {
        if (ossClient != null) {
            ossClient.shutdown();
            log.info("[OSS] 客户端已关闭");
        }
    }
}
