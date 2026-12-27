package pkqb.documents.processing;

import org.springframework.web.multipart.MultipartFile;
import pkqb.pojo.entity.ProcessingTaskEntity;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 工作线程领取后才创建的本地只读副本，可供 PDFBox 随机访问。关闭即删除。
 * @param path 进程为本次领取创建的临时路径
 * @param filename 用户提交的原文件名
 * @param contentType 原件的 MIME 类型
 * @param size 原件字节数
 */
record StagedDocument(Path path, String filename, String contentType, long size) implements MultipartFile, AutoCloseable {
    /** 接管并关闭私有原件流，校验长度，读取或关流失败时清除本地临时文件。 */
    static StagedDocument copy(ProcessingTaskEntity task, InputStream input) throws IOException {
        return copy(task.getFileName(), task.getMediaType(), task.getFileSize(), input);
    }

    /** 复用定长流复制和失败清理逻辑，本地解析完成后调用方负责关闭副本。 */
    static StagedDocument copy(String filename, String contentType, long size, InputStream input) throws IOException {
        Path local = null;
        try (input) {
            local = Files.createTempFile("pkqb-task-", ".part");
            try (var output = Files.newOutputStream(local)) {
                byte[] buffer = new byte[32 * 1024];
                long bytes = 0;
                for (int count; (count = input.read(buffer)) != -1;) {
                    bytes += count;
                    if (bytes > size) throw new IOException("原件长度超过登记值");
                    output.write(buffer, 0, count);
                }
                if (bytes != size) throw new IOException("原件长度与登记值不一致");
            }
            return new StagedDocument(local, filename, contentType, size);
        } catch (IOException | RuntimeException ex) {
            if (local != null) Files.deleteIfExists(local);
            throw ex;
        }
    }

    /** 删除本地临时副本，远程原件按任务终态独立清理。 */
    @Override public void close() throws IOException { Files.deleteIfExists(path); }

    @Override public String getName() { return "file"; }
    @Override public String getOriginalFilename() { return filename; }
    @Override public String getContentType() { return contentType; }
    @Override public boolean isEmpty() { return size == 0; }
    @Override public long getSize() { return size; }
    @Override public byte[] getBytes() throws IOException { return Files.readAllBytes(path); }
    @Override public InputStream getInputStream() throws IOException { return Files.newInputStream(path); }
    @Override public void transferTo(File dest) throws IOException {
        Files.copy(path, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
