package pkqb.service;

import com.aliyun.oss.model.CannedAccessControlList;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 检查提交给 OSS 客户端的元数据，不初始化存储客户端或访问外部桶。 */
class OssMetadataTest {
    /** 原件和导出由应用授权，题图、头像保持已有访问约定。 */
    @Test
    void applicationControlledObjectsOverrideBucketReadDefaults() {
        for (String key : List.of("private-tasks/abc", "private-drafts/3/test", "rubric/1/export.html", "knowledge/1/doc.pdf")) {
            var metadata = OssService.uploadMetadata(key, "application/octet-stream", 42);
            assertEquals(42, metadata.getContentLength());
            assertEquals("application/octet-stream", metadata.getContentType());
            assertEquals(CannedAccessControlList.Private.toString(), metadata.getRawMetadata().get("x-oss-object-acl"));
        }
        for (String key : List.of("question-image/1/temp.png", "question-image-persistent/123.png", "avatar/1/123")) {
            assertNull(OssService.uploadMetadata(key, "image/png", 29).getRawMetadata().get("x-oss-object-acl"));
        }
    }
}
