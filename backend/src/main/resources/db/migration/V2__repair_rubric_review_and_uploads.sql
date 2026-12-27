-- MySQL 8.0 存量升级。选定目标库并完成备份后执行，DDL 会隐式提交。
-- 此脚本兼容已执行和未执行 V1 的旧库，按 information_schema 检查缺失列。
-- 不修改 V1 文件，保留已登记版本的校验值。新环境直接使用 db/schema.sql。
-- 旧表 user.api_key 必须与应用使用相同的加密密文格式和密钥，禁止把明文直接当作密文导入。
SET NAMES utf8mb4;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'models' AND COLUMN_NAME = 'model_channel'
), 'SELECT 1', 'ALTER TABLE `models` ADD COLUMN `model_channel` VARCHAR(32) NOT NULL DEFAULT ''dashscope'' COMMENT ''渠道编码，dashscope 百炼、openai 兼容接口、deepseek DeepSeek、zhipu 智谱、kimi 月之暗面、wenxin 文心、hunyuan 混元''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'models' AND COLUMN_NAME = 'multi_model'
), 'SELECT 1', 'ALTER TABLE `models` ADD COLUMN `multi_model` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否使用多模态端点，0 否，1 是''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'models' AND COLUMN_NAME = 'enable_thinking'
), 'SELECT 1', 'ALTER TABLE `models` ADD COLUMN `enable_thinking` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否显式开启思考模式，0 否，1 是''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND COLUMN_NAME = 'model_channel'
), 'SELECT 1', 'ALTER TABLE `user` ADD COLUMN `model_channel` VARCHAR(32) NOT NULL DEFAULT ''dashscope'' COMMENT ''渠道编码，dashscope 百炼、openai 兼容接口、deepseek DeepSeek、zhipu 智谱、kimi 月之暗面、wenxin 文心、hunyuan 混元''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'rubric' AND COLUMN_NAME = 'class_id'
), 'SELECT 1', 'ALTER TABLE `rubric` ADD COLUMN `class_id` INT COMMENT ''稳定的班级主键，无法唯一匹配的旧记录留空''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'rubric' AND COLUMN_NAME = 'question_version'
), 'SELECT 1', 'ALTER TABLE `rubric` ADD COLUMN `question_version` BIGINT NOT NULL DEFAULT 0 COMMENT ''题目版本，每次保存或追加后递增''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_question' AND COLUMN_NAME = 'consecutive_correct'
), 'SELECT 1', 'ALTER TABLE `wrong_question` ADD COLUMN `consecutive_correct` INT NOT NULL DEFAULT 0 COMMENT ''自最近一次答错以来连续答对次数''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'file' AND COLUMN_NAME = 'processing_status'
), 'SELECT 1', 'ALTER TABLE `file` ADD COLUMN `processing_status` TINYINT NOT NULL DEFAULT 1 COMMENT ''处理阶段，0 上传或索引中，1 可用，2 等待清理''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

CREATE TABLE IF NOT EXISTS `user_api_key` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户主键',
  `channel` VARCHAR(32) NOT NULL COMMENT '渠道编码，dashscope 百炼、openai 兼容接口、deepseek DeepSeek、zhipu 智谱、kimi 月之暗面、wenxin 文心、hunyuan 混元',
  `api_key` TEXT NOT NULL COMMENT '应用加密后的密钥密文，严禁存储明文',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_user_channel (user_id, channel)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户按模型渠道独立保存的个人密钥密文';

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'rubric' AND INDEX_NAME = 'idx_rubric_class'
), 'SELECT 1', 'ALTER TABLE `rubric` ADD KEY idx_rubric_class (class_id, is_private, deleted, create_time)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'question' AND INDEX_NAME = 'idx_question_order'
), 'SELECT 1', 'ALTER TABLE `question` ADD KEY idx_question_order (rubric_id, deleted, order_index)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'file' AND INDEX_NAME = 'idx_file_cleanup'
), 'SELECT 1', 'ALTER TABLE `file` ADD KEY idx_file_cleanup (processing_status, update_time)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_question' AND INDEX_NAME = 'idx_wrong_page'
), 'SELECT 1', 'ALTER TABLE `wrong_question` ADD KEY idx_wrong_page (user_id, create_time, id)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'file' AND INDEX_NAME = 'idx_file_owner'
), 'SELECT 1', 'ALTER TABLE `file` ADD KEY idx_file_owner (user_id, processing_status, create_time)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'models' AND INDEX_NAME = 'idx_models_user_channel'
), 'SELECT 1', 'ALTER TABLE `models` ADD KEY idx_models_user_channel (user_id, model_channel)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

-- V1 的渠道字段允许 NULL。按原默认值规整空渠道，保证删除密钥后重跑不会重新导入。
UPDATE `user` SET model_channel = 'dashscope' WHERE model_channel IS NULL OR TRIM(model_channel) = '';
UPDATE models SET model_channel = 'dashscope' WHERE model_channel IS NULL OR TRIM(model_channel) = '';

-- 单渠道密文只填入缺失的渠道，不覆盖用户在新界面录入的密钥。
INSERT INTO user_api_key (user_id, channel, api_key)
SELECT u.id, COALESCE(NULLIF(LOWER(TRIM(u.model_channel)), ''), 'dashscope'), u.api_key
FROM `user` u
LEFT JOIN user_api_key k ON k.user_id = u.id
    AND k.channel = COALESCE(NULLIF(LOWER(TRIM(u.model_channel)), ''), 'dashscope')
WHERE u.deleted = 0 AND u.api_key IS NOT NULL AND TRIM(u.api_key) <> ''
  AND k.id IS NULL;

-- 仅回填能唯一确认归属的班级，避免将历史试卷错发到创建者后来转入的班级。
UPDATE rubric r
SET class_id = (
    SELECT MIN(c.id) FROM `class` c WHERE c.class_name = r.class_name HAVING COUNT(*) = 1
)
WHERE r.class_id IS NULL;

-- 旧记录无法从累计次数反推出连续答对次数，保留累计数和已掌握状态，从下次作答重新累计。
-- 修正旧算法给未完全掌握题目排出的超长等待，不延后原本更早的复习日期。
UPDATE wrong_question
SET interval_days = LEAST(interval_days, 30),
    next_review_date = LEAST(next_review_date, CURRENT_DATE + INTERVAL '30' DAY)
WHERE mastery_level < 3 AND interval_days > 30;

-- 以下为核对结果。历史公开分享可能是主动操作，仅返回记录主键供核对，不修改可见性。
SELECT r.id AS rubric_id, r.create_id, r.class_name
FROM rubric r WHERE r.deleted = 0 AND r.class_id IS NULL;

SELECT f.id AS file_id, f.user_id, f.rubric_id, f.create_time
FROM `file` f JOIN rubric r ON r.id = f.rubric_id
WHERE r.is_private = 1 AND f.is_private = 0;

SELECT user_id, channel, COUNT(*) AS duplicate_count
FROM user_api_key GROUP BY user_id, channel HAVING COUNT(*) > 1;

SELECT user_id, model_type, COUNT(*) AS role_count FROM models
GROUP BY user_id, model_type
HAVING COUNT(*) > CASE WHEN model_type = 1 THEN 2 ELSE 1 END;

SELECT user_id, model_channel FROM models
WHERE model_channel NOT IN ('dashscope', 'openai', 'deepseek')
   OR (model_type = 2 AND model_channel = 'deepseek');
