package pkqb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import pkqb.config.GlobalExceptionHandler.PermissionDeniedException;
import pkqb.config.GlobalExceptionHandler.ResourceNotFoundException;
import pkqb.mapper.ClassMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.LoginRequest;
import pkqb.pojo.dto.LoginResponse;
import pkqb.pojo.dto.RegisterRequest;
import pkqb.pojo.entity.ClassEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.service.OssService;
import pkqb.service.UserService;
import pkqb.util.Argon2idUtil;
import pkqb.util.JwtUtil;

/**
 * 用户服务实现类
 * 实现用户注册、登录、信息更新等核心业务逻辑
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final ClassMapper classMapper;
    private final JwtUtil jwtUtil;
    private final OssService ossService;
    /** 个人注册不直接获得班级资源，申请在同一事务内记录。 */
    private final pkqb.classroom.MembershipService memberships;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void register(RegisterRequest request) {
        // 密码强度校验
        if (request.getPassword() == null || request.getPassword().length() < 6) {
            throw new IllegalArgumentException("密码长度不能少于6个字符");
        }
        if (request.getPassword().length() > 128) {
            throw new IllegalArgumentException("密码长度不能超过128个字符");
        }

        LambdaQueryWrapper<UserEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(UserEntity::getUsername, request.getUsername());
        if (userMapper.selectCount(wrapper) > 0) {
            throw new IllegalArgumentException("用户名已存在");
        }

        LambdaQueryWrapper<UserEntity> studentNoWrapper = new LambdaQueryWrapper<>();
        studentNoWrapper.eq(UserEntity::getStudentNo, request.getStudentNo());
        if (userMapper.selectCount(studentNoWrapper) > 0) {
            throw new IllegalArgumentException("学号已被注册");
        }

        UserEntity user = new UserEntity();
        user.setUsername(request.getUsername());
        user.setPasswordHash(Argon2idUtil.hash(request.getPassword()));
        user.setStudentNo(request.getStudentNo());

        try {
            userMapper.insert(user);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new IllegalArgumentException("用户名或学号已存在");
        }
        if (request.getClassName() != null && !request.getClassName().isBlank()) {
            memberships.apply(user.getId(), request.getClassName());
        }
    }

    /** 时序侧信道防护用的固定哈希：用户不存在时也执行一次同代价的密码验证，抹平响应时间差 */
    private static final String DUMMY_PASSWORD_HASH = Argon2idUtil.hash("timing-equalizer-dummy");

    @Override
    public LoginResponse login(LoginRequest request) {
        LambdaQueryWrapper<UserEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(UserEntity::getStudentNo, request.getStudentNo());
        UserEntity user = userMapper.selectOne(wrapper);

        // 统一失败提示：不区分“用户不存在/密码错误”，防止通过报错差异枚举有效学号
        if (user == null) {
            // 用户不存在也执行一次Argon2验证（结果丢弃），避免“不存在快返回/密码错误慢返回”的时间差泄露学号是否有效
            Argon2idUtil.verify(DUMMY_PASSWORD_HASH, request.getPassword());
            throw new PermissionDeniedException("学号或密码错误");
        }

        if (!Argon2idUtil.verify(user.getPasswordHash(), request.getPassword())) {
            throw new PermissionDeniedException("学号或密码错误");
        }

        String token = jwtUtil.generateToken(user.getId(), user.getUsername(), user.getAuthVersion());

        String className = null;
        if (user.getClassId() != null) {
            ClassEntity classEntity = classMapper.selectById(user.getClassId());
            if (classEntity != null) {
                className = classEntity.getClassName();
            }
        }

        String avatarUrl = getAvatarUrl(user.getAvatarUrl());

        return new LoginResponse(
                token,
                user.getId(),
                user.getUsername(),
                user.getStudentNo(),
                user.getClassId(),
                className,
                avatarUrl
        );
    }

    /** 登录响应将库中的头像对象路径转换为可访问地址。 */
    private String getAvatarUrl(String objectKey) {
        if (objectKey == null || objectKey.trim().isEmpty()) {
            return null;
        }
        return ossService.getPublicUrl(objectKey);
    }

    /** 加锁串行更新本人头像。重复确认同一对象时直接返回，旧头像仅在事务成功提交后清理。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public String updateAvatar(Long userId, String objectKey) {
        if (!ownedAvatar(userId, objectKey)) throw new IllegalArgumentException("非法的头像文件路径");
        UserEntity current = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .select(UserEntity::getId, UserEntity::getAvatarUrl)
                .eq(UserEntity::getId, userId).last("FOR UPDATE"));
        if (current == null) throw new ResourceNotFoundException("用户不存在");
        String oldKey = current.getAvatarUrl();
        String publicUrl = ossService.getPublicUrl(objectKey);
        if (objectKey.equals(oldKey)) return publicUrl;

        UserEntity patch = new UserEntity();
        patch.setId(userId);
        patch.setAvatarUrl(objectKey);
        if (userMapper.updateById(patch) != 1) throw new ResourceNotFoundException("用户不存在");
        if (ownedAvatar(userId, oldKey)) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** 回滚时旧头像仍由账号引用，不执行此清理。 */
                @Override
                public void afterCommit() {
                    ossService.delete(oldKey);
                }
            });
        }
        return publicUrl;
    }

    /** 只允许当前账号的单层对象名，兼容原来的时间戳和新生成的随机编号。 */
    private boolean ownedAvatar(Long userId, String key) {
        if (userId == null || key == null || key.contains("..")) return false;
        String prefix = "avatar/" + userId + "/";
        return key.startsWith(prefix) && key.substring(prefix.length()).matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateUsername(Long userId, String username) {
        if (username == null || username.trim().isEmpty()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        
        username = username.trim();
        
        if (username.length() < 2 || username.length() > 20) {
            throw new IllegalArgumentException("用户名长度应在2-20个字符之间");
        }
        
        LambdaQueryWrapper<UserEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(UserEntity::getUsername, username)
               .ne(UserEntity::getId, userId);
        if (userMapper.selectCount(wrapper) > 0) {
            throw new IllegalArgumentException("用户名已存在");
        }
        
        UserEntity user = new UserEntity();
        user.setId(userId);
        user.setUsername(username);
        try {
            userMapper.updateById(user);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new IllegalArgumentException("用户名或学号已存在");
        }
        log.info("用户 {} 更新用户名成功: {}", userId, username);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePassword(Long userId, String oldPassword, String newPassword) {
        if (oldPassword == null || oldPassword.isEmpty()) {
            throw new IllegalArgumentException("原密码不能为空");
        }
        if (newPassword == null || newPassword.isEmpty()) {
            throw new IllegalArgumentException("新密码不能为空");
        }
        if (newPassword.length() < 6) {
            throw new IllegalArgumentException("新密码长度不能少于6个字符");
        }
        
        UserEntity user = userMapper.selectById(userId);
        if (user == null) {
            throw new ResourceNotFoundException("用户不存在");
        }
        
        if (!Argon2idUtil.verify(user.getPasswordHash(), oldPassword)) {
            throw new PermissionDeniedException("原密码错误");
        }
        
        if (userMapper.changePassword(userId, user.getAuthVersion(), Argon2idUtil.hash(newPassword)) != 1) {
            throw new IllegalArgumentException("账号或密码已变更，请重新登录");
        }
        log.info("用户 {} 更新密码成功", userId);
    }
}
