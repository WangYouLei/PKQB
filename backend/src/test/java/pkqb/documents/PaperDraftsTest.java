package pkqb.documents;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import pkqb.config.GlobalExceptionHandler.ConflictException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.paper.PaperImageWriter;
import pkqb.pojo.dto.AiRubric;
import pkqb.practice.StudyJson;
import pkqb.service.OssService;
import pkqb.support.DatabaseFixture;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用隔离数据库与内存对象替身验证校对稿、原件和题图生命周期。 */
class PaperDraftsTest extends DatabaseFixture {
    /** 只模拟外部对象读写，不使用实际存储配置。 */
    private final OssService storage = mock(OssService.class);
    /** 试卷草稿服务。 */
    private PaperDrafts drafts;
    /** 校对原件服务。 */
    private DraftSources sources;

    /** 创建共享同一测试数据库的服务。 */
    @BeforeEach
    void setupDrafts() {
        drafts = new PaperDrafts(jdbc, new PaperImageWriter(storage, transactions), storage,
                new StudyJson(new ObjectMapper().findAndRegisterModules()));
        sources = new DraftSources(jdbc, storage, drafts);
    }

    /** 构造同一张图同时用于原题与校对后题目的样本。 */
    private DraftModels.Save input(String key) {
        var original = new AiRubric();
        original.setQuestion("原始题面");
        if (key != null) {
            var image = new AiRubric.AiResource();
            image.setType("question_image");
            image.setUrl(key);
            original.setResources(List.of(image));
        }
        var current = new AiRubric();
        current.setQuestion("校对题面");
        current.setResources(original.getResources());
        return new DraftModels.Save(null, 0, "私人校对", "卷.pdf", List.of(new DraftModels.Item(original, current)));
    }

    /** 转存仅进行一次，异账号无法读取或更新，旧版本不得覆盖。 */
    @Test
    void permanentImagesAndRevision() {
        String url = "https://offline.invalid/question-image/1/one.png";
        String key = "question-image/1/one.png";
        when(storage.extractObjectKeyFromUrl(url)).thenReturn(key);
        when(storage.downloadLimited(eq(key), anyInt())).thenReturn(new OssService.OssFileData(new byte[]{1}, "image/png"));
        when(storage.getPublicUrl(anyString())).thenAnswer(i -> "https://offline.invalid/" + i.getArgument(0));
        var saved = drafts.save(1, input(url)).getData();
        var item = saved.items().get(0);
        assertTrue(item.original().getResources().get(0).getUrl().contains("question-image-persistent/"));
        assertEquals(item.original().getResources().get(0).getUrl(), item.current().getResources().get(0).getUrl());
        verify(storage, times(1)).downloadLimited(eq(key), anyInt());
        String id = saved.draft().id();
        assertTrue(drafts.list(2).isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> drafts.read(2, id));
        var update = new DraftModels.Save(id, 0, "新标题", "卷.pdf", input(null).items(), 80L);
        assertThrows(ResourceNotFoundException.class, () -> drafts.save(2, update));
        assertEquals(1, drafts.save(1, update).getData().draft().revision());
        assertThrows(ConflictException.class, () -> drafts.save(1, update));
        assertEquals("新标题", drafts.read(1, id).draft().title());
        assertEquals(80L, drafts.read(1, id).proofSeconds());
        var legacy = new DraftModels.Save(id, 1, "继续编辑", "卷.pdf", input(null).items());
        assertEquals(80L, drafts.save(1, legacy).getData().proofSeconds());
        assertEquals(400, drafts.save(2, input(url)).getCode());
        assertThrows(IllegalArgumentException.class, () -> drafts.save(1, input("untrusted")));
    }

    /** 原件须主动附加，删除先撤销权限，存储失败可从任务外独立恢复。 */
    @Test
    void sourceIsExplicitPrivateAndRetried() throws Exception {
        var info = drafts.save(1, input(null)).getData().draft();
        var pdf = new MockMultipartFile("file", "卷.pdf", "application/pdf", new byte[]{1,2,3});
        assertNull(info.expiresAt());
        assertThrows(ResourceNotFoundException.class, () -> sources.read(1, info.id()));
        assertThrows(ResourceNotFoundException.class, () -> sources.keep(2, info.id(), 0, pdf));
        var attached = sources.keep(1, info.id(), 0, pdf);
        assertTrue(attached.expiresAt().isAfter(PaperDrafts.now().plusDays(29)));
        assertThrows(ResourceNotFoundException.class, () -> sources.read(2, info.id()));
        when(storage.downloadLimited(startsWith("private-drafts/1/"), anyInt()))
                .thenReturn(new OssService.OssFileData(new byte[]{1,2,3}, "application/octet-stream"));
        assertArrayEquals(pdf.getBytes(), sources.read(1, info.id()).data());
        doThrow(new IllegalStateException("暂时无法删除")).doNothing().when(storage).deleteOrThrow(anyString());
        sources.removeSource(1, info.id(), 1);
        assertThrows(ResourceNotFoundException.class, () -> sources.read(1, info.id()));
        assertNull(drafts.read(1, info.id()).draft().expiresAt());
        sources.cleanup();
        verify(storage, times(2)).deleteOrThrow(startsWith("private-drafts/1/"));
        assertThrows(ConflictException.class, () -> sources.removeDraft(2, info.id(), 2));
        sources.removeDraft(1, info.id(), 2);
        assertTrue(drafts.list(1).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM paper_draft", Integer.class));
    }

    /** 原件达到保留期限后，即使尚未执行回收也拒绝访问，题目草稿保持可用。 */
    @Test
    void expiryDoesNotExpireQuestions() {
        var original = drafts.save(1, input(null)).getData().draft();
        sources.keep(1, original.id(), 0, new MockMultipartFile("file", "卷.pdf", null, new byte[]{1}));
        jdbc.update("UPDATE paper_draft SET source_expires_at=? WHERE id=?", PaperDrafts.now().minusMinutes(1), original.id());
        assertThrows(ResourceNotFoundException.class, () -> sources.read(1, original.id()));
        sources.cleanup();
        verify(storage).deleteOrThrow(startsWith("private-drafts/1/"));
        assertEquals("校对题面", drafts.read(1, original.id()).items().get(0).current().getQuestion());
    }
}
