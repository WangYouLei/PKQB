package pkqb.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import pkqb.common.Result;
import pkqb.documents.DraftModels.*;
import pkqb.documents.DraftSources;
import pkqb.documents.PaperDrafts;
import pkqb.documents.processing.DraftPages;

import java.util.List;

/** 个人试卷草稿。查询、修改、原件读取和局部重试均由登录账号决定归属。 */
@RestController
@RequestMapping("/api/learning/drafts")
@RequiredArgsConstructor
public class DraftController {
    /** 私人草稿及其编辑版本。 */
    private final PaperDrafts drafts;
    /** 明确选择留存的校对原件。 */
    private final DraftSources sources;
    /** 已授权 PDF 的页面预览和局部识别。 */
    private final DraftPages pages;

    /** 获取本人草稿列表，不返回题目正文。 */
    @GetMapping
    public Result<List<Summary>> list(@RequestAttribute("userId") long user) {
        return Result.success(drafts.list(user));
    }

    /** 打开本人草稿，并恢复原始题目及当前修改。 */
    @GetMapping("/{id}")
    public Result<Detail> read(@RequestAttribute("userId") long user, @PathVariable String id) {
        return Result.success(drafts.read(user, id));
    }

    /** 新建或按版本保存草稿，返回已转存的图片和最新版本。 */
    @PostMapping
    public Result<Detail> save(@RequestAttribute("userId") long user, @Valid @RequestBody Save input) {
        return drafts.save(user, input);
    }

    /** 删除整份私人草稿及其独立留存的原件。 */
    @DeleteMapping("/{id}")
    public Result<Void> remove(@RequestAttribute("userId") long user, @PathVariable String id, @RequestParam long revision) {
        sources.removeDraft(user, id, revision);
        return Result.success(null);
    }

    /** 使用者明确选择保留原件后，另行提交要留存的文件，限本人访问三十天。 */
    @PostMapping("/{id}/source")
    public Result<Summary> keep(@RequestAttribute("userId") long user, @PathVariable String id,
                                @RequestParam long revision, @RequestParam MultipartFile file) {
        return Result.success(sources.keep(user, id, revision, file));
    }

    /** 保留题目草稿，单独撤回校对原件。 */
    @DeleteMapping("/{id}/source")
    public Result<Void> removeSource(@RequestAttribute("userId") long user, @PathVariable String id,
                                     @RequestParam long revision) {
        sources.removeSource(user, id, revision);
        return Result.success(null);
    }

    /** 以附件方式下载本人的有效原件，浏览器端采用草稿中的原文件名。 */
    @GetMapping("/{id}/source")
    public ResponseEntity<byte[]> download(@RequestAttribute("userId") long user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Content-Disposition", "attachment")
                .header("X-Content-Type-Options", "nosniff").contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(sources.read(user, id).data());
    }

    /** 读取单页的有限尺寸 JPEG，文件不可被公共缓存。 */
    @GetMapping("/{id}/pages/{number}")
    public ResponseEntity<byte[]> preview(@RequestAttribute("userId") long user,
                                          @PathVariable String id, @PathVariable int number) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
                .body(pages.preview(user, id, number));
    }

    /** 本人框选原件区域重新识别，返回短期任务号，结果由用户决定是否采纳。 */
    @PostMapping("/{id}/recognize")
    public Result<String> recognize(@RequestAttribute("userId") long user, @PathVariable String id,
                                    @Valid @RequestBody Crop crop) {
        return pages.recognize(user, id, crop);
    }
}
