# PKQB · Personal Question Bank and Study Workspace

> Import a paper, pick up where you left off on another device, and revisit a difficult topic with an unseen question a few days later. See the [workflow and acceptance guide](docs/学习工作台.md) and [database upgrade instructions](docs/修复与升级说明.md) in Chinese.

> Language: [中文](README.md) | English

---

## Table of Contents

- [Overview](#overview)
- [Core Features](#core-features)
- [Architecture](#architecture)
- [Tech Stack](#tech-stack)
- [Technical Highlights](#technical-highlights)
- [Database Design](#database-design)
- [Project Structure](#project-structure)
- [Quick Start](#quick-start)
- [API Overview](#api-overview)
- [Deployment](#deployment)

---

## Overview

Register with a student number or personal identifier. Joining a class is optional. The student app has three primary destinations.

1. **Today** shows unfinished practice, assignments, scheduled reviews and delayed retests. New users can try a three-question sample.
2. **Mistakes** separates incorrect answers, pending checks and paused reviews. Students can revisit a specific paper revision, hints, private notes and review history.
3. **Library** contains personal and class material, saved questions and proofreading drafts. Import a Word document or PDF for practice, knowledge retrieval or both. New material is private by default.

The system uses **Spring Boot 3.2 + Vue 3**, integrates the **Spring AI Alibaba 1.1.2** ReactAgent multi-agent framework, and delivers AI streaming output and real-time notifications over SSE (Server-Sent Events).

---

## Core Features

| Module | Description |
|--------|-------------|
| **Authentication** | Registration, login, per-device logout, Argon2id password hashing and session revocation on password changes |
| **Model Management** | User-supplied API keys (encrypted at rest), multiple channels such as Alibaba Cloud Bailian (DashScope) and OpenAI-compatible APIs, with main / auxiliary / vision models |
| **File Management** | Word/PDF parsing, image recognition, Alibaba Cloud OSS object storage, class file sharing, 50MB per-file limit |
| **Practice** | Versioned progress, server grading, numeric equivalence, per-blank comparison, self-assessment and corrected answer keys |
| **Question bank** | Six question types, private collections and composition, source comparison, region recognition, editing and HTML export |
| **AI Chat** | ReactAgent multi-agent chat + RAG knowledge-base Q&A, SSE streaming |
| **AI tutoring** | Structured answers, optional second checks, versioned citations, in-question help and private variant drafts |
| **Mistakes** | Personal error notes, spaced review, revision history and unseen retests on days 3–7 for three probability topics |
| **Notifications** | SSE real-time push, seven notification types, message center |
| **Classes** | Membership approval, teacher grants per class, roster-based assignments and reports |
| **History** | Chat history persistence, deletion, regenerate, usage statistics |
| **Audit Logging** | AOP aspect records critical operations, API rate limiting |
| **Admin console** | Separate sign-in and logout, account and class management, approval, teacher grants and aggregate learning reports |

### Roles and use cases

Students can study without joining a class. Teachers open the teaching page from **Today** and can only see results for assignments they published. Administrators grant teaching access per class and view aggregate learning reports.

```mermaid
flowchart LR
    accTitle: PKQB use cases
    accDescr: Students study on their own or join a class. Teachers manage their own assignments. Administrators approve membership, grant teaching access and read reports.
    student["Student"] ---|Today| study(["Resume on another device,<br/>submit work or retest"])
    student ---|Mistakes| review(["Log mistakes and<br/>review on schedule"])
    student ---|Library| papers(["Proofread papers and<br/>build a question bank"])
    student ---|AI chat| help(["Ask questions or search<br/>personal and class files"])
    teacher["Class teacher"] ---|Assignments| publish(["Publish or withdraw<br/>class assignments"])
    teacher ---|Progress| progress(["Check progress by<br/>student and question"])
    admin["Administrator"] ---|Accounts and classes| members(["Manage accounts<br/>and classes"])
    admin ---|Membership| grant(["Approve join requests<br/>and grant teaching access"])
    admin ---|Learning reports| report(["See aggregate practice,<br/>retest and tutoring results"])
    classDef actor fill:#164E63,color:#fff,stroke:#164E63
    classDef task fill:#F0FDFA,color:#134E4A,stroke:#47978C
    class student,teacher,admin actor
    class study,review,papers,help,publish,progress,members,grant,report task
```

---

## Architecture

### Overall Architecture

The system is layered:

- **Client layer**: browser / mobile
- **Frontend layer**: student app built with Vue 3 + TypeScript + Vite + Pinia + Axios; a separate admin project `admin-frontend` on port 3001
- **Gateway layer**: Nginx reverse proxy + static hosting
- **Backend**　One Spring Boot 3.2 application serves students, teachers and administrators. Its worker threads claim document jobs from MySQL.
- **AI capability layer**: Spring AI Alibaba / DashScope / OpenAI-compatible APIs / ReactAgent / RAG
- **Storage**　MySQL 8 holds application records and durable jobs. Redis holds messages, quotas, caches and vector indexes. Alibaba Cloud OSS stores files.

See the [module and regression guide](docs/架构与回归.md) and [upgrade instructions](docs/修复与升级说明.md) in Chinese.

### Functional Module Structure

Both Vue apps use the same Spring Boot backend. The labels under each module name identify the main Java packages in `pkqb`.

```mermaid
flowchart LR
    accTitle: PKQB functional modules
    accDescr: The student and admin apps share a single Spring Boot backend. Its modules cover practice, papers, documents, tutoring, classes, reports and accounts.
    web["Student app<br/>frontend"] --> app["Spring Boot<br/>backend"]
    console["Admin app<br/>admin-frontend"] --> app
    app --- practice["Practice and review<br/>practice"] --- p["Progress sync, grading,<br/>reviews and retests"]
    app --- paper["Papers and question bank<br/>paper · practice"] --- q["Sharing, revisions and<br/>personal collections"]
    app --- docs["Documents<br/>documents"] --- d["Upload jobs, drafts,<br/>source review and export"]
    app --- tutor["Tutoring<br/>chat · ai · knowledge"] --- t["Chat, retrieval, citations<br/>and answer checks"]
    app --- classroom["Classes<br/>classroom"] --- c["Membership, teaching<br/>access and assignments"]
    app --- reports["Learning reports<br/>insights · practice"] --- r["Practice, retest, editing<br/>and tutoring metrics"]
    app --- account["Accounts and alerts<br/>auth · config · service"] --- a["Sessions, model settings<br/>and notifications"]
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

## Tech Stack

### Backend

| Category | Technology | Version | Purpose |
|----------|------------|---------|---------|
| **Core framework** | Spring Boot | 3.2.5 | Web framework, auto-configuration |
| **AI framework** | Spring AI Alibaba | 1.1.2.0 | ReactAgent multi-agent, unified access to DashScope and OpenAI-compatible channels |
| **AI tooling** | Spring AI | 1.1.2 | Chat, structured output, vector retrieval and text splitting |
| **ORM** | MyBatis-Plus | 3.5.5 | Persistence, pagination, code generation |
| **Database** | MySQL | 8.0+ | Business data |
| **Cache / vector store** | Redis | 8.0+ | Committed chat history, quotas, caches and vector indexes |
| **Vector store client** | Jedis | 5.2.0 | Pooled connections to the Redis vector index |
| **Object storage** | Alibaba Cloud OSS | SDK 3.18.1 | Files, paper HTML, avatars |
| **Document processing** | Apache Tika / PDFBox / POI | 3.2.3 / 3.0.7 / 5.4.0 | Bounded text extraction, PDF pages and Office documents |
| **Auth** | JJWT | 0.12.5 | JWT generation and validation |
| **Password hashing** | Argon2id | argon2-jvm 2.11 | Login verification |
| **Real-time** | SseEmitter (Spring MVC) | - | Notification push (Server-Sent Events) |
| **API docs** | springdoc-openapi | 2.5.0 | OpenAPI 3.0 documentation |
| **AOP** | spring-boot-starter-aop | - | Audit log aspect |

### Frontend

Versions come from the [student app lockfile](frontend/package-lock.json) and [admin app lockfile](admin-frontend/package-lock.json). Where versions differ, the student app comes first.

| Category | Technology | Version | Purpose |
|----------|------------|---------|---------|
| **Framework** | Vue | 3.5.31 / 3.5.42 | Reactive UI framework |
| **Build tool** | Vite | 5.4.21 | Dev server, bundling |
| **Language** | TypeScript | 5.9.3 | Type checking |
| **State management** | Pinia | 2.3.1 | Global state |
| **Routing** | Vue Router | 4.6.4 | SPA routing |
| **HTTP** | Axios | 1.14.0 / 1.20.0 | API requests |
| **Markdown** | marked | 18.0.2 | AI replies in the student app |
| **Math** | KaTeX | 0.17.0 | Formulas in questions and answer options in the student app |
| **PWA** | Service Worker | - | Offline cache, installable |

---

## Technical Highlights

> Designs worth exploring in depth during interviews.

### 1. Spring AI Alibaba ReactAgent Multi-Agent Architecture

Three focused agents are managed as Spring beans and routed by scenario:

| Agent | Responsibility | System prompt | Hooks |
|-------|----------------|---------------|-------|
| `chatReactAgent` | General study assistant | Heuristic tutor | SummarizationHook + ModelCallLimitHook |
| `ragReactAgent` | RAG knowledge-base Q&A | KB assistant distinguishing cited vs. uncited answers | RagAgentHook + SummarizationHook + ModelCallLimitHook |
| `simpleReactAgent` | Lightweight tasks (e.g. solving) | Default | None |

**Key design points**:
- **SummarizationHook**: compresses long conversations once the context exceeds 4000 tokens, keeping the latest 20 messages to avoid token overflow while preserving short-term memory.
- **ModelCallLimitHook** limits each agent run to three model calls.
- **Chat history**　Redis stores committed turns in pages of 40 messages. The model receives up to 20 complete earlier turns within 32,000 UTF-16 code units. Regeneration stops at the original question. Temporary checkpoints are released when the request ends.

See [ReactAgentConfig.java](backend/src/main/java/pkqb/config/ReactAgentConfig.java).

### 2. RAG Two-Stage Retrieval (Coarse + Fine Ranking)

Instead of single-stage vector search, the system uses a recall-first, precision-second strategy to reduce retrieval noise:

```
User query
  │
  ▼
Step 1: Coarse ranking (vector search, Redis Vector Store)
        ├─ topK = 20 (wider recall)
        └─ similarityThreshold = 0.5
  │
  ▼
Step 2: Fine ranking (qwen3-rerank semantic re-ranking)
        └─ topN = 5 (descending relevance)
  │
  ▼
Inject into agent context → generate answer
```

**Implementation notes**:
- Coarse ranking uses Spring AI's `VectorStore.similaritySearch()` backed by the Redis vector index.
- Fine ranking calls Alibaba Bailian's `qwen3-rerank` model through the custom [DashScopeRerankService](backend/src/main/java/pkqb/service/DashScopeRerankService.java).
- Graceful degradation: if rerank fails, the top-N items from coarse ranking are returned in their original order.
- **Visibility checks** filter by user and class, then verify current file status, owner and access before reranking published documents.

### 3. Custom Agent Hook Extension

`RagAgentHook` extends `AgentHook` and injects RAG context via `@HookPositions({HookPosition.BEFORE_AGENT})`, decoupling retrieval from agent reasoning:

- The agent itself knows nothing about retrieval, preserving single responsibility.
- Retrieval context travels through `OverAllState` and `RunnableConfig.metadata` during the agent lifecycle.
- `KnowledgeRetrieval` returns authorized sources, file revisions, chunks and optional page numbers. Structured solving produces an answer, explanation and steps in one pass. An optional second review reuses the same evidence.

See [RagAgentHook.java](backend/src/main/java/pkqb/config/RagAgentHook.java).

### 4. Strategy Pattern for Multi-Type Question Parsing

Structured extraction for six question types follows the open/closed principle:

```
QuestionExtractStrategy (interface)
  ├─ SingleChoiceQuestionStrategy      single choice
  ├─ MultipleChoiceQuestionStrategy    multiple choice
  ├─ FillBlankQuestionStrategy         fill in the blank
  ├─ TrueFalseQuestionStrategy         true / false
  ├─ CalculationQuestionStrategy       calculation
  └─ ShortAnswerQuestionStrategy       short answer
```

`QuestionExtractContext` holds all strategies and picks one based on text features. Adding a new question type only requires a new strategy implementation.

### 5. Spaced repetition

The first review is due the day after a mistake. Ease starts at 2.5, falls by 0.2 on a mistake and recovers by 0.1 on a correct review. Its range is 1.3 to 2.5. The first two successful reviews use intervals of one and three days. Later intervals multiply the previous interval by ease and round up, with a 30-day cap. A mistake resets the streak and interval but preserves the cumulative correct count.

| Level | Meaning | Consecutive correct reviews |
|-------|---------|-----------------------------|
| 0 | New | 0 |
| 1 | Learning | 1–2 |
| 2 | Familiar | 3–4 |
| 3 | Mastered | 5 or more, excluded from the due list |

Send the scheduled date in `nextReviewDate`. A duplicate or stale review returns business code 409. The UI then reloads the due list. See [WrongQuestionServiceImpl.java](backend/src/main/java/pkqb/service/impl/WrongQuestionServiceImpl.java).

### 6. Unified SSE Real-Time Communication

Each real-time scenario uses the mechanism that fits it best:

| Scenario | Technology | Rationale |
|----------|------------|-----------|
| AI streaming chat | Fetch + ReadableStream (SSE format) | One-way streaming, custom request headers |
| Real-time notifications | SseEmitter + EventSource | Server push, native browser reconnection |

**Notification SSE details**:
- Endpoint `GET /api/notification/subscribe` (`text/event-stream`) reuses JWT interceptor auth (token priority: header > URL param > cookie)
- Each subscription belongs to one device. Before delivery, the server checks the account, password version, expiry and logout status.
- 25s heartbeat comments (`:ping`) prevent idle timeouts on Nginx and other proxies
- `X-Accel-Buffering: no` disables proxy buffering so events are delivered immediately
- Seven notification types: paper parsing success/failure, HTML generation complete, KB upload success/failure, AI solving complete, system messages
- The browser uses the same-origin HttpOnly cookie for `EventSource`. On reconnect, the latest 100 notifications are merged with live updates by ID.

See [NotificationSseManager.java](backend/src/main/java/pkqb/config/NotificationSseManager.java), [NotificationController.java](backend/src/main/java/pkqb/controller/NotificationController.java) and [useNotifications.ts](frontend/src/composables/useNotifications.ts).

### 7. Security Design

| Area | Approach |
|------|----------|
| **Passwords** | Argon2id hashes. Password changes and admin resets increment `auth_version`. |
| **API key protection** | User API keys encrypted via [ApiKeyEncryptor](backend/src/main/java/pkqb/util/ApiKeyEncryptor.java), never stored in plaintext |
| **Authentication** | [LoginSessions](backend/src/main/java/pkqb/auth/LoginSessions.java) checks JWTs against the active account and session version. Legacy tokens use version zero. |
| **Audit log** | `@AuditLog` annotation + AOP aspect ([AuditLogAspect](backend/src/main/java/pkqb/aspect/AuditLogAspect.java)) |
| **Daily quotas** | Platform chat and knowledge chat allow 10 uses each. Paper and knowledge uploads allow 5 each. Structured solving and optional verification each check the applicable platform chat quota. |
| **Exception handling** | `@RestControllerAdvice` plus the `Result<T>` response envelope |
| **Soft delete** | Papers and questions use a `deleted` flag to avoid accidental data loss |
| **Admin authorization** | Admins sign in at a separate endpoint. The interceptor checks the current database role on each request, so demotion takes effect on the next request. |

### 8. Multi-Channel Model Adapter (Factory Pattern)

`ModelProvider` abstracts model construction per vendor, and `ModelProviderFactory` registers and routes providers by channel. Users can pin each configured model to a channel:

- `DashScopeModelProvider`: Alibaba Cloud Bailian (qwen / deepseek and more), including vision models and the multimodal-generation endpoint;
- `OpenAIModelProvider`: OpenAI-compatible APIs via `base-url`, covering OpenAI, DeepSeek, and Claude-compatible proxies;
- Channels are defined by the `ModelChannel` enum; the model channel is stored in `models.model_channel`, while the user channel lives in `user.model_channel` and is cached in Redis;
- Adding a channel only requires implementing `ModelProvider` and registering it as a Spring bean; callers stay unchanged.
- Personal model validation runs before the write transaction. The write checks `model_config_version`. Agents are invalidated after commit and checked against the database version.
See [ModelProviderFactory.java](backend/src/main/java/pkqb/config/ModelProviderFactory.java).

---

## Database Design

### Core Tables

| Table | Description | Key columns |
|-------|-------------|-------------|
| `class` | Classes | id, class_name |
| `user` | Active accounts, roles and configuration | id, username, student_no, class_id, role, auth_version, model_config_version, deleted |
| `user_api_key` | Encrypted per-channel API keys | user_id, channel, api_key |
| `rubric` | Papers (soft delete) | id, title, create_id, class_id, is_private, question_count, question_version |
| `question` | Questions (soft delete) | id, rubric_id, question_type, options_json, answer, explanation |
| `question_resource` | Question assets | images for questions, options, and answers |
| `file` | Knowledge originals and HTML exports | user_id, rubric_id, source_version, minio_key, is_private, processing_status, export_active |
| `models` | Per-user model config | id, user_id, model_name, model_type, model_channel, multi_model, enable_thinking |
| `wrong_question` | Practice snapshots and review schedules | source_version, resource_snapshot_json, next_review_date, consecutive_correct, mastery_level |
| `wrong_attempt` | Answer submission receipts | user_id, attempt_id, request_digest |
| `upload_admission` | Upload admission lock | id |
| `processing_task` | Durable jobs, leases and drafts | task_id, kind, request_id, status, attempt, lease_until, expire_time |
| `notification` | Notifications | id, user_id, task_id, type, is_read |
| `audit_log` | Audit log | operation records |

[V4](backend/src/main/resources/db/migration/V4__learning_workspace.sql) adds 19 tables for membership, teacher roles, revisions, practice, review, drafts, collections, assignments, retests and reporting.

- For an empty database, run only [schema.sql](backend/src/main/resources/db/schema.sql). It creates all 33 tables.
- Back up existing data. Follow the [upgrade guide](docs/修复与升级说明.md), apply [V2](backend/src/main/resources/db/migration/V2__repair_rubric_review_and_uploads.sql) if needed, and resolve all three [V3](backend/src/main/resources/db/migration/V3__durable_tasks_and_snapshots.sql) preflight checks before finishing V3. Databases already at V3 need only [V4](backend/src/main/resources/db/migration/V4__learning_workspace.sql).

---

## Project Structure

```
PKQB/
├── backend/                          # Backend service
│   ├── src/main/java/pkqb/
│   │   ├── PkqbApplication.java      # Entry point
│   │   ├── auth/                     # Sessions and device logout
│   │   ├── paper/                    # Paper access, images and answer rules
│   │   ├── documents/                # Publication, exports, uploads and parsing
│   │   ├── chat/                     # Streaming and history windows
│   │   ├── ai/                       # Model selection and solving
│   │   ├── knowledge/                # Indexing, retrieval and evidence
│   │   ├── controller/               # HTTP endpoints, including membership and reports
│   │   │   └── admin/                # Admin sign-in, accounts and classes
│   │   ├── classroom/                # Membership, teacher grants and assignments
│   │   ├── practice/                 # Practice, bank, reviews and retests
│   │   ├── insights/                 # Learning and solution metrics
│   │   ├── service/                  # Business services
│   │   │   ├── impl/                 # Implementations
│   │   │   └── strategy/             # Strategy pattern (question parsing)
│   │   ├── config/                   # Configuration (AI/model channels/SSE/Redis/OSS/Swagger)
│   │   ├── tool/                     # AI tools (ImageViewTool)
│   │   ├── interceptor/              # Interceptors (JWT/Log/Admin)
│   │   ├── aspect/                   # AOP aspect (audit log)
│   │   ├── annotation/               # Custom annotations (@AuditLog)
│   │   ├── mapper/                   # MyBatis-Plus mappers
│   │   ├── pojo/                     # Entities and DTOs
│   │   │   ├── entity/               # Database entities
│   │   │   ├── dto/                  # API data structures
│   │   │   └── vo/                   # Response projections
│   │   ├── enums/                    # Enums (question types/model types/model channels)
│   │   ├── common/                   # Shared classes (Result/constants)
│   │   └── util/                     # Utilities (JWT/Argon2id/ApiKeyEncryptor)
│   └── src/main/resources/
│       ├── application.yml           # Main config (MySQL/Redis/OSS/model channels/timeouts & parse limits)
│       ├── application-prod.yml      # Production overrides
│       ├── db/migration/             # Incremental database migrations
│       └── templates/                # Paper HTML templates
│
├── frontend/                         # Student app
│   ├── src/
│   │   ├── views/                    # Student pages
│   │   │   ├── Home.vue
│   │   │   ├── Login.vue / Register.vue
│   │   │   ├── Today.vue             # Study plan
│   │   │   ├── StudyRoom.vue         # Practice and summaries
│   │   │   ├── RetestRoom.vue        # Delayed retests
│   │   │   ├── Teaching.vue          # Assignments and reports
│   │   │   ├── Library.vue           # Personal, class, bank and draft views
│   │   │   ├── RubricUpload.vue      # Paper upload
│   │   │   ├── AIChat.vue            # AI chat
│   │   │   ├── RAGChat.vue           # RAG Q&A
│   │   │   ├── KBUpload.vue          # Knowledge-base upload
│   │   │   ├── WrongQuestionBook.vue # Wrong questions
│   │   │   └── Settings.vue          # Profile and model settings
│   │   ├── components/               # ExamPlayer, ChatWorkspace, settings and uploads
│   │   ├── composables/              # Chat, practice, upload and notification state
│   │   ├── stores/                   # Pinia stores
│   │   ├── api/                      # Axios wrapper and API definitions
│   │   ├── router/                   # Routes
│   │   └── types/                    # TypeScript types
│   └── public/                       # Static assets (PWA manifest/sw.js)
│
├── admin-frontend/                   # Admin app (standalone)
│   └── src/
│       ├── views/                    # Sign-in, accounts, classes, approvals and reports
│       ├── components/               # Shared components (ToastContainer)
│       ├── composables/              # Composables (useToast)
│       ├── stores/                   # Pinia stores (auth)
│       ├── api/                      # Axios wrapper and admin API definitions
│       ├── router/                   # Routes (with auth guard)
│       └── types/                    # TypeScript types
│
└── docs/                             # Architecture, regression and upgrade guides
    ├── 学习工作台.md
    ├── 架构与回归.md
    └── 修复与升级说明.md
```

---

## Quick Start

### Requirements

| Dependency | Version |
|------------|---------|
| Java | 17+ |
| Node.js | 20+ |
| Maven | 3.8+ |
| MySQL | 8.0+ |
| Redis | 8.0+ |
| Alibaba Cloud OSS | Bucket provisioned (other compatible object storage also works) |

### 1. Prepare Infrastructure

```bash
# Start MySQL and Redis (Docker example)
docker run -d --name mysql -p 3306:3306 -e MYSQL_ROOT_PASSWORD=your_password mysql:8.0
docker run -d --name redis -p 6379:6379 redis:8.0
```

Object storage uses Alibaba Cloud OSS, so no local service is needed. Configure the `aliyun-oss` endpoint, AccessKey, and bucket name in `application.yml`.

### 2. Initialize the Database

```bash
# Create the database
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS pkqb DEFAULT CHARSET utf8mb4"

# For empty databases only
mysql -u root -p pkqb < backend/src/main/resources/db/schema.sql
```

> Upgrade existing databases to V4 following the [migration guide](docs/修复与升级说明.md). The schema has no seed accounts or classes. Register a personal account, have an authorized operator verify the first administrator and set `role=1`, then create classes as needed.

### 3. Start the Backend

```bash
cd backend
# Edit src/main/resources/application.yml with MySQL/Redis/OSS/DashScope settings;
# for OpenAI-compatible channels, also set pkqb.ai.openai.base-url and PKQB_AI_OPENAI_KEY
mvn spring-boot:run
```

The backend runs at http://localhost:5555 and the API docs are at http://localhost:5555/swagger-ui.html.

### 4. Start the Student Frontend

```bash
cd frontend
npm ci
npm run dev
```

The student app defaults to http://localhost:3000.

### 5. Start the Admin Frontend

```bash
cd admin-frontend
npm ci
npm run dev
```

The admin app runs at http://localhost:3001. Use an existing account with `role=1`.

---

## API Overview

The tables list key REST endpoints. Swagger UI provides request details. The [workspace guide](docs/学习工作台.md) explains practice, retests and reporting.

| Endpoint | Method | Purpose |
|---|---|---|
| `/api/learning/today` | GET | Resume practice, reviews, assignments and suggestions |
| `/api/practice/sessions` | POST | Start or resume a practice session |
| `/api/learning/drafts` | GET/POST | Read or save private proofreading drafts |
| `/api/learning/bank` | GET/POST | Personal question bank |
| `/api/learning/retests/visit` | POST | Read the retest schedule and record a return |
| `/api/membership/applications` | POST | Request classroom membership |
| `/api/teaching/assignments` | GET/POST | List and publish teacher assignments |

### Authentication

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/auth/register` | POST | Register |
| `/api/auth/login` | POST | Log in |
| `/api/auth/logout` | POST | Log out |

### User

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/user/username` | PUT | Update username |
| `/api/user/password` | PUT | Change password |
| `/api/user/avatar/upload-path` | GET | Request an avatar upload path |
| `/api/user/avatar` | PUT | Update the avatar |

### API Keys and Models

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/apikey` | POST/DELETE | Pass `channel` when saving or deleting one key. Pass `all=true` to clear all channels |
| `/api/apikey/status` | GET | API key status |
| `/api/apikey/model` | POST/PUT/DELETE | Create, edit or delete a model for a channel |
| `/api/apikey/model/main` | PUT | Set main model |

> The default providers are `dashscope`, `openai` and `deepseek`. The `channels` list from `/api/apikey/status` identifies installed providers and their `vision` capability.

### Question Bank

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/rubric/share-class` | GET | Current eligible class |
| `/api/rubric/add-rubric` | POST | Create a paper and verify its sharing class |
| `/api/rubric/my` | GET | My papers |
| `/api/rubric/public` | GET | Public papers |
| `/api/rubric/{id}/questions` | GET | Get questions |
| `/api/rubric/{id}/questions/snapshot` | GET | Read the questions and their version |
| `/api/rubric/{id}/questions/append` | POST | Append up to 100 questions per request |
| `/api/rubric/update` | PUT | Update paper |
| `/api/rubric/{id}` | DELETE | Delete paper |
| `/api/rubric/batch` | DELETE | Batch delete papers |
| `/api/rubric/{id}/questions/batch` | POST | Save questions with the snapshot `version` and existing question IDs |
| `/api/rubric/generate-html` | POST | Generate paper HTML |
| `/api/rubric/upload-image` | POST | Upload question image |

### Files

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/files/my` | GET | My files |
| `/api/files/class/public` | GET | Class public files |
| `/api/files/download/{id}` | GET | Download file |
| `/api/files/{id}` | DELETE/PUT | Delete / update file |
| `/api/files/batch` | DELETE | Batch delete files |

### AI Chat

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/ai/query` | POST | Multi-agent chat (SSE streaming) |
| `/api/ai/rag-query` | POST | RAG Q&A (SSE streaming) |
| `/api/ai/add-documentsFile` | POST | Upload documents to the knowledge base |
| `/api/ai/handle-rubricFile` | POST | Parse paper files with image recognition |
| `/api/ai/kb-upload-task/{taskId}` | GET | Check knowledge file upload status |
| `/api/ai/rubric-parse-task/{taskId}` | GET | Check paper parsing status |
| `/api/ai/tasks/recent` | GET | Recent jobs for `kind=PAPER` or `KNOWLEDGE` |
| `/api/ai/handle-rubricFile-local` | POST | Parse a paper locally |
| `/api/ai/solutions` | POST | Structured answer, explanation and step array |
| `/api/ai/ai-solve` | POST | Legacy string response |
| `/api/ai/history/page` | GET | Load earlier messages using `before` and `anchor` |
| `/api/ai/get-historyList` | GET | Chat history list |
| `/api/ai/get-history-by-sessionId` | GET | Messages of a session |
| `/api/ai/delete-history` | DELETE | Delete a session |
| `/api/ai/delete-messages` | DELETE | Delete by position and message ID |
| `/api/ai/usage` | GET | AI usage statistics |

> Defaults are 50 MB per file, 300 PDF pages, 2 million extracted characters and 200 text chunks per paper. Finished job results remain available for two hours. Explicitly saved drafts persist separately. Students may retain a private source file up to 20 MiB for 30 days.

### Wrong Questions

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/wrong-question` | POST | Validate `version` and deduplicate by `attemptId` |
| `/api/wrong-question/list` | GET | Filter by paper, repeated mistakes or paused reviews |
| `/api/wrong-question/today-review` | GET | Today's review queue |
| `/api/wrong-question/review` | POST | Submit review result (updates modified SM-2 parameters) |
| `/api/wrong-question/stats` | GET | Wrong-question statistics |
| `/api/wrong-question/{id}` | DELETE | Delete a wrong question |
| `/api/wrong-question/batch` | DELETE | Remove multiple mistakes using an array of mistake IDs in the request body |

### Notifications

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/notification/subscribe` | GET | SSE notification subscription |
| `/api/notification/list` | GET | List notifications. The client counts unread items using `isRead`. |
| `/api/notification/clear` | POST | Clear the current user’s notifications |
| `/api/notification/read/{id}` | PUT | Mark as read |
| `/api/notification/read-all` | PUT | Mark all as read |
| `/api/notification/{id}` | DELETE | Delete notification |

### Admin (requires role=1, enforced by AdminInterceptor)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/admin/auth/login`, `/api/admin/auth/logout` | POST | Sign in or revoke the current admin token |
| `/api/admin/membership/applications` | GET | Pending membership requests |
| `/api/admin/membership/teachers` | GET/PUT | List, grant or revoke class teacher permissions |
| `/api/admin/learning/overview` | GET | Aggregate metrics for 7, 30 or 90 days |
| `/api/admin/user/page` | GET | Paginated accounts (filter by keyword/class/role) |
| `/api/admin/user` | POST | Create account (with initial password) |
| `/api/admin/user/{id}` | PUT | Update account (username/student no/class/role) |
| `/api/admin/user/{id}` | DELETE | Delete account (logical delete, deleted=1) |
| `/api/admin/user/{id}/password` | PUT | Reset password |
| `/api/admin/class` | GET/POST | List all classes / create class |
| `/api/admin/class/{id}` | PUT/DELETE | Update / delete class (physical delete, rejected if referenced) |

---

## Deployment

### Development

```bash
# Terminal 1: backend
cd backend && mvn spring-boot:run

# Terminal 2: student frontend
cd frontend && npm run dev

# Terminal 3: admin frontend
cd admin-frontend && npm run dev
```

### Production

1. **Build the frontends**:

```bash
# From the repository root. Omit --base=/admin/ for an admin app on its own domain root.
npm --prefix frontend run build
npm --prefix admin-frontend run build -- --base=/admin/
```

2. Serve the contents of `frontend/dist/` from `/srv/pkqb/www/` and the contents of `admin-frontend/dist/` from its `admin/` subdirectory. Both apps use `/api/`. This example assumes upstream TLS termination.

```nginx
server {
    listen 80;
    server_name your-domain.com;

    # Allow room for multipart fields in addition to the 50 MB file.
    client_max_body_size 52m;

    root /srv/pkqb/www;
    location = /admin { return 301 /admin/; }
    location /admin/ {
        try_files $uri $uri/ /admin/index.html;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }

    # Backend API proxy
    location /api/ {
        proxy_pass http://backend:5555;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        # SSE: disable buffering and extend read timeout
        proxy_buffering off;
        proxy_read_timeout 86400;
        proxy_set_header Connection "";
        proxy_http_version 1.1;
    }
}
```

3. **Deploy the backend**: build the JAR and run it

```bash
cd backend
mvn clean package -DskipTests
java -jar target/pkqb-0.0.1-SNAPSHOT.jar
```

### Deployment Notes

1. Initialize an empty database with `db/schema.sql`. For existing data, [upgrade to V4](docs/修复与升级说明.md) and check active accounts, exports and all 19 new tables.
2. **SSE proxy settings**: set `proxy_buffering off` and extend `proxy_read_timeout` when reverse-proxying the API, otherwise notification streams are buffered and delayed or dropped.
3. **HTTPS**: SSE works over plain HTTP and adapts to `https://` automatically; no extra configuration needed.
4. **Model and OSS credentials**: the default channel is Alibaba Cloud Bailian and needs `Spring_ai_alibaba`; OpenAI-compatible channels need `PKQB_AI_OPENAI_KEY` and `pkqb.ai.openai.base-url`; object storage needs `AccessKey_ID`, `AccessKey_Secret`, and the bucket name.
5. **Upload size**　Allow 50 MB per file and 52 MB per request for multipart headers and form fields. Set the reverse proxy limit to 52 MB.
