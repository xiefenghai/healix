# Healix Agent 执行机制说明（源码还原）

本文只依据当前仓库 Java 源码、配置默认值和仓库内 LangChain4j 契约测试，说明系统**今天实际在做什么**。

纪律：

- 不把旧设计文档、未接线能力（尤其是数字接地 / ARR / soft prove）画进「现有链路」。
- 残留 API（如 `groundingNumbers()`）若回答路径无调用，一律标为**未接入**，不当成保障。
- Patient 与 Staff 共用 Harness，但入口、Guard、预拉、卡片契约不同，不假定行为相同。

阅读约定：

| 标记 | 含义 |
| --- | --- |
| 源码 | 本仓库方法调用、字段、分支，可直接对到文件 |
| 框架 | LangChain4j 0.35.0 在 `AiServices` 内自动完成的部分。本地 Maven 源码包 `langchain4j-0.35.0-sources.jar` 中的 `DefaultAiServices.java` 已对照；契约测试作旁证 |
| 示意 | 按源码字段构造的例子，不是某次真实模型日志 |
| 待验证 | 源码无法单独证明、且尚未用真实 LLM 请求核对的运行时事实 |
| 未接入 | 类/方法仍存在，但当前回答路径不调用 |

机制重点：Patient **数据问句**的保障等级与四条路径（正常 / 绕过 / 工具失败 / Planner 回落）见 **§10.5–§10.7**。前文 §1–§9 还原调用链；§10 钉审计结论，**不描述尚未实现的改造**。

目标态（未实施）：系统主导取数 + 独立事实校验见 [`HEALIX_AGENT_HEALTH_FACT_TRUST_ARCHITECTURE_V0.1.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_ARCHITECTURE_V0.1.md) 与详细设计 [`HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md)（待签收）。**不得**读成当前生产行为。

本次追踪的两条主链路：

- Patient：`POST /api/c/v1/me/assistant/sessions/{sessionId}/messages` 与 `.../messages/stream`
- Staff：`POST /api/b/v1/agent/chat` 与 `POST /api/b/v1/agent/chat/stream`

另有旧入口 `POST /api/c/v1/agent/chat` → `CPortalController` → `HealthAgentService.chat`。它不经过 `PatientAssistantFacade` / `PatientReActRunner`，本文不展开。

配置默认值（`backend/health-app/src/main/resources/application.yml`）：

- `healix.agent.enabled` 默认 `false`（`AGENT_LLM_ENABLED`）。这只控制 `LlmClient.isEnabled()`。
- `healixChatModel` 是否创建，只看 API Key 是否非空且不含 `placeholder`（`AgentLlmConfig`）。Key 就绪时，即使 `enabled=false`，`PatientAssistantAgent` / `StaffCockpitAgent` 仍会装配，软入口仍走 ReAct。
- `healix.agent.harness.enforce` 默认 `false`：预算只记 `BUDGET_WARN`，不拒绝。
- `healix.agent.harness.tool-provider` 默认 `true`：模型可见工具走 `AgentRuntimeToolProvider`，不走 LangChain4j 默认 `DefaultToolExecutor`。
- `healix.obs.enabled` 默认 `false`：`ObservationSidecar` 与 `FullTraceBridge` 不安装。Harness 日志照常写，观测库与 Full Trace 不工作。

---

## 1. 总体执行流程图

两条链路在 Harness（执行上下文、工具注册表、ToolProvider、Invoker、Planner 包装）上共用组件，但入口、Guard、上下文、预拉、历史来源、返回形态不同。下面按真实分支分开画。

### 1.1 Patient

```mermaid
flowchart TD
  U[C 端用户文本] --> C[CAssistantController.send / sendStream]
  C --> CMD[AssistantSendCommand<br/>accountId peopleId tenantId sessionId content clientMsgId topic]
  CMD --> F[PatientAssistantFacade.send]
  F --> GATE{开关 / 空消息 / 长度 / clientMsgId / 同意}
  GATE -->|拒绝| HTTP[BusinessException]
  GATE -->|通过| PREP[AssistantConversationService.prepareTurn<br/>写用户消息 + PENDING 助手消息]
  PREP -->|replay| DONE0[直接返回已完成消息]
  PREP -->|新回合| OPEN[AgentExecutionContext.open<br/>REQUEST_RECEIVED]
  OPEN --> SNAP[AgentToolPolicy.resolve<br/>替换 allowedTools / allowedDirect]
  SNAP --> IG[AssistantInputGuard.check]
  IG -->|MEDICATION_CHANGE / DIAGNOSIS_REQUEST| BLOCK[助手消息 BLOCKED + 固定文案<br/>不调用模型]
  IG -->|NONE| NAME[IdentityService 取称呼]
  NAME --> HIST[recentTurns 最近 3 轮已完成问答]
  HIST --> CAP{plannerReady 或 LlmClient.isEnabled}
  CAP -->|是| QUOTA[日限额 + 租户月配额]
  CAP -->|否| RUN
  QUOTA --> RUN[PatientReActRunner.run]
  RUN --> TURN[PatientAssistantTurnContext.open]
  TURN --> UND{LlmClient.isEnabled}
  UND -->|否| UNK[理解结果 UNKNOWN<br/>不调用理解模型]
  UND -->|是| ULLM[第 1 次模型: HealthUnderstandingService<br/>LlmClient.chat scene=health-understanding<br/>history 固定为空列表]
  ULLM --> PARSE[HealthUnderstandingParser]
  UNK --> PLAN
  PARSE --> PLAN[HealthDataRequirementPlanner.plan<br/>确定性映射工具名]
  PLAN --> PREFETCH[AgentToolInvoker.invokeDirect<br/>按计划串行预拉]
  PREFETCH --> ENV[buildEnvelope 拼进单条 User 文本]
  ENV --> AGENT{PatientAssistantAgent bean 存在?}
  AGENT -->|否| FB[确定性回落文案或 listCapabilities]
  AGENT -->|是| LC[AiServices.handle<br/>SystemMessage + UserMessage]
  LC --> GUARDM[PlannerChatModelGuard.generate]
  GUARDM --> LLM[OpenAiChatModel.generate<br/>第 2 次及之后的回答模型]
  LLM -->|文本| OUT[Result.content]
  LLM -->|toolCalls| PROV[AgentRuntimeToolProvider 已提供的 Executor]
  PROV --> INV[AgentToolInvoker.invokeFromModel]
  INV --> TOOL[PatientAssistantTools 无参方法]
  TOOL --> LC
  OUT --> SAN[AgentReplyPlainText.sanitize]
  FB --> RG
  SAN --> RG[AssistantReplyGuard.validate<br/>SafetyValidator + 禁词]
  RG --> FIN[finishAssistant + saveAudit + touchSession]
  FIN --> RET{sse == null?}
  RET -->|同步| JSON[ApiResult userMessage + assistantMessage]
  RET -->|流式| SSE[SSE ack / progress / replace / done 或 error]
```

### 1.2 Staff

```mermaid
flowchart TD
  U[B 端健管师消息] --> C[BAgentController.chat / chatStream]
  C --> CMD[AgentChatCommand<br/>tenant org staff people session message hint image intakeFields]
  CMD --> G[StaffAgentGateway.doChat]
  G --> CE{capabilityHint == CHAT_EXTRACT 且缺患者/空文本/超 4000 字?}
  CE -->|是| RESTORE[不落库，直接返回提示]
  CE -->|否| AUTH{有 peopleId?}
  AUTH -->|是| ACC[ArchiveAccessService.assertStaffCanAccessPeople]
  AUTH -->|否| ORG[机构会话，跳过患者鉴权]
  ACC --> QUOTA[AiUsageGuard AI_STAFF_COPILOT]
  ORG --> QUOTA
  QUOTA --> SESS[AgentConversationService.ensureSession<br/>MySQL 可见会话]
  SESS --> HIST[StaffSessionStore.loadTurns<br/>Redis MessageWindowChatMemory]
  HIST --> OPEN[AgentExecutionContext.open CARE_COPILOT]
  OPEN --> SNAP[AgentToolPolicy.resolve]
  SNAP --> R[StaffReActRunner.run]
  R --> BR{分支}
  BR -->|软入口且有图且有患者| OCR[invokeDirect ocrAutoClassify]
  BR -->|芯片非 GENERAL_CHAT| CHIP[invokeDirect 芯片对应隐藏或公开工具]
  BR -->|hint=GENERAL_CHAT 或无 Planner bean| GC[invokeDirect answerGeneralChat]
  BR -->|软入口且 Planner 存在| PLN[StaffCockpitAgent.handle]
  PLN --> GUARDM[PlannerChatModelGuard]
  GUARDM --> LLM[OpenAiChatModel]
  LLM -->|toolCalls| INV[AgentToolInvoker.invokeFromModel]
  INV --> ST[StaffAgentTools 无参方法]
  ST --> H[handler / CarePlanAgentService / StaffBizTools / OCR]
  H --> LLM
  OCR --> PICK{TurnContext 有结构化 AgentResponse?}
  CHIP --> PICK
  GC --> PICK
  PLN --> PICK
  PICK -->|有| CARD[用工具写入的 AgentResponse<br/>丢弃 Planner 最终文本]
  PICK -->|无| TXT[sanitize 后 StaffReplyStatusRule]
  CARD --> SAVE[Redis 短窗 + MySQL 可见消息 + interaction log]
  TXT --> SAVE
  SAVE --> RET{sink == null?}
  RET -->|同步| JSON[ApiResult AgentResponse]
  RET -->|流式| SSE[SSE skill/progress/tool/thinking/token/result/done]
```

公共部分只在 Harness 层合并：`AgentExecutionContext`、`AgentToolRegistry`、`AgentToolPolicy`、`AgentRuntimeToolProvider`、`AgentToolInvoker`、`PlannerChatModelGuard`、`AgentModelTraceListener`。Patient 的 Input/Reply Guard、理解模型、事实预拉，Staff 都没有。Staff 的芯片直调、图片分流、结构化卡片回写，Patient 都没有。

---

## 2. 入口与调用链

### 2.1 Patient 同步

| 项 | 内容 |
| --- | --- |
| 类 | `com.healix.web.c.assistant.CAssistantController` |
| 方法 | `send` |
| 文件 | `backend/health-app/src/main/java/com/healix/web/c/assistant/CAssistantController.java` |
| HTTP | `POST /api/c/v1/me/assistant/sessions/{sessionId}/messages` |
| 输入 | path `sessionId`；body `SendBody(content, clientMsgId, topic)`。`content` `@NotBlank @Size(max=2000)`，`clientMsgId` `@NotBlank @Size(max=64)` |
| 身份 | `accountId`、`peopleId` 只来自 JWT（`SecurityUtils.requireAccountId/requirePatientId`）。`tenantId` 优先 `homeTenantId`，否则 `tenantId`，都空则为 null |
| 下一个方法 | `PatientAssistantFacade.send(AssistantSendCommand, null)` |
| 返回 | `ApiResult.ok(Map)`，键 `userMessage`、`assistantMessage`，值都是 `MessageDto` |

### 2.2 Patient 流式

| 项 | 内容 |
| --- | --- |
| 方法 | `CAssistantController.sendStream` |
| HTTP | `POST .../messages/stream`，`produces = text/event-stream`，超时 180s |
| 处理 | `AgentSseSupport.prepareSseResponse` → `createEmitter` → `openStream`（先发 comment `open`）→ `CompletableFuture.runAsync(JwtAuthenticationFilter.wrapAsync(...))` 里调用 `facade.send(cmd, sink, abortiveClosed, closeReason, bindExecution)` |
| SSE 名 | `ack` / `progress` / `replace` / `done` / `error`。data 是 JSON 字符串，`Content-Type` 用 `text/plain` |
| 返回 | `SseEmitter`。`facade.send` 的 Map **不会**再作为 HTTP JSON 返回。异步线程未被子 Facade 接住的异常，外层 catch 再发一条 `error`，文案经 `AgentErrors.userText` |

`ack` 数据：`userMessageId`、`assistantMessageId`。  
`progress` 数据：`text`。  
`replace` 数据：`text`（整段最终或拦截文案，不是 token）。  
`done` 数据：`content`、`status`、`intent`、`actions`。  
`error` 数据：`code`、`message`。失败时不发 `done`。

流式接口**不**把回答模型的 token 逐个推给 C 端。回答模型走的是非流式 `ChatLanguageModel`。`healixStreamingChatModel` 没有接进 `PatientAssistantAgent`。

### 2.3 `PatientAssistantFacade.send`

文件：`backend/health-agent/src/main/java/com/healix/agent/assistant/PatientAssistantFacade.java`  
方法：`send(cmd, sse, clientGone, closeReason, onExecutionOpened)` → 内部唯一实现；两参数重载只是把后三个传 null。

进入 Runner 之前的顺序：

1. `patientEnabled == false` → `BusinessException(403, "健康助手暂未开放")`。默认 `true`。
2. content 空白 → 400「消息不能为空」；trim 后长度 > `AssistantConstants.MESSAGE_MAX_LEN`（2000）→ 400「消息过长」。Controller 已限 2000，这里是第二道。
3. `clientMsgId` 空或超 `CLIENT_MSG_ID_MAX_LEN` → 400。
4. `AssistantConsentService.hasConsented` 为 false → 403「请先确认将使用你的健康数据作答」。
5. `AssistantConversationService.requireOwnedSession`。
6. `prepareTurn(session, content, clientMsgId)`：按 `(session, clientMsgId)` 幂等。已有 COMPLETED/BLOCKED 助手消息则 `replay=true`，发 `ack` + `done` 后返回，**不**开执行上下文、不调模型。FAILED 或悬挂超时则复位重跑。仍在处理中 → 409。
7. `accessGuard.isInCare(peopleId)`。
8. 发 SSE `ack`。
9. `AgentExecutionContext.open`：`agentType=PATIENT`，预算 `AgentExecutionBudget.forPatient(enforce)` = `(maxToolRounds=3, maxPlannerRequests=4, maxToolCalls=4, deadlineMs=120000, softNestedLlm=0, softVision=0, softTotalModel=4, enforce)`。`traceId`、`executionId` 若未指定则各生成一个 UUID（traceId 去横线）。
10. 若有 SSE，`onExecutionOpened` 绑定 executionId；`attachProgressEmitter` 挂上，但 Patient 只读工具实际走的是 Runner 传入的 `progressSink`，不是这条 emitter。
11. `toolPolicy.resolve("PATIENT", peopleId, hasImage=false, inCare, roles=空)`，`replaceAllowedTools`。
12. `AssistantInputGuard.check(content)`。命中则助手消息 `BLOCKED`，审计 `safetyAction=INPUT_BLOCK`，SSE `replace` + `done`，`close(EARLY_RETURN)`，返回。不调模型。
13. 取 `displayName`，失败则「家人」。
14. `recentTurns(sessionId, 当前用户消息 id, 3)`：MySQL 里已 COMPLETED 的问答对，排除本条，最多 3 轮。转成 `LlmClient.ChatTurn`。
15. `plannerReady() || llmClient.isEnabled()` 时才做日限额（默认 20，上海自然日，按审计里的模型回合）和 `AiUsageGuard.check(tenant, AI_PATIENT_AGENT, AI_CALL_MONTHLY)`。租户为空则配额直接跳过。
16. `patientReActRunner.run(...)`。
17. `replyGuard.validate(tenantId, peopleId, draft, sheet)`。`sheet` 参数在 `validate` 方法体内**没有使用**。
18. `finishAssistant` 写终态。`tokenIn` / `tokenOut` 在 Facade 里始终是局部变量 `null`，**不会**把模型 usage 写入 `c_ai_message` 或审计。
19. `saveAudit`：`promptVersion=PatientAssistantSystemPrompt.VERSION`（`2.6.0`），`promptSha256` 只对 System Prompt 常量做 SHA-256，不含 envelope。`contextJson` 是整份 `AssistantFactSheet`。`modelName` 为 `patient-assistant-react` 或 `patient-assistant-fallback`。
20. 非 FAILED 发 `done`。`close`：客户端已断开则 `CLIENT_GONE` 或 `SSE_TIMEOUT`；已过 deadline 且原因为 COMPLETED 则改记 `DEADLINE`。

`MessageDto` 字段：`id, role, status, content, intent, errorCode, gmtCreated, actions`。FAILED 的助手 `content` 被改成空串。`actions` 只有 COMPLETED/BLOCKED 才由 `AssistantActionCatalog.forIntent(intent, inCare)` 生成。`RunResult.actions` Facade **没有读取**。

### 2.4 `PatientReActRunner.run`

文件：`backend/health-agent/src/main/java/com/healix/agent/assistant/react/PatientReActRunner.java`

1. `PatientAssistantTurnContext.open(accountId, peopleId, tenantId, displayName, inCare, topic, progressSink)`。身份在 ThreadLocal，工具方法不接收这些参数。
2. progress：「正在思考并查看你的记录…」。
3. `patientAssistantAgent.getIfAvailable() != null` → `runPlanner`；否则 `runFallback`。
4. `finally` 关闭 TurnContext。

`runPlanner`：

1. `planAndPrefetch(userMessage)`。
2. `buildEnvelope`。
3. `agent().handle(executionId, envelope)`，返回 `dev.langchain4j.service.Result<String>`。Healix 只取 `result.content()`。
4. `AgentReplyPlainText.sanitize` 去掉 Markdown。空内容则 `fallbackText`（最多 6 条事实，或「还没有足够的个人记录…」）。
5. `weakIntentFromTrace`：topic 芯片优先；否则看 `toolTrace` **最后一次**工具名。
6. `CONTEXT_MISSING` / `CONTEXT_MISMATCH` 原样上抛。其他 `AgentExecutionAbortedException` 走 `runFallback`，不再调另一路模型。
7. `AgentErrors.Kind.PERMISSION` / `UNKNOWN` 上抛到 Facade。其余异常记 `PATIENT_PLANNER_FAILED` 后回落。

`planAndPrefetch`：

1. `understandingService.understand(userMessage, topicHint, List.of())`。第三个参数是空列表。**理解模型看不到对话历史**，尽管理解 Prompt 文本里写了 recentHistory。
2. `HealthDataRequirementPlanner.plan(understanding, turn.inCare())`。`inCare` 只来自 TurnContext。
3. `prefetchTools` 非空 → `prefetchByPlan` 串行 `toolInvoker.invokeDirect(toolCode)`。
4. 计划为空、意图 UNKNOWN、且有 topic 芯片 → `prefetchLegacy` 按芯片单词预拉。Free 跳过计划不会被这条绕过，因为只有 `requirementPlan == null` 的回落路径才会再规划；这里计划对象已经非空。

### 2.5 Staff 同步 / 流式

| 项 | 同步 | 流式 |
| --- | --- | --- |
| 类 | `BAgentController` | 同左 |
| 方法 | `chat` | `chatStream` |
| 文件 | `backend/health-app/src/main/java/com/healix/web/b/agent/BAgentController.java` | 同左 |
| HTTP | `POST /api/b/v1/agent/chat` | `POST /api/b/v1/agent/chat/stream`，超时 120s |
| 下一个方法 | `staffAgentGateway.chat` → `doChat(..., null, null, null, null)` | `staffAgentGateway.streamChat` → `doChat` + `AgentSseSupport.sseChannel` |
| 返回 | `ApiResult<AgentResponse>` | `SseEmitter`。事件名 = `AgentStreamEvent.type`，data = `{"type","data"}` JSON |

`ChatRequest` 字段：`peopleId, sessionId, message(@NotBlank), capabilityHint, imageBase64, imageMimeType, intakeFields`。身份 `tenantId/orgId/staffId` 来自 `SecurityUtils`，不信 body。

`AgentResponse` 字段：`sessionId, capability, intent, reply, actions, safetyFlags, extracted`。

`StaffAgentGateway.doChat` 顺序：

1. `CHAT_EXTRACT` 且缺患者 / 空白 / 超过 4000 字 → `finishRestore`，不建会话。
2. 有 `peopleId` 才 `assertStaffCanAccessPeople`。
3. `aiUsageGuard.check(tenant, AI_STAFF_COPILOT, AI_CALL_MONTHLY)`。**没有** Patient 那种 Input Guard，也没有账号日限额。
4. 无患者时显示名「机构今日」；有患者则 `requirePeopleInTenant` 取 `displayName`，空则「患者」。
5. `conversationService.ensureSession` 得到 MySQL `sessionId`。
6. `sessionStore.loadTurns(sessionId)`：Redis 上的 `MessageWindowChatMemory`，`maxMessages = max(4, 10*2) = 20` 条消息，再压成成对 `ChatTurn`。
7. `AgentCapability.fromHint`。空、`INTENT_AUTO`、`AUTO`、`REACT` 视为软入口（`forced=null`）。机构会话里除 `GENERAL_CHAT`、`CREATE_ARCHIVE` 外的芯片被改成 `GENERAL_CHAT`。
8. `AgentExecutionContext.open`：`agentType=CARE_COPILOT`，预算 `forCareCopilot(enforce)` = `(4, 5, 4, 100000ms, softNested=6, softVision=4, softTotal=12, enforce)`。角色来自 `RequestContext.roles`。`hasImage` 看 `imageBase64` 是否有文本。
9. `applyToolSnapshot`。
10. `staffReActRunner.run`。
11. 机构会话若结果 capability 不是 `GENERAL_CHAT` / `CREATE_ARCHIVE`，整段回复被换成固定句：「机构会话里请先建档或选择患者，再做方案/整理/识单。」
12. `reply` 非空才落库：普通回合写 Redis `appendTurn` + MySQL `appendUser` / `appendAssistant`。`ChatExtractCard` 走 `appendChatExtract`，用户原文改记卡片的 `sourceText`。
13. `persistLog` 写 `AgentInteractionLog`。`promptSnapshot` 只有 `"capability=" + capability`，不是完整 Prompt。`userMessage` 在整理记录场景被改成「已整理一段记录，共 N 字」。
14. 流式再发 `result`（部分 capability 保留 `extracted`）和 `done(elapsedMs)`。
15. `close(COMPLETED)`；异常则 `close(FAILED)` 后抛出。流式入口 `streamChat` 自己 catch 后发 `error` + `done`。

### 2.6 `StaffReActRunner.run`

文件：`backend/health-agent/src/main/java/com/healix/agent/react/StaffReActRunner.java`

判定顺序是源码 if 顺序，不能并成「总会先问模型」：

1. `forced == null` 且有图且有 `peopleId` → 直接 `invokeDirect("ocrAutoClassify")`。**不调用** `StaffCockpitAgent`。
2. `forced != null && forced != GENERAL_CHAT` → `runForced`，按芯片 `invokeDirect`：
   - `CREATE_ARCHIVE` → `createArchiveDraft`
   - `CHAT_EXTRACT` → `extractChatRecords`
   - `CARE_PLAN` → `carePlanFromChip`（`modelVisible=false`，内部再调 `reviseCarePlan`）
   - `REPORT_SUMMARY` → `reportSummaryFromChip`
   - `OCR_LAB` / `OCR_EXAM` / `OCR_MED` → 同名工具
   - 其他枚举值 → 字符串 `ERROR: 不支持的能力 ...`（当前枚举没有这种值）
3. `forced == GENERAL_CHAT` → 直接 `answerGeneralChat`。
4. 软入口且 `staffCockpitAgent != null` → `runPlanner`。
5. 否则直接 `answerGeneralChat`。

`invokeNamed` 打开 `StaffAgentTurnContext`，执行工具，然后 `consumeStructured()`。有结构化结果就用它，不再把工具字符串当最终回复。工具字符串以 `ERROR:` 开头则去掉前缀当回复。自由文本再过 `StaffReplyStatusRule`（可用 `healix.agent.harness.staff-reply-rule=false` 关掉）。结构化结果**不**过这条规则。

`runPlanner`：`staffCockpitAgent.handle(executionId, buildEnvelope(...))`。返回后若 `consumeStructured()` 非空，**丢弃** `result.content()`，把工具写入的 `AgentResponse` 返回给 Gateway。没有结构化结果才 sanitize 文本并过 `StaffReplyStatusRule`。Planner 抛 `AgentExecutionAbortedException` 时**不**回落 `answerGeneralChat`。其他异常才回落 `answerGeneralChat`。

`consumeStructured` 的规则：任一非 `GENERAL_CHAT` 的 capability 记为 primary，优先返回最后一次 primary；否则返回最后一次任意 `record()`。因此模型若调用了 `answerGeneralChat`，用户看到的是 `GeneralChatHandler` 的回复，不是 Planner 收尾那句确认。`patientContext` / `orgBrief` 不调用 `record()`，不会挤掉 Planner 最终文本。

---

## 3. 第一次模型调用

时间上的「第一次」取决于链路和开关。下面按源码实际发生的调用分开写。所有 JSON 示例都是**示意**，不是抓到的模型日志。

### 3.1 Patient：理解模型（条件调用，通常早于回答模型）

发生条件：`LlmClient.isEnabled()`，即 `healix.agent.enabled=true` **且** `healixChatModel` bean 存在。默认 `enabled=false` 时这次调用不发生，理解结果直接是 `UNKNOWN`，原因 `llm_disabled`。

| 项 | 源码位置 |
| --- | --- |
| 入口 | `HealthUnderstandingService.understand` |
| System Prompt | `HealthUnderstandingPrompt.TEXT`，版本 `1.1.0`。与回答用的 `PatientAssistantSystemPrompt` 不是同一段 |
| User 文本 | `{"userMessage":"...","topicHint":"..."}`。无 topic 时不加 `topicHint` 键 |
| 历史 | 调用点传入 `List.of()`，`LlmClient.buildMessages` 不会插入历史 |
| Fact / 业务上下文 | 不注入。Prompt 禁止输出 peopleId、tenantId、inCare |
| 模型配置 | 同一个 `healixChatModel`：`OpenAiChatModel`，`modelName` 默认 `deepseek-chat`，`temperature` 默认 `0.3`，`maxTokens` 默认 `8192`，timeout 90s，`baseUrl` 规范化后以 `/v1` 结尾 |
| 传给 LangChain4j 的结构 | `List<ChatMessage>` = `[SystemMessage, UserMessage]`。无 tool specifications |
| 返回 | `LlmResponse(content, fromLlm, promptTokens, completionTokens)`。空或 `fromLlm=false` → `UNKNOWN` |

示意（解释用，不是日志）：

```json
{
  "messages": [
    {"type": "SYSTEM", "text": "你是 Healix 健康问题理解器。只输出一个 JSON 对象..."},
    {"type": "USER", "text": "{\"userMessage\":\"最近7天我的体重是增加了还是减少了？\"}"}
  ]
}
```

解析器 `HealthUnderstandingParser.parse` 要求 JSON 对象含 `intentKind`、`topics[]`、`facets[]`、`timeRange`、布尔 `clarificationRequired`。非法则 `UNKNOWN`，**不**回退关键词。` ``` ` 围栏会被剥掉后再找 `{...}`。

理解调用的 Trace 会记两次 `MODEL_REQUEST`，且 source 不一致（源码行为，见 §8.1）：

- `LlmClient.beginHarnessModel`：栈顶是 `GENERAL_LLM` 时改记成 `TOOL_LLM_TEXT`，并 `noteNestedTextLlm()`。
- 同一次 `chatModel.generate` 上的 `AgentModelTraceListener` 再记一次。此时源栈仍是空的，listener 看到的 source 是 `GENERAL_LLM`。

### 3.2 Patient：回答模型第一次 `generate`

发生条件：`PatientAssistantAgent` bean 存在（API Key 就绪），且前面的预拉没有把执行中断掉。

| 项 | 源码 |
| --- | --- |
| 接口 | `PatientAssistantAgent.handle(@MemoryId executionId, @UserMessage envelope)` |
| System Prompt | 注解 `@SystemMessage(PatientAssistantSystemPrompt.TEXT)`。全文常量，版本 `2.6.0`。不含 envelope、历史、工具 schema、factsheet JSON |
| User Message | `PatientReActRunner.buildEnvelope` 生成的**一整段字符串**，不是多条 ChatMessage |
| 历史 | 不进 LangChain4j ChatMemory。最近最多 3 轮被截成 200 字，写进 envelope 的 `recentHistory:` |
| Fact | 预拉成功时 envelope 只有切片代号、状态、条数（`summarizeSheetBrief`），**没有**数字。数字只存在于工具返回字符串里。规划摘要明确写了「以上为规划摘要，不是已查询到的健康数据」 |
| 不注入 | peopleId、accountId、预算。`inCare` 写成 `yes/no`，称呼写成 `patientName` |
| Memory | `StaffCockpitAgentConfig` **没有** `chatMemoryProvider`。`@MemoryId` 只作为 `ToolProviderRequest.chatMemoryId`，用来对上 `executionId` |
| 工具 schema | `toolProvider=true`（默认）时，`provideTools` 在本次 `handle` 里、第一次 `generate` 之前，于调用线程执行一次（契约测试 k5）。只暴露当前快照里 `modelVisible` 且方法上有 `@Tool` 的零参工具 |
| 包装 | `PlannerChatModelGuard` 在 `delegate.generate` 前做生命周期授权和 planner 预算；返回后若带 tool call，按注册表白名单复核，不通过则抛 `AgentExecutionAbortedException`，工具方法不会执行 |
| 返回结构 | `Response<AiMessage>`。`AiMessage.text()` 和/或 `toolExecutionRequests()`。Healix 的 `Result<String>` 只在循环结束后取最终文本 |

envelope 示意（字段来自 `buildEnvelope`，数字是解释）：

```text
inCare=yes
patientName=张三
topicHint=STATUS
planningSummary:
- intentKind=SINGLE
- topics=WEIGHT
- requiredFacts=WEIGHT_TREND_DELTA
- plannedTools=getVitalTrends
- note=以上为规划摘要，不是已查询到的健康数据；须依据工具有效事实回答。
prefetchedTools=getVitalTrends
prefetchedFacts:
[PROFILE OK] 1 facts; [TREND OK] 3 facts; [INSIGHT OK] 0 facts;
recentHistory:
- user: ...
- assistant: ...
---
最近7天我的体重是增加了还是减少了？
```

`getVitalTrends` 的 `build(STATUS)` 会合并 PROFILE、TREND、INSIGHT。摘要字符串只打印 TREND 和 PROFILE。INSIGHT 进 fact sheet，不进工具返回文本。

第一次回答模型返回的两种形态（LangChain4j `AiMessage`，示意）：

```json
{"text": "近7天体重在增加。", "toolExecutionRequests": []}
```

```json
{"text": null, "toolExecutionRequests": [{"id": "call_1", "name": "getVitalTrends", "arguments": "{}"}]}
```

Healix 不解析这个对象。`PlannerChatModelGuard.after` 只在 `hasToolExecutionRequests()` 时检查每个 `name` 是否在注册表、agentType 匹配、`modelVisible`、且在 `allowedTools`。通过后 `incrementToolRounds()`，把原响应交回 LangChain4j。

### 3.3 Staff：第一次模型调用取决于分支

| 分支 | 第一次模型在哪 | System / User |
| --- | --- | --- |
| 软入口 ReAct | `StaffCockpitAgent.handle` | System 是接口上的 text block（驾驶舱 8 条规则）。User 是 `buildEnvelope`：`hasPatient`、可选 `peopleId` 与 `patientName`、`hasImage`、最多 4 轮历史各 200 字、`---`、用户原文。Staff envelope **会写出 peopleId** |
| 芯片 / 有图直调 / GENERAL_CHAT | 不经过 Cockpit Planner。模型若发生，发生在工具内部的 `LlmClient` | 例如 `GeneralChatHandler` 自己拼 system，user 是 `cmd.message()`，history 是 TurnContext 里的 Redis 轮次 |
| `answerGeneralChat` 且 sink 非空且 LLM 开启 | `LlmClient.streamChat` | 这是 Staff 路径上唯一把 token 推到 SSE `token` 事件的主路径（`GeneralChatHandler` 116 行附近） |

Staff **没有** Patient 的理解模型和事实预拉。

`StaffCockpitAgent` 与 `PatientAssistantAgent` 共用一个 `healixChatModel` 实例，各自包一层 `PlannerChatModelGuard`。配置在 `StaffCockpitAgentConfig`。

---

## 4. Tool 调用完整过程

### 4.1 注册与暴露（两条链路共用机制，名单不同）

注册：`AgentToolRegistry` 启动时反射扫描 `StaffAgentTools` 与 `PatientAssistantTools` 的 public、非 static、无参、返回 `String`、且带 `@AgentToolMeta` 的方法。`toolCode` 必须等于方法名。`modelVisible=true` 必须同时有 `@Tool`，且 `ToolSpecification.name` 等于 `toolCode`。校验失败且 `registry-validate=true`（默认）时启动失败。

类注释写「A2 不把注册表接到 Runner」。当前 `StaffCockpitAgentConfig` 已经把注册表接进 `AgentRuntimeToolProvider` 和 `PlannerChatModelGuard`。以配置类为准。

执行入口只有 `AgentToolInvoker`：

- 业务预拉 / 芯片：`invokeDirect(toolCode)`，`via=DIRECT`，看 `allowedDirect`。
- 模型：`invokeFromModel(ToolExecutionRequest, memoryId)`，`via=MODEL`，看 `allowedTools`，且 `modelVisible` 必须为 true。

`memoryId` 必须等于当前线程 `AgentExecutionContext.executionId`，且登记表里的对象就是 ThreadLocal 里的那一个。否则 `CONTEXT_MISSING` 或 `CONTEXT_MISMATCH`。

**所有生产工具都是无参方法。** 模型不能传 peopleId、日期、指标名。这些来自 ThreadLocal：

- Patient：`PatientAssistantTurnContext`（账号、就诊人、租户、inCare、称呼、topic、progress）。
- Staff：`StaffAgentTurnContext.command()`（原 `AgentChatCommand`，含消息正文、图片、intake 字段）。

`AgentToolInvoker.argumentsAreEmpty`：参数必须是 null、空白，或 JSON 对象 `{}`。其他内容在**缓存未命中**时返回 `ERROR: 参数无效`，`rejectionReason=ARGUMENTS`，不执行方法。若本轮 SAME_TURN 已经缓存了成功结果，缓存判断在参数检查之前，模型再次调用会直接拿到缓存字符串，**不会**因为 arguments 非空被拒。这是源码顺序，不是猜测。

SAME_TURN 指纹：`agentType|executionId|tenantId|peopleId|toolCode|{}` 的 SHA-256。进行中重入返回 `ERROR: 正在处理中`。`ERROR:` 开头的结果不缓存。

失败时：

- 模型路径：业务异常收成 `ERROR: ...` 字符串交回模型，不把堆栈给模型。`AgentExecutionAbortedException` 继续抛，打断 LangChain4j 循环。
- DIRECT 路径：业务异常作为 `thrown` 抛回调用方。Patient 预拉对 `BUSINESS` 记日志后继续下一个工具；`PERMISSION` / `UNKNOWN` / abort 中断后续。

`careModeOnly` 注解存在，当前生产工具都没有把它设为 true。未入组时 `getPlanAndGoals` 仍对模型可见，方法内部返回「未入组」说明。

`role-tools` 默认空。空角色或未列出的角色视为全部工具开放。

### 4.2 Patient 实际注册的 4 个工具

快照：`hasImage` 恒为 false，四个工具都不要求图片、不要求 careModeOnly。有 peopleId（Facade 总会带 JWT 就诊人）时，四个都同时进入 `allowedTools` 和 `allowedDirect`。

数据都进 `AssistantContextBuilder.build`，不写库。工具返回的是纯文本摘要，不是 JSON。

#### listCapabilities

| 项目 | 内容 |
| --- | --- |
| Tool 名称 | `listCapabilities` |
| Java 类 / 方法 | `PatientAssistantTools.listCapabilities` |
| 注册 | 方法上 `@AgentToolMeta` + `@Tool`，由 `AgentToolRegistry` 扫描 |
| 暴露 | PATIENT 且模型可见。理解结果含 CAPABILITIES，或旧芯片 CAPABILITY/CHITCHAT，或回答模型自己选择 |
| 输入参数 | 无。不读用户句子 |
| 业务处理 | 按 `turn.inCare()` 拼固定能力清单 |
| 数据来源 | 无数据库查询 |
| 返回 | 多行中文文本 |
| 异常 | 无业务 try。TurnContext 缺失抛 `IllegalStateException`，DIRECT 上抛，MODEL 收成 ERROR 字符串 |

#### getVitalTrends

| 项目 | 内容 |
| --- | --- |
| Tool 名称 | `getVitalTrends` |
| Java 类 / 方法 | `PatientAssistantTools.getVitalTrends` → `loadAndSummarize(..., STATUS, "TREND", "PROFILE")` |
| 暴露 | 问指标/趋势时由理解器映射，或模型按 System Prompt 第 2 条选择。窗口固定 7 天，模型不能改 |
| 输入参数 | 无 |
| 业务处理 | `contextBuilder.build(accountId, peopleId, STATUS)`，再只把 TREND、PROFILE 打成文本 |
| 数据来源 | `TrendSummaryService.summarizeOwned` → `MetricService.list` → `vitalRecordMapper.listByPeople`（体重/血压/血糖）。睡眠 `sleep_log`，运动 `exercise_session`。BMI 另算。归属先 `assertOwned`。窗口：今天往前 `windowDays-1` 天的 0 点到今天 23:59:59，`windowDays=7`。至少 2 个点才写 delta，`delta = 窗口内最后一个值 - 第一个值`，正数带 `+`（`AssistantNumbers.plainSigned`）。INSIGHT 会建进 sheet，但不会出现在返回文本 |
| 返回 | `[TREND OK]` 下若干 `· 标签：值单位（日期）`。空则「（空）还没有这类记录」 |
| 异常 | `BUSINESS` → `AgentErrors.toolResult` 的 `ERROR:` 字符串，不登记 fact contribution。`PERMISSION` / `UNKNOWN` 原样抛。abort 原样抛 |

事实 id 示例（源码拼接）：`trend.WEIGHT.latest`、`trend.WEIGHT.delta`、`trend.WEIGHT.points`、`trend.bp.latest`、`trend.WEIGHT.stale`。`sourceTable` 对体重/血压/血糖/BMI 为 `vital_record`。

#### getPlanAndGoals

| 项目 | 内容 |
| --- | --- |
| Tool 名称 | `getPlanAndGoals` |
| Java 类 / 方法 | `PatientAssistantTools.getPlanAndGoals` |
| 暴露 | 模型可见。未入组不从快照剔除 |
| 输入参数 | 无 |
| 业务处理 | `inCare=false` 时不查库，直接返回未入组说明，并 `trace`。`inCare=true` 时 `build(..., PLAN)`，摘要切片 `GOALS`、`PLAN_TODAY`、`PROFILE` |
| 数据来源 | `CarePlanCheckinService.getPatientToday(tenantId, peopleId, 今天)`；体重目标进度再 `MetricService.listWeightForGoalProgress`。事实来源表名写在 `EvidenceFact.sourceTable`：`care_plan_task_checkin`、`care_plan_task` 等 |
| 返回 | 未入组：固定中文。已入组：切片文本 |
| 异常 | 同 `loadAndSummarize` |

#### getServiceMode

| 项目 | 内容 |
| --- | --- |
| Tool 名称 | `getServiceMode` |
| Java 类 / 方法 | `PatientAssistantTools.getServiceMode` |
| 暴露 | 模型可见 |
| 输入参数 | 无 |
| 业务处理 | `build(..., SERVICE)`，摘要 `SERVICE`、`PROFILE` |
| 数据来源 | `inCare` 来自 `AssistantAccessGuard.isInCare`；PROFILE 来自 `IdentityService.requirePeople`。SERVICE 事实 `service.inCare`，sourceTable 写作 `people_org_membership` |
| 返回 | 切片文本 |
| 异常 | 同 `loadAndSummarize` |

### 4.3 Staff 实际注册的工具

扫描类：`StaffAgentTools`。模型能否看见，还要过 `AgentToolPolicy`：`requiresPatient` 且没有 `peopleId` 则 DIRECT 和 MODEL 都没有；`requiresImage` 且没有图则只从 MODEL 去掉，DIRECT 仍保留（芯片可以直调）。

下表「返回给模型的字符串」都是 `summarize(AgentResponse)`：`capability=... intent=... reply=...`（reply 超过 500 字截断）。真正给前端的卡片是 `StaffAgentTurnContext.record` 保存的 `AgentResponse`，不是这串摘要。`patientContext` / `orgBrief` 例外，它们直接返回快照文本，不 `record`。

#### createArchiveDraft

| 项目 | 内容 |
| --- | --- |
| 名称 | `createArchiveDraft` |
| 类 / 方法 | `StaffAgentTools.createArchiveDraft` → `CreateArchiveHandler.execute` |
| 注册 | `@AgentToolMeta` modelVisible 默认 true，`READ` + `READ_ONLY` + `SAME_TURN` |
| 暴露 | 无患者也可（建档本身不 requiresPatient）。机构会话芯片允许 |
| 参数 | 无。正文来自 `cmd.message()`，缺字段时合并历史 `ChatTurn` |
| 业务 | `CreateArchiveParser.parse` 抽姓名/手机/生日/性别 → `OrgWorkspaceService.findPossibleDuplicates`。齐全且无重复时打开预填表单，**不静默入库** |
| 数据 | 机构患者查重，不是就诊人指标库 |
| 返回 | 结构化 `CREATE_ARCHIVE` + 摘要字符串 |
| 异常 | `BusinessException` 收成 `CREATE_ARCHIVE_ERROR` 响应，不抛出 |

#### extractChatRecords

| 项目 | 内容 |
| --- | --- |
| 名称 | `extractChatRecords` |
| 类 / 方法 | `StaffAgentTools.extractChatRecords` → `ChatExtractHandler.execute` → `ChatExtractService.extract` 或 `extractIntake` |
| 暴露 | `requiresPatient=true`。无患者时 Policy 不暴露；方法内仍有一道同样的 ERROR 字符串 |
| 参数 | 无。有 `intakeFields` 走问卷抽取，否则抽整段 `cmd.message()` |
| 业务 | `LlmClient.chat("chat-extract", SYSTEM_PROMPT, body, 空历史)`，再 `ChatExtractNormalizer`。不把会话里上一轮方案当数据源。确认前不写指标库 |
| 数据 | 模型抽取 + `BasicArchiveService` 填当前档案、重复标记 |
| 返回 | `CHAT_EXTRACT`，`extracted=ChatExtractCard` |
| 异常 | 超长或模型空结果抛 `BusinessException`，`runPrimary` 收成 `ERROR:` 字符串 |

#### generateCarePlan / reviseCarePlan / carePlanFromChip

| 项目 | 内容 |
| --- | --- |
| 名称 | `generateCarePlan`、`reviseCarePlan` 模型可见；`carePlanFromChip` `modelVisible=false`，只给芯片 DIRECT |
| 类 / 方法 | `StaffAgentTools` → `CarePlanAgentService.generateStream(..., requireLlm=true, history)` 或 `reviseStream(..., history)` |
| 暴露 | `requiresPatient`。类别 `LLM_TEXT`，效果 `DRAFT_WRITE`。Invoker 在真正执行前发 progress：「这一步通常需要 1～3 分钟…」 |
| 参数 | 无。instruction = `cmd.message()`，空则「生成管理方案」。history 来自 TurnContext（Redis 短窗） |
| 业务（生成） | `generateInternal`：先 `CarePlanContextTools.loadCarePlanContext` 读档案/病种/过敏/指标。`healix.agent.enabled && LlmClient.isEnabled()` 时走 `CarePlanLlmGenerator.tryGenerate`（`streamChat` scene=`CARE_PLAN_GENERATE`，System=`skills/management-plan/SKILL.md` 或兜底句，User=`buildUserMessage`，history=会话轮次）。成功 → source=`LLM`。失败且 **Staff 工具传入 `requireLlm=true`** → 抛 `BusinessException`「AI 生成失败…」，**不**回落模板。仅当其他调用方 `requireLlm=false` 时才 `TEMPLATE_FALLBACK` / 纯 `TEMPLATE` |
| 业务（修订） | `reviseStream` 无草稿 → 改调 `generateStream(..., requireLlm=true)`。有草稿 → `reviseAndPersist`：LLM 未开直接抛「LLM 未启用…」；`tryRevise`（scene=`CARE_PLAN_REVISE`，System=SKILL + 修订硬性补充）空结果 → 抛「AI 修订失败…」，**禁止模板回落**。成功后 `carePlanService.updateDraft` |
| 数据 | 上下文工具 + 方案草稿表。发布不在本工具内自动完成；actions 含「确认发布方案」 |
| 返回 | `CARE_PLAN`，intent `CARE_PLAN_GENERATE` 或 `CARE_PLAN_REVISE`，`extracted=CarePlanBundleDto` |
| 异常 | `runPrimary` 把异常收成 `ERROR:`；abort 继续抛 |

#### generateReportSummary / reviseReportSummary / reportSummaryFromChip

| 项目 | 内容 |
| --- | --- |
| 名称 | 前两个模型可见；`reportSummaryFromChip` 隐藏，芯片 DIRECT，`ReviseMode.AUTO` |
| 类 / 方法 | `StaffAgentTools.runReportSummary` → `ReportSummaryHandler.executeStream` → `ReportSummaryGenerator.generate` |
| 暴露 | `requiresPatient`，`LLM_TEXT` + `DRAFT_WRITE` |
| 参数 | 无。模式由调用方传入，不来自模型参数 |
| 业务 | Handler 用 `HealthReportService` 找/建报告草稿。`ReportSummaryGenerator`：`LlmClient.isEnabled()==false` → 第二人称分档**模板**草稿（`fromLlm=false`）。开启时 System=`skills/report-summary/SKILL.md`（或兜底句）；生成 User=`buildDigest(content_json)`；修订 User=`{reportDigest,currentDraft,instruction}` JSON，scene=`REPORT_SUMMARY` / `REPORT_SUMMARY_REVISE`。**history 恒为 `List.of()`**。有 SSE 用 `streamChat`，否则 `chat`。解析 JSON 字段 `staffComment/nextFocus/quarterAdvice`（及 insights/highlights），经 `ComplianceText.filter`；空内容或解析失败 → 模板回落 |
| 数据 | 管理报告 `content_json` 压缩摘要，不是 C 端体征工具 |
| 返回 | 报告 capability 的 `AgentResponse`（handler 内组装） |
| 异常 | handler 对缺患者返回失败响应；其他异常由 `runPrimary` 收成 ERROR |

#### ocrLab / ocrExam / ocrMed / ocrAutoClassify

| 项目 | 内容 |
| --- | --- |
| 名称 | 四个都模型可见，且 `requiresPatient` + `requiresImage` |
| 类 / 方法 | `ocrLab` → `OcrLabHandler` → `LabOcrRecognitionService.recognize`。Exam/Med 对称。`ocrAutoClassify` → `ObservationReportIngestService.readImageText`，聊天截图则 `ChatExtractService.extract`，否则 `structureFromText` 再按 LAB/MED/EXAM 分类 |
| 暴露 | 没图时模型看不见。软入口「有图且有患者」不经过模型，Gateway 分支直接 DIRECT `ocrAutoClassify` |
| 参数 | 无。图片是 `cmd.imageBase64()` / `imageMimeType`，支持 `data:` URL 前缀 |
| 业务 | 识别结果做成预填卡片。检验单还会 `ImageFileService.save`。注释与实现都是核对后入库，不是工具内确认入库 |
| 数据 | 图片字节 + 视觉模型（`AgentLlmConfig` 注释写明识图不走 `healixChatModel`，走 `DeepSeekChatCompletionsClient`）。OCR 成功路径 Invoker 把 source 帧设为 `TOOL_LLM_VISION` |
| 返回 | 对应 capability 的预览 DTO 放进 `extracted` |
| 异常 | 无图/无患者返回 ERROR 字符串。识别 `BusinessException` 收成带 message 的响应；其他异常固定「识别失败…」 |

#### answerGeneralChat

| 项目 | 内容 |
| --- | --- |
| 名称 | `answerGeneralChat` |
| 类 / 方法 | `StaffAgentTools.answerGeneralChat` → `GeneralChatHandler.execute` 或 `executeStream` |
| 暴露 | 无患者要求，机构会话和患者会话都能看见。`LLM_TEXT` + `READ_ONLY`，不去重 |
| 参数 | 无 |
| 业务 | 机构会话：`StaffBizTools.loadOrgBrief` 后 `streamChat` 或 `chat`，scene `COCKPIT_ORG_CHAT`。患者会话：`loadFocusContext` + `CarePlanContextService.load`，scene `GENERAL_CHAT`。有 SSE 且 LLM 开启时逐 token `AgentStreamEvent.token` |
| 数据 | `CockpitService.summary/topUrgent/focus`，患者上下文服务。系统提示由 handler 私有方法拼，不是 Cockpit Agent 的 `@SystemMessage` |
| 返回 | capability `GENERAL_CHAT`。Runner 若走 Planner，这个结果会通过 `lastAny` 覆盖 Planner 最终文本 |
| 异常 | `runPrimary` 收成 ERROR |

#### patientContext

| 项目 | 内容 |
| --- | --- |
| 名称 | `patientContext` |
| 类 / 方法 | `StaffAgentTools.patientContext` |
| 暴露 | `requiresPatient`，`READ_ONLY` + `SAME_TURN` |
| 参数 | 无 |
| 业务 | `staffBizTools.loadFocusContext(tenant, org, peopleId)` |
| 数据 | `CockpitService.focus`，再附加生活方式摘要文本 |
| 返回 | `bundle.text()`，空则「未取到患者上下文」。不 `record` 结构化卡片 |
| 异常 | abort 抛出；其他 `ERROR:` 字符串 |

#### orgBrief

| 项目 | 内容 |
| --- | --- |
| 名称 | `orgBrief` |
| 类 / 方法 | `StaffAgentTools.orgBrief` |
| 暴露 | 不要求患者，机构会话可调用。`SAME_TURN` |
| 参数 | 无。`cmd.message()` 会传给 `loadOrgBrief`，用来决定是否挂「建组 / 批量分配」按钮；按钮在 bundle 里，返回给模型的只有 `text()` |
| 业务 | `CockpitService.summary` + `topUrgent(..., 5)` |
| 数据 | 驾驶舱今日摘要与优先名单 |
| 返回 | 摘要文本或「未取到机构摘要」 |
| 异常 | 同 patientContext |

### 4.4 模型为什么会选某个工具

Healix **没有**在回答模型之外再写一套「若关键词则强制调用」的路由器（理解器失败时明确不回退关键词）。回答模型看到的是：

1. System Prompt 里的工具使用规则（Patient 13 条，Staff 8 条）。
2. 本次 `provideTools` 放进请求的 `ToolSpecification`（名字 = 方法名，描述 = `@Tool` 文案，参数 schema 为空）。
3. User envelope 里的 `plannedTools` / `prefetchedTools`（仅 Patient）。

选哪个工具是模型输出的 `toolExecutionRequests[].name`。Healix 只做白名单复核和执行，不改写模型选中的名字。Patient 在此之前可能已经按理解 JSON **预拉**过同一工具；那次不是模型选择，是 `HealthDataRequirementPlanner` 的确定性映射。

---

## 5. 模型与 Tool 多轮交互

```mermaid
sequenceDiagram
  participant App as Healix Runner
  participant Guard as PlannerChatModelGuard
  participant LC as LangChain4j AiServices 0.35
  participant Model as OpenAiChatModel
  participant Prov as AgentRuntimeToolProvider
  participant Inv as AgentToolInvoker
  participant Bean as Tools Bean

  App->>LC: handle(executionId, envelope)
  Note over LC: 框架：调用线程上 provideTools 一次
  LC->>Prov: provideTools(chatMemoryId=executionId)
  Prov-->>LC: name -> 自定义 ToolExecutor
  LC->>Guard: generate(messages, toolSpecs)
  Note over Guard: Healix：授权、预算、压入 AGENT_PLANNER
  Guard->>Model: generate(messages, toolSpecs)
  Model-->>Guard: AiMessage 文本或 toolCalls
  Guard->>Guard: 白名单不过则抛异常；通过则 toolRounds++
  alt 纯文本
    Guard-->>LC: AiMessage.text
    LC-->>App: Result.content
  else 一个或多个 toolCall
    loop 框架按返回顺序、调用线程串行
      LC->>Inv: executor(toolRequest, memoryId)
      Inv->>Inv: 上下文 / 白名单 / 预算 / 去重 / 参数必须为空
      Inv->>Bean: method.invoke(bean) 无参
      Bean-->>Inv: String
      Inv-->>LC: 字符串或抛 AgentExecutionAbortedException
    end
    Note over LC: 框架：把本轮 AiMessage 与 ToolExecutionResultMessage 放进下一轮 messages，再次 generate
    LC->>Guard: generate(更长的 messages, 同一批 toolSpecs)
    Guard->>Model: 第二次及以后的请求
    Model-->>App: 直到文本或抛错
  end
```

分工：

| 步骤 | 谁做 |
| --- | --- |
| 把 `@SystemMessage` 和 `@UserMessage` 收成消息列表 | 框架 `AiServices` |
| 持久化多轮对话记忆 | **不做**。生产配置没有 `chatMemory`。历史是 Healix 拼进 envelope 或传给 `LlmClient` 的 `ChatTurn` |
| 第一次提交模型 | 框架调用 `ChatLanguageModel.generate(messages, toolSpecifications)`，实际对象是 `PlannerChatModelGuard` |
| 识别 tool call | 框架看 `AiMessage.hasToolExecutionRequests()`。Healix 的 Guard 再复核名字 |
| 按名字找 Java 方法 | `AgentRuntimeToolProvider` 在 provide 时已经把 `ToolSpecification` 绑到 `invoker::invokeFromModel`。Invoker 再用 `registry.find(request.name())` 取 `Method`，按声明类找到 `StaffAgentTools` 或 `PatientAssistantTools` 实例 |
| 解析参数 | 框架把模型 arguments 放进 `ToolExecutionRequest`。Healix 不按 schema 绑定到 Java 参数（方法无参），只检查是不是空对象 |
| 执行工具 | `Method.invoke`。Patient 读 TurnContext；Staff 读 TurnContext 里的原始 command |
| 结果交回模型 | **已对照** `DefaultAiServices`（0.35.0 sources）：无 ChatMemory 时，`messages` 先是 `[SystemMessage?, UserMessage]`；每次模型返回后 `messages.add(aiMessage)`；对每个 tool call 执行后 `ToolExecutionResultMessage.from(request, resultString)` 再 `messages.add(...)`；然后 `chatModel.generate(messages, toolSpecifications)`。有 ChatMemory 时改走 memory.add，生产 Planner **未配置** ChatMemory |
| 能否再调其他工具 | 能。框架 `while (true)`：无 tool call 则 `break`；有则执行完再 generate。同一 `AiMessage` 里多个 request 按列表顺序 for 循环执行 |
| 结束 | `MAX_SEQUENTIAL_TOOL_EXECUTIONS = 100`（源码常量 + 契约测试 k18）。这是框架上限。Healix 自己的上限是 `maxPlannerRequests`（Patient 4 / Staff 5，含每一次 generate）和 `maxToolCalls`（都是 4）。默认 `enforce=false`，超限只 `BUDGET_WARN`，循环仍可能继续，直到框架 100 或模型停。超 100 抛 runtime「exceeded %s sequential tool executions」 |
| 自定义 Executor 抛异常 | 契约测试 k9 + sources：`toolExecutor.execute` 的异常直接冒出 `handle()`，不会被框架吞成工具字符串。Invoker 对 abort 抛、对业务失败返回 `ERROR:` 字符串。若模型点了未在 map 里的名字，`toolExecutors.get` 为 null 会 NPE——Healix 靠 Guard 白名单在工具跑之前拦掉 |
| `toolProvider=false` 回滚 | `builder.tools(bean)`，走 `DefaultToolExecutor`。契约测试 k4：它会把异常 message 吞进工具结果。这不是默认路径 |

第二次模型请求相对第一次的变化（`DefaultAiServices` + Healix）：

- System Prompt 不变（仍是接口上的常量，无 memory 时 system 只在初始 `messages` 里加一次）。
- 原来的 User envelope 还在。
- 多了上一条 `AiMessage`（含 tool call）以及每条 `ToolExecutionResultMessage`（text = Invoker 返回的字符串）。
- Patient 预拉已经把事实放进 TurnContext，但**不会**自动变成一条 Tool Result。模型若不再调用工具，它在消息里看不到那些数字，只能看到 envelope 里的条数摘要。预拉的意义是：模型若调用同名工具，SAME_TURN 直接返回第一次的摘要字符串，不再查库。
- `toolRounds` 在 Guard 确认这批 tool call 合法之后 +1，不是在工具执行完之后。
- Staff 工具若 `record` 了 `AgentResponse`，循环结束后 Runner 不用最终文本。

`provideTools` 每个 `handle()` 一次，在第一次 `generate` 之前（`DefaultAiServices` 176–188 行 + 契约测试 k5）。因此一次回答里工具名单不变。Patient 预拉发生在 `handle()` 之前，不改变名单。

### 5.1 Patient：两条 Tool 路径必须分开

| 路径 | 谁决定 | 入口 | 结果放哪 | 是否进入回答模型首轮 messages |
| --- | --- | --- | --- | --- |
| DIRECT 预拉 | `HealthDataRequirementPlanner` → Runner | `AgentToolInvoker.invokeDirect` | ① 完整数字摘要字符串进 **execution 去重缓存**；② 完整 `EvidenceFact` 进 **TurnContext.sheet**；③ 工具名进 `toolTrace`；④ contribution 进 TurnContext（Facade **不读**） | **否**。envelope 只用 `summarizeSheetBrief`：切片代号 + 状态 + **facts 条数**，不含 `value` |
| 模型 Tool Call | 回答模型 `toolExecutionRequests` | `ToolProvider` → `invokeFromModel` | 返回字符串由 `DefaultAiServices` 写成 `ToolExecutionResultMessage` 塞进下一轮 messages | **是**（从第二轮 generate 起）。若本轮已 DIRECT 过同名工具，SAME_TURN 直接返回缓存里那份**带数字的完整摘要**，不再查库 |

因此：**预拉查到了数字 ≠ 回答模型首轮已经看到数字。** 数字进回答模型的合法通道，是模型再调 Tool（或同轮去重回填），不是 envelope。

`buildEnvelope` 里这句是源码硬约束（不是注释愿望）：

```text
- note=以上为规划摘要，不是已查询到的健康数据；须依据工具有效事实回答。
```

### 5.2 Patient 模型输入 / 输出逐轮表（体重增减问句）

下表「发送给模型」列以源码拼装规则为准；「模型返回」无真实日志处标 **示意**。

| 轮次 | 发送给模型的内容（源码） | 模型返回 | 系统动作 |
| --- | --- | --- | --- |
| **理解阶段**（`LlmClient.chat`，scene=`health-understanding`） | **System** = `HealthUnderstandingPrompt.TEXT`。**User** = `{"userMessage":"最近7天我的体重是增加了还是减少了？"}`（有 topic 才加 `topicHint`）。**history** = Runner 传入的 `List.of()`，即空。无 Fact、无 Tool schema、无预拉结果 | **示意** JSON：`intentKind=SINGLE`，`topics=["WEIGHT"]`，`facets=["DIRECTION"]` 或 `["TREND"]`，`timeRange=RECENT_7_DAYS`，`clarificationRequired=false`。解析失败 → `UNKNOWN`，不回退关键词 | `toIntentResult`：DIRECTION→TREND。`HealthDataRequirementPlanner` → `requiredFacts=WEIGHT_TREND_DELTA`，`prefetchTools=[getVitalTrends]`。然后 **DIRECT** `invokeDirect("getVitalTrends")`（不是模型 Tool Call） |
| **预拉（非模型轮）** | 无模型调用 | — | `getVitalTrends` → `AssistantContextBuilder.build(STATUS)` → `TrendSummaryService` / `vital_record`。方法返回 **完整摘要字符串**（含「最近体重：…」「体重近7日变化：+1kg」等，源码字段规则）。该字符串：`shouldCache` 后写入 `AgentExecutionContext.dedupeCache`；同时 `mergeSheet` 写入 TurnContext。**不**调用 `AiServices`，**不**产生 `ToolExecutionResultMessage` |
| **回答第 1 轮**（`PatientAssistantAgent.handle` → `PlannerChatModelGuard` → `OpenAiChatModel.generate`） | **messages**（无 ChatMemory）=`[SystemMessage(PatientAssistantSystemPrompt.TEXT), UserMessage(envelope)]`。envelope 典型内容：`inCare` / `patientName` / `planningSummary`（intent、topics、requiredFacts、plannedTools、**无数字**）/ `prefetchedTools=getVitalTrends` / `prefetchedFacts:` 仅如 `[PROFILE OK] 1 facts; [TREND OK] 3 facts; [INSIGHT OK] 0 facts;` / 可选 `recentHistory`（最多 3 轮截断）/ `---` / 用户原句。另附 **ToolSpecification×4**（零参）。**完整体重数字摘要此时不在 messages 里** | **示意 A**：纯文本（无 tool call）→ 模型在首轮 **没有**合法数字通道，只能靠编造或拒答；Prompt 禁止编造。**示意 B**：`toolCalls=[{name:"getVitalTrends", arguments:"{}"}]` | A：跳出工具循环，进入 sanitize + Reply Guard。B：`invokeFromModel` → SAME_TURN **命中预拉缓存**，返回与预拉相同的完整摘要字符串；框架 `messages.add(AiMessage)` + `messages.add(ToolExecutionResultMessage)` |
| **回答第 2 轮**（仅第 1 轮选了 Tool） | 上一轮全部 messages + 含 tool call 的 AiMessage + **Tool Result 文本（首次出现完整数字）** + 同一批 toolSpecs | **示意**：纯文本「近7天体重增加了 1kg…」（方向规则见 System Prompt 13.18）。或再要别的 Tool | 无 tool call 则结束循环，取 `Result.content()` |
| **最终轮之后（非模型）** | — | — | `AgentReplyPlainText.sanitize` → `AssistantReplyGuard`（禁词 + `SafetyValidator`；**sheet 参数未参与校验**）→ `finishAssistant`。sheet / contribution 可进审计 `contextJson`，**不再**二次喂给模型 |

#### 对「模型依据什么说出增加了 1kg」的源码答案

1. **DIRECT 预拉的真实结果**：是带数字的工具摘要字符串 + TurnContext 里的 `EvidenceFact`（如 `trend.WEIGHT.delta`）。  
2. **预拉结果有没有进入回答模型首轮上下文？** **数字没有。** 进入的是条数摘要 `prefetchedFacts`。  
3. **放在哪个字段？** 首轮只有 User envelope 字符串里的 `prefetchedFacts:` / `prefetchedTools=` / `planningSummary`；完整摘要在 **dedupeCache** 与 **TurnContext.sheet**，不在 LangChain4j `messages`。  
4. **模型再调 `getVitalTrends` 是否含数字？** **是。** 返回（或去重命中）的是 `summarizeSlices` 文本，含 label/value/unit/日期。  
5. **最终模型看到的体重趋势摘要**：出现在 **回答第 2 轮** 的 `ToolExecutionResultMessage.text`；若模型第 1 轮不调 Tool，源码路径下它 **拿不到** 这份摘要。

---

## 6. 完整业务示例

场景：C 端用户问「最近7天我的体重是增加了还是减少了？」

前提（源码分支，不是某环境的实测）：API Key 已配置所以 `PatientAssistantAgent` 存在；`healix.agent.enabled=true` 所以理解模型会调用；用户已同意；Input Guard 不命中；就诊人在管与否只影响 envelope 的 `inCare` 和是否还能看到方案工具，这条问句的计划工具是 `getVitalTrends`。

**关键核对（已用源码钉死，见 §5.1～5.2）**：DIRECT 预拉会算出带数字的摘要并缓存，但 `buildEnvelope` 的 `prefetchedFacts` **只写事实条数**；回答模型要看到「+1kg」必须再走模型 Tool Call（通常命中 SAME_TURN 缓存）。若模型首轮直接瞎编数字，Reply Guard **不会**用 sheet 做数字接地。

**模型输出下面全部是示意。** 仓库里没有这条问句的真实 LLM 响应日志。Java 调用顺序和字段名是源码。

1. 用户输入  
   `content = "最近7天我的体重是增加了还是减少了？"`，另有 `clientMsgId`、`sessionId`。topic 可空。

2. Facade 收到的 `AssistantSendCommand`  
   `accountId`、`peopleId` 来自 JWT；`tenantId` 来自登录上下文；`content` 为上面这句话。

3. Guard  
   `AssistantInputGuard` 只匹配停药/换药/调量和索取诊断。这句话 `Kind.NONE`，`fixedReply=null`。不会因为出现「体重」被拦。

4. 落库  
   `prepareTurn` 插入 USER=`COMPLETED`、ASSISTANT=`PENDING`，随后 `markStreaming`。

5. 理解模型输入（示意结构，Prompt 文本是源码常量）  
   System：`HealthUnderstandingPrompt.TEXT`。  
   User：`{"userMessage":"最近7天我的体重是增加了还是减少了？"}`。  
   history：空。  
   Prompt 规则 2 要求「增加还是减少」类输出 `facets` 含 `TREND` 或 `DIRECTION`，`timeRange` 优先 `RECENT_7_DAYS`，topics 含 `WEIGHT`。模型是否照做，源码不保证。

6. 理解模型输出（示意）与规划（源码映射）  
   若解析得到 `facets=[DIRECTION]`、`topics=[WEIGHT]`，`toIntentResult` 把 DIRECTION 投影成 TREND。  
   `HealthDataRequirementPlanner` 写入 `requiredFacts=WEIGHT_TREND_DELTA`，`prefetchTools=[getVitalTrends]`。不查数据库。

7. 预拉（DIRECT，不是模型 Tool Call）  
   `invokeDirect("getVitalTrends")`。  
   `AssistantContextBuilder.build(..., STATUS)` → `TrendSummaryService.summarizeOwned(..., 7)` → `vital_record` 中 `WEIGHT` 序列。  
   delta 只有点数 ≥ 2 才有，等于窗口内最后一条减第一条，不是「相对 7 天前同一时刻」的独立 SQL。

8. DIRECT 返回值（示意）——**有数字，只进缓存 / TurnContext，不进首轮 messages**  
   假设窗口内两条记录 70.0 → 71.0，方法返回：

```text
[TREND OK]
· 最近体重：71kg（2026-12-03）
· 体重近7日变化：+1kg
· 体重点数：2
[PROFILE OK]
· 称呼：张三
```

   写入 `dedupeCache` + `mergeSheet`。随后 `buildEnvelope` **不会**粘贴这份正文，只会写：  
   `prefetchedFacts:\n[PROFILE OK] 1 facts; [TREND OK] 3 facts; ...`

9. 回答模型第一次输入  
   System：`PatientAssistantSystemPrompt.TEXT`（规则 13.18）。  
   User：envelope（条数摘要，**无 +1 / 71**）+ 四个零参 Tool schema。  
   → 合法数字通道尚未打开。

10. 回答模型第一次输出（示意）  
    `toolCalls=[{name:"getVitalTrends", arguments:"{}"}]`。  
    若直接写「增加了 1kg」而不调工具：messages 里没有预拉数字；Reply Guard **不做** sheet 数字接地，错误数字可原样回 C 端。

11. 模型路径工具  
    SAME_TURN 命中第 8 步缓存，返回同一份带数字摘要。日志：`TOOL_CALL_DEDUPED`。

12. 回答模型第二次输入（数字首次进入 messages）  
    `messages` += AiMessage(toolCalls) + ToolExecutionResultMessage(第 8 步全文)。  
    示意最终文本：「近7天体重增加了 1kg。最近一次记录是 71kg（12月3日）。」

13. Reply Guard  
    `AgentReplyPlainText.sanitize` 去 Markdown。  
    `SafetyValidator`：运动血糖链 + 过敏原链，再 `ComplianceText.filter`（医嘱/处方/诊断等词的子句替换）。  
    再查「确诊|诊断为|你得了|患上了|判定为」和「停药|停服|换药|把剂量|加量|减量|改成每天」。否定前缀（不能、不做…）不算命中。  
    这句话预期 `Outcome.OK`。`sheet` 不参与判断。

14. 落库与返回  
    助手消息 `COMPLETED`，intent 来自 `weakIntentFromTrace`。无 topic 且最后工具是 `getVitalTrends` 时 intent=`STATUS`。  
    `actions`：`查看健康数据 → /health`，`去记录 → /record-hub`。  
    同步：`ApiResult` 里两条 `MessageDto`。  
    流式：此前已有 `ack`、预拉时的 `progress`（「正在查看你的体征记录…」），然后一条 `replace` 带全文，再 `done`。没有 token 事件。

若窗口内少于 2 个点：工具文本没有 delta 行。System Prompt 要求不得猜测方向。模型是否遵守，仍是模型行为。

---

## 7. 异常与分支流程

### 7.1 用户输入被 Input Guard 拦截

仅 Patient。`AssistantInputGuard.check` 在执行上下文打开、工具快照替换之后、任何模型调用之前。

- `MEDICATION_CHANGE`：固定文案要求按医生或健管师建议，不提供停药/换药/调量。
- `DIAGNOSIS_REQUEST`：固定文案「我不能做疾病判断…」。
- 助手消息状态 `BLOCKED`，intent `BLOCKED`，`errorCode` 为 kind 名。
- SSE：`replace` + `done`。同步 Map 同样带回这条消息。
- `close(EARLY_RETURN, kind名)`。
- Staff 没有对应 Guard。Staff 只在自由文本上用 `StaffReplyStatusRule` 拦「我已/已为你…建档|生成|保存|发布…」这类完成声明，命中则整段换成 `AgentErrors.ACTION_CLAIM_REWRITE`，并记 `STAFF_REPLY_REWRITTEN`。结构化卡片不经过它。

### 7.2 模型直接回答，不调用 Tool

Patient：`handle()` 一次 generate 就返回文本。预拉如果已经跑过，数字仍只在 TurnContext 和审计 `contextJson` 里，不在模型消息里。最终文本 sanitize + Reply Guard（**不验数字**）。详见 **§10.6 路径 B**。  
Staff 软入口：同样可以零工具返回文本，再过 `StaffReplyStatusRule`。  
Staff 芯片路径：不存在「模型决定不调工具」。芯片在进模型前就已经 `invokeDirect`。

### 7.3 模型连续调用多个 Tool

框架在同一次 `AiMessage` 里按顺序、在调用线程执行多个 request（契约测试 k12），执行完再发起下一次 generate。模型也可以在下一轮再要另一个工具，直到文本或预算/框架上限。  
Patient 预拉本身也会按 `TOOL_ORDER` 串行多个 DIRECT 工具：`listCapabilities`、`getVitalTrends`、`getPlanAndGoals`、`getServiceMode`。复合意图可以在进回答模型之前连续查多个。  
Staff `consumeStructured` 在多个 `record()` 之后只保留最后一次 primary（或最后一次任意结果）。前面的卡片不会合并返回。

### 7.4 Tool 执行失败

- Patient 工具内部 `BUSINESS`：返回 `ERROR:` 文本，不登记 contribution。预拉继续后面的工具。回答模型若在 MODEL 路径收到该字符串，System Prompt 要求说明取不到、禁止编造。机制汇总见 **§10.6 路径 C**。
- `PERMISSION`（401/403 或 `AccessDeniedException`）和 `UNKNOWN`：Patient 预拉中断，Runner 上抛，Facade 记 FAILED。流式发 `error` 且不发 `done`；同步在收尾写库后把 `BusinessException` 再抛给 `GlobalExceptionHandler`。
- Staff `runPrimary`：异常变成 `ERROR:` 字符串；`invokeNamed` 若字符串以 `ERROR:` 开头，去掉前缀当用户可见回复。Planner 路径则把 `ERROR:` 交回模型，由模型组织中文，除非该工具已经 `record` 了响应。

### 7.5 Tool 参数错误

生产工具没有业务参数。模型若给出非空 JSON，且本轮没有 SAME_TURN 缓存：`status=REJECTED`，文本 `ERROR: 参数无效`，`rejectionReason=ARGUMENTS`。MODEL 路径把这句返回给模型，不抛 abort。  
缓存已命中时不会走到这段检查。  
缺患者 / 缺图片：Policy 通常已经不把工具给模型。若仍被 DIRECT 调用，Invoker 返回注解里的 `missingPatientMessage` / `missingImageMessage`，reason `PRECONDITION`。

### 7.6 模型调用失败

- 理解模型：`LlmClient.chat` catch 后返回 `LlmResponse.disabled()`，理解变成 `UNKNOWN`，不抛给用户。回答模型仍可能继续。
- 回答模型 / Planner：异常若不是 abort、PERMISSION、UNKNOWN，Patient 回落事实清单或 `listCapabilities`，`modelUsed=false`（**§10.6 路径 D**）。Staff Planner 回落 `answerGeneralChat`。
- Facade 未分类异常：状态 FAILED，`errorCode=LLM_ERROR`，流式 `error.message = AgentErrors.PATIENT_UNAVAILABLE`（「助手暂时无法回答，请稍后重试」）。同步不把原始异常 message 放进 Map；FAILED 的 content 为空。
- `AgentModelTraceListener.onError` 记 `MODEL_ERROR`。`LlmClient` 另记 `LLM_FAILED` 到 diag logger（完整堆栈），observer **不**订阅 diag。

### 7.7 Reply Guard 拦截或修正

Patient `PHRASE_BLOCK`：最终文案换成「这部分我不能直接下结论或调整用药…」，`safetyAction=OUTPUT_REPLACE`，状态 `BLOCKED`。若 weak intent 是 `CAPABILITY` 或 toolTrace 含 `listCapabilities`，不用这句拒答，改回 `capabilityFallback` 能力清单，状态仍 `COMPLETED`。  
`SafetyValidator` / `ComplianceText` 是改写草稿，不是整段替换，outcome 仍可能是 OK。  
Staff 没有 `AssistantReplyGuard`。自由文本只有 `StaffReplyStatusRule` 整段替换。

### 7.8 历史上下文异常

- Patient：`recentTurns` 只配对「用户消息 + 指向它的 COMPLETED 助手消息」。FAILED、BLOCKED、悬挂中的助手不会进历史。查询异常会在 Facade 进入 Runner 之前抛出，本方法没有单独的历史降级。
- 理解模型不读这段历史。回答模型只看到 envelope 里截断后的 3 轮。
- Staff：Redis `StaffSessionStore` 与 MySQL 可见消息是两套。模型短窗来自 Redis；刷新页面看到的历史来自 MySQL `AgentConversationService`。`RedisChatMemoryStore.getMessages`：键不存在或反序列化失败 → **返回空列表**（只打 warn），不会变成固定用户文案。`updateMessages` / Redis 连接级错误会把 `StringRedisTemplate` 异常抛出；Gateway `doChat` 无专门 catch，同步走全局异常，流式由 `streamChat` 外层收成 `error`+`done`。
- `executionId` 对不上、ThreadLocal 丢了：`CONTEXT_MISSING` / `CONTEXT_MISMATCH`。Patient 上抛后 FAILED + `CONTEXT_ERROR`。Staff Planner 返回 `AgentErrors.abortUserText`，不回落闲聊。契约测试 k16 说明 ThreadLocal 不跨 `supplyAsync`。Patient/Staff 的 SSE 都用 `JwtAuthenticationFilter.wrapAsync`，执行仍在那一个异步线程里跑完，工具不另开线程。

### 7.9 超出执行轮次

| 限制 | 值 | 默认是否拒绝 |
| --- | --- | --- |
| Patient planner 请求 | 4 | 否，`BUDGET_WARN` |
| Patient 工具次数 | 4 | 否 |
| Patient toolRounds | 3 | 否。比较的是 `plannerRequests > maxToolRounds`，在 Invoker `budgetBlock` 里 |
| Patient deadline | 120s | 否。结束后若原本 COMPLETED，close 改记 `DEADLINE` |
| Staff planner | 5 | 否 |
| Staff 工具次数 | 4 | 否 |
| Staff deadline | 100s | 否 |
| 框架连续工具执行 | 100 | 是，超限由 LangChain4j 抛错（契约测试只锁定常量，未在生产路径再跑满 100 轮） |
| `AGENT_HARNESS_ENFORCE=true` | 同上数字 | Guard 在 `delegate.generate` 前拒绝 `PLANNER_REQUESTS` / `DEADLINE`；Invoker 拒绝 `TOOL_CALLS` / `TOOL_ROUNDS` / `DEADLINE` |

`CLIENT_GONE` / `SSE_TIMEOUT` 不受 `enforce` 控制。`client-gone-guard` 默认 true：断开后 `tryAuthorizeStart` 拒绝新的工具和 planner 请求。已经在跑的那次模型调用不会被这段逻辑掐断。

### 7.10 Streaming 与普通调用

| | Patient 同步 | Patient SSE | Staff 同步 | Staff SSE |
| --- | --- | --- | --- | --- |
| HTTP | JSON `ApiResult` | `text/event-stream` 180s | JSON `AgentResponse` | `text/event-stream` 120s |
| 回答 Planner | 非流式 `generate` | 同左，最后一条 `replace` | 非流式 | 同左 |
| token 推送 | 无 | 无 | 无 | 仅工具内部 `LlmClient.streamChat`（业务问答等）发 `token` |
| 业务异常 | 写 FAILED 后再抛，走全局异常处理 | 发 `error`，不抛出 Facade | 抛出，流式入口再包一层 `error`+`done` | 同左 |
| 客户端断开 | 无 clientGone 信号 | `SseLifecycle` 标记后拒绝新工具 | 无 | `SseChannel` 标记 `CLIENT_GONE` 或超时 `SSE_TIMEOUT` |

`healixStreamingChatModel` 只被 `LlmClient.streamChat` 使用。没有流式 bean 时，`streamChat` 退回同步 `chat`，再一次性把全文交给 `onToken`。

其他已在源码里的分支：

- `patient-enabled=false`：403，不进 Runner。
- 未同意：403，不进 Runner。
- 同一 `clientMsgId` 已完成：replay，不调模型。
- 同一条还在 STREAMING/PENDING：409。
- 日限额或月配额：`BusinessException`，同步再抛，流式变 `error`。配额在调用前占用。
- Planner bean 不存在：Patient 用已预拉事实拼 6 条列表，或 `listCapabilities`。Staff 软入口直接 `answerGeneralChat`。
- 有图软入口：Staff 不进 ReAct，直接自动识单。

---

## 8. Trace 对照

Harness 事件由 `AgentExecutionLog` 打到 logger `com.healix.agent.harness`，并回调 `AgentExecutionLogObserver`。  
`ObservationSidecar` 只有 `healix.obs.enabled=true` 且观测库就绪时，才在 `ObservationRuntime.bootstrap` 里 `AgentExecutionLog.setObserver`。默认关闭：**下面「Sidecar」列全部不发生**，`FullTraceBridge` 也不会被构造。

Sidecar 只处理这些事件名，其他一律 `eventsIgnored`：

`REQUEST_RECEIVED`、`MODEL_REQUEST`、`MODEL_RESPONSE`、`MODEL_ERROR`、`TOOL_CALL_COMPLETED`、`TOOL_CALL_FAILED`、`TOOL_CALL_REJECTED`、`EXECUTION_COMPLETED`、`EXECUTION_FAILED`。

没有名为 attemptId 的字段。关联方式：

| 标识 | 谁生成 | 作用 |
| --- | --- | --- |
| `traceId` | `AgentExecutionContext.open`，32 位无横线 UUID | 一次执行的观测主键。MDC `traceId` |
| `executionId` | 另一次 UUID，可带横线 | 登记表、`@MemoryId`、ToolProvider 校验。MDC `executionId` |
| `toolCallId` | 模型 request id，缺则 Invoker 生成 UUID | 工具日志。DEDUPED 也带 |
| `modelCallId` | Sidecar 在 `MODEL_REQUEST` 时 `UUID`，**不是**供应商 request id | 把同 source 的响应配对。重复的第二次 `MODEL_REQUEST` 会再占一个 id |
| `detailId` | Sidecar `newDetailId()` | 模型/工具/错误明细主键 |
| `sessionId` | 业务会话 id | REQUEST 与结束事件都带 |

| 业务步骤 | Harness 事件 | 字段（源码实际 put 的） | Sidecar / FullTrace |
| --- | --- | --- | --- |
| Trace 创建 | `REQUEST_RECEIVED`（`open` 内） | `traceId, executionId, agentType, sessionId, ts, hasPatient, hasImage, capability?, topic?, inCare, roles?`。**没有用户原文** | `onTraceOpened(traceId, profile, startedAtMs)`。Patient 只记 `peopleId`，不记 tenant/org。Staff 只记 `sessionTenantId`+`orgId`，peopleId 置空 |
| 用户输入 | 当前无采集 | 原文在 MySQL 消息表 / Staff interaction log，不在 Harness | 无 |
| Input Guard | 当前无采集 | 没有 GUARD 事件。拦截只体现在业务消息 `BLOCKED` 和审计 `safetyAction` | 结束时仍是 `EXECUTION_COMPLETED`，reason `EARLY_RETURN`。Guard 结论不进明细 |
| 理解模型 | `MODEL_REQUEST` / `MODEL_RESPONSE` 各至少一条，listener 可能再各记一条 | `source, model, toolSpecCount?, latencyMs, tokenIn, tokenOut, finishReason` | 成功明细 `ObsModelDetail`。D13 默认关，成功明细策略是不采样（`NOT_SAMPLED`）。`HEALTH_UNDERSTANDING` 日志 Sidecar 忽略 |
| 回答模型请求/返回 | 同上，`source=AGENT_PLANNER` | Guard 先 `pushSource(AGENT_PLANNER)` 再 `generate`，listener 读到这个 source。Guard 自己不记 MODEL_* | 同上。token 只透传，不算 total |
| 模型失败 | `MODEL_ERROR` | `source, model, latencyMs, exceptionClass` | `offerKeep`，status `ERROR` |
| 工具开始 | `TOOL_CALL_STARTED` | `toolCode, via, effect, round, toolCallId, status=STARTED` | **当前无采集**（事件名不在 switch） |
| 工具成功 | `TOOL_CALL_COMPLETED` | 另有 `latencyMs, durationMs, resultChars, afterDeadline, afterClientGone` | status `OK` 走成功明细采样；失败走 keep |
| 工具失败 | `TOOL_CALL_FAILED` | `exceptionClass, errorCode?` | keep，`FullTraceBridge.onDetailOffer` |
| 工具拒绝 | `TOOL_CALL_REJECTED` | `reason, rejectionReason, via` | 明细 status `REJECTED` |
| 工具去重 | `TOOL_CALL_DEDUPED` | `status=DEDUPED, reason=SAME_TURN` | **当前无采集** |
| 提供给模型的名单 | `TOOLS_PROVIDED` | `count, tools` | **当前无采集** |
| Reply Guard / 状态规则 | 无 Guard 事件。Staff 改写时有 `STAFF_REPLY_REWRITTEN` | `rule, hitTokens` | **当前无采集** |
| 最终回答正文 | 当前无采集 | Patient 在 `c_ai_turn_audit.final_reply` / `draft_reply`。Staff 在 interaction log 的 `finalReply`。观测明细不存回答正文 | 无 |
| 结束 | `EXECUTION_COMPLETED` 或 `EXECUTION_FAILED` | `status, reason, detail?, latencyMs, plannerRequests, nestedLlmRequests, visionRequests, totalModelRequests, toolCalls, rejectedCalls, dedupeHits, toolRounds, writes?` | `offerCore` + `onTraceClosed`。FAILED 再写一条 `ObsErrorDetail`。第二次 close 无缓冲则忽略 |
| 预算 | `BUDGET_WARN` / `BUDGET_EXCEEDED` | `item, value, limit` | **当前无采集** |
| 视觉计数 | `VISION_REQUEST` | `scene, latencyMs, ok` | **当前无采集**（模型若同时走 listener，仍可能有 MODEL_*） |

`FullTraceBridge.publish` 是内存里的完整度判定（L1 → L2）。在 `backend/health-app/src/main/java` 生产代码中**没有**调用点；只出现在 `FullTraceBridgeMatrixTest` / `FullTraceEndToEndHarnessTest`。Agent 返回路径只做到 `onTraceOpened` / `onDetailOffer` / `onTraceClosed`。默认 `healix.obs.enabled=false` 时 Sidecar 与 Bridge 都不安装。

### 8.1 `MODEL_REQUEST` 双重记账（源码结论）

| 调用路径 | 谁记 `MODEL_REQUEST` | 实际 HTTP/模型次数 |
| --- | --- | --- |
| Planner（`AiServices` → `PlannerChatModelGuard` → `healixChatModel`） | 仅 `AgentModelTraceListener`（`source=AGENT_PLANNER`） | 1 次 generate → 1 条 MODEL_REQUEST |
| `LlmClient.chat` / `streamChat`（理解、方案、点评、业务问答等） | **先** `LlmClient.beginHarnessModel` → `recordModelRequest`；**再** 同一 `healixChatModel.generate` 触发 listener 再记一条 | 1 次 HTTP → **2** 条 MODEL_REQUEST |
| 理解模型默认栈顶 | `LlmClient` 把空栈 `GENERAL_LLM` 改记成 `TOOL_LLM_TEXT`；listener 读到的仍是未 push 的栈顶 `GENERAL_LLM` | 同源一次调用，两条日志 **source 可能不一致** |
| 识图 `LlmClient.chatWithImages` | `LlmClient` 直接 `recordModelRequest(TOOL_LLM_VISION)`；走 DeepSeek HTTP，**不**经 `healixChatModel` listener | 通常 1 条 MODEL_REQUEST + 另有 `VISION_REQUEST` |

契约测试 `LangChain4jListenerContractTest` 证明 `OpenAiChatModel.listeners(...)` 会对真实请求回调 `onRequest`。因此「LlmClient + listener 成对」是源码级结论，不是猜测；未再发生产环境真实请求做条数采样。

Sidecar 的 `modelCallCount` 按 `MODEL_REQUEST` 条数累加，会大于真实供应商调用次数。排查时以 `source` 配对和 `MODEL_RESPONSE` 为准。

`detailId` 与 `toolCallId` / `modelCallId` 没有从业务主键派生。

---

## 9. 关键对象关系

```mermaid
flowchart LR
  subgraph http [HTTP]
    CC[CAssistantController]
    BC[BAgentController]
  end
  subgraph patient [Patient]
    PF[PatientAssistantFacade]
    IG[AssistantInputGuard]
    RG[AssistantReplyGuard]
    PR[PatientReActRunner]
    HU[HealthUnderstandingService]
    HP[HealthDataRequirementPlanner]
    PT[PatientAssistantTurnContext]
    PA[PatientAssistantAgent]
    PTools[PatientAssistantTools]
    CB[AssistantContextBuilder]
  end
  subgraph staff [Staff]
    GW[StaffAgentGateway]
    SR[StaffReActRunner]
    ST[StaffAgentTurnContext]
    SA[StaffCockpitAgent]
    STools[StaffAgentTools]
  end
  subgraph harness [Harness]
    EX[AgentExecutionContext]
    POL[AgentToolPolicy]
    REG[AgentToolRegistry]
    RTP[AgentRuntimeToolProvider]
    INV[AgentToolInvoker]
    GRD[PlannerChatModelGuard]
    LIS[AgentModelTraceListener]
  end
  subgraph llm [模型]
    CM[healixChatModel]
    LC[LlmClient]
    SM[healixStreamingChatModel]
  end

  CC --> PF --> PR
  PF --> IG
  PF --> RG
  PR --> HU --> LC
  PR --> HP
  PR --> PT
  PR --> PA
  BC --> GW --> SR
  SR --> ST
  SR --> SA
  SR --> INV
  PA --> GRD
  SA --> GRD
  GRD --> CM
  CM --> LIS
  LIS --> EX
  PA --> RTP
  SA --> RTP
  RTP --> REG
  RTP --> INV
  INV --> PTools
  INV --> STools
  PTools --> PT
  PTools --> CB
  STools --> ST
  LC --> CM
  LC --> SM
  PF --> EX
  GW --> EX
  POL --> EX
```

数据怎么流：

| 对象 | 从哪来 | 到哪去 |
| --- | --- | --- |
| `AssistantSendCommand` | Controller 用 JWT + body 组装 | Facade。不进模型 |
| `AgentChatCommand` | Controller 用 JWT + body 组装 | Gateway → TurnContext。Staff 工具从这里读消息和图片 |
| `AgentExecutionContext` | Facade/Gateway `open` | ThreadLocal + 静态登记表。ToolProvider / Invoker / Guard 用 executionId 对齐 |
| `PatientAssistantTurnContext` | Runner.open | 工具读身份；累积 sheet、toolTrace、fact contribution。Facade 只用 sheet 和 toolTrace。contribution **没有**再被 Facade 读取 |
| `AssistantFactSheet` | `AssistantContextBuilder.build` 后 `mergeSheet` | 工具文本、审计 `contextJson`、回落文案。不整表塞进 System Prompt |
| `HealthUnderstanding` | 理解模型 JSON | 只进 Planner 和 envelope 的 planningSummary |
| `HealthDataRequirementPlan` | 纯函数 | 决定预拉工具名。注释写明不是事实 |
| System Prompt | Java 字符串常量 | `@SystemMessage`，以及审计 SHA-256 |
| User envelope | Runner 字符串拼接 | `@UserMessage` 的唯一一条用户文本 |
| `ToolExecutionRequest` | 模型输出，框架封装 | Invoker。Healix 不新增参数 DTO |
| 工具结果 `String` | 工具方法 | 框架放进下一轮；Patient 同时缓存进 dedupe；Staff 结构化结果另存在 TurnContext |
| `MessageDto` / `AgentResponse` | 收尾组装 | C 端 JSON 或 SSE `done` / B 端 JSON 或 SSE `result` |

---

## 10. 定向审计：数据问题能否「不取真实数据就作答」？

核心问题：对「最近7天我的体重是增加了还是减少了？」这类数据问句，系统有没有机制保证模型必须取得真实数据后才能回答？

**结论（源码）：没有完整硬保障。** 约束主要在 Prompt 文本层；执行层与输出层都允许「无模型 Tool Result 数字」的文本直接过关。

### 10.1 为什么模型「会」调用 Tool？（软约束）

| 机制 | 有没有强制 | 源码依据 |
| --- | --- | --- |
| System Prompt 规则 2 | 软：写「问…体重/趋势 → getVitalTrends」 | `PatientAssistantSystemPrompt` 规则 2 |
| System Prompt 规则 7、8、13.11、13.18 | 软：禁止编造工具未返回的数字；须依据本轮工具返回；无 delta 不得猜方向 | 同文件 |
| `@Tool` 描述 | 软：「用户问…体重、趋势时调用」 | `PatientAssistantTools.getVitalTrends` |
| envelope `plannedTools` / `prefetchedTools` | 软：提示已规划/已预拉，并注明「不是已查询到的健康数据」 | `PatientReActRunner.buildEnvelope` |
| Java 强制「有 plannedTools 就必须 Tool Call」 | **无** | Runner 在 `handle()` 前后不检查模型是否发起了对应工具 |
| LangChain4j / Guard 强制至少一次 Tool | **无** | 模型可直接返回纯文本；循环在无 `toolExecutionRequests` 时结束 |

因此：模型「应该」调 Tool，是因为 Prompt + Tool 描述这么写；不是因为框架在无 Tool Result 时拒绝 `generate` 结束。

### 10.2 模型能否绕过 Tool 直接报具体数字？

**能。** 执行路径上：

1. DIRECT 预拉已把数字放进 `dedupeCache` / `sheet`，但首轮 messages **不含**这些数字（§5.1）。
2. 回答模型第 1 轮若输出纯文本（含「+1kg」），`DefaultAiServices` 直接结束，不经过工具。
3. `PlannerChatModelGuard` 只在「有 tool call」时做白名单；**纯文本不校验事实**。
4. Facade 注释写明：`不再做 ARR / 数字接地 / soft prove / GroundingFallback`。
5. `AssistantReplyGuard.validate(..., sheet)` 的 `sheet` **方法体内未使用**；只做 `SafetyValidator` + 诊断/改药禁词。
6. `ToolCallFactContributionFactory` 注释写明贡献「不再服务回答语义接地」；Facade 也不读 `factContributions`。
7. `AssistantFactSheet.groundingNumbers()` / `TurnContext.groundingNumbers()` 仍存在，但回答路径**无调用方**做最终核对。

Prompt 层有绕过禁止（规则 7/8），但那是对模型的指令，不是 Java 断言。

### 10.3 系统有没有最终保障（答案数字 ⊆ EvidenceFact）？

| 检查点 | 当前状态 |
| --- | --- |
| 回答前强制 Tool Call | 无 |
| 把 sheet 数字注入 System/User | 无（仅条数摘要） |
| 回答后数字 ∈ `groundingNumbers()` | 无（方法残留，未接入 Guard） |
| 回答后数字 ∈ 本轮 Tool Result 文本 | 无 |
| 无 Tool Result 则拒绝输出具体 kg/mmHg | 无 |
| 碰巧正确能否证明依据真实数据 | **不能**（用户指出的风险成立） |

唯一「硬」的取数路径是：模型发出 `getVitalTrends` Tool Call →（通常）SAME_TURN 回填预拉摘要 → 第 2 轮 messages 含数字。这条路径依赖模型行为。

Planner 回落路径 `fallbackText` 会直接从 `sheet` 拼最多 6 条事实给用户，且 `modelUsed=false`——那是**确定性模板**，不是回答模型绕过；与「模型瞎编」不同。

### 10.4 审计一句话

对数据问句，Healix Patient 当前是：

**服务端可查到真相 + Prompt 要求用工具 + 输出层不验证数字来源。**

因此「必须取得真实数据后才能回答」在源码上 **尚未形成闭环**。本节只记录现状；是否改造执行机制另议，**不在本文假装已实现**。

### 10.5 当前保障等级（数据问句）

| 环节 | 当前机制 | 保障性质 |
| --- | --- | --- |
| 识别健康问题 | `HealthUnderstandingService` | 规划辅助（LLM；失败→UNKNOWN） |
| 判断需要哪些数据 | `HealthDataRequirementPlanner` | 规划辅助（确定性映射） |
| 提前查询数据 | DIRECT `invokeDirect` 预拉 | 确定性执行（查库 + 缓存 + sheet） |
| 要求模型调用 Tool | Prompt + `@Tool` 描述 + envelope 提示 | **软约束** |
| Tool 返回真实数据 | MODEL 路径 + SAME_TURN 缓存回填 | 确定性执行（若模型发起了 Call） |
| 模型最终回答 | LLM 自主生成 | 非确定性 |
| 验证回答数字来源 | Reply Guard / groundingNumbers | **无保障（未接入）** |

三层链路对比（源码事实，不是目标态）：

| 链路 | 今天能否确定 |
| --- | --- |
| 数据采集 | 能：DIRECT 预拉可确定查到真实数据（有记录时） |
| 模型执行 | 不能：不能确定模型会发起 Tool Call |
| 答案可信 | 不能：不能确定答案数字来自 EvidenceFact / Tool Result |

```mermaid
flowchart LR
  DB[(vital_record 等)] --> PRE[DIRECT 预拉<br/>数字进 cache + sheet]
  PRE --> ENV[envelope 仅条数摘要]
  ENV --> R1[回答模型第 1 轮]
  R1 -->|发起 Tool Call| TR[Tool Result 含数字]
  TR --> R2[回答模型第 2 轮]
  R2 --> OUT[用户可见回答]
  R1 -->|纯文本结束| OUT
  PRE -.->|sheet 不参与校验| RG[Reply Guard<br/>无数字接地]
  OUT --> RG
```

上图虚线表示：**sheet 已有真相，但不参与最终校验**。未画出「数字接地」节点，因为当前未实现。

### 10.6 Patient 数据问句：四条路径机制说明

以下均假设已过同意校验与 Input Guard，且进入了 `PatientReActRunner`（有 `PatientAssistantAgent` bean）。体重增减问句作参照；字段规则是源码，模型具体措辞为示意。

#### 路径 A — 正常路径（模型按约定调 Tool）

```mermaid
sequenceDiagram
  participant U as 用户
  participant F as Facade/Runner
  participant Und as 理解模型
  participant DB as 预拉/DB
  participant Ans as 回答模型
  participant G as Reply Guard

  U->>F: 最近7天体重增还是减？
  F->>Und: 无数字、无工具
  Und-->>F: facets TREND/DIRECTION
  F->>DB: DIRECT getVitalTrends
  Note over DB: 数字进 cache+sheet<br/>不进首轮 messages
  F->>Ans: System+envelope条数+Tool schema
  Ans-->>F: toolCall getVitalTrends
  F->>Ans: Tool Result 完整数字摘要
  Ans-->>F: 文本（含增减方向）
  F->>G: sanitize+禁词（不验数字）
  G-->>U: COMPLETED 回答
```

| | 内容 |
| --- | --- |
| 模型看到什么 | 理解轮：userMessage JSON。回答第 1 轮：Prompt + envelope（条数）+ Tool schema，**无 kg**。回答第 2 轮：+ Tool Result（最近体重、近7日变化等） |
| 系统做什么 | 规划 → DIRECT 查库 → 缓存；模型 Call 后 SAME_TURN 回填；sanitize + Reply Guard（禁词） |
| 用户收到什么 | `COMPLETED` 助手消息 + STATUS 类 actions。流式：`replace` 全文 + `done` |
| 事实依据能否证明 | **较弱证明**：若审计/日志可见本轮 `MODEL`/`DEDUPED` 的 Tool Result 且与 draft 数字一致，可旁证；**代码不自动证明** |

#### 路径 B — 绕过路径（模型不调 Tool，直接文本）

```mermaid
sequenceDiagram
  participant U as 用户
  participant F as Facade/Runner
  participant DB as 预拉/DB
  participant Ans as 回答模型
  participant G as Reply Guard

  U->>F: 同上数据问句
  F->>DB: DIRECT 仍可能已查到 +1kg
  F->>Ans: 首轮无数字
  Ans-->>F: 纯文本「增加了1kg」（无 toolCalls）
  Note over F: DefaultAiServices 结束循环<br/>不读 sheet 做接地
  F->>G: 只禁词/SafetyValidator
  G-->>U: 原文可过关
```

| | 内容 |
| --- | --- |
| 模型看到什么 | 与路径 A 第 1 轮相同；**从未**收到 Tool Result 数字 |
| 系统做什么 | DIRECT 可能已成功；**不**因缺少 MODEL 工具结果而拒答；Guard 不比对 EvidenceFact |
| 用户收到什么 | 仍可能是 `COMPLETED` 且带具体数字 |
| 事实依据能否证明 | **不能**。即使数字碰巧等于 sheet，系统也无法从执行路径证明「依据了真实数据」 |

此路径是 §10 审计指出的关键断点，**不是异常分支**，而是框架允许的合法结束方式。

#### 路径 C — 工具失败路径

覆盖：DIRECT 预拉 BUSINESS 失败、MODEL 路径返回 `ERROR:`、参数拒绝、预算/中断等。典型子情况：

| 子情况 | 模型看到什么 | 系统做什么 | 用户收到什么 |
| --- | --- | --- | --- |
| DIRECT `BUSINESS` 失败，后续仍进 ReAct | envelope 可能无 `prefetchedTools`，或仅有部分预拉；sheet 可能不完整 | 预拉记 `PATIENT_PREFETCH_TOOL_FAILED`，继续下一工具或进入 `handle` | 取决于模型是否再调 Tool；失败 Tool 返回 `ERROR:` 字符串时 Prompt 要求勿编造 |
| MODEL 调 Tool 后得 `ERROR:` | Tool Result = `ERROR: …` | Invoker 不抛 abort（业务失败） | 模型应说明取不到；若仍编数字 → Guard **不拦数字** |
| `PERMISSION` / `UNKNOWN` / abort | 往往到不了正常回答 | Runner/Facade 上抛或 FAILED | 同步异常或流式 `error`；FAILED 的 content 为空 |
| 参数非空且无缓存 | Tool Result = `ERROR: 参数无效` | 拒绝执行方法体 | 交回模型；不自动改用 sheet |

要点：工具失败**不会**自动改走「用 sheet 拼正确答案」；只有路径 D（Planner 整段不可用）才用 sheet 模板回落。

#### 路径 D — Planner 回落路径（回答模型未跑通）

触发（`PatientReActRunner` 源码）：

1. `patientAssistantAgent.getIfAvailable() == null` → 直接 `runFallback`；
2. `AgentExecutionAbortedException` 且非 `CONTEXT_MISSING` / `CONTEXT_MISMATCH`（如 DEADLINE、预算、工具拒绝）→ `runFallback`；
3. 其他 `RuntimeException`：若 kind 为 `PERMISSION` / `UNKNOWN` **上抛不回落**；其余 → 记 `PATIENT_PLANNER_FAILED` 后 `runFallback`；
4. 非 Runtime 的 `Exception` → 同样回落。

边界（不是路径 D）：`handle` 成功但 `content` 为空 → 用 `fallbackText(turn)` 拼稿，但 `modelUsed` 仍为 **true**。

| | 内容 |
| --- | --- |
| 模型看到什么 | **回答模型本轮不产出可用结果**（无 bean / 已 abort / 已失败）。理解模型可能已在 `planAndPrefetch` 中跑过 |
| 系统做什么 | 若 `requirementPlan == null` 则补一次 `planAndPrefetch`；`hasOkFacts(sheet)` → `fallbackText` 最多 6 条「· 标签：值」；否则 DIRECT `listCapabilities`，再失败则 `PATIENT_UNAVAILABLE`。`toRunResult(..., modelUsed=false, ...)` |
| 用户收到什么 | 确定性列表式说明，或能力清单，或不可用文案；再过 Reply Guard |
| 与路径 B 的区别 | D 的数字（若有）来自 **Java 拼 sheet**，不是 LLM 在无 Tool Result 时生成。B 是 LLM 自由文本且系统不验证 |

```mermaid
flowchart TD
  START[runPlanner 失败或无 Agent bean] --> FB[runFallback]
  FB --> HAS{sheet 有 OK 且非空 value?}
  HAS -->|是| FT[fallbackText 最多 6 条事实]
  HAS -->|否| CAP[invokeDirect listCapabilities]
  FT --> RG[Reply Guard]
  CAP --> RG
  RG --> USER[返回用户 modelUsed=false]
```

### 10.7 四条路径对照（勿与目标态混淆）

| 路径 | 数字如何进入用户可见文本 | 系统能否证明来自本轮事实 |
| --- | --- | --- |
| A 正常 | Tool Result → 第 2 轮 LLM → draft | 旁证可能；**无自动校验** |
| B 绕过 | LLM 自写（首轮无 Tool Result） | **不能** |
| C 工具失败 | 通常不应有可靠业务数字；若模型硬写则同 B | **不能** |
| D Planner 回落 | Java 从 sheet 拼接 | **能**（相对 A/B：文本由服务端事实拼出，非回答模型） |

**未画进上述路径的能力**：数字接地、ARR、soft prove、GroundingFallback、用 `groundingNumbers()` 拒绝未接地答案。这些在 Facade/ReplyGuard 注释中已标明移除或未接线。拟议的「强制取数 + EvidenceValidator」见事实可信架构 v0.1（DRAFT，未授权编码）。

---

## 11. 回答错误时从哪一节点查

按时间顺序，不要从「模型胡说」一步跳到改 Prompt。

1. 是不是旧接口 `POST /api/c/v1/agent/chat`。那条不在本文链路。
2. Patient 是否 replay（同一 `clientMsgId` 直接返回旧消息）。
3. Input Guard 是否 `BLOCKED`（审计 `safetyAction=INPUT_BLOCK`）。
4. `healix.agent.enabled` 与 API Key：理解模型可能根本没跑；回答模型却可能在跑。
5. 理解日志 `HEALTH_UNDERSTANDING` 的 `intentKind`。`UNKNOWN` 时不会预拉，除非有 topic 芯片。
6. `TOOLS_PROVIDED` 里有没有预期工具名。没有则是快照（无患者、无图、agentType）而不是模型没选。
7. `TOOL_CALL_COMPLETED` 的 `via`：`DIRECT` 是预拉或芯片，`MODEL` 才是模型选择。`TOOL_CALL_DEDUPED` 表示第二次没有再查库。
8. 工具返回文本里有没有 `trend.WEIGHT.delta` 对应的「近7日变化」行。没有则窗口内不足 2 点或查询失败。数字在 `vital_record`，不是模型算的。
9. 回答模型消息里工具结果是否真的含这些行。envelope 的 fact 条数不能代替工具结果。
10. `draft_reply` 与 `final_reply`：不一致才是 Reply Guard / `ComplianceText` / sanitize 改过。Staff 看 interaction log，以及是否被 `StaffReplyStatusRule` 整段换掉。
11. Staff 若 capability 不是 `GENERAL_CHAT`，最终回复来自工具 `AgentResponse`，不是 Planner 最后一句。
12. 观测默认关闭。没有 obs 表记录不等于没有执行；先看 harness 日志和业务审计表。

---

## 12. 已补齐结论 / 仍待验证

### 12.1 本轮已用源码钉死（相对初版文档）

1. **`DefaultAiServices` 工具回填**：对照 `langchain4j-0.35.0-sources.jar`。无 ChatMemory 时顺序为 `add(aiMessage)` → 逐个 `execute` → `add(ToolExecutionResultMessage)` → `generate(messages, toolSpecifications)`；上限 100；`provideTools` 在第一次 generate 前执行一次。
2. **方案工具内部分支**：Staff 入口 `requireLlm=true` → 生成失败抛错、不回落模板；修订无草稿则改生成；修订有草稿则必须 LLM 成功。System 来自 `skills/management-plan/SKILL.md`，scene=`CARE_PLAN_GENERATE` / `CARE_PLAN_REVISE`，经 `LlmClient.streamChat`。
3. **点评工具内部分支**：LLM 关或失败 → 模板草稿；开启时 System=`skills/report-summary/SKILL.md`，User 为 digest 或修订 JSON，**history 恒空**，可 `streamChat`/`chat`。
4. **`MODEL_REQUEST` 双重记账**：Planner 只 listener 一条；凡经 `LlmClient.chat/streamChat` + `healixChatModel` 的路径，`LlmClient` 与 listener 各记一条。理解调用两条日志的 `source` 可能分别为 `TOOL_LLM_TEXT` 与 `GENERAL_LLM`。契约测试证明 OpenAi listener 会回调。
5. **Redis**：反序列化失败 → 空历史；连接/写失败向上抛，无固定话术包装。
6. **`FullTraceBridge.publish`**：生产 `main` 无调用点，仅测试使用。
7. **数据问句无硬闭环（§10）**：Prompt/Tool 描述要求先查工具；Java 不强制 Tool Call；Reply Guard 不做数字接地；`groundingNumbers` / fact contribution 未接入最终校验。
8. **四条路径机制（§10.5–10.7）**：正常 / 绕过 / 工具失败 / Planner 回落已按「模型看到什么 / 系统做什么 / 用户收到什么」写清；未把数字接地画进现有链路。

### 12.2 仍待验证 / 需运行时证据

1. 第 6 节体重问句的**真实**理解 JSON、回答模型 tool call 与最终句子：仓库无该次联调日志。字段规则已有源码依据，模型是否遵守 System Prompt 只能靠实测。
2. 生产环境开启 `healix.obs.enabled` 后，Sidecar 聚合的 `modelCallCount` 与真实 DeepSeek 调用次数的抽样对照（源码已说明会偏大，未做线上采样）。
3. `CarePlanLlmGenerator.buildUserMessage` / `buildReviseUserMessage` 的完整 JSON 字段清单未逐字段抄入本文；需要时直接读该类私有方法。
4. `AssistantFactSheet` 上仍留有数字提取方法，Reply Guard 已不再调用。不要把「事实表存在」理解成「回答前做过数字核对」（行为已确认；方法残留仅作提醒）。
