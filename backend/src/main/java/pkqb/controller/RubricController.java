package pkqb.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import pkqb.common.Result;
import pkqb.insights.LearningMeasures;
import pkqb.paper.QuestionImages;
import pkqb.pojo.dto.AiRubric;
import pkqb.pojo.dto.ImageUploadResponse;
import pkqb.pojo.dto.QuestionSaveRequest;
import pkqb.pojo.dto.RubricGenerateRequest;
import pkqb.pojo.dto.RubricGenerateResponse;
import pkqb.pojo.dto.RubricRequest;
import pkqb.pojo.dto.RubricUpdateRequest;
import pkqb.pojo.vo.ClassView;
import pkqb.pojo.vo.QuestionView;
import pkqb.pojo.vo.RubricSnapshotView;
import pkqb.pojo.vo.RubricView;
import pkqb.service.OssService;
import pkqb.service.RubricService;

import java.util.List;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/rubric")
@RequiredArgsConstructor
@Tag(name = "题库管理", description = "试卷、题目管理接口")
public class RubricController {
    
    private final RubricService rubricService;
    private final OssService ossService;
    /** 仅在发布事务提交后记录整卷校对耗时。 */
    private final LearningMeasures measures;
    
    @PostMapping(value = "/add-rubric")
    @Operation(summary = "添加试卷", description = "创建新的试卷")
    public Result<String> addRubric(@Valid @RequestBody RubricRequest rubricRequest,
            @Parameter(description = "完整单张试卷的活跃校对时长，单位秒，可省略")
            @RequestParam(required = false) Long proofSeconds, HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        rubricRequest.setCreateId(userId);
        var result = rubricService.addRubric(rubricRequest);
        if (result.getCode() == 200 && rubricRequest.getRubrics() != null) {
            measures.published(proofSeconds, rubricRequest.getRubrics().size());
        }
        return result;
    }
    
    /** 只返回当前学生有权共享的班级，避免使用登录时缓存的旧班级信息。 */
    @GetMapping("/share-class")
    @Operation(summary = "获取当前可共享试卷的班级", description = "尚未分班时 data 为空，仍可创建私有试卷")
    public Result<ClassView> shareClass(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) return Result.error(401, "未登录或登录已过期");
        return Result.success(ClassView.from(rubricService.shareClass(userId)));
    }

    @GetMapping("/my")
    @Operation(summary = "获取我的试卷", description = "获取当前用户创建的所有试卷")
    public Result<List<RubricView>> getMyRubrics(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return rubricService.getRubricsByUserId(userId).map(rows -> rows.stream().map(RubricView::from).toList());
    }
    
    @GetMapping("/public")
    @Operation(summary = "获取公开试卷", description = "获取班级公开的试卷列表")
    public Result<List<RubricView>> getPublicRubrics(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return rubricService.getPublicRubrics(userId).map(rows -> rows.stream().map(RubricView::from).toList());
    }
    
    @GetMapping("/{rubricId}/questions")
    @Operation(summary = "获取试卷题目", description = "获取指定试卷的所有题目")
    public Result<List<QuestionView>> getQuestionsByRubricId(
            @Parameter(description = "试卷ID") @PathVariable Long rubricId,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return rubricService.getQuestionsByRubricId(rubricId, userId)
                .map(rows -> rows.stream().map(QuestionView::from).toList());
    }
    
    /** 为编辑器读取题目和版本，兼容原有只读列表接口。 */
    @GetMapping("/{rubricId}/questions/snapshot")
    @Operation(summary = "获取试卷编辑快照", description = "返回同一版本的题目及版本号，提交时用于检测并发修改")
    public Result<RubricSnapshotView> getSnapshot(@PathVariable Long rubricId, HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        return userId == null ? Result.error("未登录或登录已过期") : rubricService.getSnapshot(rubricId, userId).map(RubricSnapshotView::from);
    }

    @PutMapping("/update")
    @Operation(summary = "修改试卷", description = "修改试卷信息（仅创建者可修改）")
    public Result<String> updateRubric(@Valid @RequestBody RubricUpdateRequest rubricRequest, HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return rubricService.updateRubric(rubricRequest, userId);
    }
    
    @DeleteMapping("/{rubricId}")
    @Operation(summary = "删除试卷", description = "删除试卷（仅创建者可删除）")
    public Result<String> deleteRubric(
            @Parameter(description = "试卷ID") @PathVariable Long rubricId, 
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return rubricService.deleteRubric(rubricId, userId);
    }
    
    @PostMapping("/{rubricId}/questions/batch")
    @Operation(summary = "批量保存题目", description = "按原题主键增量保存，版本冲突时不写入")
    public Result<String> batchSaveQuestions(
            @Parameter(description = "试卷ID") @PathVariable Long rubricId,
            @Valid @RequestBody List<QuestionSaveRequest> questions,
            @Parameter(description = "打开时的题目版本号") @RequestParam(required = false) Long version,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (questions == null || questions.isEmpty()) {
            return Result.error(400, "题目列表不能为空");
        }
        if (questions.stream().anyMatch(java.util.Objects::isNull)) {
            return Result.error(400, "题目不能为空");
        }
        return rubricService.batchSaveQuestions(rubricId,
                questions.stream().map(QuestionSaveRequest::toEntity).toList(), userId, version);
    }

    @PostMapping("/{rubricId}/questions/append")
    @Operation(summary = "追加题目到已有试卷", description = "将解析的题目追加到已有试卷末尾（仅创建者可操作）")
    public Result<String> appendQuestions(
            @Parameter(description = "试卷ID") @PathVariable Long rubricId,
            @RequestBody List<AiRubric> rubrics,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (rubrics == null || rubrics.isEmpty()) {
            return Result.error(400, "题目列表不能为空");
        }
        if (rubrics.size() > RubricService.MAX_NEW_QUESTIONS) {
            return Result.error(400, "题目数量不能超过100个");
        }
        return rubricService.appendQuestions(rubricId, rubrics, userId);
    }

    @PostMapping("/generate-html")
    @Operation(summary = "生成HTML试卷", description = "将试卷生成HTML格式")
    public Result<RubricGenerateResponse> generateHtml(
            @Valid @RequestBody RubricGenerateRequest request,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        return rubricService.generateHtml(request, userId);
    }

    @DeleteMapping("/batch")
    @Operation(summary = "批量删除试卷", description = "批量删除多个试卷（仅创建者可删除）")
    public Result<String> batchDeleteRubrics(@RequestBody List<Long> rubricIds, HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (rubricIds == null || rubricIds.size() > 100) {
            return Result.error("批量操作数量不能超过100个");
        }
        return rubricService.batchDeleteRubrics(rubricIds, userId);
    }

    @PostMapping("/upload-image")
    @Operation(summary = "上传题目资源图片", description = "上传图片用于题目选项、答案等，返回图片URL")
    public Result<ImageUploadResponse> uploadResourceImage(
            @Parameter(description = "图片文件") @RequestParam("file") MultipartFile file,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或登录已过期");
        }
        if (file.isEmpty()) {
            return Result.error("文件不能为空");
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null) {
            return Result.error("文件名不能为空");
        }
        if (file.getSize() > QuestionImages.MAX_BYTES) return Result.error(413, "单张题图不能超过 8 MiB");
        String contentType = QuestionImages.mimeType(originalFilename);
        if (contentType == null) return Result.error(400, "请选择 JPG、PNG、GIF、BMP 或 WebP 图片");
        String extension = originalFilename.substring(originalFilename.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
        try (var input = new java.io.BufferedInputStream(file.getInputStream())) {
            input.mark(16);
            if (!QuestionImages.matchesHeader(contentType, input.readNBytes(12))) {
                return Result.error(400, "图片内容与文件类型不一致");
            }
            input.reset();
            String key = QuestionImages.TEMPORARY + userId + "/" + UUID.randomUUID() + "." + extension;
            ossService.upload(key, input, contentType, file.getSize());
            return Result.success("上传成功", new ImageUploadResponse(ossService.getPublicUrl(key)));
        } catch (Exception e) {
            log.warn("上传题图失败，userId={}，异常类型={}", userId, e.getClass().getSimpleName());
            return Result.error("上传失败，请稍后重试");
        }
    }
}
