# PKQB · 个人题库与学习工作台

> 用自己的试卷练习，换设备接着答。答错后可以查讲义、记错因，几天后再用一道新题验证掌握情况。参见[学习工作台使用与验收](docs/学习工作台.md)和[数据库升级说明](docs/修复与升级说明.md)。

> 语言：[中文](README.md) | [English](README_EN.md)

---

## 目录

- [项目概述](#项目概述)
- [核心功能](#核心功能)
- [系统架构](#系统架构)
- [技术栈](#技术栈)
- [技术亮点与难点](#技术亮点与难点)
- [数据库设计](#数据库设计)
- [项目结构](#项目结构)
- [快速开始](#快速开始)
- [API 接口概览](#api-接口概览)
- [部署说明](#部署说明)

---

## 项目概述

可用学号或个人编号注册，班级选填。登录后从三个入口开始。

1. **今日学习**优先展示未完成练习、班级作业、到期复习和复测。新用户可以先做三道样题。
2. **错题本**区分答错、待核对和暂停复习，保留原卷版本、提示使用情况、个人笔记和复习历史。
3. **资料库**集中管理个人资料、班级共享、题库和校对草稿。可以把一份 Word 或 PDF 用于试卷整理、知识库答疑或两者兼用。新资料默认私有。

系统采用 **Spring Boot 3.2 + Vue 3** 技术栈，集成 **Spring AI Alibaba 1.1.2** 的 ReactAgent 多 Agent 框架，通过 SSE（Server-Sent Events）实现 AI 流式对话输出与实时通知推送。

---

## 核心功能

| 模块 | 功能说明 |
|------|----------|
| **用户认证** | 注册、登录、单设备退出，Argon2id 密码哈希，改密后全部会话失效 |
| **模型管理** | 用户自定义 API Key（加密存储），支持阿里云百炼 / OpenAI 兼容等多渠道，配置主模型、辅助模型与视觉模型 |
| **文件管理** | Word/PDF 解析、图片识别、阿里云 OSS 对象存储、班级文件共享，单文件上限 50MB |
| **练习** | 按版本保存进度和答题记录，服务端统一判分，支持等价数值、逐空比对、自评与改卷复核 |
| **题库管理** | 六种题型、私人收藏和组卷、原卷对照、局部重识别、试卷编辑及 HTML 导出 |
| **AI 对话** | ReactAgent 多 Agent 对话 + RAG 知识库问答，SSE 流式输出 |
| **AI 解题** | 结构化解答、按需独立复核、讲义版本定位、题内讲解与个人变式草稿 |
| **错题本** | 按错因记录、间隔复习、同版复盘和第 3 至 7 天的同类题复测，目前提供三个概率知识点 |
| **通知系统** | SSE 实时推送，7 种通知类型，消息中心管理 |
| **班级管理** | 申请入班、审批、按班授权教师、按发布名册布置作业与查看汇总 |
| **历史管理** | 聊天历史保存、删除、重新生成回复、用量统计 |
| **审计日志** | AOP 切面记录关键操作，接口限流保护 |
| **管理端** | 独立登录与退出、账号和班级管理、入班审批、教师授权、学习成效汇总 |

### 角色与用例

学生可以不入班，直接开始个人练习。教师从「今日学习」进入「班级教学」，只能查看自己发布的作业统计。管理员按班级授予教师权限，在管理端查看学习成效汇总。

```mermaid
flowchart LR
    accTitle: PKQB 系统用例图
    accDescr: 学生可以独立学习或参加班级作业。教师管理自己发布的作业。管理员审批入班、授权教师并查看汇总。
    student["学生"] ---|今日学习| study(["跨设备续做、交作业与复测"])
    student ---|错题本| review(["记录错因、按计划复习"])
    student ---|资料库| papers(["校对试卷、收藏题目并组卷"])
    student ---|AI 答疑| help(["自由对话、检索可见资料"])
    teacher["本班教师"] ---|布置作业| publish(["发布或撤回本班作业"])
    teacher ---|查看进度| progress(["查看学生进度和逐题统计"])
    admin["管理员"] ---|账号与班级| members(["维护账号和班级信息"])
    admin ---|入班与教学授权| grant(["审批入班、按班授权教师"])
    admin ---|学习成效| report(["查看练习、复测与解题汇总"])
    classDef actor fill:#164E63,color:#fff,stroke:#164E63
    classDef task fill:#F0FDFA,color:#134E4A,stroke:#47978C
    class student,teacher,admin actor
    class study,review,papers,help,publish,progress,members,grant,report task
```

---

## 系统架构

### 整体架构

系统采用分层架构：

- **客户端层**：浏览器 / 移动端
- **前端展示层**：学生端 Vue 3 + TypeScript + Vite + Pinia + Axios；管理端独立项目 admin-frontend（同技术栈，端口 3001）
- **网关代理层**：Nginx 反向代理 + 静态托管
- **后端服务层**　Spring Boot 3.2 在同一应用内处理学习、教学、资料、答疑与管理请求。工作线程从 MySQL 领取文档任务。
- **AI 能力层**：Spring AI Alibaba / DashScope / OpenAI 兼容接口 / ReactAgent / RAG
- **数据存储层**　MySQL 8 保存业务数据和任务状态，Redis 保存历史消息、配额、缓存与向量索引，阿里云 OSS 保存文件。

参阅[模块与回归指南](docs/架构与回归.md)和[升级步骤](docs/修复与升级说明.md)。

### 功能模块结构

两个 Vue 前端共用一个 Spring Boot 后端。图中各模块名称下方列出了 `pkqb` 下对应的主要 Java 包。

```mermaid
flowchart LR
    accTitle: PKQB 功能模块结构图
    accDescr: 学生端和管理端共用一个 Spring Boot 应用。应用内按练习、试卷、文档、答疑、班级、统计与账号划分职责。
    web["学生端<br/>frontend"] --> app["Spring Boot<br/>backend"]
    console["管理端<br/>admin-frontend"] --> app
    app --- practice["练习与复习<br/>practice"] --- p["进度同步与服务端判分<br/>错题本与延迟复测"]
    app --- paper["试卷与题库<br/>paper · practice"] --- q["共享权限与题目版本<br/>个人收藏与组卷"]
    app --- docs["资料处理<br/>documents"] --- d["上传任务与校对草稿<br/>原卷对照与 HTML 导出"]
    app --- tutor["智能答疑<br/>chat · ai · knowledge"] --- t["流式对话与知识检索<br/>引文定位与答案复核"]
    app --- classroom["班级教学<br/>classroom"] --- c["入班审批与教师授权<br/>作业名册与进度"]
    app --- reports["学习成效<br/>insights · practice"] --- r["练习与复测报告<br/>校对与解题统计"]
    app --- account["账号与通知<br/>auth · config · service"] --- a["登录校验与模型配置<br/>站内通知与实时推送"]
    classDef client fill:#E0F2FE,color:#0C4A6E,stroke:#5B98BD
    classDef core fill:#164E63,color:#fff,stroke:#164E63
    classDef module fill:#CCFBF1,color:#134E4A,stroke:#47978C
    classDef detail fill:#F8FAFC,color:#1E293B,stroke:#94A3B8
    class web,console client
    class app core
    class practice,paper,docs,tutor,classroom,reports,account module
    class p,q,d,t,c,r,a detail
```

---

## 技术栈

### 后端

| 分类 | 技术 | 版本 | 用途 |
|------|------|------|------|
| **核心框架** | Spring Boot | 3.2.5 | Web 框架、自动配置 |
| **AI 框架** | Spring AI Alibaba | 1.1.2.0 | ReactAgent 多 Agent，统一接入 DashScope 与 OpenAI 兼容渠道 |
| **AI 工具** | Spring AI | 1.1.2 | 对话、结构化输出、向量检索和文本切分 |
| **ORM** | MyBatis-Plus | 3.5.5 | 数据持久化、分页、代码生成 |
| **数据库** | MySQL | 8.0+ | 业务数据存储 |
| **缓存与向量库** | Redis | 8.0+ | 已提交的对话历史、配额、缓存和向量索引 |
| **向量库客户端** | Jedis | 5.2.0 | 通过连接池访问 Redis 向量索引 |
| **对象存储** | 阿里云 OSS | SDK 3.18.1 | 文件、试卷 HTML、头像存储 |
| **文档解析** | Apache Tika / PDFBox / POI | 3.2.3 / 3.0.7 / 5.4.0 | 有界正文提取、PDF 分页与 Office 文档处理 |
| **认证** | JJWT | 0.12.5 | JWT Token 生成与校验 |
| **密码哈希** | Argon2id | argon2-jvm 2.11 | 登录校验 |
| **实时通信** | SseEmitter (Spring MVC) | - | 通知实时推送（Server-Sent Events） |
| **API 文档** | springdoc-openapi | 2.5.0 | OpenAPI 3.0 文档 |
| **AOP** | spring-boot-starter-aop | - | 审计日志切面 |

### 前端

版本取自[学生端锁文件](frontend/package-lock.json)和[管理端锁文件](admin-frontend/package-lock.json)。两端版本不同时，学生端在前。

| 分类 | 技术 | 版本 | 用途 |
|------|------|------|------|
| **框架** | Vue | 3.5.31 / 3.5.42 | 响应式 UI 框架 |
| **构建工具** | Vite | 5.4.21 | 开发服务器、打包 |
| **语言** | TypeScript | 5.9.3 | 类型检查 |
| **状态管理** | Pinia | 2.3.1 | 全局状态 |
| **路由** | Vue Router | 4.6.4 | SPA 路由 |
| **HTTP** | Axios | 1.14.0 / 1.20.0 | API 请求 |
| **Markdown** | marked | 18.0.2 | 学生端 AI 回复渲染 |
| **数学公式** | KaTeX | 0.17.0 | 学生端题目与选项中的公式渲染 |
| **PWA** | Service Worker | - | 离线缓存、可安装 |

---

## 技术亮点与难点

> 以下为本项目中较具技术含量的设计与实现，适合在面试中深入展开。

### 1. Spring AI Alibaba ReactAgent 多 Agent 架构

系统基于 ReactAgent 构建了三个职责分明的智能体，通过 Spring Bean 容器管理，按场景路由调用：

| Agent | 职责 | 系统提示词 | Hook 配置 |
|-------|------|-----------|-----------|
| `chatReactAgent` | 通用学习助手对话 | 启发式导师角色 | SummarizationHook + ModelCallLimitHook |
| `ragReactAgent` | RAG 知识库问答 | 知识库问答助手，区分"引用/未引用"回答 | RagAgentHook + SummarizationHook + ModelCallLimitHook |
| `simpleReactAgent` | 轻量任务（如解题） | 默认 | 无 |

**关键设计**：
- **SummarizationHook**：长对话自动摘要压缩，当上下文超过 4000 tokens 触发，保留最近 20 条消息，避免 Token 溢出同时保留短期记忆。
- **ModelCallLimitHook** 将单次 Agent 运行中的模型调用上限设为 3 次。
- **对话历史**　Redis 保存已提交的问答。每页 40 条，提交给模型的历史最多 20 轮完整问答、32,000 个 UTF-16 代码单元。重新生成只取原问题之前的历史，结束后释放临时检查点。

详见 [ReactAgentConfig.java](backend/src/main/java/pkqb/config/ReactAgentConfig.java)。

### 2. RAG 两阶段检索（粗排 + 精排）

区别于传统的单阶段向量检索，系统实现了"召回率优先 + 精确率优先"的两阶段检索策略，显著降低检索噪音：

```
用户查询
  │
  ▼
Step 1: 粗排（向量检索，Redis Vector Store）
        ├─ topK = 20（扩大召回）
        └─ similarityThreshold = 0.5
  │
  ▼
Step 2: 精排（qwen3-rerank 语义重排序）
        └─ topN = 5（按相关性降序）
  │
  ▼
注入 Agent 上下文 → 生成回答
```

**实现要点**：
- 粗排使用 Spring AI 的 `VectorStore.similaritySearch()`，基于 Redis Vector Store 的向量索引。
- 精排调用阿里百炼 `qwen3-rerank` 模型（自研 [DashScopeRerankService](backend/src/main/java/pkqb/service/DashScopeRerankService.java)），对粗排结果做语义相关性重排序。
- 失败降级：rerank 调用异常时返回粗排原始顺序前 N 篇，保证可用性。
- **可见性校验**先按用户和班级筛选，再批量复核文件状态、上传者及当前权限，只有已发布的文档才参与重排。

### 3. Agent Hook 自定义扩展

`RagAgentHook` 继承 `AgentHook`，通过 `@HookPositions({HookPosition.BEFORE_AGENT})` 在 Agent 执行前注入 RAG 检索上下文，实现"检索增强"与"Agent 推理"的解耦：

- Agent 本身不感知检索逻辑，保持单一职责。
- 检索上下文通过 `OverAllState` 与 `RunnableConfig.metadata` 在 Agent 生命周期内传递。
- `KnowledgeRetrieval` 提供授权文件、版本、片段及可用的页码。结构化解题默认一次生成答案、解析和步骤，主动复核时复用本次检索证据。

详见 [RagAgentHook.java](backend/src/main/java/pkqb/config/RagAgentHook.java)。

### 4. 策略模式处理多题型解析

针对 6 种题型的结构化提取，采用策略模式实现，符合开闭原则：

```
QuestionExtractStrategy (接口)
  ├─ SingleChoiceQuestionStrategy      单选题
  ├─ MultipleChoiceQuestionStrategy    多选题
  ├─ FillBlankQuestionStrategy         填空题
  ├─ TrueFalseQuestionStrategy         判断题
  ├─ CalculationQuestionStrategy       计算题
  └─ ShortAnswerQuestionStrategy       简答题
```

`QuestionExtractContext` 作为上下文持有所有策略实现，根据题目文本特征选择对应策略，新增题型只需新增 Strategy 实现类，无需修改现有逻辑。

### 5. 错题间隔复习

首次答错后第二天复习。首次易度为 2.5，复习答错后减 0.2，最低为 1.3。每次答对恢复 0.1，最高为 2.5。连续答对的前两次间隔为 1 天和 3 天，之后为上次间隔乘以易度并向上取整，最长 30 天。答错后间隔回到 1 天，连续次数归零，历史正确次数保留。

| 等级 | 含义 | 连续答对次数 |
|------|------|------------|
| 0 | 未掌握 | 0 |
| 1 | 初步掌握 | 1～2 |
| 2 | 基本掌握 | 3～4 |
| 3 | 完全掌握 | 5 次及以上，退出待复习列表 |

提交复习结果时携带本次计划日期 `nextReviewDate`。重复提交或计划改变时返回业务码 409，页面会重新加载待复习列表。详见 [WrongQuestionServiceImpl.java](backend/src/main/java/pkqb/service/impl/WrongQuestionServiceImpl.java)。

### 6. SSE 统一实时通信方案

针对不同实时场景均采用与场景匹配的技术方案：

| 场景 | 技术 | 理由 |
|------|------|------|
| AI 流式对话 | Fetch + ReadableStream（SSE 格式） | 单向流式输出，支持自定义请求头 |
| 实时通知推送 | SseEmitter + EventSource | 服务端单向推送，浏览器原生自动重连 |

**通知 SSE 实现**：
- 端点 `GET /api/notification/subscribe`（`text/event-stream`），复用 JWT 拦截器认证（token 优先级：Header > URL 参数 > Cookie）
- 订阅按账号和设备管理，推送前复核凭证版本、登录期限和单设备退出状态。
- 服务端 25s 间隔心跳（注释行 `:ping`），防止 Nginx 等代理空闲超时断连
- 响应头 `X-Accel-Buffering: no` 禁用反向代理缓冲，保证事件实时下发
- 7 种通知类型：题目解析完成/失败、HTML 生成完成、知识库上传完成/失败、AI 解题完成、系统通知
- 前端 `EventSource` 通过同源 HttpOnly Cookie 认证，断线后补查最近 100 条通知，按通知主键合并刷新期间的实时消息。

详见 [NotificationSseManager.java](backend/src/main/java/pkqb/config/NotificationSseManager.java)、[NotificationController.java](backend/src/main/java/pkqb/controller/NotificationController.java) 与 [useNotifications.ts](frontend/src/composables/useNotifications.ts)。

### 7. 安全设计

| 维度 | 方案 |
|------|------|
| **密码保护** | Argon2id 哈希。自助改密和管理员重置都递增账号的 `auth_version` |
| **API Key 保护** | 用户 API Key 加密存储（[ApiKeyEncryptor](backend/src/main/java/pkqb/util/ApiKeyEncryptor.java)），不明文落库 |
| **认证** | [LoginSessions](backend/src/main/java/pkqb/auth/LoginSessions.java) 统一校验 JWT、有效账号及凭证版本。旧凭证按版本零兼容 |
| **审计日志** | `@AuditLog` 注解 + AOP 切面（[AuditLogAspect](backend/src/main/java/pkqb/aspect/AuditLogAspect.java)）记录关键操作 |
| **调用额度** | 普通对话和知识库问答每日各 10 次，试卷和知识库上传每日各 5 次。结构化解题及主动复核按所用平台渠道分别占用对应的对话额度 |
| **异常处理** | `@RestControllerAdvice` 全局异常处理 + `Result<T>` 统一响应封装 |
| **软删除** | 试卷、题目采用 `deleted` 字段软删除，避免误删数据丢失 |
| **管理端权限** | 管理员通过独立接口登录。`AdminInterceptor` 从当前请求的数据库身份核验 `role=1`，降权后下一次请求即生效 |

### 8. 多模型渠道适配（工厂模式）

`ModelProvider` 抽象不同厂商的模型创建逻辑，`ModelProviderFactory` 按渠道注册并路由，用户可为自己的模型指定所属渠道：

- `DashScopeModelProvider`：阿里云百炼（qwen / deepseek 等），支持视觉模型与 multimodal-generation 端点；
- `OpenAIModelProvider`：OpenAI 兼容接口，通过 `base-url` 接入 OpenAI、DeepSeek、Claude 兼容代理等；
- 渠道由 `ModelChannel` 枚举定义，模型渠道存入 `models.model_channel`，用户渠道存入 `user.model_channel`。每个渠道的个人密钥密文保存在 `user_api_key`；
- `DeepSeekModelProvider` 支持 DeepSeek 文本模型。
- 个人配置改动先在事务外验证，再在短事务内校验 `model_config_version` 并写入。代理缓存同时依靠提交后失效事件和数据库版本检查。

详见 [ModelProviderFactory.java](backend/src/main/java/pkqb/config/ModelProviderFactory.java)。

---

## 数据库设计

### 核心表结构

| 表名 | 说明 | 关键字段 |
|------|------|----------|
| `class` | 班级表 | id, class_name |
| `user` | 有效账号、角色与模型配置 | id, username, student_no, class_id, role, auth_version, model_config_version, deleted |
| `user_api_key` | 分渠道的个人密钥密文 | user_id, channel, api_key |
| `rubric` | 试卷表（软删除） | id, title, create_id, class_id, is_private, question_count, question_version |
| `question` | 题目表（软删除） | id, rubric_id, question_type, options_json, answer, explanation |
| `question_resource` | 题目资源表 | 题目配图、选项图片、答案图片等 |
| `file` | 知识库原件及 HTML 导出 | user_id, rubric_id, source_version, minio_key, is_private, processing_status, export_active |
| `models` | 用户模型配置表 | id, user_id, model_name, model_type, model_channel, multi_model, enable_thinking |
| `wrong_question` | 错题快照及复习计划 | source_version, resource_snapshot_json, next_review_date, consecutive_correct, mastery_level |
| `wrong_attempt` | 作答去重凭据 | user_id, attempt_id, request_digest |
| `upload_admission` | 并发上传容量锁 | id |
| `processing_task` | 持久化上传、租约与结果 | task_id, kind, request_id, status, attempt, lease_until, expire_time |
| `notification` | 站内通知 | id, user_id, task_id, type, is_read |
| `audit_log` | 审计日志表 | 操作记录 |

V4 新增 19 张表，覆盖成员审批与教师授权、试卷和题目版本、练习与复习、校对草稿、个人题库、班级作业、复测和统计。字段定义见 [V4](backend/src/main/resources/db/migration/V4__learning_workspace.sql)。

- 空库仅运行 [schema.sql](backend/src/main/resources/db/schema.sql)，共 33 张表。
- 存量库先备份。按[升级说明](docs/修复与升级说明.md)补齐 [V2](backend/src/main/resources/db/migration/V2__repair_rubric_review_and_uploads.sql)，单独核对 [V3](backend/src/main/resources/db/migration/V3__durable_tasks_and_snapshots.sql) 的三项预检，解决冲突后完成 V3。已是 V3 的库只执行 [V4](backend/src/main/resources/db/migration/V4__learning_workspace.sql)。

---

## 项目结构

```
PKQB/
├── backend/                          # 后端服务
│   ├── src/main/java/pkqb/
│   │   ├── PkqbApplication.java      # 启动类
│   │   ├── auth/                     # 登录凭证、单设备退出
│   │   ├── paper/                    # 试卷权限、题图和答案规则
│   │   ├── documents/                # 文件发布、导出、上传任务和解析
│   │   ├── chat/                     # 流式会话、历史窗口和原子提交
│   │   ├── ai/                       # 选模和解题
│   │   ├── knowledge/                # 入库、检索、来源及重排
│   │   ├── controller/               # HTTP 接口，含入班审批与学习报告
│   │   │   └── admin/                # 管理端登录、账号与班级管理
│   │   ├── classroom/                # 入班、教师授权与作业
│   │   ├── practice/                 # 练习、题库、复习与复测
│   │   ├── insights/                 # 学习和解题统计
│   │   ├── service/                  # 业务服务层
│   │   │   ├── impl/                 # 服务实现
│   │   │   └── strategy/             # 策略模式（题型解析）
│   │   ├── config/                   # 配置类（AI/模型渠道/SSE/Redis/OSS/Swagger）
│   │   ├── tool/                     # AI 工具（ImageViewTool）
│   │   ├── interceptor/              # 拦截器（JWT/Log/Admin 权限）
│   │   ├── aspect/                   # AOP 切面（审计日志）
│   │   ├── annotation/               # 自定义注解（@AuditLog）
│   │   ├── mapper/                   # MyBatis-Plus Mapper
│   │   ├── pojo/                     # 实体与 DTO
│   │   │   ├── entity/               # 数据库实体
│   │   │   ├── dto/                  # 接口数据结构
│   │   │   └── vo/                   # 对外视图
│   │   ├── enums/                    # 枚举（题型/模型类型/模型渠道等）
│   │   ├── common/                   # 公共类（Result/常量）
│   │   └── util/                     # 工具类（JWT/Argon2id/ApiKeyEncryptor）
│   └── src/main/resources/
│       ├── application.yml           # 主配置（MySQL/Redis/OSS/模型渠道/超时与解析上限）
│       ├── application-prod.yml      # 生产环境覆盖配置
│       ├── db/migration/             # 数据库增量迁移脚本
│       └── templates/                # 试卷 HTML 模板
│
├── frontend/                         # 前端应用
│   ├── src/
│   │   ├── views/                    # 学生端页面
│   │   │   ├── Home.vue              # 主页
│   │   │   ├── Login.vue / Register.vue
│   │   │   ├── Today.vue             # 今日学习
│   │   │   ├── StudyRoom.vue         # 续做与小结
│   │   │   ├── RetestRoom.vue        # 同类题复测
│   │   │   ├── Teaching.vue          # 作业与汇总
│   │   │   ├── Library.vue           # 个人、班级、题库与校对草稿
│   │   │   ├── RubricUpload.vue      # 试卷上传
│   │   │   ├── AIChat.vue            # AI 对话
│   │   │   ├── RAGChat.vue           # RAG 知识库问答
│   │   │   ├── KBUpload.vue          # 知识库上传
│   │   │   ├── WrongQuestionBook.vue # 错题本
│   │   │   └── Settings.vue          # 个人资料与模型设置
│   │   ├── components/               # ExamPlayer、ChatWorkspace、设置与上传组件
│   │   ├── composables/              # 会话、练习、上传及通知状态
│   │   ├── stores/                   # Pinia 状态
│   │   ├── api/                      # Axios 封装与接口定义
│   │   ├── router/                   # 路由配置
│   │   └── types/                    # TypeScript 类型
│   └── public/                       # 静态资源（PWA manifest/sw.js）
│
├── admin-frontend/                   # 管理端应用（独立项目）
│   └── src/
│       ├── views/                    # 登录、账号、班级、审批与统计
│       ├── components/               # 通用组件（ToastContainer）
│       ├── composables/              # 组合式函数（useToast）
│       ├── stores/                   # Pinia 状态（auth 管理员登录态）
│       ├── api/                      # Axios 封装与管理端接口定义
│       ├── router/                   # 路由配置（含登录守卫）
│       └── types/                    # TypeScript 类型
│
└── docs/                             # 架构、回归与升级说明
    ├── 学习工作台.md
    ├── 架构与回归.md
    └── 修复与升级说明.md
```

---

## 快速开始

### 环境要求

| 依赖 | 版本 |
|------|------|
| Java | 17+ |
| Node.js | 20+ |
| Maven | 3.8+ |
| MySQL | 8.0+ |
| Redis | 8.0+ |
| 阿里云 OSS | 已开通 Bucket（也可替换为兼容的对象存储） |

### 1. 准备基础设施

```bash
# 启动 MySQL 和 Redis（以 Docker 为例）
docker run -d --name mysql -p 3306:3306 -e MYSQL_ROOT_PASSWORD=your_password mysql:8.0
docker run -d --name redis -p 6379:6379 redis:8.0
```

对象存储使用阿里云 OSS，无需本地启动服务，只需在 `application.yml` 中配置 `aliyun-oss` 的 endpoint、AccessKey 与 bucket 名称。

### 2. 初始化数据库

```bash
# 创建数据库
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS pkqb DEFAULT CHARSET utf8mb4"

# 仅用于空库
mysql -u root -p pkqb < backend/src/main/resources/db/schema.sql
```

> 存量库按[升级说明](docs/修复与升级说明.md)迁移至 V4。空库没有默认账号或班级。可先注册个人账号，由授权人员核实身份后将首位管理员设为 `role=1`，再根据需要创建班级。

### 3. 启动后端

```bash
cd backend
# 编辑 src/main/resources/application.yml，填入 MySQL/Redis/阿里云 OSS/DashScope 等配置；
# 使用 OpenAI 兼容渠道时，另需配置 pkqb.ai.openai.base-url 与 PKQB_AI_OPENAI_KEY
mvn spring-boot:run
```

后端运行在 http://localhost:5555 ，API 文档位于 http://localhost:5555/swagger-ui.html

### 4. 启动前端

```bash
cd frontend
npm ci
npm run dev
```

学生端默认运行在 http://localhost:3000 。

### 5. 启动管理端前端

```bash
cd admin-frontend
npm ci
npm run dev
```

管理端前端运行在 http://localhost:3001 ，请使用已有的 `role=1` 账号登录。

---

## API 接口概览

以下列出主要 REST 接口。完整参数见 Swagger UI，[学习工作台指南](docs/学习工作台.md)说明作答、复测与报告口径。

| 端点 | 方法 | 用途 |
|---|---|---|
| `/api/learning/today` | GET | 续做、复习、作业与推荐 |
| `/api/practice/sessions` | POST | 新建或继续练习 |
| `/api/learning/drafts` | GET/POST | 读取或保存本人校对草稿 |
| `/api/learning/bank` | GET/POST | 私人题库 |
| `/api/learning/retests/visit` | POST | 查看复测窗口并记录回访 |
| `/api/membership/applications` | POST | 申请入班 |
| `/api/teaching/assignments` | GET/POST | 教师查看和发布作业 |

### 认证

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/auth/register` | POST | 用户注册 |
| `/api/auth/login` | POST | 用户登录 |
| `/api/auth/logout` | POST | 用户登出 |

### 用户

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/user/username` | PUT | 修改用户名 |
| `/api/user/password` | PUT | 修改密码 |
| `/api/user/avatar/upload-path` | GET | 获取头像上传路径 |
| `/api/user/avatar` | PUT | 更新头像 |

### API Key 与模型管理

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/apikey` | POST/DELETE | 保存时指定 `channel`，单渠道删除传入 `channel`，全部删除须明确传入 `all=true` |
| `/api/apikey/status` | GET | 获取 API Key 状态 |
| `/api/apikey/model` | POST/PUT/DELETE | 添加、修改或删除指定渠道的模型 |
| `/api/apikey/model/main` | PUT | 设置主模型 |

> 已实现 `dashscope`、`openai` 和 `deepseek`。以 `/api/apikey/status` 返回的 `channels` 和 `vision` 为准。

### 题库

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/rubric/share-class` | GET | 获取本人当前可共享的班级 |
| `/api/rubric/add-rubric` | POST | 创建试卷，公开时校验班级编号 |
| `/api/rubric/my` | GET | 我的试卷 |
| `/api/rubric/public` | GET | 公开试卷 |
| `/api/rubric/{id}/questions` | GET | 获取题目 |
| `/api/rubric/{id}/questions/snapshot` | GET | 读取题目和版本 |
| `/api/rubric/{id}/questions/append` | POST | 追加题目，每次最多新增 100 道 |
| `/api/rubric/update` | PUT | 修改试卷 |
| `/api/rubric/{id}` | DELETE | 删除试卷 |
| `/api/rubric/batch` | DELETE | 批量删除试卷 |
| `/api/rubric/{id}/questions/batch` | POST | 批量保存时带上 `version` 及已有题目 ID |
| `/api/rubric/generate-html` | POST | 生成试卷 HTML |
| `/api/rubric/upload-image` | POST | 上传题目图片 |

### 文件

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/files/my` | GET | 我的文件列表 |
| `/api/files/class/public` | GET | 班级公开文件 |
| `/api/files/download/{id}` | GET | 下载文件 |
| `/api/files/{id}` | DELETE/PUT | 删除/更新文件 |
| `/api/files/batch` | DELETE | 批量删除文件 |

### AI 对话

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/ai/query` | POST | AI 多 Agent 对话（SSE 流式） |
| `/api/ai/rag-query` | POST | RAG 知识库问答（SSE 流式） |
| `/api/ai/add-documentsFile` | POST | 上传文档到知识库 |
| `/api/ai/handle-rubricFile` | POST | AI 解析试卷文件（含图片识别） |
| `/api/ai/kb-upload-task/{taskId}` | GET | 查询知识库上传状态 |
| `/api/ai/rubric-parse-task/{taskId}` | GET | 查询试卷解析状态 |
| `/api/ai/tasks/recent` | GET | 按 `kind=PAPER` 或 `KNOWLEDGE` 获取近期任务 |
| `/api/ai/handle-rubricFile-local` | POST | 本地提取试题 |
| `/api/ai/solutions` | POST | 结构化解题，返回答案、解析及步骤数组 |
| `/api/ai/ai-solve` | POST | 兼容旧版字符串解答 |
| `/api/ai/history/page` | GET | 使用 `before` 和 `anchor` 向前翻页 |
| `/api/ai/get-historyList` | GET | 获取聊天历史列表 |
| `/api/ai/get-history-by-sessionId` | GET | 获取指定会话聊天记录 |
| `/api/ai/delete-history` | DELETE | 删除聊天会话 |
| `/api/ai/delete-messages` | DELETE | 按位置和消息 ID 删除 |
| `/api/ai/usage` | GET | AI 用量统计 |

> 默认限制为单文件 50 MB、PDF 300 页、正文 200 万字符、试卷文本解析 200 段。终态任务结果可查 2 小时。主动保存的私人校对草稿独立保留，可另选留存最多 20 MiB 的校对原件 30 天。

### 错题本

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/wrong-question` | POST | 按 `version` 校验题目，使用 `attemptId` 去重 |
| `/api/wrong-question/list` | GET | 筛选错题，可按试卷、反复答错或已暂停过滤 |
| `/api/wrong-question/today-review` | GET | 获取今日待复习错题 |
| `/api/wrong-question/review` | POST | 提交复习结果（提交计划日期并更新间隔） |
| `/api/wrong-question/stats` | GET | 获取错题统计 |
| `/api/wrong-question/{id}` | DELETE | 删除错题 |
| `/api/wrong-question/batch` | DELETE | 批量移除错题，请求体为错题 ID 数组 |

### 通知

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/notification/subscribe` | GET | SSE 订阅通知（实时推送） |
| `/api/notification/list` | GET | 获取通知列表，客户端根据 `isRead` 汇总未读数 |
| `/api/notification/clear` | POST | 清空本人的通知 |
| `/api/notification/read/{id}` | PUT | 标记通知已读 |
| `/api/notification/read-all` | PUT | 全部标记已读 |
| `/api/notification/{id}` | DELETE | 删除通知 |

### 管理端（需 role=1，由 AdminInterceptor 校验）

| 端点 | 方法 | 描述 |
|------|------|------|
| `/api/admin/auth/login`、`/api/admin/auth/logout` | POST | 独立登录或撤销本次管理端凭证 |
| `/api/admin/membership/applications` | GET | 查看待审批成员 |
| `/api/admin/membership/teachers` | GET/PUT | 查看、授予或收回班级教师权限 |
| `/api/admin/learning/overview` | GET | 近 7、30 或 90 天的学习成效汇总 |
| `/api/admin/user/page` | GET | 账号分页查询（支持关键字/班级/角色筛选） |
| `/api/admin/user` | POST | 新增账号（含初始密码） |
| `/api/admin/user/{id}` | PUT | 修改账号（用户名/学号/班级/角色） |
| `/api/admin/user/{id}` | DELETE | 删除账号（逻辑删除，deleted=1） |
| `/api/admin/user/{id}/password` | PUT | 重置账号密码 |
| `/api/admin/class` | GET/POST | 查询全部班级 / 新增班级 |
| `/api/admin/class/{id}` | PUT/DELETE | 修改班级 / 删除班级（物理删除，有账号引用时拒绝） |

---

## 部署说明

### 开发环境

```bash
# 终端 1: 启动后端
cd backend && mvn spring-boot:run

# 终端 2: 启动学生端前端
cd frontend && npm run dev

# 终端 3: 启动管理端前端
cd admin-frontend && npm run dev
```

### 生产环境

1. **构建前端**：

```bash
# 仓库根目录执行。管理端使用独立域名根路径时省略 --base=/admin/
npm --prefix frontend run build
npm --prefix admin-frontend run build -- --base=/admin/
```

2. 将 `frontend/dist/` 的内容部署到 `/srv/pkqb/www/`，将 `admin-frontend/dist/` 的内容放在其 `admin/` 子目录。两端共用 `/api/`。以下示例假设 TLS 在上游终止。

```nginx
server {
    listen 80;
    server_name your-domain.com;

    # 单文件最大 50 MB。完整 multipart 请求另留 2 MB。
    client_max_body_size 52m;

    root /srv/pkqb/www;
    location = /admin { return 301 /admin/; }
    location /admin/ {
        try_files $uri $uri/ /admin/index.html;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }

    # 后端 API 代理
    location /api/ {
        proxy_pass http://backend:5555;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        # SSE 通知推送：禁用缓冲、延长读超时
        proxy_buffering off;
        proxy_read_timeout 86400;
        proxy_set_header Connection "";
        proxy_http_version 1.1;
    }
}
```

3. **部署后端**：打包 JAR 部署到服务器

```bash
cd backend
mvn clean package -DskipTests
java -jar target/pkqb-0.0.1-SNAPSHOT.jar
```

### 部署注意事项

1. 空库运行 `db/schema.sql`。已有数据按[升级说明](docs/修复与升级说明.md)迁移至 V4，核对有效账号、导出件和 19 张新增表。
2. **SSE 代理配置**：Nginx 反代 API 时需 `proxy_buffering off` 并延长 `proxy_read_timeout`（见上方配置），否则通知事件流会被缓冲导致延迟或断连。
3. **HTTPS 环境**：SSE 基于普通 HTTP，自动适配 `https://`，无需额外配置。
4. **模型与 OSS 凭证**：默认渠道为阿里云百炼，需配置 `Spring_ai_alibaba`；使用 OpenAI 兼容渠道时配置 `PKQB_AI_OPENAI_KEY` 与 `pkqb.ai.openai.base-url`；对象存储需配置 `AccessKey_ID`、`AccessKey_Secret` 与 bucket 名称。
5. **上传大小**　文件上限 50 MB，请求上限 52 MB，额外空间用于 multipart 字段和边界。反向代理同步配置 `client_max_body_size 52m`。
