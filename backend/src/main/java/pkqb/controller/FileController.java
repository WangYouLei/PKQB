package pkqb.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import pkqb.common.Result;
import pkqb.pojo.dto.FileResponse;
import pkqb.service.FileService;
import pkqb.util.FileMedia;

import java.util.List;

@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
@Tag(name = "文件管理", description = "文件上传、下载、删除等接口")
public class FileController {

    private final FileService fileService;

    @GetMapping("/my")
    @Operation(summary = "获取我的文件列表", description = "获取当前用户上传的文件列表")
    public Result<List<FileResponse>> getMyFiles(
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId) {
        List<FileResponse> files = fileService.getUserFiles(userId);
        return Result.success(files);
    }

    @DeleteMapping("/{fileId}")
    @Operation(summary = "删除文件", description = "删除指定文件")
    public Result<Void> deleteFile(
            @Parameter(description = "文件ID") @PathVariable Long fileId,
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId) {
        fileService.deleteFile(fileId, userId);
        return Result.success("删除成功", null);
    }

    @PutMapping("/{fileId}")
    @Operation(summary = "更新文件信息", description = "更新文件名称和可见性")
    public Result<FileResponse> updateFile(
            @Parameter(description = "文件ID") @PathVariable Long fileId,
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId,
            @Parameter(description = "文件名") @RequestParam(value = "file_name", required = false) String fileName,
            @Parameter(description = "是否私有") @RequestParam(value = "is_private", required = false) Boolean isPrivate) {
        FileResponse response = fileService.updateFile(fileId, userId, fileName, isPrivate);
        return Result.success("更新成功", response);
    }

    @GetMapping("/class/public")
    @Operation(summary = "获取班级公开文件", description = "获取班级公开的文件列表")
    public Result<List<FileResponse>> getClassPublicFiles(
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId) {
        List<FileResponse> files = fileService.getClassPublicFiles(userId);
        return Result.success(files);
    }

    @GetMapping("/download/{fileId}")
    @Operation(summary = "下载文件", description = "通过后端代理下载文件")
    public ResponseEntity<StreamingResponseBody> downloadFile(
            @Parameter(description = "文件ID") @PathVariable Long fileId,
            @Parameter(description = "用户ID") @RequestAttribute("userId") Long userId) {
        // 单次调用同时拿到元数据与内容，避免重复查库与重复鉴权
        return stream(fileService.downloadFile(fileId, userId));
    }

    /** 由题内引用打开原件。按当前权限重新检查，再比较检索时的文件版本。 */
    @GetMapping("/download/{fileId}/versions/{version}")
    public ResponseEntity<StreamingResponseBody> downloadVersion(@PathVariable Long fileId,
            @PathVariable String version, @RequestAttribute("userId") Long userId) {
        var download = fileService.downloadFile(fileId, userId);
        if (download.entity().getRubricId() != null || !pkqb.knowledge.MaterialVersion.of(download.entity()).equals(version)) {
            throw new pkqb.config.GlobalExceptionHandler.ConflictException("原件已变化，请重新检索资料");
        }
        return stream(download);
    }

    /** 流式发送已鉴权文件，不把文件内容写入共享缓存。 */
    private ResponseEntity<StreamingResponseBody> stream(FileService.FileDownload download) {
        StreamingResponseBody resource = output -> {
            try (var input = download.content().get()) {
                input.transferTo(output);
            }
        };

        HttpHeaders headers = new HttpHeaders();
        String fileName = download.entity().getFileName();
        String encodedFileName = java.net.URLEncoder.encode(fileName, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
        headers.setCacheControl("private, no-store");
        headers.add("Content-Disposition", "attachment; filename=\"" + encodedFileName + "\"; filename*=UTF-8''" + encodedFileName);
        
        return ResponseEntity.ok()
                .headers(headers)
                .contentType(MediaType.parseMediaType(FileMedia.contentType(download.entity())))
                .body(resource);
    }

    @DeleteMapping("/batch")
    @Operation(summary = "批量删除文件", description = "批量删除多个文件")
    public Result<Void> batchDeleteFiles(
            @RequestBody List<Long> fileIds,
            @RequestAttribute("userId") Long userId) {
        if (fileIds == null || fileIds.size() > 100) {
            return Result.error("批量操作数量不能超过100个");
        }
        int count = fileService.batchDeleteFiles(fileIds, userId);
        return Result.success(String.format("成功删除 %d 个文件", count), null);
    }
}
