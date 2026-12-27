-- PKQB 新环境完整建表脚本，已包含 V1 至 V4 的全部字段和索引。仅用于新建库，存量库请走增量迁移。
-- 先选择目标数据库。应用和数据库会话统一使用 Asia/Shanghai。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `class` (
  `id` INT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `class_name` VARCHAR(100) NOT NULL COMMENT '班级名称',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_class_name (class_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='班级名册，以班级主键关联账号和公开试卷';

CREATE TABLE IF NOT EXISTS `user` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `username` VARCHAR(100) NOT NULL COMMENT '用户名及显示昵称',
  `password_hash` VARCHAR(512) NOT NULL COMMENT '登录密码哈希值',
  `auth_version` BIGINT NOT NULL DEFAULT 0 COMMENT '登录凭证版本，修改或重置密码时递增，旧版本会话失效',
  `student_no` VARCHAR(100) NOT NULL COMMENT '用户学号或管理账号编号',
  `class_id` INT COMMENT '所属班级主键，未入班时为空',
  `api_key` TEXT COMMENT '旧版个人密钥密文，仅迁移兼容，不存明文',
  `model_channel` VARCHAR(32) NOT NULL DEFAULT 'dashscope' COMMENT '渠道编码，dashscope 百炼、openai 兼容接口、deepseek DeepSeek、zhipu 智谱、kimi 月之暗面、wenxin 文心、hunyuan 混元',
  `model_config_version` BIGINT NOT NULL DEFAULT 0 COMMENT '密钥和模型配置的单调递增版本，校验并发变更和缓存有效性',
  `avatar_url` VARCHAR(2048) COMMENT '用户头像地址',
  `role` TINYINT NOT NULL DEFAULT 0 COMMENT '账号角色，0 普通用户，1 管理员',
  `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '删除标记，0 有效，1 已删除',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `active_username` VARCHAR(100) GENERATED ALWAYS AS (CASE WHEN deleted = 0 THEN username ELSE NULL END) COMMENT '有效账号唯一用户名，已注销账号为空，可复用原用户名',
  `active_student_no` VARCHAR(100) GENERATED ALWAYS AS (CASE WHEN deleted = 0 THEN student_no ELSE NULL END) COMMENT '有效账号唯一学号，已注销账号为空，可复用原学号',
  UNIQUE KEY uk_user_active_name (active_username),
  UNIQUE KEY uk_user_active_student_no (active_student_no),
  KEY idx_user_username (username, deleted),
  KEY idx_user_student_no (student_no, deleted),
  KEY idx_user_class (class_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生与管理端登录账号';

CREATE TABLE IF NOT EXISTS `user_api_key` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户主键',
  `channel` VARCHAR(32) NOT NULL COMMENT '渠道编码，dashscope 百炼、openai 兼容接口、deepseek DeepSeek、zhipu 智谱、kimi 月之暗面、wenxin 文心、hunyuan 混元',
  `api_key` TEXT NOT NULL COMMENT '应用加密后的密钥密文，严禁存储明文',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_user_channel (user_id, channel)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户按模型渠道独立保存的个人密钥密文';

CREATE TABLE IF NOT EXISTS `models` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户主键',
  `model_name` VARCHAR(255) NOT NULL COMMENT '渠道端的模型标识',
  `model_type` TINYINT NOT NULL COMMENT '模型角色，0 主模型，1 辅助模型，2 视觉模型',
  `model_channel` VARCHAR(32) NOT NULL DEFAULT 'dashscope' COMMENT '渠道编码，dashscope 百炼、openai 兼容接口、deepseek DeepSeek、zhipu 智谱、kimi 月之暗面、wenxin 文心、hunyuan 混元',
  `multi_model` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否使用多模态端点，0 否，1 是',
  `enable_thinking` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否显式开启思考模式，0 否，1 是',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_models_user_type (user_id, model_type),
  KEY idx_models_user_channel (user_id, model_channel)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户的主模型、辅助模型和视觉模型配置';

CREATE TABLE IF NOT EXISTS `rubric` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `title` VARCHAR(1000) NOT NULL COMMENT '试卷显示标题，兼容历史 HTML 转义文本',
  `class_name` VARCHAR(500) NOT NULL COMMENT '兼容历史接口的班级名称',
  `class_id` INT COMMENT '稳定的班级主键，无法唯一匹配的旧记录留空',
  `create_id` BIGINT NOT NULL COMMENT '创建者用户主键',
  `create_student_no` VARCHAR(100) COMMENT '创建时的学号',
  `is_private` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '可见性，0 同班共享，1 仅本人可见',
  `question_count` INT NOT NULL DEFAULT 0 COMMENT '有效题目总数',
  `question_version` BIGINT NOT NULL DEFAULT 0 COMMENT '题目版本，每次保存或追加后递增',
  `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '删除标记，0 有效，1 已删除',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_rubric_owner (create_id, deleted, create_time),
  KEY idx_rubric_class (class_id, is_private, deleted, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='试卷基本信息、班级可见性和题目版本';

CREATE TABLE IF NOT EXISTS `question` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `rubric_id` BIGINT NOT NULL COMMENT '所属试卷主键',
  `order_index` INT NOT NULL COMMENT '卷内题目顺序，从 1 开始',
  `question_text` MEDIUMTEXT COMMENT '题干原文，保留数学表达式',
  `question_type` VARCHAR(40) NOT NULL COMMENT '题型编码，见 RubricQuestionTypeEnum，单选、多选、判断、简答、填空、计算',
  `options_json` MEDIUMTEXT COMMENT '按序排列的选项文本 JSON 数组',
  `answer` MEDIUMTEXT COMMENT '标准答案，未提供时为空',
  `explanation` MEDIUMTEXT COMMENT '题目解析，保留公式',
  `calculation_steps_json` MEDIUMTEXT COMMENT '计算步骤 JSON 字符串数组',
  `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '删除标记，0 有效，1 已删除',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_question_order (rubric_id, deleted, order_index)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='试卷题目及答案，保留主键供错题本引用';

CREATE TABLE IF NOT EXISTS `question_resource` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `question_id` BIGINT NOT NULL COMMENT '关联题目主键',
  `type` VARCHAR(32) NOT NULL COMMENT '图片类型，question_image 题干、option_image 选项、answer_image 答案、explanation_image 解析',
  `label` VARCHAR(255) COMMENT '资源标签，如选项字母 A',
  `url` TEXT NOT NULL COMMENT '图片存储地址',
  `mime_type` VARCHAR(128) COMMENT '图片媒体类型，如 image/png',
  `sort_order` INT NOT NULL DEFAULT 0 COMMENT '资源顺序，从 0 开始',
  `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '删除标记，0 有效，1 已删除',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_resource_question (question_id, deleted, sort_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='题干、选项、答案和解析的图片资源';

CREATE TABLE IF NOT EXISTS `file` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户主键',
  `rubric_id` BIGINT COMMENT '导出的试卷主键，知识库原件为空',
  `file_name` VARCHAR(1024) NOT NULL COMMENT '保留原扩展名的文件显示名称',
  `minio_key` VARCHAR(1024) NOT NULL COMMENT '对象存储键，兼容历史列名',
  `is_private` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '可见性，0 同班共享，1 仅本人可见',
  `source_version` BIGINT COMMENT '生成 HTML 时的试卷题目版本，历史导出和知识库原件为空',
  `processing_status` TINYINT NOT NULL DEFAULT 1 COMMENT '处理阶段，0 上传或索引中，1 可用，2 等待清理',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `export_active` TINYINT GENERATED ALWAYS AS (CASE WHEN rubric_id IS NOT NULL AND processing_status IN (0,1) THEN 1 ELSE NULL END) COMMENT '在线导出占位，生成中或可用时为 1，原件及待清理记录为空',
  KEY idx_file_owner (user_id, processing_status, create_time),
  KEY idx_file_cleanup (processing_status, update_time),
  UNIQUE KEY uk_file_rubric_owner (rubric_id, user_id, export_active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库原件与交互试卷导出记录';

CREATE TABLE IF NOT EXISTS `wrong_question` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户主键',
  `question_id` BIGINT NOT NULL COMMENT '原题目主键',
  `rubric_id` BIGINT NOT NULL COMMENT '所属试卷主键',
  `question_text` MEDIUMTEXT COMMENT '题干原文，保留数学表达式',
  `question_type` VARCHAR(40) NOT NULL COMMENT '题型编码，见 RubricQuestionTypeEnum，单选、多选、判断、简答、填空、计算',
  `options_json` MEDIUMTEXT COMMENT '按序排列的选项文本 JSON 数组',
  `answer` MEDIUMTEXT COMMENT '标准答案，未提供时为空',
  `explanation` MEDIUMTEXT COMMENT '题目解析，保留公式',
  `calculation_steps_json` MEDIUMTEXT COMMENT '计算步骤 JSON 字符串数组',
  `source_version` BIGINT COMMENT '最近一次有效错答的试卷题目版本，历史未知时为空',
  `resource_snapshot_json` MEDIUMTEXT COMMENT '错答当时的题图和选项图片引用 JSON 数组，空数组表示无图，NULL 表示旧版本未留快照',
  `user_answer` TEXT COMMENT '最近一次错误作答，允许数学不等式',
  `wrong_count` INT NOT NULL DEFAULT 1 COMMENT '累计答错次数',
  `correct_count` INT NOT NULL DEFAULT 0 COMMENT '累计复习答对次数',
  `consecutive_correct` INT NOT NULL DEFAULT 0 COMMENT '自最近一次答错以来连续答对次数',
  `ease_factor` DOUBLE NOT NULL DEFAULT 2.5 COMMENT '间隔复习易度因子，下限 1.3',
  `interval_days` INT NOT NULL DEFAULT 1 COMMENT '下一次复习间隔，单位天',
  `next_review_date` DATE NOT NULL COMMENT '下次复习日期，Asia/Shanghai，格式 yyyy-MM-dd',
  `last_review_time` DATETIME COMMENT '上次复习时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `mastery_level` TINYINT NOT NULL DEFAULT 0 COMMENT '掌握等级，0 未掌握，1 初步掌握，2 基本掌握，3 完全掌握',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_wrong_user_question (user_id, question_id),
  KEY idx_wrong_page (user_id, create_time, id),
  KEY idx_wrong_due (user_id, next_review_date, mastery_level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='个人错题快照、答题次数和间隔复习计划';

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

CREATE TABLE IF NOT EXISTS `notification` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户主键',
  `type` VARCHAR(64) NOT NULL COMMENT '类型，RUBRIC_PARSE_COMPLETE 解析完成，RUBRIC_PARSE_FAILED 解析失败，HTML_GENERATE_COMPLETE 导出完成，KNOWLEDGE_UPLOAD_COMPLETE 录入成功，KNOWLEDGE_UPLOAD_FAILED 录入失败',
  `title` VARCHAR(255) NOT NULL COMMENT '通知标题',
  `task_id` CHAR(36) COMMENT '关联的上传或解析任务号，无关联时为空',
  `message` TEXT COMMENT '通知正文',
  `is_read` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '阅读状态，0 未读，1 已读',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_notification_user (user_id, is_read, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户异步任务通知及阅读状态';

CREATE TABLE IF NOT EXISTS `audit_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '记录主键',
  `user_id` BIGINT COMMENT '操作者主键，匿名操作可为空',
  `username` VARCHAR(100) COMMENT '操作时的用户名',
  `action` VARCHAR(128) COMMENT '业务操作名称，对应 AuditLog 注解定义',
  `resource` VARCHAR(128) COMMENT '操作对象类别，对应 AuditLog 注解定义',
  `resource_id` VARCHAR(255) COMMENT '操作对象业务编号',
  `detail` TEXT COMMENT '操作详情',
  `ip_address` VARCHAR(64) COMMENT '来源 IP 地址',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_audit_user (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='记录用户及管理端业务操作的审计日志';

CREATE TABLE IF NOT EXISTS `class_application` (
  `id` VARCHAR(36) NOT NULL PRIMARY KEY COMMENT '入班申请的唯一编号',
  `user_id` BIGINT NOT NULL COMMENT '申请人的账号主键',
  `class_id` INT NOT NULL COMMENT '希望加入的班级主键',
  `state` VARCHAR(16) NOT NULL COMMENT '申请状态，PENDING 待审、APPROVED 已通过、REJECTED 已拒绝、CANCELLED 已撤销',
  `pending_user` BIGINT GENERATED ALWAYS AS (CASE WHEN state='PENDING' THEN user_id ELSE NULL END) COMMENT '仅待审时占用申请名额，同一账号同时最多申请一个班级',
  `decided_by` BIGINT COMMENT '做出处理的管理员或撤销申请的本人主键',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '申请时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  `decided_at` DATETIME COMMENT '处理时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_application_pending (pending_user),
  KEY idx_application_state_time (state, created_at),
  KEY idx_application_user (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='个人账号申请加入班级的审核记录，审核通过前不授予共享访问权';

CREATE TABLE IF NOT EXISTS `class_teacher` (
  `user_id` BIGINT NOT NULL PRIMARY KEY COMMENT '教师的账号主键，仅在仍属于指定班级时有效',
  `class_id` INT NOT NULL COMMENT '被授权教学的班级主键',
  `granted_by` BIGINT NOT NULL COMMENT '授予教学权限的管理员主键',
  `granted_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '授权时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_teacher_class (class_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='班级范围内的教师授权，独立于原有普通用户和管理员角色';

CREATE TABLE IF NOT EXISTS `question_revision` (
  `id` VARCHAR(36) NOT NULL PRIMARY KEY COMMENT '不可变题目版本编号，组卷与历史练习引用此标识',
  `question_id` BIGINT NOT NULL COMMENT '原始题目稳定主键，同一题可以有多个历史版本',
  `rubric_id` BIGINT NOT NULL COMMENT '首次保存此版的来源试卷主键',
  `source_version` BIGINT NOT NULL COMMENT '首次冻结该版本时原试卷的题目版本号',
  `content_json` MEDIUMTEXT NOT NULL COMMENT '不可变的题干、题型、原答案、选项、解析、步骤及题图原文',
  `content_hash` CHAR(64) NOT NULL COMMENT '同一来源题目内去重的内容摘要，不跨题干合并',
  `topic` VARCHAR(120) NOT NULL COMMENT '教师或作者指定的知识点，未标注时使用试卷标题',
  `topic_tagged` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '知识点是否由作者明确标注，1 是、0 仅为试卷标题，不用于复测匹配',
  `stem_key` CHAR(64) NOT NULL COMMENT '标准化题干摘要，仅用于排除见过的复测题，不合并题目版本',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '冻结时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_revision_source (question_id, content_hash),
  KEY idx_revision_stem (stem_key),
  KEY idx_revision_rubric (rubric_id, source_version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='题库独立版本，已开始的练习和已布置的作业引用同一份不可变内容';

CREATE TABLE IF NOT EXISTS `paper_revision_item` (
  `rubric_id` BIGINT NOT NULL COMMENT '试卷主键，包含个人组卷副本',
  `paper_version` BIGINT NOT NULL COMMENT '定位题序及题目版本的试卷版本号',
  `position_no` INT NOT NULL COMMENT '卷内题序，从一开始',
  `question_id` BIGINT NOT NULL COMMENT '本卷题目主键，用于归属和错题去重',
  `revision_id` VARCHAR(36) NOT NULL COMMENT '引用的不可变题目版本编号',
  PRIMARY KEY (rubric_id, paper_version, position_no),
  UNIQUE KEY uk_paper_revision_item (rubric_id, paper_version, question_id),
  KEY idx_item_revision (revision_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按卷版本保存稳定题序，支持跨卷引用题目版本';

CREATE TABLE IF NOT EXISTS `question_topic` (
  `question_id` BIGINT NOT NULL PRIMARY KEY COMMENT '原题主键',
  `topic` VARCHAR(120) NOT NULL COMMENT '作者指定的知识点名称，变更后新版本生效'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按题标注学习知识点，供同类题检索及个性化组卷';

CREATE TABLE IF NOT EXISTS `practice_session` (
  `id` VARCHAR(36) NOT NULL PRIMARY KEY COMMENT '单次练习编号',
  `user_id` BIGINT NOT NULL COMMENT '作答账号主键',
  `rubric_id` BIGINT NOT NULL COMMENT '来源试卷主键',
  `paper_version` BIGINT NOT NULL COMMENT '本次练习固定的试卷版本',
  `title` VARCHAR(1000) NOT NULL COMMENT '练习开始时的试卷标题',
  `assignment_id` VARCHAR(36) NOT NULL DEFAULT '' COMMENT '班级作业编号，空字符串表示个人练习',
  `total` INT NOT NULL COMMENT '练习包含的题目总数',
  `position_no` INT NOT NULL COMMENT '当前题序，从一开始',
  `revision` BIGINT NOT NULL DEFAULT 0 COMMENT '进度乐观锁版本，每次成功更新递增',
  `state` VARCHAR(16) NOT NULL COMMENT 'ACTIVE 进行中、FINISHED 已完成、ARCHIVED 主动结束并保留历史',
  `active_slot` INT GENERATED ALWAYS AS (CASE WHEN state='ACTIVE' THEN 1 ELSE NULL END) COMMENT '同一账号在同卷同作业范围内仅有一次进行中的练习',
  `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '开始时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss.SSSSSS',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最后同步时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  UNIQUE KEY uk_practice_active (user_id, rubric_id, assignment_id, active_slot),
  KEY idx_practice_history (user_id, state, updated_at),
  KEY idx_practice_first (user_id, assignment_id, created_at, id),
  KEY idx_practice_started (created_at),
  KEY idx_practice_assignment (assignment_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨设备可恢复的个人练习或班级作业会话';

CREATE TABLE IF NOT EXISTS `practice_draft` (
  `session_id` VARCHAR(36) NOT NULL COMMENT '练习会话编号',
  `position_no` INT NOT NULL COMMENT '卷内题号，从一开始',
  `answer_text` TEXT NOT NULL COMMENT '尚未正式提交的输入，允许为空字符串',
  `hint_level` INT NOT NULL DEFAULT 0 COMMENT '本题看过的最大提示等级，0 未看、1 思路、2 关键步骤、3 已看答案',
  PRIMARY KEY (session_id, position_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='逐题保存未交草稿和已使用的提示，避免刷新后丢失或降低提示级别';

CREATE TABLE IF NOT EXISTS `practice_attempt` (
  `session_id` VARCHAR(36) NOT NULL COMMENT '练习会话编号',
  `position_no` INT NOT NULL COMMENT '本轮提交题序，从一开始，单轮不可重复计分',
  `attempt_id` VARCHAR(64) NOT NULL COMMENT '客户端同一提交的幂等标识，断网重试复用',
  `answer_text` TEXT NOT NULL COMMENT '学生首次正式提交的原文',
  `verdict` VARCHAR(16) NOT NULL COMMENT '自动判分，CORRECT 正确、INCORRECT 错误、PENDING 待核对',
  `hint_level` INT NOT NULL COMMENT '正式作答前看过的最高提示级别，0 无提示、1 思路、2 步骤、3 已看答案',
  `self_correct` TINYINT(1) COMMENT '待核对题的个人自评，1 已会、0 仍需复习、空 未自评',
  `feedback_json` TEXT NOT NULL COMMENT '判分理由及各空反馈的结构化快照',
  `submitted_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '正式提交时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss.SSSSSS',
  PRIMARY KEY (session_id, position_no),
  KEY idx_practice_submitted (submitted_at),
  UNIQUE KEY uk_practice_receipt (session_id, attempt_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按练习和题序去重的完整答题事实，独立作答、提示、自评分别记录';

CREATE TABLE IF NOT EXISTS `review_note` (
  `wrong_id` BIGINT NOT NULL PRIMARY KEY COMMENT '本人错题卡主键',
  `reason` VARCHAR(24) NOT NULL COMMENT '错因，UNSET 未标注、CONCEPT 概念、CONDITION 审题、CALCULATION 计算、QUESTION 题目有疑问、OTHER 其他',
  `note` VARCHAR(500) NOT NULL COMMENT '学生个人补充或复盘备注，允许空字符串',
  `paused` TINYINT(1) NOT NULL COMMENT '1 暂停自动复习、0 正常复习'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='错题归因和复习开关，班级教师不可读取个人备注';

CREATE TABLE IF NOT EXISTS `review_history` (
  `wrong_id` BIGINT NOT NULL COMMENT '本人错题卡主键',
  `due_date` DATE NOT NULL COMMENT '本次复习原计划日期，Asia/Shanghai，格式 yyyy-MM-dd',
  `answer_text` TEXT NOT NULL COMMENT '本次复习的作答原文',
  `verdict` VARCHAR(16) NOT NULL COMMENT '自动判分，CORRECT 正确、INCORRECT 错误、PENDING 待核对',
  `correct` TINYINT(1) NOT NULL COMMENT '本次复习最终结果，1 正确、0 错误，待核对时取个人自评',
  `reviewed_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '确认复习时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  PRIMARY KEY (wrong_id, due_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='个人复习记录，每张卡同一计划日期只接受一次提交';

CREATE TABLE IF NOT EXISTS `class_assignment` (
  `id` VARCHAR(36) NOT NULL PRIMARY KEY COMMENT '一次布置的作业编号',
  `teacher_id` BIGINT NOT NULL COMMENT '发布时本班教师的账号主键',
  `class_id` INT NOT NULL COMMENT '发布时固定的目标班级主键',
  `rubric_id` BIGINT NOT NULL COMMENT '本班可读的共享试卷主键',
  `paper_version` BIGINT NOT NULL COMMENT '布置时固定的试卷版本号',
  `title` VARCHAR(200) NOT NULL COMMENT '作业标题',
  `total` INT NOT NULL COMMENT '作业的题目总数',
  `due_date` DATE NOT NULL COMMENT '截止日期，Asia/Shanghai 当天结束，格式 yyyy-MM-dd',
  `withdrawn` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '0 正常、1 已由教师撤回',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '布置时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_class_assignment (class_id,withdrawn,due_date),
  KEY idx_teacher_assignment (teacher_id,class_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='固定共享卷版本的班级作业，教师只能管理自己发布的本班作业';

CREATE TABLE IF NOT EXISTS `assignment_member` (
  `assignment_id` VARCHAR(36) NOT NULL COMMENT '班级作业编号',
  `user_id` BIGINT NOT NULL COMMENT '发布时属于本班的学生，读取时仍需核实当前班级',
  PRIMARY KEY (assignment_id,user_id),
  KEY idx_assignment_student (user_id,assignment_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='发布时的班级作业名单，转班后失去访问权，新同学不会自动继承旧作业';

CREATE TABLE IF NOT EXISTS `paper_draft` (
  `id` VARCHAR(36) NOT NULL PRIMARY KEY COMMENT '本人主动保存的试卷草稿编号',
  `owner_id` BIGINT NOT NULL COMMENT '草稿所有者账号主键，仅本人可访问',
  `title` VARCHAR(200) NOT NULL COMMENT '草稿标题',
  `source_name` VARCHAR(255) COMMENT '上传时的来源文件名，可为空',
  `source_key` VARCHAR(500) COMMENT '本人明确同意留存的私有校对原件对象键，未留存时为空',
  `source_ready` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '私有原件状态，0 未上传、上传中或已撤回，1 可读取',
  `source_expires_at` DATETIME COMMENT '原件到期时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss，未留存时为空',
  `content_json` MEDIUMTEXT NOT NULL COMMENT '校对前原文、当前题目、已持久化图片和确认状态的结构化数据',
  `revision` BIGINT NOT NULL DEFAULT 0 COMMENT '草稿编辑版本号，更新时递增',
  `deleted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '0 可用、1 已撤回等待私有原件清理',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最后保存时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  KEY idx_draft_expiry (source_expires_at),
  KEY idx_draft_owner (owner_id,deleted,updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='独立于临时解析任务保留的个人试卷校对草稿';

CREATE TABLE IF NOT EXISTS `personal_bank` (
  `user_id` BIGINT NOT NULL COMMENT '个人题库所有者主键',
  `revision_id` VARCHAR(36) NOT NULL COMMENT '收藏的本人试题版本编号，不随原卷编辑变化',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss',
  PRIMARY KEY (user_id,revision_id),
  KEY idx_personal_bank (user_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='从本人试卷保存的独立题目，供个人复用与组卷';

CREATE TABLE IF NOT EXISTS `question_origin` (
  `question_id` BIGINT NOT NULL PRIMARY KEY COMMENT '原卷题目主键，保留导入时的校对记录',
  `origin_json` MEDIUMTEXT NOT NULL COMMENT 'QuestionOrigin 结构，记录页码、千分位题目区域、原文候选、AI 建议及发布时的确认状态'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='导入试题的校对来源，私有原件不随试题保存或共享';

CREATE TABLE IF NOT EXISTS `topic_retest` (
  `id` VARCHAR(36) NOT NULL PRIMARY KEY COMMENT '首错知识点复测编号，不对外暴露错题或其他用户信息',
  `user_id` BIGINT NOT NULL COMMENT '本人账号主键，同一账号的同一知识点只形成一个观察样本',
  `topic` VARCHAR(120) NOT NULL COMMENT '首次确认答错时冻结的明确知识点，试卷标题回退值不入样本',
  `wrong_id` BIGINT NOT NULL COMMENT '触发复测的本人错题卡编号，删除或暂停后不再推荐',
  `first_session` VARCHAR(36) NOT NULL COMMENT '首次自动判错的练习编号，可追溯版本',
  `first_position` INT NOT NULL COMMENT '首次自动判错的卷内题号，从一开始',
  `first_error_at` DATETIME(6) NOT NULL COMMENT '首次自动判错时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss.SSSSSS',
  `available` TINYINT(1) NOT NULL COMMENT '是否有经过校核且未见过的同类题，1 有、0 无',
  `visited_at` DATETIME(6) COMMENT '第 3 至 7 天内首次返回今日学习或进入复测的时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss.SSSSSS',
  `opened_at` DATETIME(6) COMMENT '本题首次展示时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss.SSSSSS',
  `question_json` TEXT COMMENT '首次打开时固定的题干、选项、分步提示、答案及解析，仅服务端使用',
  `revision` BIGINT NOT NULL DEFAULT 0 COMMENT '提示及提交操作的乐观锁版本，解决多端并发',
  `hint_level` INT NOT NULL DEFAULT 0 COMMENT '作答前最高帮助级别，0 独立、1 思路、2 步骤、3 提前揭晓',
  `attempt_id` VARCHAR(64) COMMENT '首次正式提交幂等标识，重复网络请求复用',
  `answer_key` VARCHAR(8) COMMENT '学生首次提交选项字母，提前揭晓时为空',
  `verdict` VARCHAR(16) COMMENT '服务端单选判定，CORRECT 正确、INCORRECT 错误、空表示未提交或提前揭晓',
  `completed_at` DATETIME(6) COMMENT '首次提交或提前揭晓时间，Asia/Shanghai，格式 yyyy-MM-dd HH:mm:ss.SSSSSS',
  UNIQUE KEY uk_retest_topic (user_id,topic),
  KEY idx_retest_window (user_id,first_error_at),
  KEY idx_retest_metrics (first_error_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按账号和知识点去重的第 3 至 7 天同类新题复测，区分独立、提示、揭晓与未返回';

CREATE TABLE IF NOT EXISTS `practice_correction` (
  `session_id` VARCHAR(36) NOT NULL COMMENT '本人首次正式判错的练习会话编号',
  `position_no` INT NOT NULL COMMENT '被复核的旧版题号，从一开始',
  `corrected_version` BIGINT NOT NULL COMMENT '题面不变且原始作答可判正确时采用的新卷版本，原始判定仍保留',
  `confirmed_at` DATETIME NOT NULL COMMENT '按新答案核对成功的北京时间，格式 yyyy-MM-dd HH:mm:ss',
  PRIMARY KEY (`session_id`,`position_no`),
  KEY idx_correction_date (`confirmed_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='个人练习判分更正凭据，仅记录原判错误且按同题新版标准确认正确的提交';

CREATE TABLE IF NOT EXISTS `learning_daily` (
  `study_day` DATE NOT NULL COMMENT '事件所属北京时间自然日，格式 yyyy-MM-dd',
  `kind` VARCHAR(24) NOT NULL COMMENT '统计项，RESUME_OK 成功读取进度、RESUME_ERROR 进度读取失败、PROOF 新卷校对',
  `samples` BIGINT NOT NULL COMMENT '该日产生的事件次数，不包含学生身份',
  `elapsed_ms` BIGINT NOT NULL COMMENT '累计耗时，毫秒。恢复为服务端请求时长，校对为前台活跃时长估计',
  `items` BIGINT NOT NULL COMMENT '校对后发布的题目数量，进度事件固定为 0',
  PRIMARY KEY (`study_day`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按日汇总进度恢复和试卷校对的样本，不保留题目、文件名和输入内容';

CREATE TABLE IF NOT EXISTS `solution_measure` (
  `id` CHAR(36) NOT NULL PRIMARY KEY COMMENT '独立解答的随机回执编号，与内容、会话和资料编号无关',
  `owner_id` BIGINT COMMENT '限本人确认采纳，非候选解答不留账号，候选最迟在第 31 天清理归属',
  `study_day` DATE NOT NULL COMMENT '解题请求所属北京时间自然日，格式 yyyy-MM-dd',
  `purpose` VARCHAR(16) NOT NULL COMMENT '解题用途，TUTOR 题内讲解、EDITOR 校对或试卷编辑',
  `requested_review` TINYINT(1) NOT NULL COMMENT '1 主动要求独立复核、0 仅首轮',
  `used_material` TINYINT(1) NOT NULL COMMENT '1 允许资料检索、0 未允许。不代表成功引用',
  `outcome` VARCHAR(16) NOT NULL COMMENT 'SUGGESTION 可供采纳、CONFLICT 结果有冲突、UNVERIFIED 未核验、FAILED 调用失败',
  `rounds` INT NOT NULL COMMENT '准入成功的解题轮次数，首轮和可选复核分别计一次，非供应商计费调用数',
  `platform_units` INT NOT NULL COMMENT '消耗的平台功能额度次数，个人密钥不占平台额度，非货币金额',
  `elapsed_ms` BIGINT NOT NULL COMMENT '一次请求含可选复核的总耗时，毫秒',
  `adopted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '0 未确认、1 本人明确采纳解答或一项解答内容，同一回执只计一次',
  KEY idx_measure_day (`study_day`,`purpose`,`requested_review`),
  KEY idx_measure_cleanup (`owner_id`,`study_day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='解题可用率、采纳率和额度成本观测，不存题目正文、作答、引用、模型密钥或账单';
