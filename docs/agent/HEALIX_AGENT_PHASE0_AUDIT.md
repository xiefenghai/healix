# Healix Agent Phase 0：现有架构审计与目标映射

> 对照文档：`docs/agent/HealixAgent架构重构技术设计文档.md`（v1.0）  
> 审计日期：2026-12-02  
> 范围：只读代码。未改 Java、配置、数据库、Prompt、前端。  
> 状态用词：**已实现** / **部分实现** / **未实现** / **待确认**

---

## 0. 结论先行

v1.0 的方向在当前代码上可以落地，而且不需要自写 ReAct 循环。LangChain4j 0.35 已经提供两个拦截点：

- `AiServices.builder().toolProvider(ToolProvider)`：每次调用 Agent 时取一次工具集，可以按 Agent 类型和当前身份过滤。
- `ToolProvider` 返回的 `Map<ToolSpecification, ToolExecutor>`：每个 `ToolExecutor` 可以包一层，在工具执行前后做预算、去重、校验和 Trace。

所以 Harness 的落点是**一个包住现有 `@Tool` 方法的执行器**，加上一个**每轮请求一份的执行上下文**。`StaffReActRunner`、`PatientReActRunner` 继续作为两个 Agent 的入口；两个 `*TurnContext` 继续承担 ThreadLocal，但身份和预算改为引用统一的 `AgentExecutionContext`。

有三处 v1.0 的建议需要按代码调整，详见第 5 节：

1. 单工具 10 秒、总执行 30 秒的默认值不适用于 B 端。`generateCarePlan` 等工具内部还要跑一次最长 180 秒的流式生成。
2. 现有工具调用有两条路：模型选工具时经过 AiServices；芯片强制和 C 端预取是**直接调用 Java 方法**，不经过 AiServices。Harness 必须两条路都接上，否则「所有工具调用经过统一执行控制」做不到。
3. C 端患者能看到 `GROUNDING_FAIL` 的问题是 v1.0 归到 Phase 2 的事实校验，但它现在就在线上影响患者。建议单独作为 P0 处理，不等 Phase 2。

---

## 1. 当前架构审计报告

### 1.1 有几条 Agent 链路

| 链路 | 入口 | 使用方 | 状态 |
| --- | --- | --- | --- |
| B 端健管师智能体 | `POST /api/b/v1/agent/chat`、`/chat/stream`（`BAgentController`） | 健管师驾驶舱 | 主路径 |
| C 端健管助手（新） | `POST /api/c/v1/me/assistant/sessions/{id}/messages`、`/stream`（`CAssistantController`） | `frontend-user/src/shared/assistant/assistant-api.ts` | 主路径 |
| C 端旧管家 | `POST /api/c/v1/agent/chat`（`CPortalController` → `HealthAgentService`） | `frontend-user` 中未找到调用 | 仍挂载；`docs/design/HEALIX_AI_HEALTH_ASSISTANT_TECHNICAL_DESIGN.md` 写明先不动 |

B 端工具内部还会触发不经过 ReAct 的模型调用：方案生成与修订、识单、报告点评、随访摘要、饮食识别、业务问答。

### 1.2 当前架构图

```mermaid
flowchart TB
    subgraph Model["LangChain4j 0.35 / DeepSeek（OpenAI 兼容）"]
        CM["healixChatModel<br/>OpenAiChatModel 90s"]
        SM["healixStreamingChatModel<br/>120s"]
    end

    subgraph B["B 端"]
        BC["BAgentController"] --> GW["StaffAgentGateway<br/>鉴权 配额 会话 日志"]
        GW --> SR["StaffReActRunner"]
        SR -- 芯片强制 / 回落：直接调用方法 --> ST
        SR -- 软入口 --> SA["StaffCockpitAgent<br/>AiServices + @SystemMessage"]
        SA -- tools(bean) --> ST["StaffAgentTools<br/>13 个无参 @Tool"]
        ST --> H["handler / generator<br/>LlmClient + SKILL.md"]
        ST -.-> STC["StaffAgentTurnContext<br/>ThreadLocal"]
    end

    subgraph C["C 端（新）"]
        CC["CAssistantController"] --> PF["PatientAssistantFacade<br/>归属 输入检查 配额 回答检查 审计"]
        PF --> PR["PatientReActRunner"]
        PR -- 预取 / 回落：直接调用方法 --> PT
        PR -- 有模型 --> PA["PatientAssistantAgent<br/>AiServices + @SystemMessage"]
        PA -- tools(bean) --> PT["PatientAssistantTools<br/>4 个无参 @Tool"]
        PT --> CB["AssistantContextBuilder<br/>→ AssistantFactSheet"]
        PT -.-> PTC["PatientAssistantTurnContext<br/>ThreadLocal"]
        PF --> RG["AssistantReplyGuard"]
    end

    subgraph Old["C 端旧管家"]
        CP["CPortalController /agent/chat"] --> HS["HealthAgentService"]
        HS --> IR["IntentRouter 关键词"]
        HS --> PB["PatientBizTools / HealthTools"]
    end

    SA --> CM
    PA --> CM
    H --> SM
    HS --> CM
```

两个 AiServices 都在 `StaffCockpitAgentConfig` 中注册，均为 `.chatLanguageModel(...)` + `.tools(bean)`。没有 `chatMemory`、`toolProvider`、`moderationModel`。

### 1.3 执行流程

```mermaid
sequenceDiagram
    participant U as 健管师
    participant BC as BAgentController
    participant GW as StaffAgentGateway
    participant R as StaffReActRunner
    participant A as StaffCockpitAgent
    participant T as StaffAgentTools
    U->>BC: message + peopleId? + capabilityHint
    BC->>GW: AgentChatCommand（tenant/org/staff 来自 JWT）
    GW->>GW: assertStaffCanAccessPeople / AiUsageGuard / 会话 / Redis 短窗
    GW->>R: run(cmd, history, forced?)
    alt 硬芯片或带图
        R->>T: 直接调用方法
    else 软入口
        R->>A: handle(信封)
        A->>T: 模型选工具（LangChain4j 循环）
    end
    T-->>R: 结构化草稿写入 TurnContext
    R-->>GW: AgentResponse
    GW->>GW: 机构会话能力改写 / 落库 / persistLog
```

```mermaid
sequenceDiagram
    participant U as 患者
    participant CC as CAssistantController
    participant F as PatientAssistantFacade
    participant R as PatientReActRunner
    participant A as PatientAssistantAgent
    participant T as PatientAssistantTools
    U->>CC: content + clientMsgId + topic
    CC->>F: accountId / peopleId 来自 JWT
    F->>F: assertOwned / InputGuard / DailyCap / AiUsageGuard
    F->>R: run
    R->>T: prefetch（topic 或关键词，直接调用）
    R->>A: handle(信封 + 预取摘要)
    A->>T: 模型可再次选工具
    R-->>F: draft + FactSheet + toolTrace
    F->>F: AssistantReplyGuard
    alt GROUNDING_FAIL
        F-->>U: 正文清空，SSE error「回答未通过数据核对，请重试」
    else 通过
        F-->>U: replace 正文
    end
    F->>F: finishAssistant / saveAudit
```

### 1.4 核心类和职责

| 类 | 位置 | 职责 |
| --- | --- | --- |
| `BAgentController` | `health-app/.../web/b/agent/` | B 端 HTTP；`toCommand` 从 `SecurityUtils` 取 tenant / org / staff |
| `StaffAgentGateway` | `health-agent/.../gateway/` | `doChat`：患者访问校验、配额、会话、调用 Runner、`persistLog` |
| `AgentCapability` | `.../gateway/` | 芯片枚举；`fromHint` 区分硬芯片和软入口 |
| `StaffReActRunner` | `.../react/` | `runForced` / `invokeNamed` 直接调工具；`runPlanner` 走 AiServices |
| `StaffCockpitAgent` | `.../react/` | B 端选工具规则（`@SystemMessage`） |
| `StaffCockpitAgentConfig` | `.../react/` | 两个 AiServices Bean |
| `StaffAgentTools` | `.../react/` | 13 个 `@Tool`，全部无参，身份读 ThreadLocal |
| `StaffAgentTurnContext` | `.../react/` | 命令、会话、历史、SSE、结构化结果 |
| handler / generator | `.../handler/`、`careplan/`、`ocr/`、`report/`、`followup/`、`diet/` | 办事逻辑与第二次模型调用 |
| `CAssistantController` | `health-app/.../web/c/assistant/` | C 端 HTTP；`peopleId()` = `requirePatientId()` |
| `PatientAssistantFacade` | `.../assistant/` | `send`：输入检查、配额、Runner、`AssistantReplyGuard`、`saveAudit` |
| `PatientReActRunner` | `.../assistant/react/` | `prefetch`、`runPlanner`、`runFallback`、`buildEnvelope` |
| `PatientAssistantAgent` | `.../assistant/react/` | C 端选工具规则 |
| `PatientAssistantTools` | `.../assistant/react/` | 4 个无参 `@Tool`，只读 |
| `PatientAssistantTurnContext` | `.../assistant/react/` | 身份、topic、toolTrace、累积 `AssistantFactSheet` |
| `AssistantContextBuilder` | `.../assistant/` | 按意图加载事实切片（名称与 v1.0 的 ContextBuilder 不同义，见 2.1） |
| `AssistantFactSheet` / `EvidenceFact` | `.../assistant/model/`、`health-core/.../assistant/dto/` | 切片事实 |
| `AssistantInputGuard` / `AssistantReplyGuard` | `.../assistant/` | 输入禁句；输出禁句 + 数字接地 |
| `SafetyValidator` | `.../safety/` | 运动血糖、过敏原、`ComplianceText.filter` |
| `AssistantPromptComposer` | `.../assistant/` | 读 `patient-assistant/SKILL.md`，只用于审计哈希 |
| `LlmClient` | `.../llm/` | 非 ReAct 的 chat / stream / 识图 |
| `SkillMarkdown` | `.../support/` | Skill 加载与 `{{KEY}}` 替换 |
| `AiUsageGuard` / `PatientAssistantDailyCap` | `.../support/`、`.../assistant/` | 租户月配额、账号日限额 |
| `AssistantAccessGuard` | `health-core/.../assistant/service/` | 账号仍持有就诊人卡片；`isInCare` |
| `ArchiveAccessService` | `health-core/.../archive/service/` | 患者属于租户且在本机构 ACTIVE 入组 |
| `AgentConversationService` / `StaffSessionStore` | `.../memory/` | B 端 MySQL 会话 / Redis 10 轮短窗 |
| `AssistantConversationService` | `health-core/.../assistant/service/` | C 端 MySQL 会话、`recentTurns`、`saveAudit` |
| `HealthAgentService` / `IntentRouter` | `.../service/`、`.../planner/` | 旧 C 端关键词管家 |
| `GlobalExceptionHandler` | `health-app/.../web/` | HTTP 层统一异常 |

### 1.5 技术依赖与 LangChain4j

| 项 | 结论 | 证据 |
| --- | --- | --- |
| 版本 | **0.35.0** | `backend/pom.xml` `langchain4j.version`，`langchain4j-bom` |
| 制品 | `langchain4j`、`langchain4j-open-ai` | `health-agent/pom.xml` |
| 模型 | DeepSeek，OpenAI 兼容 | `AgentLlmConfig.healixChatModel` / `healixStreamingChatModel` |
| 模型超时 | 非流式 90s；流式 120s；`LlmClient.streamChat` 另等 180s | `AgentLlmConfig`、`LlmClient` |
| 无 Key | 不建模型 Bean，Runner 回落 | `@ConditionalOnExpression(KEY_READY)`、`ObjectProvider` |
| Java | 21 | `backend/pom.xml` |

0.35 已有、可直接复用的能力（从本地 jar 的 `javap` 确认）：

| 能力 | API | 本项目是否使用 |
| --- | --- | --- |
| 按请求提供工具 | `AiServices.toolProvider(ToolProvider)`；`ToolProviderRequest(chatMemoryId, userMessage)` | 未使用 |
| 自定义工具执行器 | `AiServices.tools(Map<ToolSpecification, ToolExecutor>)`；`ToolExecutor.execute(request, memoryId)` | 未使用 |
| 从 Bean 生成工具描述 | `ToolSpecifications.toolSpecificationsFrom(Object)` | 未使用（AiServices 内部用） |
| 工具执行记录 | `Result.toolExecutions()`、`Result.tokenUsage()` | 未读取 |
| 模型请求监听 | `OpenAiChatModel.builder().listeners(List<ChatModelListener>)` | 未使用 |
| 模型重试 | `OpenAiChatModel.builder().maxRetries(...)` | 未显式设置 |

0.35 的限制：

- `tools(...)` 与 `toolProvider(...)` **只能二选一**（`AiServices` 中的报错文案：`Either the tools or the tool provider can be configured, but not both!`）。
- 顺序工具调用上限 **100**，写死在 `DefaultAiServices$1`（`bipush 100`，文案 `exceeded %s sequential tool executions`），没有 builder 配置项。
- `DefaultToolExecutor` 捕获 `InvocationTargetException`，把异常信息当作工具结果交还模型；自定义 `ToolExecutor` 抛出的异常会直接从 `handle()` 抛出。前者用于「工具失败但让模型继续」，后者可用于「预算耗尽，中断本轮」。

### 1.6 C/B 现有差异

| | B 端 | C 端（新） | C 端旧管家 |
| --- | --- | --- | --- |
| 模型角色 | 选工具；结果多为草稿卡片 | 选工具并写患者可见正文 | 关键词选工具后写短回复 |
| 工具 | 13 个，含生成草稿 | 4 个只读 | `IntentRouter` 分支，无 `@Tool` |
| 写入 | 方案草稿、报告点评草稿、单据图片落库；发布与建档走确认按钮 | 不写健康数据 | 确认卡（`/agent/cards/*`） |
| 事实 | 快照 JSON 与文本摘要 | `AssistantFactSheet` | 工具文本 |
| 回答检查 | 无 | `AssistantReplyGuard` | `SafetyValidator` |
| 会话 | MySQL + Redis 10 轮 | MySQL，最多 3 轮已完成问答 | Redis 3 轮 |
| 审计 | `agent_interaction_log` | `c_ai_turn_audit` | `agent_interaction_log`（`AgentTypeEnum.PATIENT`） |

---

## 2. 设计文档十二个评审问题（T1–T12）

| 编号 | 结论 | 依据 |
| --- | --- | --- |
| T1 LangChain4j 版本与拦截 | **0.35.0，具备拦截点**。工具前后可通过自定义 `ToolExecutor` 拦截；模型前后可通过 `ChatModelListener` 观测 | 见 1.5 |
| T2 ReAct 实现方式 | **AiServices + 原生 Tool Calling**，外面包一层自定义 Runner（芯片、预取、回落） | `StaffCockpitAgentConfig`、两个 Runner |
| T3 按请求动态提供工具 | **库支持，项目未使用**。现在是启动时 `.tools(bean)` 全量注册 | 同上 |
| T4 调用前后统一验证 | **未实现**。检查写在各 `@Tool` 方法开头；直接调用路径也没有包装 | `StaffAgentTools` 的 `ERROR:` 分支 |
| T5 执行预算 | **部分实现**。只有库内 100 步、模型 HTTP 超时、SSE 超时。无工具次数、无总时限、无去重、无 Token 预算 | 1.5 |
| T6 身份来源 | **已实现**，详见 3.1 | `SecurityUtils`、`AssistantAccessGuard`、`ArchiveAccessService` |
| T7 会话历史 | **已实现，两端不同**。B：`AgentConversationService` 落 MySQL，`StaffSessionStore` Redis 10 轮，信封取最后 4 轮每条截 200 字。C：`AssistantConversationService.recentTurns(…, 3)`，只取已完成问答 | 对应类 |
| T8 Prompt 管理 | **部分实现**。选工具规则在 Java 注解；办事 Skill 在 `resources/skills/**`，由各调用方读取；C 端 Skill 只进审计哈希；只有 C 端审计有 `promptVersion` | `AssistantPromptComposer`、`SkillMarkdown` |
| T9 traceId 与轨迹 | **未实现 traceId**。代码中没有 `MDC` 或 traceId；日志配置中未找到 `%X{}`。工具轨迹只有 C 端 `toolTrace` 名字列表 | 全仓检索 |
| T10 异常处理 | **部分实现**。HTTP 层有 `GlobalExceptionHandler`。B：`StaffReActRunner` 捕获后返回 `"处理失败：" + e.getMessage()`，`StaffAgentGateway.streamChat` 推送 `e.getMessage()`，原始异常文本会到前端。C：`BusinessException` 原样，其他异常统一为 `LLM_ERROR` | 对应方法 |
| T11 C/B 隔离 | **工具、Prompt、会话已隔离**（不同 Bean、不同注解、不同表）。**模型 Bean 与配置类共用**；C 端 Runner 刻意照抄 B 端结构 | `StaffCockpitAgentConfig` |
| T12 B 端写入确认 | **部分实现**。方案发布、报告发布、建档、单据入库通过 `AgentAction` 按钮走独立接口；但方案草稿（`CarePlanAgentService.generateStream` / `reviseStream`）、报告点评草稿（`HealthReportService.saveNarrativeDraft`）、单据图片（`ImageFileService.save`）在工具执行中直接落库。`CreateArchiveHandler.doCreate` 会调 `createArchive`，但本类内未找到调用点，**是否有其他调用路径待确认** | handler 源码 |

---

## 3. 七项 Harness 能力逐项对照

### 3.1 Context Management —— 部分实现

| v1.0 要求 | 现状 |
| --- | --- |
| 每次请求一份执行上下文 | **已实现**（两份）：`StaffAgentTurnContext.open/close`、`PatientAssistantTurnContext.open/close`，`finally` 中清理 |
| 统一 `AgentExecutionContext` | **未实现**：两个类字段不同，没有 traceId、budget、state |
| 身份由服务端确定 | **已实现**：B 的 tenant/org/staff 来自 JWT；C 的 account/patient 来自 JWT，`assertOwned` 每次重查卡片 |
| 不信模型给的身份 | **已实现（结构性）**：所有 `@Tool` 方法无参数，模型无法传入 `peopleId` |
| B 端 `peopleId` | 来自请求体（健管师选患者），经 `assertStaffCanAccessPeople` 校验同租户且本机构 ACTIVE 入组。机构会话可为空 |
| ID 类型 | v1.0 示例为 `Long`；项目全部是 `String`（32 位雪花）。**以项目为准** |
| `institutionId` | 项目中叫 `orgId`（`SecurityUtils.requireCurrentOrgId()`） |
| 按需加载 | **C 端已实现**：`AssistantContextBuilder.build(…, intent)` 按意图取切片。**B 端部分**：问答一次加载焦点快照与档案摘要 |
| `PatientContextBuilder` / `StaffContextBuilder` | **未实现为独立类**。职责分散在 `CAssistantController.toCommand` + `PatientAssistantFacade.send`，以及 `BAgentController.toCommand` + `StaffAgentGateway.doChat` |

命名冲突：现有 `AssistantContextBuilder` 实际是**事实加载器**，对应 v1.0 的 FactSet 来源，而不是 v1.0 的 `AgentContextBuilder`。

### 3.2 Tool Registry —— 部分实现

| v1.0 要求 | 现状 |
| --- | --- |
| C/B 工具隔离 | **已实现**：两个 Bean 分别注册到两个 AiServices |
| 按身份过滤可见工具 | **未实现**：B 端无患者时，模型仍能看到方案/识单等工具，靠方法内 `ERROR:` 拒绝 |
| 工具元数据（只读、需确认、超时、启用） | **未实现**。只有 `AgentCapability` 的 `label` / `enabled`，且对应芯片，不对应 `@Tool` 方法 |
| 写入工具二次业务校验 | **部分实现**：业务服务内部有校验（如 `ArchiveAccessService`），未在工具层统一声明 |
| Registry 不是权限边界 | **符合**：领域查询仍调 `assertOwned` / `assertStaffCanAccessPeople` |

### 3.3 Execution Control —— 部分实现

| 控制项 | 现状 |
| --- | --- |
| 最大 ReAct 轮数 | 仅库内 100 次顺序工具调用，不可配置 |
| 最大工具调用次数 | 未实现 |
| 单工具超时 | 未实现。B 端工具内部模型调用最长等待 180s |
| 总执行超时 | 未实现。外层只有 SSE 超时（B 120s / C 180s） |
| 重复调用检测 | 未实现。C 端 `prefetch` 之后模型可以再调同一工具，各查一次库 |
| 有限重试 | 未显式设置 `maxRetries`；库默认值待确认 |
| 工具异常统一处理 | 部分：B 端 `ERROR:` 约定 + Runner 捕获；C 端工具捕获后返回 `ERROR: 暂时取不到数据` |
| 降级 | 已实现：无模型或模型异常时两端均有回落 |
| 执行状态 | C 端消息有 `PENDING/STREAMING/COMPLETED/FAILED/BLOCKED`；没有执行级状态机 |

因为工具全部无参，「`toolCode + 规范化参数`」的指纹在当前代码里就是 `toolCode`。

### 3.4 Verification —— 部分实现

| 阶段 | 现状 |
| --- | --- |
| ToolCallValidator | **未实现为统一层**。患者是否已选、是否带图写在各工具方法里；预算、可见性无人检查 |
| ToolResultValidator | **未实现为统一层**。C 端切片有 `OK/EMPTY/STALE/SKIPPED/ERROR`，`addTrends` 跳过无值记录（不会把缺失变成 0）。B 端无 |
| AgentReplyGuard | **C 端部分实现**：`AssistantReplyGuard` 拦诊断/改药句式、对数字做白名单接地。问题：接地只比对数字串，派生值必然失败；失败时清空正文并把内部码给到患者。**B 端未实现** |
| 安全链 | `SafetyValidator`：C 端新旧两条链都用；B 端 ReAct 不经过 |

### 3.5 FactSet —— 部分实现

现有 `AssistantFactSheet` + `EvidenceFact` 与 v1.0 的 `FactSet` + `AgentFact` 基本对得上：

| v1.0 `AgentFact` | 现有 `EvidenceFact` / 切片 |
| --- | --- |
| `factCode` | `factId`（如 `trend.bp.latest`、`goal.1`） |
| `value` | `value`（`String`） |
| `unit` | `unit` |
| `recordTime` | `observedAt` |
| `source` / `sourceId` | `sourceTable` / `sourceId` |
| `description` | `label` |
| `freshnessStatus` | 只在切片级：`AssistantFactSheet.Slice.status` 含 `STALE`；`staleAfterDays = 14` |
| `confirmed` | 没有字段；目标待确认用单独事实 `goals.pending` 表示 |

缺口：只有 C 端；`value` 是字符串，没有值类型约束；没有派生事实（例如目标差额）；`groundingNumbers()` 从字符串里抽数字做比对。B 端没有对应结构。

### 3.6 Observability —— 部分实现

| v1.0 记录项 | 现状 |
| --- | --- |
| traceId | 未实现 |
| 请求、模型、回答 | C：`c_ai_turn_audit`（`promptVersion`、`contextJson`、`promptSha256`、`draftReply`、`finalReply`、`safetyAction`、`latencyMs`、`tokenIn/Out`）。B：`agent_interaction_log`（`intent`、`user_message`、`tool_calls_json`、`draft/final_reply`、token 列） |
| 工具级事件 | 未实现。C 端只记工具名列表到 info 日志；B 端 `tool_calls_json` 是结果摘要，不是调用序列 |
| Prompt 版本 | C 端有，但哈希的是没有发送给模型的字符串 |
| 脱敏 | 部分：`AiTurnAudit` 注释写明 `draftReply` 不对外返回；B 端 `redactedUserMessage` 待确认具体规则 |

### 3.7 Evaluation —— 未实现

`health-agent/src/test` 共 13 个单测类，覆盖 `AssistantReplyGuard` 禁句、`SkillMarkdown`、建档解析、聊天抽取、会话窗口等。没有 Runner 级测试、没有工具选择用例、没有回放、没有成本统计。

---

## 4. 现有代码与目标架构映射表

| 目标模块 | 当前实现类 | 当前职责 | 是否满足目标 | 存在的问题 | 建议改造方式 |
| --- | --- | --- | --- | --- | --- |
| `AgentType` | `health-core` `AgentTypeEnum { PATIENT, CARE_COPILOT }` | 日志与会话的 Agent 类型 | 已实现 | 名称与 v1.0 不同 | 复用现有枚举，不新增 `AgentType` |
| `AgentExecutionContext` | `StaffAgentTurnContext`、`PatientAssistantTurnContext` | 请求级 ThreadLocal | 部分实现 | 无 traceId / budget / state；两份身份字段 | 新增一个 `AgentExecutionContext`；两个 TurnContext 持有它并把身份读取委托过去，Agent 专属字段留在原类 |
| `PatientContextBuilder` | `CAssistantController.toCommand` + `PatientAssistantFacade.send` 前段 | JWT、归属、在管判断 | 已实现但分散 | 与审计、配额混在一个大方法 | 在 `PatientAssistantFacade` 内抽一个私有方法生成执行上下文，不新建接口与实现类 |
| `StaffContextBuilder` | `BAgentController.toCommand` + `StaffAgentGateway.doChat` 前段 | JWT、患者访问校验 | 已实现但分散 | 同上 | 在 `StaffAgentGateway` 内抽同样的方法 |
| `AgentToolRegistry` | `StaffCockpitAgentConfig.tools(bean)` | 启动时全量注册 | 部分实现 | 不能按身份过滤；无元数据 | 新增一个注册表类，用 `ToolSpecifications.toolSpecificationsFrom(bean)` 读现有 `@Tool`，补元数据；以 `ToolProvider` 接入 AiServices |
| `AgentToolDefinition` | `AgentCapability`（芯片） | 芯片名称与开关 | 未实现 | 芯片 ≠ 工具 | 新增元数据记录；`AgentCapability` 保留给芯片 |
| `AgentExecutionBudget` / 执行控制 | 库内 100 步、模型超时、SSE 超时 | 兜底 | 部分实现 | 无次数、总时限、去重 | 在包装 `ToolExecutor` 中计数、查截止时间、按 `toolCode` 去重；不复写 LangChain4j 循环 |
| `ToolCallValidator` | 各 `@Tool` 方法开头 | 选患者、带图检查 | 部分实现 | 分散；直接调用路径不经过统一层 | 通用检查（可见性、预算、去重）进包装执行器；业务前置条件（是否选患者）改为元数据声明 |
| `ToolResultValidator` | C 端切片状态；B 端 `ERROR:` 约定 | 区分空、错 | 部分实现 | 未统一 | Phase 1 只做通用检查（`ERROR:` 前缀、空结果、长度）；数据层校验留在 `AssistantContextBuilder`，Phase 2 再扩 |
| `AgentReplyGuard` | `AssistantReplyGuard` + `SafetyValidator` | 禁句 + 数字接地 | C 端部分实现 | 接地方式导致整段失败；B 端没有 | 扩展现有 `AssistantReplyGuard`，不新建同名类 |
| `FactSet` / `AgentFact` | `AssistantFactSheet` / `EvidenceFact` | C 端事实切片 | 部分实现 | 只有 C；无派生事实；值是字符串 | Phase 2 扩展现有类型（加确认状态、值类型、派生事实），不并行建第二套 |
| `AgentTraceService` / `AgentTraceRecord` | `c_ai_turn_audit`、`agent_interaction_log`、info 日志 | 轮次级审计 | 部分实现 | 无 traceId、无工具事件 | Phase 1 用结构化日志 + traceId；是否落新表等 Phase 2 评审。审计行保留 |
| 模型调用观测 | 无 | — | 未实现 | — | 在 `AgentLlmConfig` 注册一个 `ChatModelListener`，同时覆盖 AiServices 与 `LlmClient` |
| `PromptComposer` / `SkillLoader` / `PromptVersion` | `SkillMarkdown`、`AssistantPromptComposer` | Skill 加载；C 端哈希 | 部分实现 | 两套加载；C 端规则两份 | Phase 2：只保留 `SkillMarkdown`；C 端哈希改为实际发送内容 |
| `AgentEvaluationService` | 13 个单测 | 局部规则 | 未实现 | 无 Agent 级用例 | Phase 1 先补执行器与 Runner 单测；Phase 3 再做评估集 |
| `PatientReActRunner` | 同名 | 预取 + 选工具 + 回落 | 部分实现 | 直接调用工具绕过统一控制；三套意图 | 保留类，改为经包装执行器调用工具 |
| `StaffReActRunner` | 同名 | 芯片 + 选工具 + 回落 | 已实现 | 直接调用工具绕过统一控制 | 保留类，`runForced` / `invokeNamed` 改为经包装执行器 |
| v1.0 的 C 端六个工具域 | `PatientAssistantTools` 4 个工具 | 能力清单、体征、方案目标、服务模式 | 部分实现 | 无评估解读、报告解读、知识 | 不在 Phase 1 拆分工具类；新增能力时再按域加工具 |
| 旧 C 端管家 | `HealthAgentService`、`IntentRouter`、`PatientBizTools`、`HealthTools` | 关键词管家 | 待确认 | 前端未调用但接口仍在 | 需产品确认下线或纳入；Phase 1 不接入 Harness |

---

## 5. 与 v1.0 需要调整的地方

### 5.1 预算默认值

v1.0 建议单工具 10 秒、总执行 30 秒。当前 B 端：

- `generateCarePlan` / `reviseCarePlan` 在工具内调用 `CarePlanAgentService.generateStream` / `reviseStream`，最终走 `LlmClient.streamChat`，最长等待 180 秒。
- SSE 超时 B 端 120 秒、C 端 180 秒。

所以预算必须**按工具**配置，B 端生成类工具与 C 端只读工具不能共用默认值。初始数值应先用现有日志测出 P95 再定，**待确认**。

### 5.2 单工具硬超时与 ThreadLocal

工具身份来自 ThreadLocal。要对单个工具强制超时，就要把工具放到另一个线程用 `Future.get(timeout)`，此时 ThreadLocal 会丢。两条可选做法：

- Phase 1 只**记录**单工具耗时并对超预算做标记，不强制中断；总时限在每次工具调用前检查截止时间。
- 或在工作线程内重新 `open` 上下文后再执行工具。改动面更大，需要评审。

另外，即使超时返回，已发出的模型 HTTP 请求在 0.35 中无法取消，只能放弃结果。

### 5.3 两条调用路径都要接入

| 绕过 AiServices 的调用 | 位置 |
| --- | --- |
| 芯片强制、带图 OCR、回落问答 | `StaffReActRunner.runForced` / `invokeNamed`（方法引用 `staffAgentTools::xxx`） |
| 预取与回落 | `PatientReActRunner.prefetch` / `runFallback` |

Harness 的执行器需要同时实现 `ToolExecutor`（给 AiServices）并提供按 `toolCode` 调用的方法（给上述直接调用），两条路走同一套计数、去重、校验和日志。

### 5.4 C 端 GROUNDING_FAIL 不宜等到 Phase 2

v1.0 把「最终回答事实校验」放在 Phase 2。当前线上的问题是：`PatientAssistantFacade` 在 `AssistantReplyGuard` 返回 `GROUNDING_FAIL` 时清空正文，并推送「回答未通过数据核对，请重试」。这是患者已经遇到的问题（例如「我的健康目标距离完成还有多远？」）。建议作为独立小改动，与 Phase 1 并行，详见 6.1 的 P0。

### 5.5 Registry 实现数量

v1.0 建议 `AgentToolRegistry` 接口 + `PatientToolRegistry` + `StaffToolRegistry`。两端差异只在「绑定哪个工具 Bean」和「每个工具的元数据」，用一个注册表类按 `AgentTypeEnum` 区分即可。接口与两个实现类在当前阶段没有额外价值。

---

## 6. 问题清单

### 6.1 P0

| 问题 | 风险 | 改造建议 |
| --- | --- | --- |
| C 端接地失败时清空正文，并把「回答未通过数据核对」展示给患者（`PatientAssistantFacade.send`、前端 `AssistantChatView` 与 `AssistantMessageBubble`） | 患者问目标进度只能看到失败卡；文案不可理解 | 在 `AssistantContextBuilder` 中由服务算出目标差额作为事实；接地失败时退回由事实拼成的说明，不暴露内部码 |
| 两端都有直接调用工具的路径（5.3） | Phase 1 若只改 AiServices，芯片与预取会绕过所有控制，验收「所有工具调用统一控制」不成立 | 包装执行器同时覆盖两条路径 |
| B 端工具执行中直接写草稿与图片（T12） | 工具一旦被模型误选，就会生成草稿行和存储对象；目前没有元数据标识这类工具 | 元数据标记 `readOnly=false`；无患者时在调用前拒绝，而不是进入方法后再拒绝 |

### 6.2 P1

| 问题 | 风险 | 改造建议 |
| --- | --- | --- |
| 工具不能按身份过滤 | 模型多一次无效往返；依赖每个方法记得写 `ERROR:` | `ToolProvider` + 元数据过滤 |
| 无工具次数、总时限、去重 | 异常循环最多到 100 步；重复查库 | 包装执行器中实现 |
| 无 traceId | 无法把一次请求的日志、审计、工具调用串起来 | 请求入口生成，写入 MDC 与执行上下文 |
| B 端把原始异常文本推给前端（`StaffReActRunner.invokeNamed`、`StaffAgentGateway.streamChat`） | 暴露内部信息 | 统一转成「缺什么、请重试」的中文说明，原始异常只进日志 |
| C 端三套意图（`weakIntentFromMessage`、注解规则、`weakIntentFromTrace`） | 预取数据与回答脱节，放大接地失败 | 去重后保留一处 |
| 无 Agent 级测试 | Phase 1 改执行路径无法回归 | 先为包装执行器与两个 Runner 写单测 |
| 旧 C 端 `/api/c/v1/agent/chat` 仍挂载 | 两套关键词与记忆；不纳入 Harness 则验收口径不清 | 产品确认下线或保留 |

### 6.3 P2

| 问题 | 风险 | 改造建议 |
| --- | --- | --- |
| C 端 Skill 只进审计哈希；`AssistantPromptComposer` 与 `SkillMarkdown` 两套加载 | 改 Skill 不生效；审计与实际请求不一致 | Phase 2 Prompt 管理时收口 |
| `EvidenceFact.value` 为字符串，无确认状态 | 难以做数值对照与待确认目标区分 | Phase 2 扩展 |
| ThreadLocal 上下文 | 将来异步执行工具会丢身份 | 保持同步执行；若做单工具硬超时需重新评审 |
| 0.35 版本较旧，100 步上限不可配 | 只能靠包装执行器先行拦截 | 升级另行立项，不在 Phase 1 |

---

## 7. 重构实施计划

### 7.1 直接保留

`StaffReActRunner`、`PatientReActRunner`（入口职责）、`StaffCockpitAgent`、`PatientAssistantAgent`、`StaffAgentTools`、`PatientAssistantTools`、全部 handler 与 generator、`LlmClient`、`AgentLlmConfig`、`SkillMarkdown`、`AiUsageGuard`、`PatientAssistantDailyCap`、`SafetyValidator`、`AssistantInputGuard`、`AssistantAccessGuard`、`ArchiveAccessService`、`AgentConversationService`、`StaffSessionStore`、`AssistantConversationService`、`AgentTypeEnum`、`AgentCapability`、`GlobalExceptionHandler`。

### 7.2 需要扩展

| 类 | 扩展内容 |
| --- | --- |
| `StaffAgentTurnContext` / `PatientAssistantTurnContext` | 持有 `AgentExecutionContext`；身份读取委托过去 |
| `StaffAgentGateway` / `PatientAssistantFacade` | 在入口生成执行上下文与 traceId |
| `StaffReActRunner` / `PatientReActRunner` | 直接调用工具改为经执行器；捕获预算中断并降级 |
| `StaffCockpitAgentConfig` | `.tools(bean)` 改为 `.toolProvider(...)` |
| `AgentLlmConfig` | 注册模型监听，记录模型耗时与 token |
| `StaffAgentTools` / `PatientAssistantTools` | 在方法上补充元数据（见 7.3） |
| `AssistantContextBuilder` / `AssistantReplyGuard` / `PatientAssistantFacade` | P0：目标差额事实与失败文案 |

### 7.3 确实需要新增的类（Phase 1）

| 新类 | 理由 | 不新增的替代 |
| --- | --- | --- |
| `AgentExecutionContext` | 统一 traceId、身份、预算计数、状态；现有两个 TurnContext 都没有 | — |
| `AgentExecutionBudget` | 按 Agent 和工具配置预算 | 可先作为上面类的内部 record |
| `AgentToolDefinition` | 工具元数据：只读、需确认、需选患者、需图片、超时 | — |
| 工具元数据注解（如 `@AgentToolMeta`） | 让元数据与现有 `@Tool` 方法写在一起，避免另一处清单漂移 | 也可在注册表中写死映射；二选一，待评审 |
| `AgentToolRegistry` | 按 `AgentTypeEnum` 与执行上下文返回可用工具 | 不拆接口与两个实现 |
| 工具执行器（如 `AgentToolInvoker`） | 实现 `ToolProvider` 与包装 `ToolExecutor`；同时给直接调用路径用；内含调用前、调用后通用检查、去重、计数、日志 | 不单独新建 `ToolCallValidator` / `ToolResultValidator` / `ToolCallDeduplicator`，规则变多后再拆 |
| `ChatModelListener` 实现 | 模型请求与响应的 trace、token | — |

不新增：`AgentType`（复用 `AgentTypeEnum`）、`AgentContextBuilder` 接口及两个实现、自研 ReAct 循环、`FactSet` 新类型（Phase 2 扩展现有类型）、Trace 新表（Phase 2 评审）、`PromptComposer` / `SkillLoader`（复用 `SkillMarkdown`）。

### 7.4 应合并的重复

- C 端三套意图判断，只留一处。
- 两个 TurnContext 中的身份字段，统一到 `AgentExecutionContext`。
- 各 `@Tool` 方法开头的「未选患者」「没有图片」检查，改为元数据声明后由执行器统一判断。
- Skill 加载（`AssistantPromptComposer.load` 与 `SkillMarkdown`）—— Phase 2。

不合并：B/C 工具 Bean、B/C 会话表、`AgentCapability`（芯片）与工具元数据、旧 C 端管家（待确认）。

### 7.5 Phase 1 任务

| 编号 | 任务 | 涉及类 | 依赖 | 验收标准 |
| --- | --- | --- | --- | --- |
| P1-1 | 执行上下文与 traceId | 新增 `AgentExecutionContext`；改 `StaffAgentGateway.doChat`、`PatientAssistantFacade.send`、两个 TurnContext | 无 | 每次请求生成唯一 traceId，写入 MDC 并在请求结束清除；身份只来自 `SecurityUtils` 与现有访问校验；两个 TurnContext 读身份不再各存一份；并发请求单测互不串号 |
| P1-2 | 工具元数据与注册表 | 新增 `AgentToolDefinition`、元数据注解或映射、`AgentToolRegistry`；标注 17 个现有 `@Tool` | P1-1 | 能按 `AgentTypeEnum` 列出工具及只读、需确认、需选患者、需图片、预算；C 端只含 4 个只读工具；B 端无患者时可用列表不含需选患者的工具 |
| P1-3 | 工具执行器接入 AiServices | 新增执行器；改 `StaffCockpitAgentConfig` 为 `toolProvider` | P1-2 | 两个 Agent 只通过 `ToolProvider` 获得工具；单测验证 B 端机构会话时模型请求中不出现方案、识单工具描述 |
| P1-4 | 直接调用路径接入 | 改 `StaffReActRunner.runForced` / `invokeNamed`、`PatientReActRunner.prefetch` / `runFallback` | P1-3 | 代码中不再有绕过执行器直接调用 `StaffAgentTools` / `PatientAssistantTools` 的位置（检索确认）；芯片、带图、预取行为不变 |
| P1-5 | 预算与去重 | 执行器；新增或内嵌 `AgentExecutionBudget`；配置项 | P1-3、P1-4 | 同一执行中同一 `toolCode` 第二次调用返回缓存结果且只查一次库；超过工具次数时中断并走现有降级；每次工具调用前检查总截止时间；单工具超预算被记录。数值按工具配置，B 端生成类工具不套用 10 秒 |
| P1-6 | 调用前、调用后通用检查 | 执行器 | P1-2、P1-5 | 调用前拒绝不可见工具、缺患者、缺图片，返回与现在一致的中文说明；调用后识别 `ERROR:` 与空结果并记录状态；B 端不再把原始异常文本推给前端 |
| P1-7 | 基础执行日志 | 执行器、`ChatModelListener` 实现、`AgentLlmConfig` | P1-1、P1-3 | 一次请求可按 traceId 检索到：请求开始、模型请求与响应（耗时、token）、每次工具开始与结束（toolCode、耗时、状态）、执行结束原因。日志不含完整档案、手机号、身份证 |
| P1-8 | 回归测试 | `health-agent/src/test` | P1-3 至 P1-7 | 执行器的可见性、去重、次数上限、异常转换有单测；两个 Runner 的芯片、预取、回落路径有单测；原有 13 个测试通过；手工回归驾驶舱建档、方案、识单、问答与 C 端助手各一轮 |

依赖顺序：P1-1 → P1-2 → P1-3 → P1-4 → P1-5 → P1-6；P1-7 在 P1-3 后可并行；P1-8 最后。

并行的 P0（建议单独批准）：

| 编号 | 任务 | 涉及类 | 验收标准 |
| --- | --- | --- | --- |
| P0-1 | 目标进度不再出现内部失败 | `AssistantContextBuilder`、`PatientAssistantTools.getPlanAndGoals`、`AssistantReplyGuard`、`PatientAssistantFacade`；前端 `AssistantChatView`、`AssistantMessageBubble` | 已入组且有目标、有当前值时，回答包含服务计算的差额；缺目标或缺当前值时说明缺哪一项；接口与页面不再出现 `GROUNDING_FAIL` 或「数据核对」；诊断、改药禁句仍被拦截 |

### 7.6 兼容性风险

| 风险 | 说明 |
| --- | --- |
| 工具描述变化影响模型选择 | 改用 `ToolProvider` 后若工具描述或顺序变化，模型选工具可能不同。描述原文保持不变 |
| 去重改变 B 端行为 | 同一轮重复「修订方案」会返回第一次结果。需确认是否有合法的同轮重复调用 |
| 机构会话隐藏工具 | 现在模型调用后得到 `ERROR:` 再解释；隐藏后模型看不到这些工具，回复措辞会变化 |
| 日志量 | 工具级事件增加日志量，需确认日志保留策略 |
| 旧 C 端管家 | 不纳入 Harness 时，Phase 1 验收「C/B Agent 请求统一进入 Harness」需注明不含旧接口 |

---

## 8. 待你确认

1. 旧 `POST /api/c/v1/agent/chat` 是下线，还是纳入 Harness？
2. P0-1（患者看到「数据核对」失败）是否与 Phase 1 并行处理？其中涉及前端两处文件。
3. 预算数值：先按现有日志测 P95 再定，还是先用保守值上线？B 端生成类工具的上限是多少？
4. 工具元数据写在 `@Tool` 方法的注解上，还是集中写在注册表里？
5. `CreateArchiveHandler.doCreate` 是否有其他调用路径？本次在类内没有找到调用点。
6. Trace 在 Phase 1 只写日志，是否可以接受？落库需要新表，属于数据库结构变更。

---

## 9. 最终结论

当前项目最适合的 Harness 路径是：**在 LangChain4j 0.35 的 `ToolProvider` 与 `ToolExecutor` 扩展点上做一层工具执行器，配合一份请求级 `AgentExecutionContext`；两个现有 Runner 与全部工具方法保留不动其业务逻辑。** 不自写 ReAct 循环，不拆工具类，不新建 FactSet 类型和 Trace 表。

Phase 1 从这些现有类开始：

1. `StaffAgentGateway`、`PatientAssistantFacade`：入口生成执行上下文与 traceId。
2. `StaffAgentTurnContext`、`PatientAssistantTurnContext`：引用执行上下文。
3. `StaffCockpitAgentConfig`：`.tools(bean)` 改为 `.toolProvider(...)`。
4. `StaffReActRunner`、`PatientReActRunner`：直接调用工具的路径改为经执行器。
5. `StaffAgentTools`、`PatientAssistantTools`：补工具元数据。
6. `AgentLlmConfig`：注册模型监听。

P0-1 建议同时处理，从 `AssistantContextBuilder`、`AssistantReplyGuard`、`PatientAssistantFacade` 开始。

本次止于 Phase 0，等待评审。
