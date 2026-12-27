-- PKQB 存量库 V3，适用 MySQL 8.0。先完成 V2 并备份，在选定的数据库中执行。
-- DDL 隐式提交。执行工具须遇错停止，不要使用 --force。已有同名列或索引时请核对其定义。
-- 先单独执行以下三项盘点查询。结果非空时依据编号核对归属及历史数据，处理完冲突再升级。
-- 只展示冲突主键和组内数目。脚本不改名、不合并用户、不删除历史文件。
SET NAMES utf8mb4;

SELECT GROUP_CONCAT(id ORDER BY id) AS active_username_ids, COUNT(*) AS duplicate_count
FROM `user` WHERE deleted=0 GROUP BY username HAVING COUNT(*)>1;

SELECT GROUP_CONCAT(id ORDER BY id) AS active_student_ids, COUNT(*) AS duplicate_count
FROM `user` WHERE deleted=0 GROUP BY student_no HAVING COUNT(*)>1;

SELECT GROUP_CONCAT(id ORDER BY id) AS exported_file_ids, COUNT(*) AS duplicate_count
FROM `file` WHERE rubric_id IS NOT NULL AND processing_status IN (0,1) GROUP BY rubric_id, user_id HAVING COUNT(*)>1;

-- 冲突时数据库阻止建立相应唯一索引，保留原数据，解决后可重新执行。
-- 对已注销用户生成 NULL。知识库原件 rubric_id 为空，允许同一用户持有多份。
SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND COLUMN_NAME = 'active_username'
), 'SELECT 1', 'ALTER TABLE `user` ADD COLUMN `active_username` VARCHAR(100) GENERATED ALWAYS AS (CASE WHEN deleted = 0 THEN username ELSE NULL END) COMMENT ''有效账号唯一用户名，已注销账号为空，可复用原用户名''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND COLUMN_NAME = 'active_student_no'
), 'SELECT 1', 'ALTER TABLE `user` ADD COLUMN `active_student_no` VARCHAR(100) GENERATED ALWAYS AS (CASE WHEN deleted = 0 THEN student_no ELSE NULL END) COMMENT ''有效账号唯一学号，已注销账号为空，可复用原学号''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND INDEX_NAME = 'uk_user_active_name'
), 'SELECT 1', 'ALTER TABLE `user` ADD UNIQUE KEY uk_user_active_name (active_username)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND INDEX_NAME = 'uk_user_active_student_no'
), 'SELECT 1', 'ALTER TABLE `user` ADD UNIQUE KEY uk_user_active_student_no (active_student_no)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

-- 等待清理的旧副本不再占用在线名额。清理任务仍持有原文件主键和独立对象路径。
SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'file' AND COLUMN_NAME = 'export_active'
), 'SELECT 1', 'ALTER TABLE `file` ADD COLUMN `export_active` TINYINT GENERATED ALWAYS AS (CASE WHEN rubric_id IS NOT NULL AND processing_status IN (0,1) THEN 1 ELSE NULL END) COMMENT ''在线导出占位，生成中或可用时为 1，原件及待清理记录为空''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'file' AND INDEX_NAME = 'uk_file_rubric_owner'
), 'SELECT 1', 'ALTER TABLE `file` ADD UNIQUE KEY uk_file_rubric_owner (rubric_id, user_id, export_active)');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND COLUMN_NAME = 'model_config_version'
), 'SELECT 1', 'ALTER TABLE `user` ADD COLUMN `model_config_version` BIGINT NOT NULL DEFAULT 0 COMMENT ''密钥和模型配置的单调递增版本，校验并发变更和缓存有效性''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user' AND COLUMN_NAME = 'auth_version'
), 'SELECT 1', 'ALTER TABLE `user` ADD COLUMN `auth_version` BIGINT NOT NULL DEFAULT 0 COMMENT ''登录凭证版本，修改或重置密码时递增，旧版本会话失效''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'file' AND COLUMN_NAME = 'source_version'
), 'SELECT 1', 'ALTER TABLE `file` ADD COLUMN `source_version` BIGINT COMMENT ''生成 HTML 时的试卷题目版本，历史导出和知识库原件为空''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_question' AND COLUMN_NAME = 'source_version'
), 'SELECT 1', 'ALTER TABLE `wrong_question` ADD COLUMN `source_version` BIGINT COMMENT ''最近一次有效错答的试卷题目版本，历史未知时为空''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_question' AND COLUMN_NAME = 'resource_snapshot_json'
), 'SELECT 1', 'ALTER TABLE `wrong_question` ADD COLUMN `resource_snapshot_json` MEDIUMTEXT COMMENT ''错答当时的题图和选项图片引用 JSON 数组，空数组表示无图，NULL 表示旧版本未留快照''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

SET @pkqb_ddl = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification' AND COLUMN_NAME = 'task_id'
), 'SELECT 1', 'ALTER TABLE `notification` ADD COLUMN `task_id` CHAR(36) COMMENT ''关联的上传或解析任务号，无关联时为空''');
PREPARE pkqb_change FROM @pkqb_ddl;
EXECUTE pkqb_change;
DEALLOCATE PREPARE pkqb_change;

-- 保留旧记录未知的试卷版本和旧题图快照为空。禁止用当前版本回填历史信息。
CREATE TABLE IF NOT EXISTS `wrong_attempt` (
  `user_id` BIGINT NOT NULL COMMENT '作答用户主键',
  `attempt_id` VARCHAR(64) NOT NULL COMMENT '同一次作答在网络重试时复用的请求标识',
  `request_digest` CHAR(64) NOT NULL COMMENT '试卷、题目、版本和作答内容的摘要，用于识别同标识不同内容',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '错答登记时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  PRIMARY KEY (user_id, attempt_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='个人作答去重回执，与错题计数同一事务写入';

CREATE TABLE IF NOT EXISTS `upload_admission` (
  `id` INT NOT NULL PRIMARY KEY COMMENT '固定值 1，登记上传任务时锁定该行'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='串行化短暂的上传容量检查和登记，锁内不进行网络调用';

INSERT INTO upload_admission (id) SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM upload_admission WHERE id=1);

CREATE TABLE IF NOT EXISTS `processing_task` (
  `task_id` CHAR(36) NOT NULL PRIMARY KEY COMMENT '服务端生成的任务号，UUID 格式',
  `user_id` BIGINT NOT NULL COMMENT '提交用户主键，仅本人可查',
  `kind` VARCHAR(16) NOT NULL COMMENT '业务类型，PAPER 解析试卷、KNOWLEDGE 录入知识库',
  `request_id` VARCHAR(64) NOT NULL COMMENT '提交请求标识，同一用户、业务类型内重试复用',
  `request_digest` CHAR(64) NOT NULL COMMENT '文件内容和提交参数摘要，防止相同请求号对应不同输入',
  `model_type` INT COMMENT '解析模型，1 文本、2 视觉，空值自动选择或不适用',
  `source_key` VARCHAR(255) COMMENT '私有原件暂存对象键，确认清理后置空',
  `file_name` VARCHAR(255) NOT NULL COMMENT '原始文件名，不用于构造本地路径',
  `media_type` VARCHAR(128) COMMENT '原件的 MIME 类型',
  `file_size` BIGINT NOT NULL COMMENT '原件大小，单位字节',
  `status` VARCHAR(16) NOT NULL COMMENT '状态，RECEIVING 接收、QUEUED 排队、RUNNING 执行、SUCCESS 完成、FAILED 失败',
  `message` VARCHAR(512) NOT NULL COMMENT '面向用户的进度说明或失败提示',
  `result_json` LONGTEXT COMMENT '试卷解析草稿，JSON 题目数组，终态保留两小时',
  `attempt` INT NOT NULL DEFAULT 0 COMMENT '领取次数，同时作为防止旧执行者发布的执行编号',
  `external_started` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否已进入模型或索引调用，0 未开始、1 已开始，结果不明时不自动重放',
  `lease_until` DATETIME COMMENT '本次领取租约的到期时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `next_run_time` DATETIME COMMENT '排队任务最早领取时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `expire_time` DATETIME COMMENT '终态结果保留截止时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '任务登记时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '进度或租约最后更新时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_task_request (user_id, kind, request_id),
  KEY idx_task_queue (status, next_run_time, create_time),
  KEY idx_task_lease (status, lease_until),
  KEY idx_task_recent (user_id, kind, create_time),
  KEY idx_task_expiry (expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库上传和试卷解析的持久任务、租约及限时结果';

-- 核对容量锁初始行及新增的唯一约束。
SELECT id AS admission_id FROM upload_admission WHERE id=1;
SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, SEQ_IN_INDEX, COLUMN_NAME
FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
AND INDEX_NAME IN ('uk_user_active_name','uk_user_active_student_no','uk_file_rubric_owner','uk_task_request')
ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX;
