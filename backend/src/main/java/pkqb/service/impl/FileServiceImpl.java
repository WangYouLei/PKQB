package pkqb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.documents.FileLifecycle;
import pkqb.enums.FileProcessingStatus;
import pkqb.mapper.FileMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserMapper;
import pkqb.paper.PaperAccess;
import pkqb.pojo.dto.FileResponse;
import pkqb.pojo.entity.FileEntity;
import pkqb.pojo.entity.RubricEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.service.FileService;
import pkqb.service.OssService;
import pkqb.service.RagDataIsolationService;
import pkqb.util.FileMedia;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 文件服务实现类
 * 实现文件上传、下载、删除、更新等核心业务逻辑
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileServiceImpl implements FileService {

    /** 文件记录与班级文件查询。 */
    private final FileMapper fileMapper;
    /** 查询当前有效账号及班级。 */
    private final UserMapper userMapper;
    /** 打开已授权的文件内容。 */
    private final OssService ossService;
    /** 知识库可见性同步。 */
    private final RagDataIsolationService ragDataIsolationService;
    /** 关联导出件实时读取原卷授权信息。 */
    private final RubricMapper rubricMapper;
    /** 负责文件撤回与异步清理。 */
    private final FileLifecycle lifecycle;

    /** 我的文件仅返回已发布原件以及当前仍能读取原卷的导出件。 */
    @Override
    public List<FileResponse> getUserFiles(Long userId) {
        UserEntity reader = requireReader(userId);
        List<FileEntity> entities = fileMapper.selectList(new LambdaQueryWrapper<FileEntity>()
                .eq(FileEntity::getProcessingStatus, FileProcessingStatus.READY.code())
                .eq(FileEntity::getUserId, userId)
                .orderByDesc(FileEntity::getCreateTime, FileEntity::getId));
        List<Long> ids = entities.stream().map(FileEntity::getRubricId).filter(Objects::nonNull).distinct().toList();
        Map<Long, RubricEntity> papers = ids.isEmpty() ? Map.of() : rubricMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(RubricEntity::getId, item -> item));
        Map<Long, String> names = Map.of(reader.getId(), reader.getUsername());
        return entities.stream().filter(file -> file.getRubricId() == null
                        || PaperAccess.canDownload(reader, papers.get(file.getRubricId()), file))
                .map(file -> toResponse(file, names, file.getRubricId() == null ? null : papers.get(file.getRubricId()))).toList();
    }

    /** 所有者可撤回自己的文件，外部清理失败不丢失待办记录。 */
    @Override
    public void deleteFile(Long fileId, Long userId) {
        FileEntity file = requireReady(fileId);
        if (!file.getUserId().equals(userId)) throw new PermissionDeniedException("无权删除该文件");
        if (!lifecycle.withdraw(fileId)) throw new ResourceNotFoundException("文件已撤回");
    }

    /** 与下载使用同一归属规则，按班级批量读取，避免逐条获取原卷和作者。 */
    @Override
    public List<FileResponse> getClassPublicFiles(Long userId) {
        UserEntity reader = requireReader(userId);
        if (reader.getClassId() == null) throw new ResourceNotFoundException("未加入班级");
        List<FileEntity> files = fileMapper.findClassFiles(userId, reader.getClassId(), FileProcessingStatus.READY.code());
        Map<Long, String> names = batchGetUserNames(files);
        return files.stream().map(file -> toResponse(file, names, null)).toList();
    }

    /** 核验有效状态与当前权限后，按需打开对象流。 */
    @Override
    public FileDownload downloadFile(Long fileId, Long userId) {
        FileEntity file = requireReady(fileId);
        UserEntity reader = requireReader(userId);
        UserEntity owner = userId.equals(file.getUserId()) ? reader : userMapper.selectById(file.getUserId());
        boolean allowed = file.getRubricId() != null
                ? PaperAccess.canDownload(reader, rubricMapper.selectById(file.getRubricId()), file)
                : userId.equals(file.getUserId()) || Boolean.FALSE.equals(file.getIsPrivate())
                    && reader.getClassId() != null && owner != null && reader.getClassId().equals(owner.getClassId());
        if (owner == null || !allowed) throw new PermissionDeniedException("无权访问该文件");
        return new FileDownload(file, () -> ossService.openStream(file.getMinioKey()));
    }

    /** 更新指定字段，防止旧页面覆盖并发撤回状态。原卷私有时不能单独公开导出件。 */
    @Override
    public FileResponse updateFile(Long fileId, Long userId, String fileName, Boolean isPrivate) {
        FileEntity file = requireReady(fileId);
        if (!file.getUserId().equals(userId)) throw new PermissionDeniedException("无权修改该文件");
        RubricEntity paper = null;
        if (file.getRubricId() != null) {
            paper = rubricMapper.selectById(file.getRubricId());
            if (!PaperAccess.canRead(requireReader(userId), paper)) {
                throw new PermissionDeniedException("原卷已撤回，无法修改该导出件");
            }
            if (Boolean.FALSE.equals(isPrivate)
                    && (!Boolean.FALSE.equals(paper.getIsPrivate()) || paper.getClassId() == null)) {
                throw new IllegalArgumentException("原卷没有班级共享权限，不能公开导出件");
            }
        }
        boolean rename = fileName != null && !fileName.isBlank();
        boolean privacyChanged = isPrivate != null && !isPrivate.equals(file.getIsPrivate());
        if (rename || privacyChanged) {
            int changed = fileMapper.update(null, new LambdaUpdateWrapper<FileEntity>()
                    .eq(FileEntity::getId, fileId).eq(FileEntity::getUserId, userId)
                    .eq(FileEntity::getProcessingStatus, FileProcessingStatus.READY.code())
                    .set(rename, FileEntity::getFileName, fileName)
                    .set(privacyChanged, FileEntity::getIsPrivate, isPrivate));
            if (changed != 1) throw new ResourceNotFoundException("文件已撤回");
        }
        if (privacyChanged && file.getRubricId() == null) {
            ragDataIsolationService.updateDocumentsPrivacy(fileId, isPrivate);
        }
        return toResponse(requireReady(fileId), Map.of(), paper);
    }

    /** 获取有效用户，注销账号不可继续下载。 */
    private UserEntity requireReader(Long id) {
        UserEntity reader = userMapper.selectById(id);
        if (reader == null) throw new ResourceNotFoundException("用户不存在");
        return reader;
    }

    /** 生成中和等待清理的记录都不对外展示。 */
    private FileEntity requireReady(Long id) {
        FileEntity file = fileMapper.selectById(id);
        if (file == null || !Objects.equals(file.getProcessingStatus(), FileProcessingStatus.READY.code())) {
            throw new ResourceNotFoundException("文件不存在");
        }
        return file;
    }

    /** 批量查询列表中的作者名称。 */
    private Map<Long, String> batchGetUserNames(List<FileEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = entities.stream()
                .map(FileEntity::getUserId)
                .distinct()
                .collect(Collectors.toList());
        LambdaQueryWrapper<UserEntity> userWrapper = new LambdaQueryWrapper<>();
        userWrapper.in(UserEntity::getId, userIds);
        List<UserEntity> users = userMapper.selectList(userWrapper);
        return users.stream()
                .collect(Collectors.toMap(UserEntity::getId, UserEntity::getUsername, (a, b) -> a));
    }

    /** 原件和已通过班级共享查询的文件无需再次加载原卷，其余导出件显示实际生效的共享范围。 */
    private FileResponse toResponse(FileEntity entity, Map<Long, String> userNameMap, RubricEntity paper) {
        FileResponse response = new FileResponse();
        response.setId(entity.getId());
        response.setUserId(entity.getUserId());
        response.setFileName(entity.getFileName());
        response.setRubricId(entity.getRubricId());
        response.setContentType(FileMedia.contentType(entity));
        response.setSourceVersion(entity.getSourceVersion());
        boolean restricted = paper != null && (!Boolean.FALSE.equals(paper.getIsPrivate()) || paper.getClassId() == null);
        response.setSharingRestricted(restricted);
        response.setIsPrivate(restricted || !Boolean.FALSE.equals(entity.getIsPrivate()));
        response.setCreateTime(entity.getCreateTime());
        response.setUpdateTime(entity.getUpdateTime());

        String creatorName = userNameMap.get(entity.getUserId());
        if (creatorName == null) {
            UserEntity user = userMapper.selectById(entity.getUserId());
            if (user != null) {
                creatorName = user.getUsername();
            }
        }
        response.setCreatorName(creatorName);

        return response;
    }

    /** 一次条件更新撤回自己的可用文件。仅数据库操作处在事务内。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchDeleteFiles(List<Long> fileIds, Long userId) {
        if (fileIds == null || fileIds.isEmpty()) return 0;
        return fileMapper.update(null, new LambdaUpdateWrapper<FileEntity>()
                .in(FileEntity::getId, fileIds).eq(FileEntity::getUserId, userId)
                .eq(FileEntity::getProcessingStatus, FileProcessingStatus.READY.code())
                .set(FileEntity::getProcessingStatus, FileProcessingStatus.CLEANUP_PENDING.code())
                .set(FileEntity::getUpdateTime, java.time.LocalDateTime.now()));
    }
}
