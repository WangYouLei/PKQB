package pkqb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.MimeTypeUtils;
import pkqb.config.ModelProvider;
import pkqb.config.ModelProviderFactory;
import pkqb.enums.ApiKeyMode;
import pkqb.enums.ModelChannel;
import pkqb.enums.ModelType;
import pkqb.mapper.ModelsMapper;
import pkqb.mapper.UserApiKeyMapper;
import pkqb.mapper.UserMapper;
import pkqb.pojo.dto.ApiKeyStatusResponse;
import pkqb.pojo.dto.ModelValidationResult;
import pkqb.pojo.entity.ModelsEntity;
import pkqb.pojo.entity.UserApiKeyEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.pojo.vo.ModelView;
import pkqb.service.UserApiKeyService;
import pkqb.util.ApiKeyEncryptor;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class UserApiKeyServiceImpl implements UserApiKeyService {

    private final UserMapper userMapper;
    private final ModelsMapper modelsMapper;
    private final UserApiKeyMapper userApiKeyMapper;
    private final ApiKeyEncryptor apiKeyEncryptor;
    private final ModelProviderFactory modelProviderFactory;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    private final org.springframework.context.ApplicationEventPublisher events;

    private static final String CACHE_PREFIX = "user_api_config:";
    /**
     * 分渠道 API Key 密文映射缓存：channel -> 加密后的 Key
     */
    private static final String API_KEYS_SUFFIX = ":api_keys";
    private static final String HAS_API_KEY_SUFFIX = ":has_api_key";
    private static final String PLAIN_API_KEY_SUFFIX = ":plain_api_key";
    private static final String MAIN_MODEL_SUFFIX = ":main_model";
    private static final String ASSISTANT_MODELS_SUFFIX = ":assistant_models";
    private static final String VISION_MODEL_SUFFIX = ":vision_model";
    private static final String ALL_MODELS_SUFFIX = ":all_models";
    private static final String MODEL_CHANNEL_SUFFIX = ":model_channel";
    
    private static final long CACHE_EXPIRE_HOURS = 24;

    public UserApiKeyServiceImpl(UserMapper userMapper,
                                  ModelsMapper modelsMapper,
                                  UserApiKeyMapper userApiKeyMapper,
                                  ApiKeyEncryptor apiKeyEncryptor,
                                  ModelProviderFactory modelProviderFactory,
                                  StringRedisTemplate stringRedisTemplate,
                                ObjectMapper objectMapper,
                                org.springframework.transaction.support.TransactionTemplate transactions,
                                org.springframework.context.ApplicationEventPublisher events) {
        this.transactions = transactions;
        this.events = events;
        this.userMapper = userMapper;
        this.modelsMapper = modelsMapper;
        this.userApiKeyMapper = userApiKeyMapper;
        this.apiKeyEncryptor = apiKeyEncryptor;
        this.modelProviderFactory = modelProviderFactory;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveApiKey(Long userId, ModelChannel channel, String apiKey) {
        ModelChannel actualChannel = channel != null ? channel : ModelChannel.DASHSCOPE;
        modelProviderFactory.getProvider(actualChannel);
        lockUser(userId);
        String encryptedKey = apiKeyEncryptor.encrypt(apiKey);

        LambdaQueryWrapper<UserApiKeyEntity> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(UserApiKeyEntity::getUserId, userId)
                .eq(UserApiKeyEntity::getChannel, actualChannel.getCode());
        UserApiKeyEntity existing = userApiKeyMapper.selectOne(queryWrapper);

        if (existing != null) {
            LambdaUpdateWrapper<UserApiKeyEntity> updateWrapper = new LambdaUpdateWrapper<>();
            updateWrapper.eq(UserApiKeyEntity::getId, existing.getId())
                    .set(UserApiKeyEntity::getApiKey, encryptedKey);
            userApiKeyMapper.update(null, updateWrapper);
        } else {
            UserApiKeyEntity entity = new UserApiKeyEntity();
            entity.setUserId(userId);
            entity.setChannel(actualChannel.getCode());
            entity.setApiKey(encryptedKey);
            userApiKeyMapper.insert(entity);
        }

        clearUserCache(userId);
        log.info("[API Key管理] 用户 {} 保存 {} 渠道 API Key 成功", userId, actualChannel.getCode());
    }

    @Override
    public ApiKeyStatusResponse getApiKeyStatusView(Long userId) {

        Settings snapshot = settings(userId);
        Map<String, Boolean> apiKeyStatus = getApiKeyStatus(snapshot);
        boolean hasOwnKey = apiKeyStatus.values().stream().anyMatch(Boolean::booleanValue);

        // 一次getUserModels（带缓存）后按类型派生主/辅助/视觉模型，
        // 替代此前各自独立查库，串行服务调用由8+次降为常数次缓存查询
        List<ModelsEntity> allModels = snapshot.models();
        ModelsEntity mainModel = allModels.stream()
                .filter(m -> m.getModelType().equals(ModelType.MAIN.getCode()))
                .findFirst().orElse(null);
        // 与getAssistantModels保持一致：按创建时间取最新的前2条
        List<ModelsEntity> assistantModels = snapshot.assistants();
        ModelsEntity visionModel = allModels.stream()
                .filter(m -> m.getModelType().equals(ModelType.VISION.getCode()))
                .findFirst().orElse(null);

        List<String> configured = apiKeyStatus.entrySet().stream()
                .filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
        List<ApiKeyStatusResponse.Channel> channels = java.util.Arrays.stream(ModelChannel.values())
                .filter(channel -> modelProviderFactory.isChannelSupported(channel.getCode()))
                .map(channel -> new ApiKeyStatusResponse.Channel(channel.getCode(), channel.getDescription(),
                        modelProviderFactory.getProvider(channel).supportsFeature("vision"))).toList();
        ApiKeyStatusResponse.ChannelStatus keys = new ApiKeyStatusResponse.ChannelStatus(
                apiKeyStatus.get(ModelChannel.DASHSCOPE.getCode()), apiKeyStatus.get(ModelChannel.OPENAI.getCode()),
                apiKeyStatus.get(ModelChannel.DEEPSEEK.getCode()), apiKeyStatus.get(ModelChannel.ZHIPU.getCode()),
                apiKeyStatus.get(ModelChannel.KIMI.getCode()), apiKeyStatus.get(ModelChannel.WENXIN.getCode()),
                apiKeyStatus.get(ModelChannel.HUNYUAN.getCode()));
        ApiKeyMode mode = textMode(mainModel, apiKeyStatus);
        boolean multi = supportsMultiModel(snapshot);
        return new ApiKeyStatusResponse(keys, configured, hasOwnKey, mode.name(), mode == ApiKeyMode.LOCAL,
                mainModel == null ? null : mainModel.getModelName(),
                assistantModels.stream().map(ModelView::from).toList(), ModelView.from(visionModel),
                allModels.stream().map(ModelView::from).toList(),
                allModels.size(), MAX_MODEL_COUNT, allModels.size() < MAX_MODEL_COUNT, multi, channels);
    }

    /** 账户行统一串行化同一用户的模型名额检查、主模型切换及密钥删除。 */
    private void lockUser(Long userId) {
        UserEntity user = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getId, userId).last("FOR UPDATE"));
        if (user == null) throw new IllegalArgumentException("用户不存在");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteApiKey(Long userId, ModelChannel channel) {
        lockUser(userId);
        ModelChannel actualChannel = channel != null ? channel : ModelChannel.DASHSCOPE;

        LambdaQueryWrapper<UserApiKeyEntity> keyDeleteWrapper = new LambdaQueryWrapper<>();
        keyDeleteWrapper.eq(UserApiKeyEntity::getUserId, userId)
                .eq(UserApiKeyEntity::getChannel, actualChannel.getCode());
        userApiKeyMapper.delete(keyDeleteWrapper);
        // 防止重新执行旧数据迁移时恢复已主动删除的旧版密钥。
        userMapper.update(null, new LambdaUpdateWrapper<UserEntity>()
                .eq(UserEntity::getId, userId).eq(UserEntity::getModelChannel, actualChannel.getCode())
                .set(UserEntity::getApiKey, null));

        // 该渠道的模型依赖对应 Key，级联删除，避免留下无法调用的模型
        LambdaQueryWrapper<ModelsEntity> modelsDeleteWrapper = new LambdaQueryWrapper<>();
        modelsDeleteWrapper.eq(ModelsEntity::getUserId, userId)
                .eq(ModelsEntity::getModelChannel, actualChannel.getCode());
        modelsMapper.delete(modelsDeleteWrapper);

        clearUserCache(userId);
        log.info("[API Key管理] 用户 {} 删除 {} 渠道 API Key 及关联模型成功", userId, actualChannel.getCode());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteApiKey(Long userId) {
        lockUser(userId);
        LambdaUpdateWrapper<UserEntity> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(UserEntity::getId, userId)
                .set(UserEntity::getApiKey, null);

        userMapper.update(null, updateWrapper);

        // 删除分渠道 Key 与所有模型
        userApiKeyMapper.delete(new LambdaQueryWrapper<UserApiKeyEntity>()
                .eq(UserApiKeyEntity::getUserId, userId));
        modelsMapper.delete(new LambdaQueryWrapper<ModelsEntity>()
                .eq(ModelsEntity::getUserId, userId));

        clearUserCache(userId);
        log.info("[API Key管理] 用户 {} 删除所有 API Key 及关联模型成功", userId);
    }

    @Override
    public String getPlainApiKey(Long userId, ModelChannel channel) {
        ModelChannel actualChannel = channel != null ? channel : ModelChannel.DASHSCOPE;
        String cachedCipher = getEncryptedApiKeyMap(userId).get(actualChannel.getCode());
        if (cachedCipher == null || cachedCipher.isEmpty()) {
            return null;
        }
        try {
            return apiKeyEncryptor.decrypt(cachedCipher);
        } catch (Exception e) {
            log.warn("[API Key管理] 用户 {} 的 {} 渠道缓存解密失败，清除缓存并回源数据库",
                    userId, actualChannel.getCode());
            // 读取解密失败只驱逐当前版本缓存，不能伪造一次配置变更。
            evictUserCache(userId, configurationVersion(userId));
            return null;
        }
    }

    @Override
    public ApiKeyMode getApiKeyMode(Long userId) {
        Settings snapshot = settings(userId);
        return textMode(snapshot.first(ModelType.MAIN), getApiKeyStatus(snapshot));
    }

    /** 文本主模型必须有同渠道的密钥。单独保存的视觉密钥不影响平台文本限额。 */
    private ApiKeyMode textMode(ModelsEntity main, Map<String, Boolean> keys) {
        String channel = main == null ? ModelChannel.DASHSCOPE.getCode() : main.getModelChannelEnum().getCode();
        return modelProviderFactory.isChannelSupported(channel) && Boolean.TRUE.equals(keys.get(channel))
                ? ApiKeyMode.PERSONAL : ApiKeyMode.LOCAL;
    }

    @Override
    public boolean hasUserOwnApiKey(Long userId) {
        return !getEncryptedApiKeyMap(userId).isEmpty();
    }

    @Override
    public boolean hasUserOwnApiKey(Long userId, ModelChannel channel) {
        ModelChannel actualChannel = channel != null ? channel : ModelChannel.DASHSCOPE;
        String cipher = getEncryptedApiKeyMap(userId).get(actualChannel.getCode());
        return cipher != null && !cipher.isEmpty();
    }

    /** 密钥状态仅在服务内按渠道索引，对外由固定字段的响应对象承载。 */
    private Map<String, Boolean> getApiKeyStatus(Settings snapshot) {
        Map<String, String> encryptedKeys = snapshot.keys();
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (ModelChannel channel : ModelChannel.values()) {
            String cipher = encryptedKeys.get(channel.getCode());
            result.put(channel.getCode(), cipher != null && !cipher.isEmpty());
        }
        return result;
    }

    /**
     * 获取用户分渠道 API Key 的密文映射。
     * Redis 只缓存密文，避免明文 Key 泄露到 Redis 内存/RDB/AOF。
     */
    private Map<String, String> getEncryptedApiKeyMap(Long userId) {
        return settings(userId).keys();
    }

    /** 缓存只保留渠道密文及模型元数据，模型和密钥始终来自同一个配置版本。 */
    private record Settings(Map<String, String> keys, List<ModelsEntity> models) {
        /** 辅助模型顺序与对外状态和汇总回答保持一致。 */
        List<ModelsEntity> assistants() {
            return models.stream().filter(m -> java.util.Objects.equals(ModelType.ASSISTANT.getCode(), m.getModelType()))
                    .limit(MAX_ASSISTANT_MODEL_COUNT).toList();
        }

        /** 同类型模型按查询结果的新旧顺序取第一项。 */
        ModelsEntity first(ModelType type) {
            return models.stream().filter(model -> java.util.Objects.equals(type.getCode(), model.getModelType())).findFirst().orElse(null);
        }
    }

    /** 主模型、视觉模型各自解析凭据，整次选择只读取一次配置快照。 */
    @Override
    public Selection selectModel(Long userId, ModelType type) {
        if (type != ModelType.MAIN && type != ModelType.VISION) throw new IllegalArgumentException("模型用途无效");
        if (userId == null) return new Selection(null, null);
        Settings snapshot = settings(userId);
        return selection(userId, snapshot, snapshot.first(type));
    }

    /** 主模型和辅助模型取自同一份配置，调用期间不重新选择渠道。 */
    @Override
    public SolutionSelection selectSolution(Long userId) {
        Settings snapshot = settings(userId);
        Selection main = selection(userId, snapshot, snapshot.first(ModelType.MAIN));
        if (!supportsMultiModel(snapshot)) return new SolutionSelection(main, List.of());
        List<Selection> assistants = snapshot.assistants().stream()
                .map(model -> selection(userId, snapshot, model)).toList();
        return new SolutionSelection(main, assistants);
    }

    /** 解密已选模型所属渠道的密钥。未配置个人模型和该渠道凭据时允许使用平台默认模型。 */
    private Selection selection(Long userId, Settings snapshot, ModelsEntity model) {
        ModelChannel channel = model == null ? ModelChannel.DASHSCOPE : model.getModelChannelEnum();
        String cipher = snapshot.keys().get(channel.getCode());
        if (cipher == null && model == null) return new Selection(null, null);
        if (cipher != null && !cipher.isBlank()) {
            try {
                String key = apiKeyEncryptor.decrypt(cipher);
                if (key != null && !key.isBlank()) return new Selection(model, key);
            } catch (RuntimeException ex) {
                log.warn("模型凭据读取失败，userId={}，channel={}", userId, channel.getCode());
            }
        }
        throw new IllegalArgumentException("请检查" + channel.getDescription() + "渠道的 API Key");
    }

    /** 获取当前用户配置版本，已删除用户的旧模型不可继续使用。 */
    @Override
    public long configurationVersion(Long userId) {
        Long version = userMapper.modelVersion(userId);
        if (version == null) throw new IllegalArgumentException("用户不存在或已停用");
        return version;
    }

    /** 带版本的缓存键确保旧读取不会把旧密钥回填到新版本。 */
    private String settingsKey(Long userId, long version) {
        return CACHE_PREFIX + userId + ":settings:" + version;
    }

    /** 读取完整配置。数据库写事务跳过缓存，缓存异常只影响性能，不能影响配置变更的结果。 */
    private Settings settings(Long userId) {
        for (int i = 0; i < 2; i++) {
            long version = configurationVersion(userId);
            String cacheKey = settingsKey(userId, version);
            boolean cacheable = !TransactionSynchronizationManager.isActualTransactionActive();
            if (cacheable) {
                try {
                    String cached = stringRedisTemplate.opsForValue().get(cacheKey);
                    if (cached != null) return objectMapper.readValue(cached, Settings.class);
                } catch (Exception ex) {
                    log.warn("模型配置缓存无效，改从数据库读取，userId={}", userId);
                }
            }
            var keys = new HashMap<String, String>();
            for (UserApiKeyEntity key : userApiKeyMapper.selectList(new LambdaQueryWrapper<UserApiKeyEntity>()
                    .eq(UserApiKeyEntity::getUserId, userId))) {
                if (key.getChannel() != null && key.getApiKey() != null && !key.getApiKey().isBlank()) {
                    keys.put(key.getChannel(), key.getApiKey());
                }
            }
            var models = modelsMapper.selectList(new LambdaQueryWrapper<ModelsEntity>()
                    .eq(ModelsEntity::getUserId, userId).orderByAsc(ModelsEntity::getModelType)
                    .orderByDesc(ModelsEntity::getCreateTime, ModelsEntity::getId));
            if (configurationVersion(userId) != version) continue;
            var current = new Settings(keys, models);
            if (cacheable) {
                try {
                    stringRedisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(current),
                            CACHE_EXPIRE_HOURS, TimeUnit.HOURS);
                } catch (Exception ex) {
                    log.warn("跳过模型配置缓存写入，userId={}", userId);
                }
            }
            return current;
        }
        throw conflict();
    }

    /** 读取完整模型列表，最多四条。 */
    @Override
    public List<ModelsEntity> getUserModels(Long userId) {
        return settings(userId).models();
    }

    /** 按模型角色选择用户配置。 */
    private List<ModelsEntity> byType(Long userId, ModelType type) {
        return getUserModels(userId).stream().filter(m -> m.getModelType().equals(type.getCode()))
                .limit(type.getMaxCount()).toList();
    }

    @Override
    public ModelsEntity getMainModel(Long userId) {
        return byType(userId, ModelType.MAIN).stream().findFirst().orElse(null);
    }

    @Override
    public List<ModelsEntity> getAssistantModels(Long userId) {
        return byType(userId, ModelType.ASSISTANT);
    }

    @Override
    public ModelsEntity getVisionModel(Long userId) {
        return byType(userId, ModelType.VISION).stream().findFirst().orElse(null);
    }

    /** 新增模型。调用方即使已开启事务，远程验证阶段也不占用其事务。 */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void addUserModel(Long userId, String name, ModelType type, ModelChannel channel) {
        long version = configurationVersion(userId);
        if (!canAddModel(userId, type)) throw new IllegalArgumentException(type.getDescription() + "数量达到上限");
        ModelsEntity model = validateChange(userId, name, type, channel);
        transactions.executeWithoutResult(tx -> {
            lockVersion(userId, version);
            insertValidated(model);
        });
    }

    /** 同一主键锁下再次检查角色上限和密钥归属。 */
    private void insertValidated(ModelsEntity model) {
        ModelType type = ModelType.fromCode(model.getModelType());
        ModelProvider provider = modelProviderFactory.getProvider(model);
        if (type == ModelType.VISION && !provider.supportsFeature("vision")) {
            throw new IllegalArgumentException("该渠道不支持视觉模型");
        }
        long count = modelsMapper.selectCount(new LambdaQueryWrapper<ModelsEntity>()
                .eq(ModelsEntity::getUserId, model.getUserId()).eq(ModelsEntity::getModelType, type.getCode()));
        if (count >= type.getMaxCount()) throw new IllegalArgumentException(type.getDescription() + "数量达到上限");
        long keyCount = userApiKeyMapper.selectCount(new LambdaQueryWrapper<UserApiKeyEntity>()
                .eq(UserApiKeyEntity::getUserId, model.getUserId())
                .eq(UserApiKeyEntity::getChannel, model.getModelChannelEnum().getCode()));
        if (keyCount == 0) throw new IllegalArgumentException("渠道密钥已变更，请重新配置");
        log.info("[模型管理] 保存用户模型, userId={}, modelName={}, modelType={}", 
                model.getUserId(), model.getModelName(), model.getModelType());
        modelsMapper.insert(model);
        clearUserCache(model.getUserId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteUserModel(Long modelId, Long userId) {
        lockUser(userId);
        log.info("[模型管理] 删除用户模型, modelId={}, userId={}", modelId, userId);
        LambdaQueryWrapper<ModelsEntity> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(ModelsEntity::getId, modelId)
                .eq(ModelsEntity::getUserId, userId);
        int deleted = modelsMapper.delete(queryWrapper);
        if (deleted == 0) {
            throw new IllegalArgumentException("模型不存在");
        }
        clearUserCache(userId);
    }

    /** 编辑时先验证当前渠道和角色，写入前锁用户并复核版本，拒绝过期的验证结果。 */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void updateUserModel(Long modelId, Long userId, String newModelName, ModelChannel modelChannel) {
        long version = configurationVersion(userId);
        var old = modelsMapper.selectOne(new LambdaQueryWrapper<ModelsEntity>()
                .eq(ModelsEntity::getUserId, userId).eq(ModelsEntity::getId, modelId));
        if (old == null) throw new IllegalArgumentException("模型不存在");
        ModelChannel channel = modelChannel == null ? old.getModelChannelEnum() : modelChannel;
        var checked = validateChange(userId, newModelName, ModelType.fromCode(old.getModelType()), channel);
        transactions.executeWithoutResult(tx -> {
            lockVersion(userId, version);
            int changed = modelsMapper.update(null, new LambdaUpdateWrapper<ModelsEntity>()
                    .eq(ModelsEntity::getId, modelId).eq(ModelsEntity::getUserId, userId)
                    .set(ModelsEntity::getModelName, checked.getModelName())
                    .set(ModelsEntity::getModelChannel, checked.getModelChannel())
                    .set(ModelsEntity::getMultiModel, checked.getMultiModel())
                    .set(ModelsEntity::getEnableThinking, checked.getEnableThinking()));
            if (changed != 1) throw conflict();
            clearUserCache(userId);
        });
    }

    /** 新增和编辑共用渠道、密钥、模型名及模型能力校验。 */
    private ModelsEntity validateChange(Long userId, String input, ModelType type, ModelChannel channel) {
        if (input == null || input.isBlank()) throw new IllegalArgumentException("模型名称不能为空");
        String name = org.springframework.web.util.HtmlUtils.htmlEscape(input.trim());
        if (name.length() > 100) throw new IllegalArgumentException("模型名称长度不能超过100个字符");
        var provider = modelProviderFactory.getProvider(channel);
        if (type == ModelType.VISION && !provider.supportsFeature("vision")) {
            throw new IllegalArgumentException("该渠道不支持视觉模型");
        }
        String key = getPlainApiKey(userId, channel);
        if (key == null || key.isBlank()) throw new IllegalArgumentException("请先配置 " + channel.getDescription() + " 渠道的 API Key");
        var result = validateModel(key, name, type.getCode(), channel);
        if (!result.isSuccess()) throw new IllegalArgumentException(result.error());
        var model = new ModelsEntity();
        model.setUserId(userId);
        model.setModelName(name);
        model.setModelType(type.getCode());
        model.setModelChannel(channel.getCode());
        model.setEnableThinking(result.enableThinking());
        model.setMultiModel(result.multiModel());
        return model;
    }

    /** 所有配置写入按用户串行，版本不同意味着远程校验期间发生了其他写入。 */
    private void lockVersion(Long userId, long expected) {
        lockUser(userId);
        if (configurationVersion(userId) != expected) throw conflict();
    }

    /** 避免在冲突提示中包含任何渠道密钥信息。 */
    private java.util.ConcurrentModificationException conflict() {
        return new java.util.ConcurrentModificationException("模型或密钥配置已变化，请刷新后重试");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setMainModel(Long modelId, Long userId) {
        log.info("[模型管理] 设置主模型, modelId={}, userId={}", modelId, userId);

        lockUser(userId);
        // 先校验目标模型存在且属于当前用户
        LambdaQueryWrapper<ModelsEntity> checkWrapper = new LambdaQueryWrapper<>();
        checkWrapper.eq(ModelsEntity::getId, modelId)
                .eq(ModelsEntity::getUserId, userId);
        ModelsEntity target = modelsMapper.selectOne(checkWrapper);
        if (target == null) {
            throw new IllegalArgumentException("模型不存在");
        }

        if (target.getModelType() == ModelType.MAIN.getCode()) return;
        if (target.getModelType() != ModelType.ASSISTANT.getCode()) {
            throw new IllegalArgumentException("只能将辅助模型切换为主模型");
        }
        // 仅降级原主模型，视觉模型不参与切换。
        LambdaUpdateWrapper<ModelsEntity> clearWrapper = new LambdaUpdateWrapper<>();
        clearWrapper.eq(ModelsEntity::getUserId, userId)
                .eq(ModelsEntity::getModelType, ModelType.MAIN.getCode())
                .set(ModelsEntity::getModelType, ModelType.ASSISTANT.getCode());
        modelsMapper.update(null, clearWrapper);

        // 再将指定模型设为主模型
        LambdaUpdateWrapper<ModelsEntity> setWrapper = new LambdaUpdateWrapper<>();
        setWrapper.eq(ModelsEntity::getId, modelId)
                .eq(ModelsEntity::getUserId, userId)
                .set(ModelsEntity::getModelType, ModelType.MAIN.getCode());
        modelsMapper.update(null, setWrapper);

        clearUserCache(userId);
        log.info("[模型管理] 主模型设置完成, modelId={}", modelId);
    }

    @Override
    public boolean canAddModel(Long userId) {
        List<ModelsEntity> models = getUserModels(userId);
        return models.size() < MAX_MODEL_COUNT;
    }

    @Override
    public boolean canAddModel(Long userId, ModelType modelType) {
        List<ModelsEntity> models = getUserModels(userId);
        long currentCount = models.stream()
                .filter(m -> m.getModelType().equals(modelType.getCode()))
                .count();
        return currentCount < modelType.getMaxCount();
    }

    @Override
    public boolean supportsMultiModel(Long userId) {
        return supportsMultiModel(settings(userId));
    }

    /** 状态页和实际解题共用同一套多模型可用性判断。 */
    private boolean supportsMultiModel(Settings snapshot) {
        ModelsEntity main = snapshot.first(ModelType.MAIN);
        if (main == null || textMode(main, getApiKeyStatus(snapshot)) != ApiKeyMode.PERSONAL) return false;
        var assistants = snapshot.assistants();
        return !assistants.isEmpty() && assistants.stream().allMatch(m ->
                modelProviderFactory.isChannelSupported(m.getModelChannelEnum().getCode())
                        && snapshot.keys().containsKey(m.getModelChannelEnum().getCode()));
    }

    @Override
    public ModelChannel getUserModelChannel(Long userId) {
        LambdaQueryWrapper<UserEntity> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(UserEntity::getId, userId)
                .select(UserEntity::getModelChannel);
        UserEntity user = userMapper.selectOne(queryWrapper);

        ModelChannel channel = user != null ? ModelChannel.fromCode(user.getModelChannel()) : ModelChannel.DASHSCOPE;

        return channel;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setUserModelChannel(Long userId, ModelChannel channel) {
        lockUser(userId);
        LambdaUpdateWrapper<UserEntity> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(UserEntity::getId, userId)
                .set(UserEntity::getModelChannel, channel.getCode());
        userMapper.update(null, updateWrapper);

        clearUserCache(userId);
        log.info("[API Key管理] 用户 {} 设置模型渠道为 {}", userId, channel.getCode());
    }

    @Override
    public ModelValidationResult validateModel(String apiKey, String modelName, int modelType) {
        return validateModel(apiKey, modelName, modelType, ModelChannel.DASHSCOPE);
    }

    /** 提交后再失效个人配置，避免事务未提交时并发查询将旧密钥重新填入缓存。 */
    private void clearUserCache(Long userId) {
        long previous = configurationVersion(userId);
        if (userMapper.advanceModelVersion(userId) != 1) throw conflict();
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** 仅在数据库变更已提交时清理缓存，回滚时保留原配置。 */
                @Override
                public void afterCommit() {
                    evictUserCache(userId, previous);
                }
            });
        } else {
            evictUserCache(userId, previous);
        }
    }

    /** 一次删除用户相关的渠道密文、模型列表及历史缓存键。 */
    private void evictUserCache(Long userId, long version) {
        String prefix = CACHE_PREFIX + userId;
        try {
            stringRedisTemplate.delete(List.of(settingsKey(userId, version),
                    prefix + API_KEYS_SUFFIX, prefix + HAS_API_KEY_SUFFIX, prefix + PLAIN_API_KEY_SUFFIX,
                    prefix + MAIN_MODEL_SUFFIX, prefix + ASSISTANT_MODELS_SUFFIX, prefix + VISION_MODEL_SUFFIX,
                    prefix + ALL_MODELS_SUFFIX, prefix + MODEL_CHANNEL_SUFFIX));
        } catch (RuntimeException ex) {
            log.warn("旧版本缓存清理失败，已通过配置版本隔离，userId={}", userId);
        }
        events.publishEvent(new pkqb.config.ModelConfigurationChanged(userId));
    }

    /** 用本地测试图校验目标渠道的图片输入能力，不记录密钥或响应原文。 */
    private ModelValidationResult validateVision(String apiKey, String modelName, ModelProvider provider) {
        if (!provider.supportsFeature("vision")) {
            return ModelValidationResult.fail("该渠道不支持视觉模型");
        }
        try {
            // 仅发送本地生成的纯色测试图，不使用用户上传的文档。
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(64, 64,
                    java.awt.image.BufferedImage.TYPE_INT_RGB), "png", bytes);
            ChatModel model = provider.createVisionChatModel(apiKey.trim(), modelName.trim());
            String answer = ChatClient.builder(model).build().prompt()
                    .user(u -> u.text("请用一个词描述图片的颜色")
                            .media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(bytes.toByteArray())))
                    .stream().content().filter(text -> !text.isBlank()).blockLast(Duration.ofSeconds(60));
            return answer == null ? ModelValidationResult.fail("视觉模型没有返回有效内容")
                    : ModelValidationResult.success(false, false);
        } catch (Exception e) {
            return ModelValidationResult.fail("视觉模型校验失败，请检查该渠道的密钥、模型名称和图片输入能力");
        }
    }

    /** 按目标渠道创建文本模型并用固定的非业务文本验证可用性。 */
    private ChatResponse doModelValidationCall(String apiKey, String modelName, Boolean enableThinking, boolean multiModel, ModelChannel channel) {
        ModelProvider provider = modelProviderFactory.getProvider(channel);
        ChatModel chatModel = provider.createChatModel(
                apiKey.trim(), modelName.trim(), 2048, enableThinking, multiModel);
        Prompt prompt = new Prompt("你好");
        return chatModel.stream(prompt).blockLast(Duration.ofSeconds(60));
    }

    /**
     * 验证模型（指定渠道）
     */
    @Override
    public ModelValidationResult validateModel(String apiKey, String modelName, int modelType, ModelChannel channel) {
        log.info("[模型验证] 开始验证模型: {}, modelType: {}, channel: {}", modelName, modelType, channel);

        if (apiKey == null || apiKey.trim().isEmpty()) {
            log.warn("[模型验证] API Key 为空");
            return ModelValidationResult.fail("API Key 不能为空");
        }

        if (modelName == null || modelName.trim().isEmpty()) {
            log.warn("[模型验证] 模型名称为空");
            return ModelValidationResult.fail("模型名称不能为空");
        }

        if (channel == null || !modelProviderFactory.isChannelSupported(channel.getCode())) {
            return ModelValidationResult.fail("当前服务未注册该模型渠道");
        }
        if (modelType == ModelType.VISION.getCode()) {
            return validateVision(apiKey, modelName, modelProviderFactory.getProvider(channel));
        }

        if (channel != ModelChannel.DASHSCOPE) {
            try {
                ChatResponse response = doModelValidationCall(apiKey, modelName, null, false, channel);
                if (response != null && response.getResult() != null) {
                    log.info("[模型验证] 模型 {} 验证成功 (channel: {})", modelName, channel);
                    return ModelValidationResult.success(false, false);
                }
                return ModelValidationResult.fail("请检查模型名称或API Key是否有误");
            } catch (Exception e) {
                log.warn("[模型验证] 渠道={}，异常类型={}", channel, e.getClass().getSimpleName());
                if (e.getMessage() != null) {
                    if (e.getMessage().contains("InvalidApiKey") || e.getMessage().contains("api key")) {
                        return ModelValidationResult.fail("API Key 无效，请检查");
                    }
                    if (e.getMessage().contains("ModelNotFound") || e.getMessage().contains("model not found")) {
                        return ModelValidationResult.fail("模型不存在，请检查模型名称");
                    }
                }
                return ModelValidationResult.fail("请检查模型名称或API Key是否有误");
            }
        }

        // DashScope 渠道使用原有探测逻辑
        Boolean enableThinking = null;
        boolean multiModel = false;
        String lastErrorMessage = null;

        while (true) {
            try {
                ChatResponse response = doModelValidationCall(apiKey, modelName, enableThinking, multiModel, channel);
                if (response != null && response.getResult() != null) {
                    log.info("[模型验证] 模型 {} 验证成功, multiModel={}, enableThinking={}",
                            modelName, multiModel, enableThinking);
                    return ModelValidationResult.success(multiModel, Boolean.TRUE.equals(enableThinking));
                }
                log.warn("[模型验证] 模型 {} 验证失败：响应为空", modelName);
                return ModelValidationResult.fail("请检查模型名称或API Key是否有误");
            } catch (Exception e) {
                lastErrorMessage = e.getMessage();
                log.warn("[模型验证] 模型 {} 验证尝试失败 (multiModel={}, enableThinking={}): {}",
                        modelName, multiModel, enableThinking, e.getClass().getSimpleName());

                boolean needThinking = lastErrorMessage != null && lastErrorMessage.contains("enable_thinking");
                boolean needMulti = lastErrorMessage != null && lastErrorMessage.contains("url error");
                if (!needThinking && !needMulti) {
                    break;
                }

                boolean changed = false;
                if (needThinking && enableThinking == null) {
                    enableThinking = Boolean.TRUE;
                    changed = true;
                }
                if (needMulti && !multiModel) {
                    multiModel = true;
                    changed = true;
                }
                if (!changed) {
                    break;
                }
            }
        }

        log.warn("[模型验证] 所有尝试均未通过，渠道={}", channel);

        if (lastErrorMessage != null) {
            if (lastErrorMessage.contains("InvalidApiKey") || lastErrorMessage.contains("api key")) {
                return ModelValidationResult.fail("API Key 无效，请检查");
            }
            if (lastErrorMessage.contains("ModelNotFound") || lastErrorMessage.contains("model not found")) {
                return ModelValidationResult.fail("模型不存在，请检查模型名称");
            }
        }

        return ModelValidationResult.fail("请检查模型名称或API Key是否有误");
    }
}
