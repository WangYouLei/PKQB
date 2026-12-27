package pkqb.knowledge;

import org.junit.jupiter.api.Test;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.controller.FileController;
import pkqb.pojo.entity.FileEntity;
import pkqb.service.FileService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 引用只允许下载用户仍然可读的同版原件。 */
class ReferenceDownloadTest {
    /** 文件改名不破坏原引用，替换、撤权或转为非资料文件后旧链接失效。 */
    @Test
    void checksPermissionAndObjectVersion() throws Exception {
        var files = mock(FileService.class);
        var controller = new FileController(files);
        var file = new FileEntity();
        file.setId(7L);
        file.setMinioKey("v1.pdf");
        String original = MaterialVersion.of(file);
        file.setFileName("改名的资料.pdf");
        when(files.downloadFile(7L, 2L)).thenReturn(new FileService.FileDownload(file,
                () -> new ByteArrayInputStream(new byte[]{42})));
        var response = controller.downloadVersion(7L, original, 2L);
        var out = new ByteArrayOutputStream();
        assertNotNull(response.getBody());
        response.getBody().writeTo(out);
        assertArrayEquals(new byte[]{42}, out.toByteArray());
        assertEquals("private, no-store", response.getHeaders().getCacheControl());
        file.setMinioKey("v2.pdf");
        assertThrows(ConflictException.class, () -> controller.downloadVersion(7L, original, 2L));
        file.setRubricId(9L);
        assertThrows(ConflictException.class, () -> controller.downloadVersion(7L, MaterialVersion.of(file), 2L));
        when(files.downloadFile(7L, 3L)).thenThrow(new PermissionDeniedException("资料已撤回"));
        assertThrows(PermissionDeniedException.class, () -> controller.downloadVersion(7L, original, 3L));
    }
}
