# Healix AI 链路观测平台 — 产品与技术架构设计 v0.1

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AI_OBSERVABILITY_PLATFORM_DESIGN_V0.1` |
| 产品名称 | Healix AI 链路观测平台 |
| 英文名称 | Healix AI Observability Platform |
| 版本 | v0.1 |
| 日期 | 2026-12-04 |
| 状态 | **DESIGN_DRAFT** |
| 性质 | 架构设计稿。未经正式评审签收，不得升级为 SIGNED，不得进入编码实施 |
| 范围 | 产品定位、信息架构、页面原型、逻辑数据模型、采集与存储方案、Harness 集成、权限与分阶段计划 |
| 明确不做 | 不修改 Java / Vue / Prompt / Guard / Tool 行为；不改数据库；不新增生产 API；不引入日志或监控中间件；不改 Phase 1 Runtime 冻结契约；不改已签收的 Phase 2-B / 2-C / 2-D / 2-E 契约 |

关联评审清单：`docs/observability/HEALIX_AI_OBSERVABILITY_REVIEW_CHECKLIST.md`。

---

## 1. 产品定位

### 1.1 一句话

面向 Healix 平台超级管理员、研发及运维人员的统一 AI Agent 运行观测与故障诊断平台。从一次用户请求出发，沿完整 Trace 还原 Agent 执行过程，定位耗时与失败，而不是靠分散日志人工拼接。

### 1.2 平台要回答的问题

| 问题 | 当前能否回答 | 说明 |
| --- | --- | --- |
| 用户发起了一次什么请求？ | 部分 | 会话审计表有原文，但与 `traceId` 没有关联；观测平台默认只保存脱敏摘要 |
| 请求进入了哪个 Agent？ | 日志可以 | `AgentExecutionContext.agentType` 写入 `REQUEST_RECEIVED` |
| Agent 识别了什么意图？ | 部分 | Patient 有 `HEALTH_UNDERSTANDING` 日志；Staff 意图只落在交互日志，没有 span |
| 执行了哪些 Tool？ | 日志可以 | `TOOL_CALL_STARTED` / `COMPLETED` / `FAILED` / `REJECTED` / `DEDUPED` |
| 调用了哪个模型？ | 日志可以 | `MODEL_REQUEST` / `MODEL_RESPONSE` / `MODEL_ERROR` 含 `model` 与 `source` |
| 获取了哪些业务事实？ | 不能查询 | Contribution 只留在当轮内存 `PatientAssistantTurnContext`，没有结构化事件 |
| 是否发生重试、降级或异常？ | 部分 | 有 `PATIENT_PLANNER_FAILED` 后的确定性回落，以及预算/中断日志；没有统一降级事件 |
| 是否触发 Guard？ | 部分 | 结果写入 `c_ai_turn_audit.safety_action`，没有独立 Guard 事件，也没有 `traceId` |
| 最终返回了什么结果？ | 部分 | 消息状态在会话表；Harness 结束事件只有 `COMPLETED` / `FAILED`，盖不住拦截与降级 |
| 整条链路在哪里耗时、在哪里失败？ | 不能 | 日志有单点 `latencyMs`，没有可查询的父子 Span，不能画执行树 |

### 1.3 用户与非用户

| 角色 | 是否使用本平台 | 看到什么 |
| --- | --- | --- |
| 平台超级管理员 `SUPER_ADMIN` | 是 | 全平台完整观测 |
| 平台运维 `OPERATOR` | 是（待确认） | 全平台运维排查，默认只读 |
| 平台审计 `AUDITOR` | 待确认 | 现有角色只预留审计，本期没有审计 UI |
| 平台研发 | 待确认 | 仓库里没有独立研发角色，不能假定已经存在 |
| 租户管理员 `TENANT_ADMIN` | 仅「AI 使用分析」 | 本租户用量与异常摘要，不是完整链路 |
| 健管师 / 医生 / C 端用户 | 否 | 不开放 |

### 1.4 两个入口，一套数据

```text
                Agent Harness 事件（已有日志）
                            │
                            ▼
                 统一观测数据源（待建设）
                     ┌──────┴──────┐
                     ▼             ▼
            Ops「AI 链路观测」   租户「AI 服务 → AI 使用分析」
            平台级 Trace         本租户聚合指标
```

禁止为租户再做一套采集。租户页只读聚合后的、已脱敏的本租户指标。

### 1.5 观测对象边界

观测的是明确的业务事件、工具调用、模型调用、结构化结果和系统决策。

不观测、不保存、不展示模型隐藏思维链。LangChain4j / 供应商若返回 reasoning 字段，采集器必须丢弃，不得入库，不得出现在抽屉里。

### 1.6 与现有产品的边界

| 已有能力 | 关系 |
| --- | --- |
| `c_ai_turn_audit` | C 端回合审计。含草稿与最终回复，注释写明不对 B 端开放。不是链路查询面，观测平台不读取它来绕过脱敏 |
| `agent_interaction_log` | B 端交互日志。含用户原话与回复。不是 Trace 存储，观测平台不把它当作查询面 |
| `tenant_quota_usage` | 调用前占用的月配额，不是成功次数，不能当作请求量或成功率 |
| Micrometer + Brave + Zipkin 配置 | HTTP 基础设施追踪。与 Agent `traceId` 不是同一个 ID，v0.1 不把它当成 Agent 链路存储 |
| `healix.influx` | 体征时序，默认关闭。禁止把 Agent 链路写入 vitals bucket |
| 机构工作台「运营统计」 | 健管团队供给效能，不是 AI 链路 |

---

## 2. 菜单与功能架构

### 2.1 现状

Ops 菜单（`frontend-admin/src/portals/ops/OpsLayout.vue`）是平铺三项：

| 路径 | 名称 |
| --- | --- |
| `/ops/tenants` | 租户管理 |
| `/ops/jobs` | 平台任务 |
| `/ops/patients` | 用户检索 |

租户管理中心（`frontend-admin/src/portals/tenant/TenantLayout.vue`）：

| 路径 | 名称 |
| --- | --- |
| `/tenant/orgs` | 机构管理 |
| `/tenant/staff` | 账号与权限 |
| `/tenant/followup-schedule` | 随访排期 |
| `/tenant/patient-merge` | 档案合并 |

`AdminShell` 已支持 `group` 字段（工作台菜单在用）。新增菜单沿用该壳，不引入新 UI 框架。技术栈保持 Vue 3 + Vue Router + Element Plus + ECharts。布局遵循 `docs/admin-widescreen-layout.md`：常规页走 `.content-container`（最大 1440）；总览若需要看板密度，再评估是否 `flush`，默认先用限宽页。

后端鉴权现状：

- Ops：`aud=ops`，`ops_account.role_code` 为 `SUPER_ADMIN` / `OPERATOR` / `AUDITOR`。
- 租户管理中心：`aud=b` 且角色 `TENANT_ADMIN`。
- 写操作在 `OpsTenantAdminService` 校验 `SUPER_ADMIN`；`OPERATOR` 只读；`AUDITOR` 本期基本没有业务读接口。

没有任何 AI 观测菜单、路由或查询 API。

### 2.2 Ops：新增一级菜单「AI 链路观测」

建议 `group = AI 链路观测`。路由均为设计稿，本次不注册。

| 顺序 | 菜单 | 建议路由 | 页面 |
| --- | --- | --- | --- |
| 1 | 运行总览 | `/ops/ai-obs/overview` | 平台是否正常 |
| 2 | 链路追踪 | `/ops/ai-obs/traces` | Trace 列表 |
| 3 | （列表进入，不单独做菜单） | `/ops/ai-obs/traces/:traceId` | 链路详情 |
| 4 | Agent 运行记录 | `/ops/ai-obs/agents` | 按 Agent 聚合 |
| 5 | Tool 调用分析 | `/ops/ai-obs/tools` | Tool 聚合 |
| 6 | 模型调用分析 | `/ops/ai-obs/models` | 模型聚合 |
| 7 | 安全与拦截记录 | `/ops/ai-obs/guards` | 安全 / 权限 / 降级 / 技术异常 |
| 8 | 观测配置 | `/ops/ai-obs/settings` | 采样、保留、脱敏、告警 |

完整链路只对经过授权的超级管理员、研发和运维开放。租户、机构、时间、Agent、状态均可筛选。

### 2.3 租户管理中心：只预留一个入口

不建设独立链路系统。

建议新增分组「AI 服务」，其下仅一项：

| 菜单 | 建议路由 | 可见角色 |
| --- | --- | --- |
| AI 使用分析 | `/tenant/ai-usage` | `TENANT_ADMIN` |

本租户可见：

- AI 请求量
- AI 请求成功率
- 平均响应耗时
- 异常请求数量
- Agent 使用分布
- 业务异常摘要（不含堆栈、不含 Prompt）
- 有权限查看的服务记录摘要（不含其他租户、不含患者明文）

不得开放：跨租户链路、全平台模型配置、模型密钥、内部 Prompt 全文、Agent 内部完整执行上下文、其他租户数据、不属于本租户的患者信息。

该页所有指标在统一观测源建成前标记为**待建设**。不允许用配额表或交互日志临时拼一个「看起来能用」的分析页。

### 2.4 功能架构

```mermaid
flowchart TB
  subgraph entry [入口]
    OPS[Ops AI 链路观测]
    TEN[租户 AI 使用分析]
  end
  subgraph query [查询层 待建设]
    API[观测查询 API<br/>强制 tenant 范围]
    ROLL[小时汇总]
  end
  subgraph store [观测存储 待建设]
    TR[AgentTrace]
    SP[AgentSpan]
    MC[ModelCallRecord]
    TC[ToolCallRecord]
    EV[AgentEvent]
    ER[AgentError]
  end
  subgraph collect [采集 待建设]
    SINK[ObservationSink<br/>默认关闭]
  end
  subgraph now [当前已有]
    LOG[AgentExecutionLog<br/>SLF4J]
    HARNESS[AgentExecutionContext<br/>ToolInvoker / ModelListener]
  end
  OPS --> API
  TEN --> API
  API --> ROLL
  API --> TR
  TR --> SP
  TR --> MC
  TR --> TC
  TR --> EV
  TR --> ER
  SINK --> TR
  HARNESS --> LOG
  LOG -.旁路回调需另行授权.-> SINK
```

---

## 3. 现有代码盘点

盘点日期 2026-12-04。结论以当前生产代码为准，不以类名或历史验收文档推断。

### 3.1 现状盘点表

| 能力 | 是否存在 | 代码位置 | 当前实现情况 | 观测缺口 |
| --- | --- | --- | --- | --- |
| traceId | 存在，仅日志 | `AgentExecutionContext` 字段 `traceId`；`MDC_TRACE_ID=traceId`；`open()` 在空值时生成去横线 UUID | 入口 `PatientAssistantFacade.send` 与 `StaffAgentGateway.doChat` 调用 `open()`。日志 `AgentExecutionLog.base()` 带 `traceId`、`executionId`、`agentType`、`sessionId`。与 Brave/Zipkin trace 不是同一个 ID | 不落库；会话审计与交互日志都不存 `traceId`；无法按 ID 检索；请求在 `open()` 之前失败（同意校验、空消息、越权）没有 trace |
| Agent 执行记录 | 部分，仅日志 + 会话审计 | `REQUEST_RECEIVED`、`EXECUTION_COMPLETED`、`EXECUTION_FAILED`；`c_ai_turn_audit`；`agent_interaction_log` | 上下文含 tenantId、orgId（仅 Staff）、accountId（仅 Patient）、peopleId、sessionId、预算计数。结束时写 latency、模型次数、工具次数。Patient 的 `tokenIn`/`tokenOut` 在 Facade 里保持 `null`，没有从模型响应回写 | 无统一状态（成功 / 拦截 / 降级 / 失败 / 中断被压成 COMPLETED 或 FAILED）；无请求摘要字段；无查询 API；审计表含原文，不能当观测库 |
| Tool 调用记录 | 存在，仅日志 | `AgentToolInvoker.invokeOne` → `beginToolCall` / `completeToolCall` | 事件：`TOOL_CALL_STARTED`、`TOOL_CALL_COMPLETED`、`TOOL_CALL_FAILED`、`TOOL_CALL_REJECTED`、`TOOL_CALL_DEDUPED`、`TOOL_CALL_REENTRANT`。字段含 toolCode、via、effect、round、latencyMs、status、errorCode、resultChars。`ToolCallSpan` 是内存句柄，没有 spanId | 不落库；无 Tool 名中文、无 P95、无趋势；参数默认被拒绝非空参数（`ARGUMENTS`），因此也没有参数摘要可采集；失败堆栈只进 `com.healix.agent.harness.diag` |
| 模型调用记录 | 存在，仅日志 | `AgentModelTraceListener`；`LlmClient.beginHarnessModel` / `endHarnessModel` | 事件：`MODEL_REQUEST`、`MODEL_RESPONSE`、`MODEL_ERROR`、`VISION_REQUEST`。有 source（`AGENT_PLANNER` / `TOOL_LLM_TEXT` / `TOOL_LLM_VISION` / `GENERAL_LLM`）、model、latencyMs、tokenIn、tokenOut、finishReason、exceptionClass。无上下文时 `LlmClient` 直接返回，不记账 | 无 provider 维度字段（配置是 `healix.agent.provider`，日志没写）；无重试次数字段；Token 没有汇总到 Trace；`log-payload` 默认 false，为 true 时会把消息原文打进普通 logger，与观测脱敏目标相反 |
| Guard 事件 | 部分，无结构化观测事件 | `AssistantInputGuard`、`AssistantReplyGuard`、`SafetyValidator` | InputGuard 种类：`MEDICATION_CHANGE`、`DIAGNOSIS_REQUEST`，命中后 Facade 把消息标 `BLOCKED` 并 `saveAudit`。ReplyGuard 只有 `OK` 与 `PHRASE_BLOCK`。审计字段 `safety_action` 仍保留历史枚举注释，含 `GROUNDING_FAIL` | Guard 判定没有 `AgentExecutionLog` 事件；不能按 trace 点开；InputGuard 发生在 `open()` 之后，有机会补事件，但当前没补 |
| 错误记录 | 部分，日志 | `AgentErrors` A6 分类；`EXECUTION_FAILED`；`PATIENT_PLANNER_FAILED`；`PATIENT_PREFETCH_TOOL_FAILED`；`LLM_FAILED` diag；`TOOL_CALL_FAILED` diag | A6 Kind：`UNKNOWN` / `PERMISSION` / `ABORT` / `BUSINESS`。Grounding 已明确不是 Exception Kind。完整堆栈只走 diag logger | 无 `AgentError` 表；业务日志不保留堆栈；diag 没有租户检索与权限 |
| 租户维度隔离 | 上下文有，存储没有 | Context.`tenantId`；Staff 还有 `orgId` | Patient `open()` 写入 `tenantId`、`accountId`、`peopleId`，**不写 orgId**。Staff 写入 `tenantId`、`orgId`、`staffId`、`peopleId`。日志 base 字段**不包含** tenantId / orgId / peopleId | 即便把日志收进来，当前行里也没有租户键，无法做强制隔离。这是采集方案必须补的字段，不能靠解析现有日志行 |

### 3.2 Agent Harness（已实现，Phase 1-A 已签收）

位置：`backend/health-agent/src/main/java/com/healix/agent/harness/`。

| 组件 | 实际职责 | 观测相关事实 |
| --- | --- | --- |
| `AgentExecutionContext` | 一次执行的身份、预算、来源栈、工具快照、ThreadLocal + `executionId` 登记表 | `open` 绑定 MDC 并记 `REQUEST_RECEIVED`；`close` 解绑并记完成/失败。可重复 close，仅第一次生效。MDC 会恢复进入前的值 |
| `AgentToolRegistry` | 扫描 `@Tool` / `@AgentToolMeta` 定义 | 不产生调用记录 |
| `AgentToolPolicy` | 按 agentType、是否在管、角色、是否有图生成允许集 | 无独立观测事件 |
| `AgentToolInvoker` | DIRECT 与 MODEL 的唯一执行入口：策略、去重、预算、同步反射调用 | 成功/失败都写 Tool 日志。调用在当前线程，`finally` 里 `popSource()` |
| `AgentModelTraceListener` | LangChain4j `ChatModelListener` | 仅当 `current()` 存在且未关闭时记账。`log-payload=true` 时额外打印最多 20000 字消息原文 |
| `PlannerChatModelGuard` | Planner 请求压入 `AGENT_PLANNER` 并占用预算 | 来源栈是模型 source 的依据 |
| `AgentExecutionLog` | 唯一结构化日志出口。logger 名 `com.healix.agent.harness`；堆栈走 `com.healix.agent.harness.diag` | 文本行：`agent event=<NAME> mdcTraceId=... k=v`。手机号、身份证和一批内部词会打码。不是 JSON，没有采集器 |
| `AgentExecutionBudget` / `AgentToolDedupe` | 预算与 SAME_TURN 去重 | `enforce` 默认 **false**（`application.yml`）。去重与拒绝已有日志 |
| `AgentAbortReason` | 结束原因 | `COMPLETED`、`FAILED`、`DEADLINE`、`CLIENT_GONE`、`SSE_TIMEOUT`、`EARLY_RETURN`、预算与工具拒绝原因等 |

`ToolCallSpan` 记录的是 toolCode、via、effect、round、startedAtMs、toolCallId。它不是可持久化的 Span，没有 `spanId` / `parentSpanId`。

### 3.3 两条主执行链路（代码真实顺序）

Patient（`PatientAssistantFacade` → `PatientReActRunner`）：

1. 功能开关、消息校验、同意校验、会话归属、`prepareTurn`。这些发生在 `open()` **之前**，失败没有 trace。
2. `AgentExecutionContext.open(PATIENT)`。
3. `AgentToolPolicy.resolve` 写入工具快照。
4. `AssistantInputGuard.check`。命中则 `BLOCKED`、审计、`close(EARLY_RETURN)`。
5. 读展示名、最近 3 轮历史。
6. 配额与日上限（仅在 planner 或 LLM 可用时，且在 InputGuard 之后）。配额是调用前占用。
7. `PatientReActRunner.run`：打开 `PatientAssistantTurnContext`（另一套 ThreadLocal）。
8. `HealthUnderstandingService.understand`：一次 LLM。失败或未启用则 `UNKNOWN`，日志 `HEALTH_UNDERSTANDING`。**没有关键词意图回退**。
9. `HealthDataRequirementPlanner.plan`：纯函数规划。**没有独立日志事件**。
10. 非空则 `AgentToolInvoker.invokeDirect` 串行预拉。
11. ReAct `agent().handle(executionId, envelope)`。Planner 模型走 Listener。
12. 工具成功路径在 `PatientAssistantTools` 内 `registerFactContribution`。只进本轮内存。
13. Planner 不可用或可回落异常时走 `runFallback`（已有事实摘要，否则 `listCapabilities`）。这是当前真实的降级，不是 P13。
14. `AssistantReplyGuard.validate`：只做 SafetyValidator + 诊断/改药禁词。
15. `finishAssistant` + `saveAudit` + `close`。

Staff（`StaffAgentGateway` → `StaffReActRunner`）：

1. 部分能力在 `open()` 前就返回（例如整理记录缺患者）。机构会话跳过患者鉴权；有 `peopleId` 时先 `assertStaffCanAccessPeople`。
2. `aiUsageGuard.check` 同样在 `open()` 之前。
3. `open(CARE_COPILOT)`，写入 orgId、staffId、roles。
4. 工具快照后 `staffReActRunner.run`。
5. 落 `agent_interaction_log`（用户原话、回复、意图）。聊天整理会把原文换成字数摘要。
6. `close`。异常 `FAILED`，正常 `COMPLETED`。客户端断开会改成 `CLIENT_GONE` 或 `SSE_TIMEOUT`。

### 3.4 意图、规划、事实、Guard、降级的真实状态

| 线索名 | 代码里现在是什么 | 观测含义 |
| --- | --- | --- |
| Intent Recognition | `HealthUnderstanding` / `HealthIntentKind`（`SINGLE` / `COMPOSITE` / `UNKNOWN`）。另外 Facade 还有一套弱意图 `AssistantIntentEnum`，由 topic 或**最后一次工具名**推出，不是模型意图本身 | 两套意图不能混成一个字段。观测要分开记 `understanding.intentKind` 与 `weakIntent` |
| Requirement Planning | `HealthDataRequirementPlanner` 输出计划：requiredFacts、requiredTools、unsupported、clarificationRequired | 计划文本会进 ReAct envelope，**没有观测事件** |
| Contribution / EvidenceFact | `ToolCallFactContribution` 在工具成功返回前登记到 TurnContext。失败不登记。注释写明不再服务语义证明 | 没有 `FACT_CONTRIBUTION` 日志。只能看到工具是否成功，看不到抽了哪些 factId |
| AssistantReplyGuard | 生产只剩 `OK` 与 `PHRASE_BLOCK` | 历史文档里的数字接地、soft prove 已不在这个类里 |
| GROUNDING_FALLBACK | `AssistantConstants.SAFETY_GROUNDING_FALLBACK` 常量还在 | **生产路径已删除**。Facade 注释写明不再做 ARR / 数字接地 / GroundingFallback。见 `docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`（2026-12-03） |
| P13 | `AssistantConstants.P13_SAFE_REPLY` 常量还在 | **生产路径已删除**。不能把 P13 设计成当前会发出的事件，也不能为了观测把该降级加回去 |
| InputGuard | Patient 输入侧拦截诊断与改药。急症词表注释写明未上线 | 有拦截，无观测事件 |
| 旧 C 端 `HealthAgentService` + `IntentRouter` | 仍在仓库中，关键词路由 | 不走本次两条主链路的同一套 Harness 事件覆盖保证。v0.1 范围外，列为相邻缺口 |

Phase 2-B / 2-C / 2-D / 2-E 签收记录仍有效，但 Phase 2-E 归档末尾已声明：ARR、复杂接地、GroundingFallback **不再代表当前生产架构**。本设计尊重已签收契约，不提议改写或恢复这些能力。观测只记录**当前代码实际会做出的决策**。

### 3.5 后台、监控与 UI

| 项 | 现状 |
| --- | --- |
| 日志查询 | 无产品内查询。开发环境把 `com.healix.agent.harness` 调到 DEBUG（`application-dev.yml`）。没有 Loki / ES 配置 |
| 指标 | Actuator 暴露 `health,info,metrics,prometheus`。没有 Agent 业务指标 |
| 链路 | `management.tracing.sampling.probability=1.0`，Zipkin 默认 `http://localhost:9411`。这是 HTTP span，不是 Agent span |
| 图表 | 管理端已有 ECharts 与 `useEchartsHost`（ResizeObserver）。运营统计页是机构效能，组件可复用思路，数据不可复用 |
| 表格 | Element Plus。Ops 租户列表、平台任务已有筛选 + 表格模式 |
| 权限模型 | 见 §2.1。没有「平台研发」角色，没有观测权限点 |

### 3.6 冻结约束（设计必须遵守）

- Phase 1 Runtime **FROZEN**（`docs/agent/HEALIX_AGENT_RUNTIME_ARCHITECTURE_FROZEN_RECORD.md`，2026-12-02）。A1 执行上下文与可观测性已签收。A6 异常分类是唯一异常基线。`harness.enforce` 默认 false。
- 观测不得改变 Tool 执行、预算、去重、SSE 生命周期、A6 Kind、Guard 判定结果、Planner 输入输出。
- 任何要改 Harness 结构或语义的建议，放在 §10.6，状态为「需另行授权」，不是本设计的实施项。

---

## 4. 页面信息架构

### 4.1 全局筛选与状态语言

所有 Ops 列表页共享：

- 时间范围（默认近 24 小时；可选近 1 小时、近 7 天、近 30 天、自定义）。超过保留期的范围直接空态，不回源日志。
- 租户、Agent 类型（`PATIENT` / `CARE_COPILOT`）、执行状态。
- 查询按钮与重置。条件写入 URL query，便于把一条链接交给另一个运维。

Trace 状态（展示名与存储值）：

| 状态 | 含义 | 是否算失败 |
| --- | --- | --- |
| `SUCCESS` | 正常返回 | 否 |
| `BLOCKED` | 输入或输出安全拦截，已返回固定话术 | 否 |
| `DEGRADED` | 发生确定性回落或理解失败后仍返回了可用回复 | 否 |
| `FAILED` | 技术失败，用户得到错误而不是正常回复 | 是 |
| `ABORTED` | 断开、超时、预算中断等执行被掐断 | 单独统计，不并进失败率分母之外的「成功」 |

成功率 = `SUCCESS / 全部 Trace`。拦截、降级、中断各自有计数，不伪装成成功，也不全部叫失败。页面上用四个并列数字，而不是一个红绿。

事件大类（安全页与异常分布共用）：

| 大类 | 例子 | 颜色语义 |
| --- | --- | --- |
| `SECURITY_BLOCK` | InputGuard、ReplyGuard 禁词 | 中性警示，不是故障 |
| `PERMISSION_DENY` | A6 PERMISSION、同意未通过（若将来纳入）、患者越权 | 安全 |
| `BUSINESS_DEGRADE` | Planner 不可用回落、理解结果 UNKNOWN、澄清、能力清单回落 | 质量 |
| `TECHNICAL` | 模型错误、工具失败、未分类异常、截止时间 | 故障 |

`GROUNDING_FALLBACK` 与 `P13` 不进入当前分布。若历史常量残留在审计字段里，展示为「历史码，当前生产不产生」，计数为 0 且标注不适用，不用 Mock 填数。

### 4.2 页面一：AI 运行总览

目标：一眼判断平台 AI 是否正常，并跳到异常 Trace。

筛选：时间、租户、Agent 类型、模型、执行状态。

指标卡（每一项都有来源定义）：

| 指标 | 数据来源 | v0.1 可用性 |
| --- | --- | --- |
| 总请求数 | `AgentTrace` 行数 | **待建设**。不能用 `tenant_quota_usage` 代替（调用前占用，且 InputGuard 短路不计数） |
| 成功 / 失败请求数 | `AgentTrace.status` | **待建设** |
| 成功率 | 成功 / 总请求 | **待建设** |
| 平均响应时间 | `AgentTrace.duration` 均值 | **待建设**。日志里的 `latencyMs` 未入库 |
| P95 响应时间 | `AgentTrace.duration` 分位 | **待建设**。现有日志无法做可靠分位 |
| 模型调用次数 | `ModelCallRecord` 或 Trace 上的 `totalModelCalls` | **待建设**。结束日志有 `totalModelRequests`，未入库 |
| Tool 调用次数 | `ToolCallRecord` 或 `totalToolCalls` | **待建设** |
| Token 消耗量 | `ModelCallRecord.totalTokens` 之和 | **待建设**。Listener 在供应商返回 usage 时有 tokenIn/tokenOut；Patient 审计列目前写死 null |
| Guard 拦截数量 | `AgentEvent` 中 `SECURITY_BLOCK` | **待建设**。审计表有 `safety_action` 但无 trace，且含原文，不作为本页数据源 |

趋势（全部待建设，来自小时汇总表，不扫原始 Span）：

- 请求量、成功率、平均/P95 耗时、错误数、Token。

异常分布（待建设，来自 `AgentEvent.eventCategory`）：

模型调用失败、Tool 执行失败、Agent 执行异常、权限校验失败、Guard 拦截、数据不足降级、超时、其他。

「数据不足降级」在当前代码中没有 P13。对应的真实信号是：理解阶段 `LLM_DISABLED` / `LLM_EMPTY_OR_FAILED`、计划 `clarificationRequired`、回落文案「还没有足够的个人记录」。这些在采集补齐前，分布图该扇区标注**待建设**。超时对应 `DEADLINE` 与模型 timeout，同样待建设。

空态文案固定为：「观测采集尚未启用，没有可展示的运行数据。」禁止放示例曲线。

### 4.3 页面二：链路追踪

筛选：traceId（精确）、时间、tenantId、orgId、agentType、sessionId、状态、错误类型、耗时区间。

列表列：Trace ID、创建时间、租户、Agent 类型、请求摘要、状态、总耗时、模型调用次数、Tool 调用次数、Token、异常信息。

交互：分页、排序（时间、耗时、Token）、组合筛选、Trace ID 精确匹配、行点击进详情。

orgId：Patient Trace 为空。筛选 orgId 时只命中 Staff，并在筛选项旁说明「患者助手请求没有机构字段」。这是现状，不是查询 bug。

请求摘要：脱敏后的短文本或「已隐藏」。没有采集摘要时显示「未采集」，不回读 `user_message`。

### 4.4 页面三：链路详情

本平台的核心页。左侧执行树，右侧或抽屉为节点详情。顶部一条 Trace 摘要：状态、租户、Agent、起止时间、总耗时、模型次数、Tool 次数、Token、终态原因。

目标树（节点缺失时显示「本阶段无事件」，不编造节点）：

| 顺序 | 节点 | 当前能否产生 | 备注 |
| --- | --- | --- | --- |
| 1 | 用户请求进入 | `open()` 之后可以 | `open()` 前的校验不在树内 |
| 2 | 身份与权限校验 | Staff 的越权发生在 open 前，树内默认没有 | 不把「没有节点」说成校验通过 |
| 3 | 上下文加载 | 无事件 | 待建设 |
| 4 | Intent Recognition | 有 `HEALTH_UNDERSTANDING` 日志，未入库 | Patient only |
| 5 | Requirement Planning | 无事件 | 待建设 |
| 6 | ReAct 执行 | 间接体现在 Planner 的 `MODEL_*` | 待建成父 Span |
| 7 | Tool 调用 | 有 Tool 日志 | 需补 span 父子 |
| 8 | 业务事实提取 | 无事件 | Contribution 仍只在内存 |
| 9 | LLM 生成 | 有模型日志 | 只记 source、model、token、耗时、finishReason |
| 10 | Reply Guard | 无事件 | 待建设 |
| 11 | Facade / Gateway 收尾 | 有 `EXECUTION_*` 与审计行，两者未关联 | 待建设终态事件 |
| 12 | 响应返回 | 无独立事件 | 用终态 Span 表示 |

树交互：展开/收起、耗时条、父子缩进、状态点、错误码、输入摘要、输出摘要、重试、降级标记、关联 Tool / Model / Guard。

每个节点固定字段：spanId、parentSpanId、spanType、spanName、startTime、endTime、duration、status、errorCode。

抽屉分区：基本信息、输入摘要、输出摘要、脱敏后的执行参数、异常堆栈（仅授权角色）、关联业务事件。无堆栈权限时抽屉写「堆栈需更高权限」，不返回内容。

详情页不提供「查看完整 Prompt」开关。即使角色很高，v0.1 也不保存 Prompt 全文，因此无内容可看。

### 4.5 页面四：Agent 运行记录

按 `PATIENT`、`CARE_COPILOT` 两张卡：

请求次数、成功率、平均耗时、失败率、降级率、Guard 拦截次数、最近运行（时间、状态、耗时、traceId）。

点击卡片进入链路追踪并带上 `agentType`。

不在本页展开方案生成、OCR、旧 `HealthAgentService`。它们不是这两个 AgentType 的子类型。若后续要纳入，先单独立项，避免把方案 LLM 调用算进患者助手成功率。

### 4.6 页面五：Tool 调用分析

列：Tool Code、名称、所属 Agent、调用次数、成功、失败、成功率、平均耗时、P95、最近异常。

图表：调用趋势、失败排行、耗时排行。行点击打开异常明细，并可「查看关联 Trace」。

名称来自 `AgentToolDefinition` 的描述，采集时写入冗余列。不要在查询时反射生产 Tool 类。

`REJECTED` 与 `DEDUPED` 单独计数，不进失败。`FAILED` 才进失败。

### 4.7 页面六：模型调用分析

列：供应商、模型名称、调用次数、成功率、平均耗时、P95、Prompt Token、Completion Token、总 Token、失败次数、重试次数。

图表：调用趋势、失败排行、Token 趋势。明细可跳 Trace。

供应商来自采集时的 `providerCode`（配置项 `healix.agent.provider` 的代码，例如 `deepseek`），不是密钥。页面与 API 响应禁止出现 `api-key`、`apiKey`、`Authorization`、base URL 上的凭据。`AgentExecutionLog.redact` 已对部分密钥词打码，观测存储再做一次字段级白名单，只存列出的列。

重试次数：当前代码没有统一重试计数，该列在采集完成前为**待建设**，显示「—」而不是 0（0 会被读成「没有重试」）。

### 4.8 页面七：安全与拦截记录

一条记录：时间、traceId、tenantId、agentType、事件类型、原因、处理结果、关联链路。

四个页签严格分开：安全拦截、权限拒绝、业务降级、技术异常。默认不提供「全部当成失败」的合并视图。

| 页签 | 当前代码里真实存在的原因 | 采集状态 |
| --- | --- | --- |
| 安全拦截 | `MEDICATION_CHANGE`、`DIAGNOSIS_REQUEST`、`PHRASE_BLOCK` | 待建设 |
| 权限拒绝 | A6 `PERMISSION`；Staff 访问患者失败（发生在 open 前，可能没有 trace） | 待建设 |
| 业务降级 | Planner 回落、理解 UNKNOWN / LLM 不可用、澄清、能力清单回落 | 待建设。P13 / GROUNDING_FALLBACK **不适用** |
| 技术异常 | `MODEL_ERROR`、`TOOL_CALL_FAILED`、`EXECUTION_FAILED`、`DEADLINE` | 待建设 |

处理结果示例：`FIXED_REPLY`、`FALLBACK_DRAFT`、`ERROR_SSE`、`ABORTED`。结果不是状态的别名，拦截可以有成功的固定回复。

### 4.9 页面八：观测配置

只设计，不实施。配置项：

| 配置 | 安全默认值 | 说明 |
| --- | --- | --- |
| 启用链路采集 | **关** | 关闭时 Sink 不写库，Harness 行为与今天一致 |
| 采样比例 | 错误与拦截 100%；成功 10% | 成功采样可调；安全事件与 `FAILED` 不采样丢弃 |
| 保留周期 | 原始 30 天；小时汇总 180 天 | 到期删分区，不靠应用层逐行删 |
| 输入输出摘要 | **关** | 打开后也只存脱敏摘要，长度上限 120 字 |
| 脱敏规则 | 平台内置，租户不可关 | 手机、证件、密钥、URL、堆栈片段、健康数值默认不进摘要 |
| 告警规则 | 无 | Phase 3 才启用。默认可选：失败率、P95、模型错误 |
| Token 统计 | 开 | 只统计 usage 数字，不存 Prompt |
| 观测级别 | `STANDARD` | `MINIMAL` 只记 Trace 终态；`STANDARD` 含 Span/Tool/Model/Event；不提供「全文」级别 |
| 按 Agent 采集 | 两类都遵循上面的默认 | 允许以后只开某一类，默认与全局一致 |

权限：读取 `SUPER_ADMIN` 与授权运维；修改仅 `SUPER_ADMIN`。每次修改写 `audit_log`（portal=OPS）：谁、何时、改了哪一项、旧值、新值。不把配置变更只打在应用日志里。

---

## 5. 页面交互设计

### 5.1 列表

- 筛选变更不自动打请求，点「查询」才请求。避免时间控件每次挪动都打全表。
- 表格服务端分页。默认按开始时间倒序。页大小 20 / 50。
- 排序只开放有索引的列：时间、耗时、状态。Token 排序在汇总列有索引后再开。
- Trace ID 输入去空格后精确匹配。不支持模糊，避免全表扫描。
- 复制 Trace ID 是行内动作。
- 无数据：说明是「尚无采集数据」还是「筛选无结果」。两种文案分开。
- 加载失败：保留上一次筛选，提示重试。不展示空图表冒充零故障。

### 5.2 详情

- 树默认展开失败节点和其祖先，成功叶子折叠。
- 耗时条按 Trace 总时长归一。超过总时长 30% 的节点用强调色。
- 点击节点只打开抽屉，不跳页，便于对照树。
- 抽屉里的关联 ID 可再点，树滚动到对应节点。
- 降级节点显示原因码（例如 `PLANNER_UNAVAILABLE`），并链到安全页同一 trace 的业务降级记录。
- 键盘：上下键移动节点，Esc 关抽屉。管理端已有键盘用户，详情页不做成只能鼠标点。

### 5.3 从指标到 Trace

总览的失败数、Guard 数、某一异常扇区、Tool 失败排行、模型失败排行，都跳到已带筛选的列表。不把用户留在只有数字的卡片上。

### 5.4 租户页交互

只有汇总卡、一个 Agent 分布、一个异常摘要表（类型 + 次数 + 最近时间）。没有 Trace ID 列，没有「查看链路」按钮。摘要表的「服务记录」只到会话是否完成、耗时、状态，不展开工具参数。

### 5.5 响应式

遵循宽屏规范：1440 限宽。详情在 ≥1024px 使用 `layout-grid`（树 5 列、抽屉内容区 7 列）。窄屏时树在上、抽屉改为全宽叠层。图表使用 `useEchartsHost`，侧栏折叠时 resize。

---

## 6. 核心页面原型

原型是 Markdown 线框，供评审页面结构。数据全部标注 **Mock**。Mock 不代表生产已有数据，也不是待建设指标的填充值。待建设指标在原型里写「待建设」，不写假数字。

实现时复用：`AdminShell`、Element Plus 表单/表格/抽屉/标签、ECharts、`useEchartsHost`、`docs/admin-widescreen-layout.md`。不新增 UI 框架。本次不交付 Vue 文件。

### 6.1 AI 运行总览（结构原型）

```text
平台超管
├─ 租户管理
├─ 平台任务
├─ 用户检索
└─ AI 链路观测
   ├─ 运行总览          ← 当前
   ├─ 链路追踪
   ├─ Agent 运行记录
   ├─ Tool 调用分析
   ├─ 模型调用分析
   ├─ 安全与拦截记录
   └─ 观测配置

[时间范围] [租户] [Agent 类型] [模型] [执行状态]  (查询) (重置)

采集状态：未启用。以下数字均为「待建设」，不是零。

总请求  待建设    成功  待建设    失败  待建设    成功率  待建设
平均耗时 待建设   P95  待建设    模型调用 待建设   Tool 调用 待建设
Token    待建设   Guard 拦截 待建设

趋势图区域（ECharts）
  请求量 / 成功率 / 耗时 / 错误 / Token
  空态：观测采集尚未启用，没有可展示的运行数据。

异常分布
  模型失败 · Tool 失败 · Agent 异常 · 权限拒绝
  Guard 拦截 · 数据不足降级 · 超时 · 其他
  每一项：待建设
  不适用：P13、GROUNDING_FALLBACK（当前生产不产生）
```

### 6.2 链路追踪列表（Mock）

筛选条同 §4.3。下表是 **Mock**，只说明列和状态混排，不能当成样例数据导入。

| Trace ID | 创建时间 | 租户 | Agent | 请求摘要 | 状态 | 耗时 | 模型 | Tool | Token | 异常 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| MOCK-TRACE-001 | Mock | 演示租户（Mock） | PATIENT | 未采集 | SUCCESS | — | — | — | — | |
| MOCK-TRACE-002 | Mock | 演示租户（Mock） | PATIENT | 未采集 | BLOCKED | — | — | — | — | INPUT_GUARD |
| MOCK-TRACE-003 | Mock | 演示租户（Mock） | CARE_COPILOT | 未采集 | DEGRADED | — | — | — | — | PLANNER_FALLBACK |
| MOCK-TRACE-004 | Mock | 演示租户（Mock） | PATIENT | 未采集 | FAILED | — | — | — | — | MODEL_ERROR |
| MOCK-TRACE-005 | Mock | 演示租户（Mock） | CARE_COPILOT | 未采集 | ABORTED | — | — | — | — | CLIENT_GONE |

分页：Mock 第 1 页。排序：开始时间。点击行进入详情。耗时与 Token 列在采集前保持「—」。

### 6.3 链路详情（Mock 结构）

标题：`MOCK-TRACE-004` · PATIENT · FAILED · 演示租户（Mock）

```text
摘要条
  开始 —    结束 —    耗时 待建设
  模型调用 待建设   Tool 待建设   Token 待建设
  终态原因  MODEL_ERROR（Mock 标签，不是真实调用）

执行树                                         抽屉
▼ 请求进入            span MOCK-SPAN-1
  ▼ 输入校验          span MOCK-SPAN-2         基本信息
    · 通过            SUCCESS                  spanId / parent / 类型 / 状态
  ▼ 意图理解          span MOCK-SPAN-3         开始 / 结束 / duration
    · intentKind      UNKNOWN（Mock）          输入摘要   未采集
  ▶ 需求规划          本阶段无事件             输出摘要   未采集
  ▼ ReAct             span MOCK-SPAN-4         执行参数   脱敏后仍为空（默认不采集）
    ▼ 模型调用        MODEL_ERROR（Mock）      异常堆栈   需授权（Mock 不放堆栈）
    ▶ 工具调用        本阶段无事件             关联事件   MODEL_ERROR
  ▶ 事实提取          本阶段无事件
  ▼ Reply Guard       本阶段无事件
  ▼ 收尾              FAILED

说明：树中「本阶段无事件」是诚实空态。
禁止为了看起来完整而补一个成功的 Tool 节点。
```

父子关系用缩进表达。Mock 只演示 FAILED 路径上「有事件 / 无事件」并存，避免评审时误以为 12 个阶段今天都能点开。

### 6.4 Tool 调用分析（结构 + 空态）

```text
[时间] [租户] [Agent] [Tool Code 精确] [状态]

表头：Tool Code | 名称 | Agent | 次数 | 成功 | 失败 | 成功率 | 平均 | P95 | 最近异常
空态：待建设。Tool 事件今天只在日志中，本表没有数据源。

下方三个图位：调用趋势、失败排行、耗时排行。同样空态。
不放置 Mock 排行，以免把 listCapabilities 等真实工具名写成假的失败冠军。
```

列含义用真实工具代码举例（这些代码存在，但没有统计）：`listCapabilities`、`getVitalTrends`、`getPlanAndGoals`、`getServiceMode`。举例不等于它们已经有调用次数。

### 6.5 模型调用分析（结构 + 空态）

```text
[时间] [供应商] [模型] [来源 AGENT_PLANNER / TOOL_LLM_*]

表头：供应商 | 模型 | 次数 | 成功率 | 平均 | P95 | Prompt Token | Completion Token | 总 Token | 失败 | 重试
空态：待建设。
重试列即使将来有数据，在计数实现前也显示「—」。

禁止出现的列：API Key、Base URL、请求头、消息原文。
```

配置里能看到的供应商代码是 `healix.agent.provider`（当前文件示例为 `deepseek`）以及模型名配置项 `healix.agent.models.chat` / `vision`。页面只显示采集到的 code，不回读配置文件里的密钥环境变量。

### 6.6 安全与拦截记录（Mock 只演示分栏）

```text
页签： [安全拦截] [权限拒绝] [业务降级] [技术异常]
       四个数字都是「待建设」，页签切换不改变这个事实。

表头：时间 | traceId | 租户 | Agent | 类型 | 原因 | 处理结果 | 链路
空态：待建设。

脚注（固定展示，不是一条假数据）：
  GROUNDING_FALLBACK、P13：当前生产路径已移除，本页不统计。
  常量仍在 AssistantConstants，不能当成事件已经发生。
```

---

## 7. 逻辑数据模型

逻辑模型。一张逻辑实体不等于一张物理表。字段是观测白名单：没列出的内容默认不存。

### 7.1 AgentTrace

一次 `AgentExecutionContext.open` 到首次 `close`。

| 字段 | 类型 | 来源 | 备注 |
| --- | --- | --- | --- |
| id | string | 新生成 | 观测行主键，不是 executionId |
| traceId | string | Context.traceId | 唯一 |
| executionId | string | Context.executionId | 与登记表一致，便于对日志 |
| tenantId | string | Context | **必须有**。今天的日志 base 没写它，采集时要显式补上 |
| orgId | string? | Context | Patient 为空 |
| agentType | enum | `PATIENT` / `CARE_COPILOT` | |
| sessionId | string? | Context | |
| accountId | string? | Context | 默认查询不返回，见权限 |
| peopleId | string? | Context | 默认查询不返回 |
| staffId | string? | Context | Staff |
| requestSummary | string? | 采集器摘要 | 默认空。禁止原文 |
| startTime / endTime / duration | time / long | open 的 startedAtMs 与 close 的 latencyMs | |
| status | enum | 采集器归类 | SUCCESS / BLOCKED / DEGRADED / FAILED / ABORTED |
| abortReason | string? | `AgentAbortReason` | 保留原码，不翻译成失败 |
| errorCode / errorMessage | string? | 终态 | message 走现有 `sanitizeLogMessage` |
| totalModelCalls / totalToolCalls | int | close 时的计数 | |
| totalTokens | int? | 下属 ModelCall 之和 | 没有 usage 则为 null，不是 0 |
| sampled | bool | 采样器 | 错误类始终 true |

### 7.2 AgentSpan

| 字段 | 说明 |
| --- | --- |
| id, traceId, spanId, parentSpanId | spanId 由观测侧生成，不写入冻结的 `ToolCallSpan` |
| tenantId, agentType | 冗余，避免详情页再 join 时漏隔离 |
| spanType | `REQUEST` `AUTH` `CONTEXT` `INTENT` `PLAN` `REACT` `TOOL` `FACT` `MODEL` `GUARD` `FINALIZE` |
| spanName | 稳定英文名，如 `healthUnderstanding`、`tool:getVitalTrends` |
| startTime, endTime, duration, status | |
| inputSummary, outputSummary | 默认 null |
| errorCode, errorMessage | |
| attributes | 小 JSON，白名单键：`via` `effect` `round` `source` `model` `intentKind` `safetyAction` `a6Kind` |

不设 `prompt`、`messages`、`reasoning`、`argumentsRaw`、`healthFacts` 键。写入器遇到这些键直接丢弃。

### 7.3 ModelCallRecord

| 字段 | 说明 |
| --- | --- |
| traceId, spanId | |
| providerCode | 采集时从非密钥配置读取，例如 provider 名 |
| modelCode | Listener / LlmClient 已有的 model 字符串 |
| source | `AgentModelSource` |
| promptTokens, completionTokens, totalTokens | 供应商没返回则为 null |
| duration, status, errorCode | |
| retryCount | 当前没有来源，保持 null |

### 7.4 ToolCallRecord

| 字段 | 说明 |
| --- | --- |
| traceId, spanId | |
| toolCode, toolName | |
| agentType | |
| toolCategory, effect, via | 已有枚举：`AgentToolCategory`、`AgentToolEffect`、DIRECT/MODEL |
| duration, status | OK / FAILED / REJECTED / DEDUPED |
| errorCode, retryCount | retry 同样可为 null |
| resultChars | 只存长度，不存正文 |

### 7.5 AgentEvent

| 字段 | 说明 |
| --- | --- |
| traceId, spanId? | |
| tenantId, agentType | |
| eventCategory | SECURITY_BLOCK / PERMISSION_DENY / BUSINESS_DEGRADE / TECHNICAL |
| eventType | 见 §9 |
| eventCode | 稳定码 |
| eventSummary | 短原因，脱敏 |
| eventTime, severity | INFO / WARN / ERROR。拦截可以是 INFO |

### 7.6 AgentError

| 字段 | 说明 |
| --- | --- |
| traceId, spanId? | |
| errorType | A6 Kind 或 `MODEL` / `TOOL` |
| errorCode, errorMessage | message 已脱敏 |
| stackSummary | 默认不写。仅当观测级别允许且角色授权时，存最多 20 行、已去路径参数的摘要 |
| occurredAt | |

堆栈全文继续只进 diag 日志。观测库里的 `stackSummary` 是裁剪后的诊断片段，不是把 diag 文件搬进 MySQL。

### 7.7 关系

```mermaid
erDiagram
  AgentTrace ||--o{ AgentSpan : contains
  AgentTrace ||--o{ ModelCallRecord : calls
  AgentTrace ||--o{ ToolCallRecord : invokes
  AgentTrace ||--o{ AgentEvent : emits
  AgentTrace ||--o{ AgentError : fails
  AgentSpan ||--o| ModelCallRecord : modelSpan
  AgentSpan ||--o| ToolCallRecord : toolSpan
  AgentSpan ||--o{ AgentEvent : events
```

### 7.8 明确不进入模型的内容

- 模型隐藏思维链、reasoning token 文本。
- System prompt、用户原文、历史对话、工具返回正文、健康指标数值、检验原文。
- 模型 API Key、Base URL 凭据、JWT。
- `c_ai_turn_audit.draft_reply` / `final_reply` / `context_json`。
- `agent_interaction_log.user_message` / `draft_reply` / `final_reply`。

这些表继续服务各自的审计或会话目的。观测查询 API 不 join 它们。

---

## 8. 物理存储方案对比

### 8.1 前提

- 主库是 MySQL（`schema.sql` 为 InnoDB）。
- 没有已投产的日志检索集群，也没有 Agent 用的时序库。Influx 配置默认关闭，且 bucket 名为 vitals。
- Zipkin 地址是本机默认值，不能当成生产依赖。
- 数据量没有现成测量。下面的量级是设计假设，不是监控结论：若每天 1 万次 Agent 请求、每次约 15 条观测行，90 天约千万级行。这个量级用分区 MySQL 可以承受；若达到每天百万次请求，再评估列式存储。

### 8.2 对比

| 方案 | 适合回答什么 | 代价 | v0.1 结论 |
| --- | --- | --- | --- |
| A. 继续只打日志 | 人在机器上 grep | 无租户权限、无分页、无分位、格式是非 JSON 文本 | 保持为诊断通道，不作为产品查询面 |
| B. MySQL 观测表 + 小时汇总 | Trace 列表、详情树、总览卡、租户聚合 | 要新表和分区任务；写入必须异步，失败不能影响回答 | **推荐** |
| C. 把 Trace 写入现有审计表 | 少一张表 | 审计表含原文，且注释禁止对 B 端开放；列语义也不是 Span | **否决** |
| D. Influx / 现有 vitals | 耗时曲线 | 与健康数据混库；默认未启用；不适合 Trace 树和权限字段 | **否决** |
| E. 现在上 OpenTelemetry Collector + 后端 | 标准 Span | 要新基础设施；且与已冻结的 Agent traceId 是两套 ID；A1 已有自己的事件模型 | **v0.1 不引入**。HTTP Brave 追踪保持现状 |
| F. Elasticsearch / Loki | 随意搜日志 | 新集群、新权限模型，容易把原文搜出来 | **v0.1 不引入** |

### 8.3 推荐物理形态（设计，不实施）

同一 MySQL 实例中单独一组表，表名前缀 `obs_`，与会话审计分开：

- `obs_agent_trace`：按 `start_time` 月分区，索引 `(tenant_id, start_time)`、唯一 `trace_id`、`(agent_type, start_time)`、`(status, start_time)`。
- `obs_agent_span`、`obs_model_call`、`obs_tool_call`、`obs_agent_event`、`obs_agent_error`：按月分区，索引 `(trace_id)`、`(tenant_id, event_time)`。
- `obs_trace_hourly`：租户 × Agent × 小时的计数与耗时和、Token 和、失败数。总览和租户页只读这张表。P95 若要准确，小时行里存耗时直方图桶（固定桶，不存原始样本列表），而不是把 P95 留到查询时全表排序。
- `obs_setting`：单行或按 agentType 的配置。变更不更新覆盖，追加 `audit_log`。

写入路径：请求线程只把白名单事件放进内存有界队列；后台批量插入。队列满则丢弃成功样本并记一个内部丢弃计数，**不阻塞** Agent 返回。失败、拦截、权限事件使用保留名额，避免被成功流量挤掉。采集器异常全部吞掉，只打 diag。

保留：原始分区 30 天后 `DROP PARTITION`；小时汇总保留 180 天。删除是分区级，不做业务表的软删除，避免观测库被 `is_deleted` 撑大。这与业务表「软删除」惯例不同，实施时要单独评审，不直接套 `EntityMeta`。

导出：v0.1 查询 API 不提供导出。导出放到后续阶段，并单独授权。

### 8.4 与基础设施追踪的关系

Brave 的 HTTP trace 继续服务网关超时排查。Agent `traceId` 保持 Harness 生成的 ID，因为 A1 已经定义它，测试也按它断言。可选地在 `AgentTrace` 增加 `infraTraceId`（若当前线程能读到 Brave trace）。读不到就空。v0.1 **不**把 Zipkin 当作观测平台的存储，也**不**要求部署 Collector。

---

## 9. Agent 事件体系

### 9.1 已有事件（今天就会打日志）

这些事件已经存在。采集器若获授权从 `AgentExecutionLog` 旁路，应原样识别，而不是再发明一套平行名字。

| 事件 | 级别 | 建议落入 |
| --- | --- | --- |
| `REQUEST_RECEIVED` | info | Trace 开始 + Span `REQUEST` |
| `EXECUTION_COMPLETED` | info | Trace 结束。还要结合 Guard/降级事件决定 status，不能见 COMPLETED 就标 SUCCESS |
| `EXECUTION_FAILED` | error | Trace `FAILED` 或 `ABORTED`（看 reason） |
| `MODEL_REQUEST` / `MODEL_RESPONSE` / `MODEL_ERROR` | info / warn | ModelCall + Span `MODEL` |
| `VISION_REQUEST` | info | ModelCall，source=`TOOL_LLM_VISION` |
| `TOOL_CALL_STARTED` / `COMPLETED` / `FAILED` | info / warn | ToolCall + Span `TOOL` |
| `TOOL_CALL_REJECTED` / `DEDUPED` / `REENTRANT` | warn / info | ToolCall，状态不是失败 |
| `BUDGET_EXCEEDED` / `BUDGET_WARN` | warn | AgentEvent `TECHNICAL` 或质量告警。enforce 默认关时 EXCEEDED 很少出现 |
| `SSE_CLOSED` | info | 生命周期，不单独当故障 |
| `HEALTH_UNDERSTANDING` | info | Span `INTENT`。字段 stage、intentKind、facets、topics、promptVersion |
| `PATIENT_PLANNER_FAILED` | warn | AgentEvent。随后的回落另记降级 |
| `PATIENT_PREFETCH_TOOL_FAILED` | warn | 挂在对应 Tool 上，a6Kind 决定是否中断 |
| `EXECUTION_ABORTED` | warn | 对齐 abortReason |
| `LLM_FAILED` / `TOOL_CALL_FAILED`（diag） | error | 只取已脱敏的类名与 message 进 AgentError；堆栈默认不入库 |

### 9.2 需要新增的观测事件（不改变业务判定）

这些事件今天没有。它们是在**已有决策完成之后**多写一条结构化记录。不改变返回值、不改变分支。是否编码，不在本次授权范围内。

| 事件 | 建议挂载点 | 原因 |
| --- | --- | --- |
| `INPUT_GUARD_DECIDED` | `PatientAssistantFacade` 在 `inputGuard.check` 之后 | 现有只有审计行，没有 trace 事件 |
| `REPLY_GUARD_DECIDED` | Facade 在 `replyGuard.validate` 之后 | 同上。只记 outcome 与 safetyAction |
| `REQUIREMENT_PLANNED` | `PatientReActRunner.planAndPrefetch` 在 `Planner.plan` 之后 | 计划今天不落日志。只记 intentKind、tool 名列表、unsupported 数量、是否澄清。不记事实内容 |
| `FACT_CONTRIBUTION` | `PatientAssistantTools` 在 `registerFactContribution` 成功之后 | 只记 toolCode、callId、factId 列表的数量与 slice code。不记数值 |
| `EXECUTION_DEGRADED` | `runFallback` 被实际采用时 | 区分「失败日志」和「已经用回落稿回答」 |
| `FINAL_STATUS` | Facade `finishAssistant` 前、Gateway `close` 前 | 把消息状态映射为 SUCCESS / BLOCKED / DEGRADED / FAILED |
| `STAFF_INTENT_DECIDED` | Gateway 在拿到 `AgentResponse.intent` 之后 | Staff 意图今天只在交互日志里 |

`GROUNDING_FALLBACK`、`P13_SAFE_REPLY`：**不新增发送点**。事件码表里标记 `RETIRED`，采集器若从旧审计字段碰到这两个字符串，归入「历史码」，不计入业务降级 KPI。

### 9.3 终态如何归类

采集器规则（设计）：

1. InputGuard 非 NONE，或 ReplyGuard `PHRASE_BLOCK` 且最终状态为 BLOCKED → Trace `BLOCKED`，事件 `SECURITY_BLOCK`。能力说明被禁词误伤后改回能力清单（Facade 已有分支）→ `DEGRADED` 或 `SUCCESS` 需在评审确认，默认建议 `SUCCESS`，另记一条 INFO 事件 `CAPABILITY_PHRASE_RECOVERED`，避免把正常能力回答算成拦截。
2. 采用了 `runFallback` 或理解 stage 为 `LLM_DISABLED` / `LLM_EMPTY_OR_FAILED` → `DEGRADED`，只要最终仍写出了回复。
3. `abortReason` 为 `CLIENT_GONE`、`SSE_TIMEOUT`、`DEADLINE`、预算类 → `ABORTED`。
4. `EXECUTION_FAILED` 或消息状态 FAILED → `FAILED`。
5. 其余 `EXECUTION_COMPLETED` → `SUCCESS`。

权限类在 open 之前抛出的 `BusinessException`，v0.1 **没有 Trace**。不在 Facade 外层强行补 trace（那会改动入口控制流）。安全页对这类失败标注「发生在 trace 开始之前，当前不可关联」。

### 9.4 重试

当前 Harness 没有统一的模型/工具重试循环。不要在观测里把 `TOOL_CALL_DEDUPED` 或预拉失败后的继续下一个工具显示成重试。重试次数保持 null，直到将来有明确的 retry 计数点。

---

## 10. Harness 集成架构

### 10.1 原则

以现有 Harness 为唯一执行内核。观测是旁路。旁路失败不影响回答。不修改已冻结的执行语义，也不修改已签收的 Phase 2 业务契约。

```mermaid
sequenceDiagram
  participant Entry as Facade或Gateway
  participant Ctx as AgentExecutionContext
  participant Log as AgentExecutionLog
  participant Sink as ObservationSink
  participant DB as obs表

  Entry->>Ctx: open（已有）
  Ctx->>Log: REQUEST_RECEIVED（已有）
  Note over Log,Sink: Sink 默认关闭<br/>开启需另行授权
  Log-->>Sink: 旁路拷贝白名单字段
  Entry->>Entry: Guard / Understanding / ReAct（已有）
  Entry->>Log: 新增业务事件（需另行授权）
  Ctx->>Log: EXECUTION_*（已有）
  Sink->>DB: 异步批量写
```

### 10.2 现有能力如何对应十个集成点

| # | 问题 | 现在 | 可复用 | 还缺什么 |
| --- | --- | --- | --- | --- |
| 1 | Context 如何提供 traceId | `open()` 生成或接受外部 traceId，写入字段与 MDC | 直接复用该 ID，不另发一套 | 落库；日志行补 tenantId |
| 2 | traceId 如何传到 ReAct | Facade/Gateway 在同一线程 `open` 后调用 Runner。Runner 用 `current()` / `require().executionId()` | 同线程传递已成立 | 不把 trace 放进模型 envelope（Runner 已避免把 peopleId 给模型，traceId 同样不要放进 Prompt） |
| 3 | Invoker 如何记 Tool Span | `beginToolCall` / `completeToolCall` 打日志 | 事件字段足够形成 ToolCallRecord | 持久化 spanId。不改 Invoker 分支 |
| 4 | Listener 如何记 Model Span | `recordModelRequest/Response/Error` | source、model、token、latency | 持久化；补 providerCode；确认流式回调仍在持有 ThreadLocal 的线程上 |
| 5 | Guard 如何产生事件 | 不产生 Harness 事件，只影响消息状态和审计 | 判定结果已经是枚举 | 决策之后追加一条事件。不改 `validate` / `check` 的返回 |
| 6 | Contribution 如何产生事实事件 | 只 `registerFactContribution` 进 TurnContext | 成功/失败边界已经清楚（失败不登记） | 登记成功后追加计数类事件，不写事实值 |
| 7 | GROUNDING_FALLBACK 与 P13 | **生产已无发送点** | 无 | 不恢复。降级改记 `EXECUTION_DEGRADED` |
| 8 | Facade 如何记最终状态 | `finishAssistant` + `saveAudit` + `close` | close 的 reason、消息 status、safetyAction | `FINAL_STATUS` 把三者合成 Trace.status，并带上 traceId |
| 9 | Gateway 如何记健管师请求 | 同样 open/close；另外 `persistLog` 写原文 | open/close | 观测不读、不复制 `persistLog` 的原文。另写 `STAFF_INTENT_DECIDED` 与终态 |
| 10 | MDC 与 ThreadLocal 如何避免串线 | `bindThread` 保存旧 MDC，`unbindThread` 恢复；`current()` 仅当前线程；登记表按 executionId | 这套恢复逻辑要保持 | 观测侧若自建 Span 栈，必须在同一 `close` 路径弹出，禁止用 InheritableThreadLocal 把上一个请求的栈继承到线程池 |

### 10.3 可复用、待补事件、待补设施

可复用，不改行为：

- traceId、executionId、agentType、sessionId、预算计数、AbortReason。
- Tool 与 Model 的结构化日志字段。
- A6 分类结果（已出现在预拉失败日志的 `a6Kind`）。
- 脱敏函数 `AgentExecutionLog.redact` 与 `AgentErrors.sanitizeLogMessage`。观测摘要再包一层，不替代它们。
- `AdminShell` 分组菜单、Element Plus、ECharts。

需要增加的观测事件：见 §9.2。全部是追加，默认不启用。

需要新增的基础设施（仍是设计，不是本次交付）：

- 白名单 Sink、有界队列、批量写入、`obs_*` 表、小时汇总、保留分区任务、查询 API、Ops / 租户页面。
- 不需要：OTel Collector、新日志集群、Influx、消息队列。队列用进程内结构即可。单实例丢失进程内缓冲是可接受的，因为观测不是业务账本。多实例各写各的批量即可，traceId 全局唯一，不需要分布式事务。

### 10.4 上下文丢失与串线

已核实的保护：

- `open` / `close` 成对。Facade 与 Gateway 都用 try/finally，未关闭则补 close。
- close 幂等。
- MDC 恢复先前值，避免线程池复用时把上一个 trace 留在线程上。
- Tool 反射调用在 Invoker 当前线程，`pushSource` / `popSource` 在 finally。
- 模型 Listener 在 `current()` 为空时直接返回，不会把别的请求写进来，但也会**丢掉**这次模型观测。

尚未当作全路径事实、实施前必须复核的点：

- `LangChain4jListenerContractTest` 覆盖的是契约测试里的监听器与线程名记录。本设计不把它写成「生产流式回调永远与请求同线程」。若流式 token 回调跑到别的线程，`AgentModelTraceListener` 今天就会静默不记账。观测方案不额外假设线程模型，实施时先做一次同线程核对；若不同线程，优先把 traceId 放进 Listener 的 `attributes`（请求开始时已经在请求线程），而不是去改 Context 的传播机制。这是建议，列入 §10.6。

观测侧 Span 栈：

- 放在新的 `AgentObservationScope`（ThreadLocal），由 Facade/Gateway 在 `open` 之后 `push` 根 Span，在 `close` 之前 `pop` 并清空。
- 不放进 `AgentExecutionContext`，避免改冻结对象的字段布局。
- 不使用 InheritableThreadLocal。
- Sink 关闭时，Scope 可以不创建，零分配。

### 10.5 采集开关

默认关闭，与「安全默认值」一致。关闭时：

- 不注册 Sink。
- 不创建队列。
- 不访问 `obs_*`。
- Harness 日志与今天完全一致。

打开时也不改变 `enforce`、预算、SSE、Guard 结果。

### 10.6 需另行授权的 Harness 接触点（不是既定方案）

下列项会碰到已签收的 A1 代码。本设计**不**把它们当成可以开工的实施项。若评审否决，退路是保持现状，观测平台无法自动入库，而不是去改执行语义。

| 建议 | 为什么要碰 | 影响 | 明确不改变 |
| --- | --- | --- | --- |
| 在 `AgentExecutionLog.info/warn/error` 增加可选、失败即忽略的监听回调 | 这是全部现有事件的唯一出口。在 Invoker、Listener、Context 各处再写一遍会分散且容易漏 | A1 日志类多一个旁路。日志格式、级别、MDC 保持不变。回调异常不得向外抛 | 不改 event 名、不改 `close` 状态机、不改预算计数 |
| 日志字段补 `tenantId` | 当前 base 没有租户，收进来也无法隔离 | `base()` 多一个字段。日志体积略增 | 不记录 peopleId、账号、原文 |
| Listener 在 `onRequest` 把 traceId 写入 request attributes，供异步响应使用 | 仅当复核发现回调不同线程 | 多一个 attribute。不改变模型请求体 | 不把 traceId 放进 Prompt |
| Facade / Gateway / Guard / Runner 在决策后追加 §9.2 事件 | 业务事件今天不在 Harness 日志里 | 这些类不是 Runtime 冻结清单的全部，但仍是已上线链路。追加日志仍需单独授权 | 不改 Guard 条件、不改回落文案、不恢复 P13 |

明确禁止作为「顺手重构」的项：

- 修改 `AgentToolInvoker` 的拒绝、去重、预算、异常分类。
- 修改 `AgentExecutionContext.close` 的 FAILED/COMPLETED 判定。
- 把观测写入放进业务事务（`StaffAgentGateway` 的 `@Transactional` 若包住观测写库，观测库故障会回滚会话）。观测写入必须在事务之外。
- 为了父子 Span 去改 `ToolCallSpan` 记录结构。

---

## 11. 权限矩阵

现有角色是事实来源。表中「平台研发」没有对应的 `ops_account.role_code`，在角色落地前不开放。

| 角色 | 数据范围 | 能力 | 现状 |
| --- | --- | --- | --- |
| 平台超级管理员 `SUPER_ADMIN` | 全平台 | 查询全部观测页；修改观测配置；查看已授权的堆栈摘要 | 角色已存在 |
| 平台运维 `OPERATOR` | 全平台 | 查询；不可改配置；默认可看错误码与摘要，不可看堆栈 | 角色已存在，当前偏只读。是否开放观测读，见评审清单 |
| 平台研发 | 未定义 | 不开放 | **没有这个角色**。不要用超级管理员账号共用 |
| 平台审计 `AUDITOR` | 未定义 | 不开放，直到审计查询模型单独设计 | 角色已存在但几乎没有读接口 |
| 租户管理员 `TENANT_ADMIN` | JWT 中的当前租户 | 仅 AI 使用分析 | 角色已存在 |
| 普通租户用户、健管师、医生、C 端账号 | 无 | 无 | 工作台不增加入口 |

接口规则：

- Ops API 前缀沿用 `/api/ops/v1`，`aud=ops`。
- 租户 API 沿用 `/api/b/v1`，租户 ID 只取 JWT，忽略 query 里的 tenantId。
- Ops 按租户筛选是允许的，因为范围是全平台；仍要写审计当查看了具体 people 关联详情时。
- 所有列表 SQL 必须带范围条件。禁止先查出全表再在内存里过滤。

---

## 12. 安全与脱敏方案

1. **tenantId 强制隔离。** 租户接口没有 tenant 条件就拒绝，不返回空列表冒充「没有数据」。Ops 可以跨租户，但每一行仍带 tenantId，导出（未来）要二次鉴权。
2. **orgId。** 只作为 Staff Trace 的筛选维度。不拿 orgId 去关联患者档案详情。
3. **患者身份。** 列表不显示姓名、手机、证件。peopleId 默认不出现在表格。详情里「关联患者」显示成「已关联患者」加内部短码，完整 peopleId 需额外权限并写审计。
4. **accountId / staffId。** 与 peopleId 相同，按需、审计后可见。
5. **Prompt 与模型输入输出默认不保存全文。** `log-payload` 是联调开关，观测采集不读取该日志。生产应保持 false。观测级别不提供 FULL_TEXT。
6. **Tool 参数。** 当前 Invoker 拒绝非空参数。即便以后工具带参数，观测也只存参数键名和脱敏摘要，不存值。健康数值视为值。
7. **健康数据不进观测库。** Contribution 只记 slice code 与条数。`context_json` 留在审计表，观测不复制。
8. **敏感详情权限。** 堆栈摘要、peopleId、accountId 分属独立权限点，不跟「能看 Trace」绑在一起。
9. **查看审计。** 打开含 peopleId 或堆栈的抽屉时写 `audit_log`：操作者、traceId、字段级（不是把字段值再写一遍）。
10. **保留与删除。** 见 §13。配置里不能把保留期改成无限。上限建议 180 天原始、730 天汇总，最终数字待确认。
11. **导出。** v0.1 不做。以后单独权限，导出文件走现有对象存储的短期签名，并审计。
12. **禁止后门。** 观测 API 不返回工具正文，因此不能用来绕过档案权限读血压、用药或病历。若某次评审要求「在 Trace 里直接看工具返回」，那是产品范围变更，默认拒绝。
13. **密钥。** 模型页与配置页不回显 `DEEPSEEK_API_KEY`、`VISION_API_KEY`、JWT secret。配置diff 里如果误写入密钥形状的字符串，审计只记「已拒绝的字段」，不记原值。
14. **思维链。** 采集器丢弃 reasoning 类字段。测试用例在实施阶段应断言入库 JSON 不含该键。本次不写该测试。

脱敏执行点放在入队之前。队列里已经是白名单对象。不要入库后再脱敏，避免原始值在库里停留。

---

## 13. 数据保留策略

| 数据 | 默认保留 | 删除方式 | 说明 |
| --- | --- | --- | --- |
| 原始 Trace / Span / Call / Event / Error | 30 天 | 按月分区删除 | 安全事件不因此延长。需要更长排障就调高配置，不单独「永久保留失败」以免堆栈长期留存 |
| 小时汇总 | 180 天 | 分区或按月删除 | 不含 peopleId、不含摘要文本 |
| diag 应用日志 | 沿用现有日志系统 | 不由观测平台接管 | 观测平台不把日志文件当仓库 |
| 会话审计、交互日志 | 维持各自现有策略 | 不在本设计中改 | 避免观测项目顺手改审计保留 |
| 配置变更审计 | 与 `audit_log` 一致 | 不单独缩短 | |

关闭采集不删除已写入的数据。删除只走保留任务。租户停用后，其观测分区仍按时间到期删除，不提供「租户管理员立刻清空全平台副本」的按钮；若合规要求立即删除，走运维工单，不做成自助接口，以免误删排障数据。这一点需要评审确认。

---

## 14. 分阶段实施计划

以下阶段是建议顺序。**没有任何阶段被授权编码。** 每阶段开工前需要单独签收。预估改动范围用来评审风险，不是任务单。

### Phase 1 — 统一观测采集基础

| 项 | 内容 |
| --- | --- |
| 交付目标 | traceId 可检索；Span、Tool、Model、Guard、降级事件写入 `obs_*`；采集默认关闭；失败不影响回答 |
| 涉及模块 | 新观测包；`AgentExecutionLog` 旁路（若授权）；Facade、Gateway、ReplyGuard、InputGuard、PatientReActRunner、PatientAssistantTools 的追加事件（若授权） |
| 预计改动范围 | 新增类与表。对冻结 Harness 只有 §10.6 列出的旁路。不改 Tool 返回值与 Guard 条件 |
| 前置条件 | 评审通过 §10.6；确认不恢复 P13；确认 Patient 无 orgId 可以接受 |
| 验收标准 | 打开采集后，一次 Patient 请求和一次 Staff 请求能用 traceId 串起请求、模型、工具、终态。关闭采集后行为与现在一致。Guard 拦截记为 BLOCKED 而不是 FAILED。回落记为 DEGRADED。库中无 Prompt 全文、无密钥、无健康数值。采集器抛错时用户请求仍成功 |
| 风险 | 旁路若写在事务内会放大故障；队列丢样本；流式线程导致模型事件缺失 |
| 数据库变更 | **是**，新增 `obs_*`。不改已有表 |

### Phase 2 — Ops 链路观测

| 项 | 内容 |
| --- | --- |
| 交付目标 | 运行总览、Trace 列表、Trace 详情、Agent / Tool / Model 分析。指标全部来自 `obs_*` 与小时汇总 |
| 涉及模块 | `OpsLayout` 菜单、新 Vue 页面、Ops 查询 API、查询权限 |
| 预计改动范围 | 管理端与只读 API。不改 Agent 运行时 |
| 前置条件 | Phase 1 已有数据；角色决策完成 |
| 验收标准 | 超级管理员能从失败数跳到 Trace 再跳到失败节点。空采集时页面显示待建设/无数据，不出现假曲线。租户管理员打不开这些路由 |
| 风险 | 详情查询没有按 traceId 限制列，误把 attributes JSON 放开 |
| 数据库变更 | 可能补查询索引。不改业务表 |

### Phase 3 — 异常治理

| 项 | 内容 |
| --- | --- |
| 交付目标 | 错误分类已在 Phase 1 落地的前提下，补告警规则、异常聚合、慢 Trace、Token 成本 |
| 涉及模块 | 观测配置页、告警发送（若做，优先复用现有任务框架 `PlatformJobs`，不新引入告警中台）、小时汇总的直方图 |
| 预计改动范围 | 配置写接口、审计、可选通知 |
| 前置条件 | Phase 2 查询可用；告警接收人与渠道另定 |
| 验收标准 | 告警只基于观测库。规则变更有审计。Token 页没有密钥。慢 Trace 定义为 duration 超过配置阈值，阈值有默认值 |
| 风险 | 告警风暴；把 ABORTED（用户关掉页面）当成故障打电话 |
| 数据库变更 | 可能新增规则表。不改业务表 |

### Phase 4 — 租户 AI 使用分析

| 项 | 内容 |
| --- | --- |
| 交付目标 | 租户菜单「AI 服务 → AI 使用分析」，只读本租户汇总 |
| 涉及模块 | `TenantLayout`、一个只读页、B 端查询 API |
| 预计改动范围 | 前端一个页面 + 聚合查询。不复制采集 |
| 前置条件 | 小时汇总含 tenantId；权限评审确认租户可见的字段清单 |
| 验收标准 | 换一个租户的 token 看不到上一租户的数字。响应中无 trace 树、无 Prompt、无 peopleId、无模型密钥。请求量与成功率来自 `obs_trace_hourly`，不是配额表 |
| 风险 | 误把 Ops 查询接口复用到 B 端，只靠前端藏按钮 |
| 数据库变更 | 否，除非汇总维度不够再加列。优先不加 |

---

## 15. 验收标准

设计稿本身的验收（本次）：

- 文档状态为 DESIGN_DRAFT。
- 盘点表中的「已实现」都能在 §3 的代码路径上找到。
- 待建设指标没有假数据。
- P13 与 GROUNDING_FALLBACK 被标成当前不产生。
- 没有修改生产代码、数据库、Prompt、Guard、Tool。
- Harness 改动建议与实施项分开。

将来实施阶段的验收（现在不执行）：

- 用 traceId 能还原一次 Patient 与一次 Care Copilot 的模型与工具顺序。
- 四类事件不会被收成同一个失败数。
- 关闭采集开关后，新增路径不写库。
- 租户接口跨租户访问被拒绝。
- 抽查观测行：无密钥、无思维链、无指标数值、无用户原文。
- 观测写入失败的故障注入下，助手仍返回。

---

## 16. 未决问题

1. 平台研发是否新设 Ops 角色，还是只给 `SUPER_ADMIN`？
2. `OPERATOR` 是否默认可读全部 Trace？`AUDITOR` 是否参与？
3. 成功请求采样 10%、错误 100%、原始保留 30 天、汇总 180 天，是否接受？
4. 能力清单被禁词误伤后改回正面回答，Trace 标 SUCCESS 还是 DEGRADED？
5. `open()` 之前的拒绝（未同意、越权、空消息）是否永远留在 Trace 之外？
6. 是否允许在 `AgentExecutionLog` 上加旁路回调？若否，本平台没有可靠采集点。
7. 流式模型回调是否与请求同线程？实施前要复核，结论会影响 Model Span 完整度。
8. 相邻链路（方案生成 `CarePlanAgentService`、OCR、旧 `HealthAgentService`）何时纳入？v0.1 建议不纳入。
9. 租户停用后观测数据是否允许保留到期，还是必须立即删除？
10. 小时汇总的 P95 用固定直方图桶是否可接受？这决定总览 P95 的精度。
11. Patient Trace 长期没有 orgId，租户分析是否只按租户、不按机构？
12. `c_ai_turn_audit` 已含草稿与回复。观测平台不读取它。是否还要另做「审计官查看原文」？那是审计产品，不是本平台，建议单独立项。

---

## 17. 风险清单

| 风险 | 影响 | 设计上的处理 |
| --- | --- | --- |
| 把审计表当 Trace 库 | 原文进入运维查询，变成权限后门 | 明确不 join、不复制 |
| 为了观测改冻结 Runtime | 破坏已签收执行语义 | §10.6 与实施拆开；默认零接触 |
| 恢复 P13 以便「有降级事件可看」 | 推翻 2026-12-03 的生产简化 | 事件码退役，降级只记当前回落 |
| 采集写在业务事务里 | 观测库故障导致会话回滚 | 事务外异步写 |
| 日志文本采集 | 格式一变全断；且当前行无 tenantId | 不作为查询面；若做旁路，走结构化 Map 而不是解析拼好的字符串 |
| 过早上 OTel / ES / Influx | 两套 traceId，运维成本落到还没有查询需求的阶段 | v0.1 用 MySQL |
| 成功样本打满队列 | 故障样本被丢 | 失败与拦截保留名额 |
| `log-payload=true` 打进生产 | Prompt 与健康内容进普通日志 | 观测不依赖该开关；配置默认保持 false |
| 思维链被供应商加进响应 | 被 Listener 的 payload 日志或 attributes 收下 | 观测白名单丢弃；payload 日志本身不入库 |
| 租户页复用 Ops API | 只靠前端隐藏 Trace | 独立 B 端聚合接口，JWT 租户 |
| 配额被当成请求量 | 成功率失真 | 指标来源表禁止使用 `tenant_quota_usage` |
| Patient 与 Staff 的「意图」混用 | 排障判断错误 | `intentKind` 与 `weakIntent` / Staff intent 分字段 |
| 把 CLIENT_GONE 告警成故障 | 用户关页面触发告警 | 状态 ABORTED，告警默认不含它 |
| 详情 attributes 变成大 JSON 垃圾桶 | 健康数据渗入 | 键白名单，其余丢弃 |

---

## 18. 文档状态

**DESIGN_DRAFT**

本文件不是实施授权，也不是对 Phase 1 Runtime 或 Phase 2 签收契约的修订。评审签收前不得标记 SIGNED，不得按本文改代码或数据库。
