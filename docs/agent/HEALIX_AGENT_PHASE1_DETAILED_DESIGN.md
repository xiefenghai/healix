# Healix Agent Phase 1 详细设计 v1.2

> 依据：`HealixAgent架构重构技术设计文档.md`（v1.0）、`HEALIX_AGENT_PHASE0_AUDIT.md`  
> 版本：v1.2（2026-12-02 最终评审小修订：统一 `clientGone`、日志安全、P3=方案 R；修订记录见 `HEALIX_AGENT_PHASE1_REVISION_R4.md`；上一轮见 `HEALIX_AGENT_PHASE1_REVISION_R3.md` / `HEALIX_AGENT_PHASE1_REVIEW.md`）  
> 状态：设计稿，待评审。**本文不改代码；评审通过前不进入编码。**

## 0. 状态标记、已定决策与结论

### 0.1 标记

| 标记 | 含义 |
| --- | --- |
| **VERIFIED** | 已验证并附依据。VERIFIED（PoC）表示运行验证；VERIFIED（阅读）表示阅读 LangChain4j 0.35.0 或项目源码 |
| **DESIGNED** | 设计已明确，未实施 |
| **TODO** | 需要后续实施或核查 |
| **PENDING** | 需要人工确认 |
| **RISK** | 已知风险 |

未解决项都标注「阻塞编码：是 / 否」，汇总在第 14 节。

**PoC**：在仓库外 `/tmp/healix-poc` 建立临时工程，依赖为 `spring-boot-starter-parent 3.3.5` + `langchain4j-bom 0.35.0`（与 `backend/pom.xml` 相同），JDK 21，离线使用本地 Maven 仓库。本轮新增 R18 三项，共 **31 项全部通过**（附录 B）。PoC 不进仓库；A0 步骤会把它改写为仓库内的契约测试。

### 0.2 已定决策（2026-12-02 评审）

| # | 决策 | 落实位置 |
| --- | --- | --- |
| P1 | 1-A 与 1-B **不并行**：先 1-A，1-A 回归通过后再单独批准 1-B | 1.3、13 |
| P2 | 预算初值先采用，统计口径见 6.2 | 6.2 |
| P4 | 截止时间之后**不再发起**新的 Planner 请求，包括最终回答 | 6.4 |
| P5 | 静态元数据用方法注解 `@AgentToolMeta`；动态权限由 `AgentToolPolicy` 决定 | 4.3、4.6 |
| P9 | `extractChatRecords`、`answerGeneralChat` 不启用 `SAME_TURN` | 8 |
| P10 | OCR 不采用单纯的图片哈希幂等 | 8.4 |
| P13 | 正常完成但没有相关事实时：`COMPLETED` + 安全文案 | 10.4 |
| P15 | B 端工具可见性可以按角色收敛，但不能代替业务服务的二次鉴权 | 4.6 |
| P3 | 采用方案 R：B 端 SSE 保持 120s，执行截止时间保持 100s；长耗时 `DRAFT_WRITE` 工具启动前提示；SSE 异常结束时前端提示并提供刷新入口；结果可从会话找回；A1 日志统计 p50 / p95 后再评估异步任务 | 6.6、12 |

### 0.3 核心结论

1. 单例 AiServices + `ToolProvider` 在并发下不会串用工具集或上下文。**VERIFIED（PoC R5～R7b）**
2. 上下文主通道是显式的 `executionId`（经 `@MemoryId` 传递，不配 ChatMemory）；ThreadLocal 只给拿不到参数的组件用；两者互相校验。**VERIFIED（PoC R7b）** / DESIGNED
3. 隐藏工具、未知工具在 **Planner 包装**里按 `allowedTools` 白名单显式拒绝，不再依赖 LangChain4j 查表时的 NPE。**VERIFIED（PoC R18）**
4. Planner 请求（含最终回答）由 Planner 包装在发出前计数并强制；工具内部 LLM 和识图由 `LlmClient` 计数，只做软限制；监听器只观测。**VERIFIED（PoC R11b、R13、R17）** / DESIGNED
5. 强制只发生在三个边界：**发出 Planner 请求、接受模型返回的工具调用、启动工具执行**。进行中的模型 HTTP 请求和工具方法都不中断，Phase 1 也**没有**能打断工具的单工具硬超时。DESIGNED
6. 全部 19 个工具都是**无参**方法、返回 `String`；执行器只支持无参，启动时校验签名。**VERIFIED（阅读）**

---

## 1. 范围

### 1.1 Phase 1-A：Harness 基础能力

| 步骤 | 内容 | 状态 |
| --- | --- | --- |
| A0 | 把 PoC 改写为仓库内的 LangChain4j 0.35.0 契约测试（K1～K20） | DESIGNED |
| A1 | `AgentExecutionContext`、traceId、MDC、执行登记表、执行日志 | DESIGNED |
| A2 | `@AgentToolMeta`、`AgentToolRegistry`、`AgentToolPolicy`、启动校验（此时还不接入运行时） | DESIGNED |
| A3 | `AgentToolInvoker` 接管 Runner 的直接调用（预算只观测） | DESIGNED |
| A4 | `ToolProvider` + `@MemoryId` + `PlannerChatModelGuard`（白名单 + Planner 预算）接入 AiServices | DESIGNED |
| A5 | 预算与去重强制生效 | DESIGNED |
| A6 | 异常分类与安全文案；B 端输出状态约束 | DESIGNED |
| A7 | SSE 断开信号（6.5）；方案 R 的启动前提示与前端收尾（6.6） | DESIGNED |
| A8 | 回归 | DESIGNED |

### 1.2 Phase 1-B：C 端事实与回答体验（1-A 完成后单独批准）

| 步骤 | 内容 | 状态 |
| --- | --- | --- |
| B1 | `addPlan` 正确读取目标项；生成目标数值事实与派生事实（稳定 ID） | DESIGNED |
| B2 | `GoalProgressCalculator` + 与前端逐例对照的单测 | DESIGNED |
| B3 | `GROUNDING_FAIL` 确定性降级状态机 | DESIGNED |
| B4 | 前端历史消息文案兼容 | DESIGNED |

### 1.3 顺序

按 P1，先做 A0～A8，A8 回归通过后再提交 1-B 审批。1-B 依赖 1-A 的执行器（C 端直接调用）和异常规则（C 端 `BusinessException` 分支）。

### 1.4 都不做

- 不升级 LangChain4j，不重写 ReAct，不把专项 LLM 改成 ReAct，不改旧 `HealthAgentService`。
- 不改业务工具的业务行为（只加注解，并调整错误文案的生成方式）。
- 不改数据库结构，不新增依赖。
- 不新建 FactSet 类型，不删除 `AssistantFactSheet`。
- 不中断进行中的 HTTP 请求或工具，不自动重试工具，不做跨执行去重。
- 不实现完整的 `StaffReplyGuard`（只做 7.5 的状态约束）。

---

## 2. 最终架构

### 2.1 架构图（DESIGNED）

```mermaid
flowchart TB
    subgraph Web["health-app（现有）"]
        BC["BAgentController<br/>SSE 120s"]
        CC["CAssistantController<br/>SSE 180s"]
        SSE["AgentSseSupport<br/>sseSink + closed 信号"]
    end
    subgraph Entry["入口（现有类）"]
        GW["StaffAgentGateway"]
        PF["PatientAssistantFacade"]
    end
    subgraph Harness["新增 com.healix.agent.harness"]
        EC["AgentExecutionContext<br/>身份 角色 allowedTools 预算 计数 来源栈<br/>executionId 登记 + current()"]
        POL["AgentToolPolicy<br/>动态可见性"]
        REG["AgentToolRegistry<br/>@AgentToolMeta 扫描 + 启动校验"]
        INV["AgentToolInvoker"]
        PG["PlannerChatModelGuard<br/>白名单 + Planner 预算"]
        LIS["AgentModelTraceListener<br/>只观测"]
        ERR["AgentErrors"]
    end
    subgraph Runner["现有 Runner"]
        SR["StaffReActRunner<br/>+ StaffReplyStatusRule"]
        PR["PatientReActRunner"]
    end
    AIS["AiServices（单例，非流式）<br/>toolProvider + @MemoryId"]
    CM["healixChatModel"]
    SM["healixStreamingChatModel"]
    LLM["LlmClient<br/>来源标注 + 计数（软限制）"]
    DS["DeepSeekChatCompletionsClient<br/>识图直连"]
    ST["StaffAgentTools 13+2"]
    PT["PatientAssistantTools 4"]

    BC --> SSE
    CC --> SSE
    BC --> GW
    CC --> PF
    GW --> EC
    PF --> EC
    EC --> POL
    GW --> SR
    PF --> PR
    SR -- "handle(executionId, envelope)" --> AIS
    PR -- "handle(executionId, envelope)" --> AIS
    SR -- 直接调用 --> INV
    PR -- 直接调用 --> INV
    AIS -- "provideTools(chatMemoryId)" --> REG
    REG -- 闭包执行器 --> INV
    AIS -- 生成请求 --> PG
    PG --> CM
    INV --> ST
    INV --> PT
    INV --> ERR
    ST -. 专项 LLM .-> LLM
    LLM --> CM
    LLM --> SM
    LLM --> DS
    CM -.-> LIS
    SM -.-> LIS
```

### 2.2 关键类职责与调用关系（DESIGNED）

| 类 | 职责 | 调用方 | 被调用方 |
| --- | --- | --- | --- |
| `AgentExecutionContext` | 一次执行的身份、角色、`inCare`、`allowedTools` 快照、预算、计数、来源栈、`clientSignal`、去重缓存；按 `executionId` 登记与注销；`current()` 线程绑定 | 入口、Runner、注册表、执行器、Planner 包装、`LlmClient`、监听器 | `AgentToolPolicy`（创建时计算快照） |
| `AgentExecutionBudget` | 预算配置 record | 上下文 | — |
| `@AgentToolMeta` | 方法级**静态**元数据：`toolCode`、`agentType`、`modelVisible`、`category`、`effect`、`dedupe`、`requiresPatient`、`requiresImage`、`careModeOnly`、`missingPatientMessage`、`missingImageMessage` | 工具类 | — |
| `AgentToolDefinition` | 元数据 + `ToolSpecification` + Bean + `Method` | 注册表 | — |
| `AgentToolRegistry` | 扫描、启动校验（V1～V16）；按 toolCode 查定义；构建两个 `ToolProvider` | 配置类、AiServices | 执行器 |
| `AgentToolPolicy` | **动态**可见性：Agent 归属、`modelVisible`、是否有患者、是否有图、`inCare`、B 端角色。计算 `allowedTools`（模型可见）和 `allowedDirect`（直接调用） | 上下文创建时 | 注册表 |
| `AgentToolInvoker` | 工具执行唯一入口：白名单复核、前置条件、预算、去重、签名与参数、反射调用、异常分类、日志 | 执行器闭包、Runner | 工具方法、`AgentErrors` |
| `PlannerChatModelGuard` | 包装 `healixChatModel`，只给两个 AiServices 使用。**请求前**：上下文、截止时间、`clientGone`、Planner 请求数；**响应后**：模型要求的工具是否在注册表中、是否在 `allowedTools` 中 | AiServices | `healixChatModel` |
| `AgentModelTraceListener` | 模型请求与响应日志，按来源计数，与上下文计数比对；**不拦截** | 两个模型 Bean | — |
| `AgentErrors` | 解包、分类、安全文案 | 执行器、工具类、Runner、入口 | — |
| `AgentExecutionAbortedException` | 带原因码的中断异常（见 7.3） | 执行器、Planner 包装、`ToolProvider` | — |
| `StaffReplyStatusRule` | B 端模型自由文本的业务状态约束（静态方法） | `StaffReActRunner` | — |

1-A 新增 12 个类型，1-B 新增 1 个（`GoalProgressCalculator`）。不新增 `AgentContextBuilder` 接口及实现、`ToolCallValidator`、`ToolResultValidator`、独立的 Deduplicator、FactSet 类型、Trace 表。

### 2.3 B 端执行时序（DESIGNED）

```mermaid
sequenceDiagram
    autonumber
    participant FE as 驾驶舱前端
    participant BC as BAgentController
    participant SS as AgentSseSupport
    participant GW as StaffAgentGateway
    participant EC as AgentExecutionContext
    participant SR as StaffReActRunner
    participant AI as AiServices
    participant PG as PlannerChatModelGuard
    participant REG as ToolProvider
    participant INV as AgentToolInvoker
    participant T as StaffAgentTools

    FE->>BC: POST /chat/stream
    BC->>SS: sseChannel(emitter) → sink + closed 信号
    BC->>GW: runAsync(wrapAsync(streamChat(cmd, sink, closed)))
    GW->>GW: traceId → MDC；assertStaffCanAccessPeople；AiUsageGuard
    GW->>EC: open(executionId, 身份, 角色, 预算, closed) → 计算 allowedTools，登记并绑定
    GW->>SR: run(ctx)
    alt 芯片 / 带图 / 无 Planner
        SR->>INV: invokeDirect(ctx, toolCode)
        INV->>T: method.invoke(bean)
    else Planner
        SR->>AI: handle(executionId, envelope)
        AI->>REG: provideTools(chatMemoryId)
        REG-->>AI: allowedTools 规格 + 闭包执行器（取不到上下文则 CONTEXT_MISSING）
        loop 至多 N 轮 + 1 次最终回答
            AI->>PG: generate(messages, specs)
            PG->>PG: 请求前：上下文 / 截止时间 / clientGone / 请求数
            PG->>PG: 响应后：工具名在注册表中？在 allowedTools 中？
            opt 有工具调用
                AI->>INV: execute(req, memoryId)
                INV->>INV: memoryId 与 current() 校验；白名单复核；轮数、次数、截止时间、clientGone；前置条件；去重
                INV->>T: method.invoke(bean)
            end
        end
        SR->>SR: 有结构化结果则用它；否则对模型文本执行 StaffReplyStatusRule
    end
    SR-->>GW: AgentResponse
    GW->>GW: 保存会话（现有逻辑）
    GW->>EC: close → EXECUTION_COMPLETED
    GW-->>FE: result → done（已断开则静默丢弃）
```

### 2.4 C 端执行时序（DESIGNED）

```mermaid
sequenceDiagram
    autonumber
    participant FE as C 端助手页
    participant CC as CAssistantController
    participant PF as PatientAssistantFacade
    participant EC as AgentExecutionContext
    participant PR as PatientReActRunner
    participant AI as AiServices
    participant INV as AgentToolInvoker
    participant G as AssistantReplyGuard

    FE->>CC: POST（SSE）
    CC->>PF: send(cmd, sse, closed)
    PF->>PF: traceId；assertOwned；isInCare（服务端）；输入检查；每日上限；配额
    PF->>EC: open(executionId, accountId, peopleId, inCare, closed)
    PF->>PR: run(ctx)
    PR->>INV: prefetch → invokeDirect
    alt allowedTools 为空
        PR->>PR: 不调 Planner，走确定性回落
    else
        PR->>AI: handle(executionId, envelope)
        AI->>INV: 模型选的工具（SAME_TURN 命中预取结果）
    end
    PR-->>PF: draft + 事实表
    PF->>G: validate
    Note over PF,G: 1-B：GROUNDING_FAIL 降级（第 10 节）
    PF-->>FE: progress* → replace → done
    PF->>EC: close
```

---

## 3. 执行上下文与并发隔离

### 3.1 LangChain4j 0.35.0 的实际行为

| # | 结论 | 依据 |
| --- | --- | --- |
| F1 | 每次调用 Agent 方法都执行一次 `provideTools`，没有缓存 | VERIFIED：`DefaultAiServices` 176～187；PoC R5a |
| F2 | `provideTools` 在调用线程执行，早于第一次模型请求 | VERIFIED（PoC R5b、R5c） |
| F3 | 工具规格与执行器表是 `invoke` 内的局部变量 | VERIFIED（阅读）177～178 |
| F4 | 每次调用的执行器实例不同；结束后上下文可被回收 | VERIFIED（PoC R6） |
| F5 | 工具在调用线程同步、依次执行 | VERIFIED：258～275；PoC R10 |
| F6 | 单例 AiServices 并发时，工具集与上下文不串用 | VERIFIED（PoC R7）：32 线程 400 次，四种身份交替（B tenantA / staffA / peopleA；B 机构会话 tenantB / staffB；C accountA / peopleCA；C accountB / peopleCB），工具集错误、串号、ThreadLocal 残留均为 0 |
| F7 | 未配置 ChatMemory 时 `@MemoryId` 可用，并原样传入 `ToolProviderRequest.chatMemoryId()` 与 `ToolExecutor.execute(req, memoryId)` | VERIFIED：125 行；PoC R7b |
| F8 | `ToolProvider` 抛异常时原样穿出，模型未被调用 | VERIFIED（PoC R9b） |
| F9 | ThreadLocal 不跨 `CompletableFuture` | VERIFIED（PoC R16） |
| F10 | 流式回调在 OkHttp 线程，读不到 ThreadLocal | VERIFIED（PoC R11c） |
| F11 | 模型（或包装）抛出的异常原样穿出 `handle()`，LangChain4j 不再查执行器表 | VERIFIED（PoC R17a、R18） |
| F12 | 两个 Agent 接口都返回 `Result<String>`，构建时只设置 `chatLanguageModel`，**不使用流式模型** | VERIFIED（阅读）：`StaffCockpitAgent` / `PatientAssistantAgent` 26 行，`StaffCockpitAgentConfig` |

### 3.2 传递方案（DESIGNED）

| 通道 | 使用者 | 方式 |
| --- | --- | --- |
| 主通道：显式 `executionId` | `ToolProvider`、执行器、Runner | 接口改为 `Result<String> handle(@MemoryId String executionId, @UserMessage String envelope)`；`ToolProvider` 用 `chatMemoryId()` 查登记表；执行器闭包直接持有上下文 |
| 辅助通道：`current()` | Planner 包装（`generate` 拿不到 memoryId）、`LlmClient`、监听器 `onRequest`、工具方法（经 TurnContext） | 入口在异步任务**内部**绑定，`finally` 解绑 |

- **双重校验**：执行器检查「`memoryId` = `ctx.executionId()`」且「`current()` == `ctx`」，不符即 `CONTEXT_MISMATCH`。
- **登记表**：`ConcurrentHashMap`，`open` 时登记，`finally close` 时注销。`executionId` 为随机 UUID。执行结束日志带 `registrySize`。
- **线程规则**：上下文只在异步任务内部创建（F9）；流式回调中不读 `current()` 或 TurnContext（F10）；工具内部不另开线程调用工具。
- **角色来源**：`RequestContextHolder.get().getRoles()`。`JwtAuthenticationFilter.wrapAsync` 会把 `RequestContext` 带入异步线程（VERIFIED（阅读）193～208 行）。角色在上下文创建时取一次快照。

### 3.3 上下文缺失：失败关闭（DESIGNED）

| 情况 | 判定 | 处理 |
| --- | --- | --- |
| 上下文丢失 | `ToolProvider` 查不到；Planner 包装没有 `current()`；执行器校验不符 | 抛 `CONTEXT_MISSING` / `CONTEXT_MISMATCH`，记 ERROR。模型不会被调用（F8，PoC R17c） |
| 业务上没有可用工具 | 上下文正常，`allowedTools` 为空 | 记 `TOOLS_PROVIDED count=0` |

| 端 | 上下文丢失 | `allowedTools` 为空 |
| --- | --- | --- |
| B | 不回落 `answerGeneralChat`，返回「会话状态异常，请重新发送。」 | 允许 Planner 直接回答，记 WARN（按角色收敛后可能出现） |
| C | FAILED，`errorCode=CONTEXT_ERROR`，沿用现有「助手暂时无法回答，请稍后重试」 | 不调 Planner，走确定性回落 |

---

## 4. 工具清单、签名与可见性

### 4.1 清单与签名（VERIFIED（阅读））

全仓 `src/main` 中有 17 个 `@Tool`：`StaffAgentTools` 13 个，`PatientAssistantTools` 4 个。另有 2 个芯片方法（`carePlanFromChip`、`reportSummaryFromChip`）。共 **19 个条目**。

**签名扫描**：19 个方法全部是 `public String xxx()`，**无参 19 个，有参 0 个**。

- `StaffAgentTools`：56、61、70、79、90、95、100、105、121、126、131、136、149、160、179 行。
- `PatientAssistantTools`：28、51、59、71 行。

### 4.2 调用路径（VERIFIED（阅读））

| # | toolCode | 归属 | 全部调用路径 |
| --- | --- | --- | --- |
| 1 | `createArchiveDraft` | B | Planner；`runForced(CREATE_ARCHIVE)` |
| 2 | `extractChatRecords` | B | Planner；`runForced(CHAT_EXTRACT)` |
| 3 | `generateCarePlan` | B | Planner |
| 4 | `reviseCarePlan` | B | Planner；`carePlanFromChip` 在类内调用 |
| 5 | `carePlanFromChip` | B 芯片 | `runForced(CARE_PLAN)` |
| 6 | `generateReportSummary` | B | Planner |
| 7 | `reviseReportSummary` | B | Planner |
| 8 | `reportSummaryFromChip` | B 芯片 | `runForced(REPORT_SUMMARY)` |
| 9～11 | `ocrLab` / `ocrExam` / `ocrMed` | B | Planner；`runForced(OCR_*)` |
| 12 | `ocrAutoClassify` | B | Planner；`run()` 中带图软入口 |
| 13 | `answerGeneralChat` | B | Planner；`forced=GENERAL_CHAT`；无 Planner；`runPlanner` 异常回落 |
| 14 | `patientContext` | B | Planner |
| 15 | `orgBrief` | B | Planner |
| 16 | `listCapabilities` | C | Planner；预取（CAPABILITY / CHITCHAT）；`runFallback` 无事实时 |
| 17 | `getVitalTrends` | C | Planner；预取（STATUS / EXERCISE / DIET / SLEEP / MEDICATION） |
| 18 | `getPlanAndGoals` | C | Planner；预取（GOAL / PLAN） |
| 19 | `getServiceMode` | C | Planner；预取（SERVICE） |

只有两个 Runner 调用这两个工具类（全仓搜索确认）。所有路径都改为经过 `AgentToolInvoker`。

### 4.3 effect 定义

| effect | 定义 |
| --- | --- |
| `READ_ONLY` | 只读；不写库、不扣配额、不产生待确认状态（网关每轮统一保存的会话消息不算） |
| `TEMPORARY_WRITE` | 写入人工确认前的中间状态：附件对象、`stored_object`、配额扣减、待确认的抽取卡 |
| `DRAFT_WRITE` | 新建或覆盖草稿，发布需人工确认 |
| `BUSINESS_WRITE` | 直接产生正式业务写入。Phase 1 禁止（V9） |

### 4.4 工具元数据完整清单（effect 已 VERIFIED（阅读），其余 DESIGNED）

| # | toolCode | 模型可见 | category | effect | 副作用依据 | dedupe | 需患者 | 需图片 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | `createArchiveDraft` | 是 | READ | READ_ONLY | 解析无模型；`findPossibleDuplicates`、`getOrgPatient` 只调 mapper 的 find / list；`doCreate`、`confirmReadyCreate` 为 private 且无调用 | SAME_TURN | 否 | 否 |
| 2 | `extractChatRecords` | 是 | LLM_TEXT | TEMPORARY_WRITE | 工具内只读；抽取卡由网关 `appendChatExtract` 保存为待确认 | NONE | 是 | 否 |
| 3 | `generateCarePlan` | 是 | LLM_TEXT | DRAFT_WRITE | `interactionLogMapper.insert`；`persistGenerated`（可能 `ensurePlan`，`replaceDraft=true` 覆盖草稿） | NONE | 是 | 否 |
| 4 | `reviseCarePlan` | 是 | LLM_TEXT | DRAFT_WRITE | 日志 insert + `updateDraft`（乐观锁）；无草稿时同 #3 | NONE | 是 | 否 |
| 5 | `carePlanFromChip` | **否** | LLM_TEXT | DRAFT_WRITE | 同 #4 | NONE | 是 | 否 |
| 6 | `generateReportSummary` | 是 | LLM_TEXT | DRAFT_WRITE | 可能 `healthReportService.generate` 新建报告草稿；`saveNarrativeDraft` | NONE | 是 | 否 |
| 7 | `reviseReportSummary` | 是 | LLM_TEXT | DRAFT_WRITE | 同 #6 | NONE | 是 | 否 |
| 8 | `reportSummaryFromChip` | **否** | LLM_TEXT | DRAFT_WRITE | 同 #6 | NONE | 是 | 否 |
| 9～11 | `ocrLab` / `ocrExam` / `ocrMed` | 是 | LLM_VISION | TEMPORARY_WRITE | `quotaService.consume(OCR_MONTHLY)`；`imageFileService.save`（对象存储 + `stored_object`）；健康数据人工确认后才写 | NONE | 是 | 是 |
| 12 | `ocrAutoClassify` | 是 | LLM_VISION | TEMPORARY_WRITE | `readImageText` 扣配额；单据分支保存图片；聊天截图分支生成待确认抽取卡 | NONE | 是 | 是 |
| 13 | `answerGeneralChat` | 是 | LLM_TEXT | READ_ONLY | `GeneralChatHandler` 无写入 | NONE | 否 | 否 |
| 14 | `patientContext` | 是 | READ | READ_ONLY | `cockpitService.focus` | SAME_TURN | 是 | 否 |
| 15 | `orgBrief` | 是 | READ | READ_ONLY | `cockpitService.summary` / `topUrgent` | SAME_TURN | 否 | 否 |
| 16 | `listCapabilities` | 是 | READ | READ_ONLY | 静态文本 | SAME_TURN | — | — |
| 17 | `getVitalTrends` | 是 | READ | READ_ONLY | `AssistantContextBuilder.build` | SAME_TURN | — | — |
| 18 | `getPlanAndGoals` | 是 | READ | READ_ONLY | 同上 | SAME_TURN | — | — |
| 19 | `getServiceMode` | 是 | READ | READ_ONLY | 同上 | SAME_TURN | — | — |

TODO（阻塞编码：否，但 A5 开启 `SAME_TURN` 前要核完）：

- `CockpitService.focus` / `summary` / `topUrgent`、`getPatientToday`、`summarizeOwned` 内部是否有写入。
- `healthReportService.generate` 最后一个参数的含义，以及是否扣配额。
- 识单图片在未确认时的清理。

前置条件缺失时的提示原文沿用现有代码，例如「ERROR: 未选患者，不能生成方案。」；完整对照见附录 C。

### 4.5 启动校验（DESIGNED）

| # | 规则 |
| --- | --- |
| V1 | 每个 `@Tool` 方法都有 `@AgentToolMeta` |
| V2 | `modelVisible=true` ⇔ 方法带 `@Tool` |
| V3 | `toolCode` 全局唯一且等于方法名 |
| V4 | `ToolSpecification.name()` 等于 `toolCode`（VERIFIED（PoC R3）） |
| V5 | `agentType` 与所在 Bean 一致 |
| V6 | `requiresPatient` ⇔ `missingPatientMessage` 非空 |
| V7 | `requiresImage` ⇔ `missingImageMessage` 非空；`requiresImage` 蕴含 `requiresPatient` |
| V8 | 枚举合法；`effect ≠ READ_ONLY` 或 `category ∈ {LLM_TEXT, LLM_VISION}` 时 `dedupe` 必须为 `NONE` |
| V9 | 不出现 `BUSINESS_WRITE`；不出现 `IDEMPOTENT`（Phase 1 不启用） |
| V10 | **签名**：参数个数为 0、返回类型为 `String`、`public`、非 `static`。不满足则启动失败，并输出方法全名 |
| V11 | `careModeOnly=true` 只用于 `PATIENT` |
| V12 | 「扫描到的方法集合」与「带 `@AgentToolMeta` 的方法集合」完全相等；日志输出条目数（当前 19） |
| V13 | 源码扫描测试：两个 Runner 不直接调用工具类方法 |
| V14 | 源码扫描测试：注入两个模型 Bean 与 `DeepSeekChatCompletionsClient` 的只有 `StaffCockpitAgentConfig` 和 `LlmClient`（现状如此，VERIFIED（阅读）） |
| V15 | Agent 接口的方法不得返回 `TokenStream`，构建器不得设置 `streamingChatLanguageModel`。否则流式请求会绕开 Planner 包装 |
| V16 | 两个 AiServices 的 `chatLanguageModel` 必须是 `PlannerChatModelGuard` 实例（配置单测） |

V1～V12 在注册表初始化时检查，失败则启动失败；V13～V16 为单测。

### 4.6 动态可见性：`AgentToolPolicy`（DESIGNED）

上下文创建时计算两个快照：

- `allowedTools`：模型可见，`ToolProvider` 只提供这些。
- `allowedDirect`：Runner 可直接调用，包括芯片方法。

| 规则 | 作用于 | 依据 |
| --- | --- | --- |
| 只取本 Agent 的定义 | 两者 | V5 |
| `modelVisible=false` 不进入 `allowedTools` | 模型 | — |
| `requiresPatient` 且 `peopleId` 为空 → 排除 | 两者 | `peopleId` 已经过 `assertStaffCanAccessPeople` |
| `requiresImage` 且无图 → 排除 | 模型；直接调用保留，由前置条件返回原文 | — |
| C 端 `careModeOnly` 且 `!inCare` → 排除 | 两者 | `inCare` 由服务端 `AssistantAccessGuard.isInCare` 判定（VERIFIED（阅读）） |
| B 端角色 → 按角色表排除 | 两者 | 角色取自 `RequestContext`（3.2） |

**B 端角色表**（PENDING；阻塞编码：否）。角色取值来自 `StaffRoleEnum`：`TENANT_ADMIN`、`CARE_MANAGER`、`NUTRITIONIST`、`DOCTOR`、`TENANT_OPERATOR`，以及已废弃的 `ORG_ADMIN`。业务方给出收敛表之前，Phase 1 的默认表对所有角色开放全部工具，**与现状一致**。角色表放在配置中，格式为「角色 → 允许的 toolCode 集合」，未列出的角色视同全部开放。

**可见性不替代鉴权**：业务服务中的校验一律保留，例如：

- `assertStaffCanAccessPeople`；
- `ArchiveAccessService`（未入组时抛 `BusinessException(403)`）；
- `HealthReportService.isTenantAdminContext`；
- `CarePlanService.currentRoles`；
- C 端 `assertOwned`。

这些都已 VERIFIED（阅读）。可见性只决定「模型看不看得到」，执行时仍以服务端鉴权为准；鉴权失败按 7.3 的权限类处理。

### 4.7 隐藏 / 未知工具的显式拒绝（DESIGNED；机制 VERIFIED（PoC R18））

**不依赖 NPE**。LangChain4j 在执行器表里查不到工具时会抛 NPE（PoC R9），但我们让它根本走不到这一步：`PlannerChatModelGuard` 拿到模型响应后、交回 LangChain4j 之前，逐个检查 `toolExecutionRequests`。

| 情况 | 判定位置 | 异常原因码 | 处理 |
| --- | --- | --- | --- |
| 工具不存在 | Planner 包装：名字不在注册表中 | `TOOL_NOT_FOUND` | 中止 `handle()`；记 WARN（含请求的名字）。B：有结构化结果则返回，否则返回「这一步没能完成，请换个说法或点上方能力。」C：确定性回落 |
| 工具存在但不允许 | Planner 包装：在注册表中、不在 `allowedTools` 中 | `TOOL_NOT_ALLOWED` | 同上；日志带不允许的原因（其他 Agent / 隐藏 / 无患者 / 无图 / 角色 / 未入组） |
| 直接调用了不允许的工具 | 执行器：toolCode 不在 `allowedDirect` 中 | `TOOL_NOT_ALLOWED` | 属于程序错误：记 ERROR；B 返回固定文案，C 为 FAILED |
| 前置条件不满足 | 执行器：缺患者或缺图（双重检查） | **不抛异常**，记 `TOOL_CALL_REJECTED reason=PRECONDITION` | 返回 `missingXxxMessage` 原文作为工具结果，让模型如实告知用户（与现状一致）；不计入 `toolCalls` |

执行器对模型来源的调用也会复核 `allowedTools`，作为第二道防线。

PoC R18 的结果：模型请求被隐藏的工具时，包装抛出 `TOOL_NOT_ALLOWED`；请求不存在的工具时抛出 `TOOL_NOT_FOUND`；两种情况下工具都没有执行，异常也不是 NPE。允许的工具正常执行。

---

## 5. 模型请求统计

### 5.1 调用入口（VERIFIED（阅读））

| 入口 | 模型 | 是否经过 Planner 包装 | 计数位置 |
| --- | --- | --- | --- |
| AiServices（B / C Planner） | `healixChatModel`（非流式，F12） | **是** | Planner 包装 |
| `LlmClient.chat` | `healixChatModel` | 否 | `LlmClient` |
| `LlmClient.streamChat` | `healixStreamingChatModel` | 否（流式模型只在这里使用） | `LlmClient` |
| `LlmClient.chatWithImages` | `DeepSeekChatCompletionsClient`（直连 HTTP） | 否；**监听器也看不到** | `LlmClient` |

注入模型 Bean 的只有 `StaffCockpitAgentConfig` 和 `LlmClient`；`DeepSeekChatCompletionsClient` 只被 `LlmClient` 使用（V14）。因此 `LlmClient` 就是工具内部 LLM 与识图的**唯一预算入口**。

### 5.2 计数定义（DESIGNED；识别方式 VERIFIED（PoC R13））

| 计数项 | 定义 | 识别方式 | 计数时机 | 类别 |
| --- | --- | --- | --- | --- |
| `plannerRequests` | Planner 包装放行并交给底层模型的请求数，**包含最终回答请求**；内部重试只算 1 次（PoC R12） | 只有 AiServices 使用 Planner 包装 | 检查通过后、调用底层之前 | **强制** |
| `nestedLlmRequests` | 工具执行期间 `LlmClient.chat` / `streamChat` 的调用数 | 执行器压入工具帧；`LlmClient` 见栈顶为工具帧时标为 `TOOL_LLM_TEXT` | `LlmClient` 调用底层之前 | 软限制 |
| `visionRequests` | 工具执行期间 `chatWithImages` 的调用数，含 `TEXT_LLM` 模式下的读字请求 | 标为 `TOOL_LLM_VISION` | 同上 | 软限制 |
| `totalModelRequests` | 上述三项之和 + 执行内未归类的 `GENERAL_LLM` | — | 执行结束 | 观测（超阈值告警） |

- **最终回答**：计入 `plannerRequests`。配置 N 轮工具时，`maxPlannerRequests = N + 1`。
- **工具内部 LLM 不算 ReAct 轮次**：轮次只由 Planner 响应中的工具调用决定。
- **监听器只观测**：它的异常会被 0.35 吞掉（PoC R11b），无法拦截；不标注来源时也分不清请求（PoC R13b）。监听器单独按来源计数，执行结束时与 `plannerRequests + nestedLlmRequests` 比对（识图不经监听器）；不一致记 WARN `untagged_model_call`。
- **执行外的模型调用**（驾驶舱简报、画像等）：标 `GENERAL_LLM`，不计入任何执行。

### 5.3 Planner 的三道强制（DESIGNED；机制 VERIFIED（PoC R17、R18））

| 道 | 位置 | 规则 |
| --- | --- | --- |
| 1 | Planner 包装，请求前 | 没有上下文 → `CONTEXT_MISSING`；已过截止时间 → `DEADLINE`；`clientGone`（含 `SSE_TIMEOUT` / `CLIENT_GONE`）→ `CLIENT_GONE`；`plannerRequests ≥ N+1` → `PLANNER_REQUESTS`。请求不发出 |
| 2 | Planner 包装，响应后 | 工具名不在注册表 → `TOOL_NOT_FOUND`；不在 `allowedTools` → `TOOL_NOT_ALLOWED` |
| 3 | 执行器，**任意**工具执行前（模型来源与直接调用） | `plannerRequests > N` → `TOOL_ROUNDS`；已过截止时间 → `DEADLINE`；`clientGone` → `CLIENT_GONE`。同一模型响应中排在后面、尚未启动的工具同样在此被拒绝（含 `READ_ONLY`） |

---

## 6. 预算与超时

### 6.1 三类控制

| 类别 | 含义 | Phase 1 的控制点 |
| --- | --- | --- |
| **强制限制** | 超出后，下一个受控操作一定被阻止 | 只有三个边界：发出 Planner 请求、接受模型返回的工具调用、启动工具执行 |
| **软限制** | 超出时记 `BUDGET_WARN`，不中断 | `LlmClient`、执行器结束时、入口结束时 |
| **观测指标** | 只统计 | 监听器、执行器、入口 |

### 6.2 预算配置与统计口径（P2 已定：先采用初值）

| 预算项 | 类别 | 控制点 | 统计口径 | B | C |
| --- | --- | --- | --- | --- | --- |
| 工具轮数 N | 强制 | 执行器（第 3 道） | Planner 响应中带工具调用、且这些工具被允许执行的次数 | 4 | 3 |
| Planner 请求数 N+1 | 强制 | 包装（第 1 道） | 5.2 的 `plannerRequests` | 5 | 4 |
| `maxToolCalls` | 强制 | 执行器 | **进入 `method.invoke` 的次数**，包括返回 `ERROR:` 或抛异常的情况、直接调用和模型调用。**不计**：去重命中、前置条件拒绝、白名单拒绝、预算拒绝 | 4 | 4 |
| 执行截止时间 | 强制，只作用于三个边界 | 包装、执行器 | 从入口 `open` 开始计时 | 100s | 120s |
| `clientGone` | 强制，只作用于三个边界 | 包装（新 Planner 请求）、执行器（新工具，含 `READ_ONLY`） | 见 6.5：只阻止新操作，不撤销已开始的操作；`SSE_TIMEOUT` 与 `CLIENT_GONE` 控制效果相同 | — | — |
| `nestedLlmRequests` | 软限制 | `LlmClient` | 5.2 | 6 | 0（出现即告警） |
| `visionRequests` | 软限制 | `LlmClient` | 5.2 | 4 | 0 |
| `totalModelRequests` | 软限制 | 入口结束时 | 5.2 | 12 | 4 |
| 单工具预期耗时 | 软限制 | 执行器结束时 | `method.invoke` 前后的时间差 | READ 5s；LLM_TEXT 180s；LLM_VISION 120s | READ 5s |
| 执行总耗时 | 观测 | 入口 | `open` 到 `close` | — | — |
| `rejectedCalls`、`dedupeHits` | 观测 | 执行器 | 各类拒绝与去重命中 | — | — |
| token、各来源请求数、工具耗时 | 观测 | 监听器、执行器 | — | — | — |
| 强制开关 `healix.agent.harness.enforce` | — | — | false 时所有强制项只记录 | true | true |

**工具内部 LLM 为什么只做软限制**：如果在 `LlmClient` 里抛预算异常，会被现有代码吞掉（`LlmClient.chat` 95～98 行自己会 catch；各 handler 也有 catch），变成误导性的失败文案。单个工具内的模型调用数靠代码结构限定：方案生成最多 2 次、识单最多 4 次（VERIFIED（阅读））。**RISK**（阻塞编码：否）

### 6.3 三层超时（VERIFIED（阅读）；分析 DESIGNED）

| 层 | 是什么 | 值 | 作用 |
| --- | --- | --- | --- |
| Runtime deadline | 一次执行的业务截止时间 | B 100s、C 120s | 只在三个边界上阻止**新**操作，不中断进行中的操作 |
| 单工具超时 | Phase 1 **没有**能打断工具的硬超时；只有「预期耗时」软告警 | 见 6.2 | 工具的实际上界由它内部的 HTTP 超时间接决定（下一行） |
| HTTP / SSE 超时 | 真正会中断 I/O 的超时 | 非流式模型 90s、流式模型 120s（`AgentLlmConfig`）；`LlmClient.streamChat` 等待 180s（174 行）；B SSE 120s；C SSE 180s | HTTP 超时让单次模型请求失败；SSE 超时让推送通道关闭，**不会**停止后台执行 |

**为什么不做单工具硬超时**：要打断工具，只能把它放到另一个线程，用 `Future.get(timeout)` 等待后放弃。但：

- 工具依赖调用线程的 TurnContext（F5、F9）；
- 被放弃的线程仍会继续写草稿，结果比现在更难追踪。

所以 Phase 1 不做。

**由 HTTP 超时推算的工具上界**（DESIGNED，未实测）：

| 工具 | 上界推算 |
| --- | --- |
| 方案生成 / 修订 | 流式等待 180s + 修复请求 90s ≈ 270s |
| 识单 | 识图请求超时 × 最多 4 次（识图客户端超时值 TODO） |
| 业务问答 | 流式 180s |

**RISK**：Tomcat 异步超时是从请求开始算的总时长，还是空闲时长，本轮没有验证（TODO，阻塞编码：否）。本设计不依赖这一点。

### 6.4 截止时间到达时（DESIGNED；P4 已定）

| 问题 | 行为 |
| --- | --- |
| 到达时有工具正在执行 | 工具继续执行到返回，内部 LLM 也继续。返回后执行器记 `afterDeadline=true` |
| 工具返回之后 | 结果按正常流程交回 LangChain4j；下一次 Planner 请求在第 1 道被拦截（`DEADLINE`），**包括最终回答** |
| 还没开始的工具 | 执行器拒绝（`DEADLINE`）。同一 Planner 响应中排在后面的工具也被拒绝 |
| Runner 收到 `DEADLINE` | B：有结构化结果（刚完成的卡片）就返回它，否则返回「这次处理时间较长，已停止后续步骤。」C：确定性回落，并经过安全检查。**不回落** `answerGeneralChat` |
| 不发最终回答有没有损失 | B 端没有：工具产出卡片后，`runPlanner` 先取结构化结果（149～151 行），最终回答文本本来就不会用到。C 端改用确定性回落 |
| 直接调用（芯片） | 芯片只调一次工具，之后没有后续步骤；截止时间只影响开始前的检查 |

### 6.5 `clientGone` 最终语义（DESIGNED）

**一句话**：`clientGone` **只阻止新操作，不撤销已经开始的操作，也不强制中断线程**。

**现状**（VERIFIED（阅读），`AgentSseSupport` 46～72 行）：

- `sseSink` 内部的 `AtomicBoolean closed` 在三种情况下置位：`onCompletion`、`onTimeout`（随后 `complete`）、`onError`；另外，发送失败时也会置位。
- 置位后丢弃所有事件；后台执行不中断；网关照常保存会话。

**传递路径**：

```text
SseEmitter 回调 / 发送失败
  → sseSink 内部 closed（现有）
  → AgentSseSupport.sseChannel(emitter, response) 返回 record SseChannel(sink, BooleanSupplier closed, Supplier<String> closeReason)
  → BAgentController / CAssistantController 传入
  → StaffAgentGateway.streamChat(cmd, sink, closed) / PatientAssistantFacade.send(..., closed)
  → AgentExecutionContext.open(..., clientSignal)
  → Planner 包装请求前检查；执行器启动工具前检查
```

- `closeReason` 区分 `SSE_TIMEOUT`（来自 `onTimeout`）与 `CLIENT_GONE`（来自 `onCompletion`、`onError` 或发送失败）。二者在**阻止新操作**上效果相同，日志分开记录。
- 同步接口 `/chat` 传入恒为 false 的信号。

**最终规则**：

| # | 规则 |
| --- | --- |
| 1 | 客户端断开后，**禁止发起新的 Planner 请求**（含最终回答） |
| 2 | 客户端断开后，**禁止启动任何新的工具调用**，包括 `READ_ONLY`、直接调用与模型来源 |
| 3 | **已经启动的工具**允许执行到返回，不做线程强制中断；工具内部 LLM 也继续 |
| 4 | **已经启动的写操作**允许完成；必须记录 `afterClientGone`、`effect`、执行结果，以及失败时的 `partialWritePossible` |
| 5 | 同一模型响应含多个工具调用时，若执行期间客户端断开，**后续尚未启动的工具必须被拒绝**（执行器在每次启动前检查） |
| 6 | `SSE_TIMEOUT` 与 `CLIENT_GONE` 控制效果相同，仅日志字段不同 |
| 7 | `clientGone` **只阻止新操作，不撤销**已经开始的操作 |

**检测延迟**（RISK，阻塞编码：否）：客户端断开后，只有在下一次发送失败或容器回调时才能感知。工具长时间不推送事件时，可能要到下一次推送才发现。

**已开始的写操作无法撤销时**（DESIGNED）：

| 项 | 处理 |
| --- | --- |
| 结果 | 工具正常完成；网关照常把结果（含卡片）保存到会话，用户刷新后能看到；卡片文案来自 handler 模板，已写明「草稿」「请核对」「不会自动落库」 |
| 审计 | 执行器记 `TOOL_CALL_COMPLETED` / `TOOL_CALL_FAILED`，带 `effect`、`afterDeadline`、`afterClientGone`、`partialWritePossible`（失败时）；`EXECUTION_COMPLETED` 带 `writes=[toolCode:effect:status,...]` 和 `closeReason`。不新增表 |
| 写到一半失败 | 记 `TOOL_CALL_FAILED` + `partialWritePossible=true`；回复说明失败；不自动重试 |
| 断开后的新工具 | 一律拒绝（规则 2），不仅限于写类工具 |

### 6.6 B 端 120s SSE：方案 R（P3 已定）

**现状的问题**：

1. 生成方案、写报告点评这类 `DRAFT_WRITE` 工具，按 HTTP 超时推算，最坏约 270s；加上 Planner 请求，单次执行可能超过 360s。实际分布不明（TODO：A1 上线后从日志统计 p50 / p95）。
2. SSE 超时后，服务端正常结束流。驾驶舱 `AgentDrawer.vue` 的结果是：`postSse` 读到流结束后返回，`finally` 中只把 `streaming` 置为 false（440～453 行）。**不显示任何提示，也收不到结果卡片**，用户只看到一个停住的气泡。VERIFIED（阅读）。`CockpitView.vue` 中的第二个调用点没有核对（TODO，A7 前核完）。
3. 后台仍会完成并保存结果，但用户不知道要刷新。

**已否定的方案**（不采用）：单纯延长 SSE（原方案 b）；本阶段不做异步任务或改交互（原方案 c / d）。

**方案 R（已定）**：

1. **不改超时**：B 端 SSE 保持 **120s**，Runtime deadline 保持 **100s**（截止时间小于 SSE，保证不会在 SSE 快结束时才启动新工具）。
2. **启动前提示**：启动 `LLM_TEXT` 且 `DRAFT_WRITE` 的工具时，发一条现有类型的 `progress` 事件：「这一步通常需要 1～3 分钟；如果连接中断，结果会自动保存在本会话中。」
3. **前端收尾**：`postSse` 结束时，如果既没收到 `result` / `error` 也没收到 `done`，在气泡中显示「连接已结束，结果生成后会保存在本会话，可稍后刷新查看」，并提供「刷新会话」入口（调用现有 `GET /sessions/{id}`）。改动点：`AgentDrawer.vue`，以及核对后的 `CockpitView.vue`。
4. **服务端兜底**：现有的「成对保存」逻辑不变；后台完成后仍可通过会话找回结果；6.5 的审计字段让「SSE 已断但写入完成」可以追查。
5. **用数据决策**：A1 日志上线 1～2 周后统计各工具 p50 / p95。如果 `DRAFT_WRITE` 工具的 p95 超过 100s，在 Phase 2 评估异步任务或改交互；**不采用单纯延长超时**。

方案 R 在 A7 实施，**不阻塞 A0～A6**。

---

## 7. 工具执行器、异常与输出安全

### 7.1 `DefaultToolExecutor` 的实际行为（VERIFIED）

- 工具方法抛异常时，它不抛出，而是把 `cause.getMessage()` 当作工具结果交给模型（源码 71～79 行；PoC R4d）。
- `prepareArguments` 是包内可见方法，项目代码不能复用（96 行）。
- 自定义执行器抛出的异常会原样穿出 `handle()`（PoC R8）。

### 7.2 自定义执行器（DESIGNED）

模型路径**不使用** `DefaultToolExecutor`。`ToolProvider` 为每个允许的工具生成：

```text
(request, memoryId) -> invoker.invokeFromModel(ctx, definition, request, memoryId)
```

`invokeFromModel` 和 `invokeDirect` 共用同一段逻辑：

1. 上下文校验（memoryId、`current()`）。
2. 白名单复核（`allowedTools` / `allowedDirect`）。
3. 三个边界的预算检查：轮数、次数、截止时间、`clientGone`（已断开则拒绝**任何**新工具，含 `READ_ONLY`）。
4. 前置条件（缺患者、缺图）。
5. 去重。
6. 参数：只支持无参（V10）。`arguments` 为 null、空白、`{}` 或无字段的 JSON 对象时视为无参；**带任何字段时不执行**，返回 `ERROR: 参数无效`，记 WARN `TOOL_CALL_REJECTED reason=ARGUMENTS`，不计入 `toolCalls`。
7. `method.invoke(bean)`：压入工具帧，计 `toolCalls`。
8. 异常分类（7.3）。
9. 记日志（普通业务日志 vs 受控异常日志，见 7.3.1、9.1），弹出工具帧。

返回值一律是 `String`；`ToolExecutionResultMessage` 由 LangChain4j 构造。将来出现带参工具时，必须在设计中单独加入参数解析与校验，并修改 V10。

### 7.3 异常分类与传播（DESIGNED）

`AgentErrors.classify(Throwable)` 先沿 cause 链解包，最多 10 层。解包对象：

- `InvocationTargetException`
- `UndeclaredThrowableException`
- `CompletionException`
- `ExecutionException`

然后按顺序判断：

| 类别 | 识别 | 传播 | 给模型的工具结果 | 给用户 | 普通业务日志 |
| --- | --- | --- | --- | --- | --- |
| **中断（含预算）** | `AgentExecutionAbortedException`，原因码：`PLANNER_REQUESTS`、`TOOL_ROUNDS`、`TOOL_CALLS`、`DEADLINE`、`CLIENT_GONE`、`CONTEXT_MISSING`、`CONTEXT_MISMATCH`、`TOOL_NOT_FOUND`、`TOOL_NOT_ALLOWED` | **原样抛出**，中止 `handle()`，由 Runner 按原因降级 | 无（不交给模型） | 按 3.3、4.7、6.4 的固定文案 | 结构化字段；预算类 WARN，上下文与白名单类 ERROR / WARN。**不**无条件打印完整堆栈 |
| **权限** | `BusinessException` 且 `code ∈ {401, 403}`；`UnauthorizedException`；Spring `AccessDeniedException` | 转成字符串，不中止 | `ERROR: 没有权限执行这个操作。` | 同左 | WARN + 结构化字段 + 脱敏后的 `errorMessage` |
| **业务** | 其他 `BusinessException` | 转成字符串 | 消息安全：`ERROR: {原消息}`；不安全：`ERROR: {label}暂时没有完成，请稍后重试。` | 同左 | WARN + 结构化字段 + 脱敏后的 `errorMessage` |
| **未知** | 其余全部 | 转成字符串 | `ERROR: {label}暂时没有完成，请稍后重试。`，**不包含任何异常信息** | 同左 | ERROR + 结构化字段；完整堆栈只走受控通道（7.3.1） |

#### 7.3.1 日志安全：普通业务日志 vs 受控异常日志（DESIGNED）

不新增日志平台或复杂系统。Phase 1 只约定两类写法：

| 类型 | 用途 | 允许写入 | 禁止写入 |
| --- | --- | --- | --- |
| **普通业务日志** | 日常排查、执行审计、预算告警 | `traceId`、`executionId`、`toolCode`、`via`、`agentType`、`sessionId`、异常**类型**（`exceptionClass`）、业务错误码、原因码、脱敏后的 `errorMessage`、耗时、计数 | **不得**无条件记录完整异常堆栈；**不得**原样记录未脱敏的 `Throwable.getMessage()` |
| **受控异常日志** | 需要完整堆栈时的排障 | 完整堆栈、原始 message（仍应尽量脱敏后写入） | 不得进入面向业务的常规 info / warn 流；访问范围限于运维 / 开发排障 |

**脱敏规则**（用于普通业务日志中的 `errorMessage`，以及受控通道中尽量适用）：禁止写入手机号、身份证号、患者健康数据原文、SQL 敏感参数（含具体值的语句片段）、API Key、内部路径、完整堆栈帧。实现上复用 7.3「消息安全」词表，并额外剔除连续数字串中符合手机 / 身份证形态的片段；无法可靠脱敏时，普通业务日志只保留 `exceptionClass` + 原因码，不写 message。

**受控通道的落地方式**（不引入新系统）：

- 使用独立 logger 名，例如 `com.healix.agent.harness.diag`；
- 开发 / 本地环境可挂到应用日志；
- 生产环境默认关闭，或只写到仅运维可读的独立文件 / 级别（具体配置属运维约定，Phase 1 文档只要求「有独立 logger 名 + 生产默认不进业务日志」）。

**「消息安全」判定**（面向模型 / 用户文案；词表 PENDING，阻塞编码：否，A6 前确定）：消息长度不超过 200，且不含以下任何内容：

| 类型 | 词条 |
| --- | --- |
| 配置 | 请配置、API Key、profile、.yml、healix.、VISION_ |
| 地址 | http://、https://、jdbc: |
| 堆栈 | Exception、at com.、at org.、.java: |
| SQL | SQL、select 、insert 、update 、 from 、Duplicate entry、Table、column |
| 路径 | 以 `/` 开头的多段路径、`\\` |

**应用位置**（模型路径与直接调用使用同一规则）：

| 位置 | 现状（VERIFIED（阅读）） | 改为 |
| --- | --- | --- |
| `AgentToolInvoker` | 新增 | 上表 + 7.3.1 |
| `StaffAgentTools.runPrimary` | `"ERROR: " + label + " 失败：" + e.getMessage()`（225） | `AgentErrors.toolResult(e, label)` |
| `patientContext` / `orgBrief` | 拼接 `e.getMessage()`（174、190） | 同上 |
| `StaffReActRunner.invokeNamed` | 「处理失败：」+ 原文（129） | `AgentErrors.userText(e, label)` |
| `StaffReActRunner.runPlanner` 的 catch | 一律回落 `answerGeneralChat`（165～170） | 中断类按原因降级，**不回落**；其他异常保持回落 |
| `StaffAgentGateway.streamChat` 的 catch | `error(e.getMessage())`（63） | `AgentErrors.userText` |
| `BAgentController.chatStream` 的外层 catch | 原文下发 | 同上 |
| `PatientAssistantFacade.send` 的 `BusinessException` 分支 | 原文下发（约 335） | 同上 |
| `ReportSummaryHandler` 的进度事件 | 「点评已生成，但草稿暂未写入：」+ 原文（124） | 去掉原文 |
| `LlmClient.toVisionBusinessException` | 「检验单识图失败：」+ 原文（311）。handler 会把它直接放进卡片，执行器拦不到 | 改为固定提示，原文只写受控日志（P7，PENDING，阻塞编码：否） |

### 7.4 异常流程图

```mermaid
flowchart TD
    E["Throwable"] --> U["解包 cause 链，最多 10 层"]
    U --> A{"AgentExecutionAbortedException？"}
    A -- 是 --> R["原样抛出 → Runner 按原因降级<br/>普通日志：结构化字段"]
    A -- 否 --> P{"权限类？"}
    P -- 是 --> PT["ERROR: 没有权限执行这个操作。<br/>普通日志 WARN + 脱敏 message"]
    P -- 否 --> B{"BusinessException？"}
    B -- 是 --> S{"消息安全？"}
    S -- 是 --> BT["ERROR: 原消息<br/>普通日志 WARN + 脱敏 message"]
    S -- 否 --> G["ERROR: label 暂时没有完成<br/>普通日志 WARN；完整堆栈走受控通道"]
    B -- 否 --> UK["ERROR: label 暂时没有完成<br/>普通日志 ERROR；完整堆栈走受控通道"]
```

### 7.5 B 端输出状态约束（DESIGNED）

Phase 1 不做完整的 `StaffReplyGuard`，只保证「不把没做的事说成做了」。

**哪些文本由模型自由生成**（VERIFIED（阅读））：

| 回复来源 | 是否自由生成 | 处理 |
| --- | --- | --- |
| 建档、抽取、方案、点评、识单的结构化回复 | 否，由 handler 模板生成，已写明「草稿」「请核对」「不会自动落库」等状态 | 不改。加回归单测，断言模板含对应状态词、不含「已发布」「已生效」 |
| `runPlanner` 没有结构化结果时的模型最终文本（150～156 行） | 是 | 执行规则 |
| `answerGeneralChat` 的回复（`GeneralChatHandler` 的 LLM 文本，capability 为 `GENERAL_CHAT`） | 是 | 执行规则 |

**规则 `ACTION_CLAIM`**：以上两类文本中，如果出现第一人称声称已完成业务操作，例如：

- 「我已」「已为你 / 您」「已帮你 / 您」「我帮你 / 您……好了」
- 加上动作词：建档、创建、生成、保存、提交、发布、生效、录入、入库、写入、修改、修订、更新、分组、分配、发送、通知

就整体替换为：「这一步还没有执行。需要的话可以点上方对应能力，或直接说明要做什么。」同时记 `STAFF_REPLY_REWRITTEN rule=ACTION_CLAIM`（日志不含原文，只记命中的词）。

**为什么可以整体替换**：走到这两条路径，说明本轮没有任何写类工具成功产出结构化结果（成功的写类工具一定会经 `turn.record` 留下结构化结果，VERIFIED（阅读）`runPrimary` 213 行）。所以这类完成声明一定不成立。

**为什么限定第一人称**：避免误伤对现有状态的描述，例如「当前方案已发布于 11 月」。误判样例集与词表 PENDING（阻塞编码：否，A6 前确定）。

**流式覆盖**：业务问答是边生成边推送的。替换后的文本放在 `result.reply` 中；`AgentDrawer.vue` 对非方案、非报告类回复使用 `data.reply` 覆盖已推送的文字（230～231 行，VERIFIED（阅读））。会话中保存的是替换后的文本。`CockpitView.vue` 的处理方式待核（TODO）。

---

## 8. 去重

### 8.1 指纹（DESIGNED）

```text
fingerprint = SHA-256( agentType | executionId | tenantId | peopleId 或 "-" | toolCode | canonicalArgs )
```

- `canonicalArgs`：Phase 1 只有无参工具，固定为 `{}`。将来带参时：键名排序、去掉 null、数字统一格式、字符串去首尾空白，然后序列化。
- 缓存放在 `AgentExecutionContext` 内，作用范围是**一次执行**；不同执行之间物理隔离。`executionId` 写进指纹，是为了让日志和测试可以显式断言这一点。
- C 端的 `inCare`、`accountId` 在一次执行内不变，不进入指纹。

### 8.2 规则（DESIGNED）

| 问题 | 规则 |
| --- | --- |
| 哪些工具启用 | 只有 `effect=READ_ONLY` 且 `category=READ` 的 7 个工具用 `SAME_TURN`。`TEMPORARY_WRITE`、`DRAFT_WRITE`、`LLM_TEXT`、`LLM_VISION` 一律 `NONE`（V8 强制）。按 P9，`extractChatRecords`、`answerGeneralChat` 也是 `NONE` |
| 并发请求 | 不同执行（包括同一用户连点两次）各有缓存，互不命中，也不阻塞对方。重复生成草稿的风险与现状相同，由业务层的乐观锁兜底（RISK，阻塞编码：否） |
| 同一执行内的并发 | 0.35 依次执行工具（PoC R10），直接调用也是串行，正常不会出现 |
| 执行中状态 | 执行器为每个指纹维护「进行中」标记；发现重入（工具内部再经执行器调用自己）时返回 `ERROR: 正在处理中`，记 WARN，不执行 |
| 失败结果 | 抛异常、返回 `ERROR:` 开头、返回空串时都**不缓存**，下次重新执行 |
| 缓存命中 | 返回第一次的结果字符串，记 `TOOL_CALL_DEDUPED`，计 `dedupeHits` |
| 命中与预算 | 命中**不计** `toolCalls`。所在 Planner 响应仍计入轮数，因此不会因缓存造成无限循环 |
| `NONE` 工具重复调用 | 照常执行，受 `maxToolCalls` 与轮数约束 |

### 8.3 逐工具

见 4.4 的 `dedupe` 列：`SAME_TURN` 7 个（#1、#14～#19），`NONE` 12 个。

### 8.4 不启用 `IDEMPOTENT`（P10 已定）

单纯的图片哈希不能区分「同一张图对应不同患者」或「同一张图有意重新识别」。业务上也没有幂等键存储，所以不启用。V9 禁止出现 `IDEMPOTENT`。

---

## 9. 执行日志（DESIGNED）

### 9.1 字段与日志安全

公共字段：`traceId`、`executionId`、`agentType`、`sessionId`、`event`、`ts`。

**日志安全（与 7.3.1 一致）**：

| 规则 | 说明 |
| --- | --- |
| 普通业务日志 | 只写结构化字段；异常时写 `exceptionClass`、业务错误码 / 原因码、**脱敏后**的 `errorMessage` |
| 禁止内容 | 不得无条件记录完整异常堆栈；不得原样写未脱敏的异常 message；不得写消息原文、档案全文、手机号、身份证、患者健康数据原文、SQL 敏感参数、API Key、内部路径 |
| 受控异常日志 | 需要完整堆栈时使用独立 logger `com.healix.agent.harness.diag`；生产默认不进入业务日志流 |
| 不新增系统 | 不引入新的日志平台；只约定字段、脱敏与 logger 名 |

异常相关字段建议：`exceptionClass`、`errorCode`、`abortReason`、`errorMessage`（已脱敏）。完整堆栈不出现在下表的普通事件中。

| 事件 | 位置 | 字段 |
| --- | --- | --- |
| `REQUEST_RECEIVED` | 入口 | `hasPatient`、`hasImage`、`capability` / `topic`、`inCare`、`roles` |
| `TOOLS_PROVIDED` | `ToolProvider` | `tools`、`count` |
| `MODEL_REQUEST` / `MODEL_RESPONSE` / `MODEL_ERROR` | 监听器 | `source`、`model`、`toolSpecCount`、`latencyMs`、`tokenIn`、`tokenOut`、`finishReason` |
| `VISION_REQUEST` | `LlmClient` | `source`、`scene`、`latencyMs`、`ok` |
| `TOOL_REQUEST_REJECTED` | Planner 包装 | `requestedTool`、`reason`（TOOL_NOT_FOUND / TOOL_NOT_ALLOWED）、`denyCause` |
| `TOOL_CALL_STARTED` / `COMPLETED` / `FAILED` | 执行器 | `toolCode`、`via`、`round`、`effect`、`latencyMs`、`status`、`errorClass`、`resultChars`、`nestedLlm`、`vision`、`afterDeadline`、`afterClientGone`、`partialWritePossible` |
| `TOOL_CALL_REJECTED` / `TOOL_CALL_DEDUPED` | 执行器 | `toolCode`、`via`、`reason` |
| `BUDGET_WARN` / `BUDGET_EXCEEDED` | 包装、执行器、`LlmClient`、入口 | `item`、`value`、`limit` |
| `STAFF_REPLY_REWRITTEN` | `StaffReActRunner` | `rule`、`matched` |
| `SSE_CLOSED` | SSE 关闭回调 | `closeReason` |
| `EXECUTION_COMPLETED` / `EXECUTION_FAILED` | 入口 `finally` | `status`、`reason`、`closeReason`、`latencyMs`、`plannerRequests`、`nestedLlmRequests`、`visionRequests`、`totalModelRequests`、`toolCalls`、`rejectedCalls`、`dedupeHits`、`writes`、`registrySize` |

### 9.2 示例

```text
2026-12-02 14:03:11.204 INFO  [traceId=7f3a9c1e2b] agent event=REQUEST_RECEIVED executionId=e-5c1d agentType=CARE_COPILOT sessionId=S123 hasPatient=true hasImage=false roles=CARE_MANAGER
2026-12-02 14:03:11.230 INFO  [traceId=7f3a9c1e2b] agent event=TOOLS_PROVIDED executionId=e-5c1d count=10 tools=createArchiveDraft,extractChatRecords,generateCarePlan,...
2026-12-02 14:03:13.912 INFO  [traceId=7f3a9c1e2b] agent event=MODEL_RESPONSE executionId=e-5c1d source=AGENT_PLANNER latencyMs=2671 tokenIn=1834 tokenOut=41 finishReason=TOOL_EXECUTION
2026-12-02 14:03:13.915 INFO  [traceId=7f3a9c1e2b] agent event=TOOL_CALL_STARTED executionId=e-5c1d toolCode=generateCarePlan via=MODEL round=1 effect=DRAFT_WRITE
2026-12-02 14:05:13.960 INFO  [traceId=7f3a9c1e2b] agent event=SSE_CLOSED executionId=e-5c1d closeReason=SSE_TIMEOUT
2026-12-02 14:05:41.077 INFO  [traceId=7f3a9c1e2b] agent event=MODEL_RESPONSE executionId=e-5c1d source=TOOL_LLM_TEXT latencyMs=147102 finishReason=STOP
2026-12-02 14:05:41.410 INFO  [traceId=7f3a9c1e2b] agent event=TOOL_CALL_COMPLETED executionId=e-5c1d toolCode=generateCarePlan via=MODEL round=1 effect=DRAFT_WRITE latencyMs=147495 status=OK nestedLlm=1 afterDeadline=true afterClientGone=true
2026-12-02 14:05:41.411 WARN  [traceId=7f3a9c1e2b] agent event=BUDGET_EXCEEDED executionId=e-5c1d item=DEADLINE value=150207 limit=100000
2026-12-02 14:05:41.530 INFO  [traceId=7f3a9c1e2b] agent event=EXECUTION_COMPLETED executionId=e-5c1d status=COMPLETED reason=DEADLINE closeReason=SSE_TIMEOUT latencyMs=150326 plannerRequests=1 nestedLlmRequests=1 visionRequests=0 totalModelRequests=2 toolCalls=1 rejectedCalls=0 dedupeHits=0 writes=generateCarePlan:DRAFT_WRITE:OK registrySize=0
```

`SSE_CLOSED` 由 SSE 关闭回调记录，属于入口事件。日志格式加 `%X{traceId}` 需要改配置（P8，PENDING，阻塞编码：否）。

---

## 10. Phase 1-B：目标进度与接地失败降级

本节内容与上一轮相同，未改动。1-B 在 1-A 完成后单独审批（P1）。

### 10.1 现状（VERIFIED（阅读））

- `getPatientToday` 返回的 `healthGoals` 是 `{items:[...]}`（102～105 行）。
- `addPlan` 判断 `!hg.isArray()`（221 行），所以总是走 `goals.summary` 分支。
- `display` 取值为 `TARGET` / `RANGE`。
- `goalId` 稳定：V9 目标为 `G` 开头，修订时按 `goalMatchKey` 沿用（`CarePlanHealthGoalsSupport` 174～180）；V8 视图为 `v8-{versionId}-{metric}`。
- 基线在发布时冻结，保留 1 位小数。

### 10.2 前端现行规则（VERIFIED（阅读）：`planProgress.ts`、`HealthDataHubView.vue`）

- 只计算主目标，且只算体重。
- `NEEDS_BASELINE` / `NEEDS_DATA` / 缺值时显示「监测中」。
- 基线取 `item.baseline ?? metricSpec.baselineValue`，目标同理；不使用 min / max。
- 当前值是最后一条体重记录，不检查时效与单位。
- 方向阈值 ±0.05。
- 减重、增重、维持三种公式见下表。
- 展示 `pct%` 与「距离目标还差 (100−pct)%」，**没有公斤差额**。

| 方向 | 公式 |
| --- | --- |
| 减重 | `clamp(round(max(0, B−C) / max(0.1, B−T) × 100))` |
| 增重 | 与减重对称 |
| 维持 | `tol = max(1, abs(B) × 0.03)`；`clamp(round((1 − abs(C−B) / (2·tol)) × 100))` |

### 10.3 服务端口径（DESIGNED；带 PENDING 的需确认）

服务端是最终口径。

**事实 ID**：`goal.{goalId}.{field}`；没有 goalId 时用 `goalMatchKey`；两者都没有则跳过并记 WARN。

**输出字段**：

| 字段 | 说明 |
| --- | --- |
| `direction` | LOSE / GAIN / MAINTAIN |
| `remaining` | 非负。减重 `max(0, C−T)`，增重 `max(0, T−C)` |
| `reached` | `remaining == 0` |
| `drift` | 仅维持目标：`abs(C−B)` |
| `progressPct` | 维持目标不输出（PENDING） |
| `missing` | 不能计算的原因 |

**规则**：

| 项 | 规则 |
| --- | --- |
| 当前值 | 同一就诊人：`summarizeOwned` 中 WEIGHT 的 `latest` / `latestAt` / `latestSourceId`。是否受 7 天窗口限制 TODO |
| 无效记录 | 记录时间晚于当前超过 5 分钟 |
| 过期 | 早于 14 天，不计算 |
| 单位 | 规范化后必须一致，不做换算（PENDING） |
| 精度 | `BigDecimal`，`HALF_UP`；`remaining` / `drift` 保留 1 位，`pct` 取整 |
| `NEEDS_BASELINE` / `NEEDS_DATA` | 不计算 |
| `pendingDoctorConfirm` | 不输出数值 |
| 区间、血压、血糖、腰围 | 不派生（PENDING） |
| 来源 | `sourceTable=derived:GoalProgressCalculator:v1`，`sourceId=goal:{goalId}|vital:{latestSourceId}`；`label` 写明公式；事实表随审计写入 `contextJson` |

公斤差额给患者看的措辞（P11）：PENDING，阻塞 1-B。

### 10.4 接地失败降级状态机（DESIGNED；P13 已定）

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> Completed: validate 通过
    Draft --> PhraseBlock: PHRASE_BLOCK
    Draft --> Grounding: GROUNDING_FAIL
    PhraseBlock --> CapCheck: 能力类问题
    PhraseBlock --> Blocked: 其他
    CapCheck --> CompletedCap: 能力兜底文案通过
    CapCheck --> SafeReply: 未通过
    Grounding --> Facts: 本轮工具对应切片中有 OK 事实
    Grounding --> SafeReply: 没有相关事实
    Facts --> CompletedFallback: 事实说明通过
    Facts --> SafeReply: 未通过
    SafeReply --> CompletedSafe: 安全文案通过
    SafeReply --> Failed: 仍未通过（单测保证不会发生）
```

- 事实说明：只罗列事实原文，最多 6 条，不做解释。
- 没有相关事实：按 P13，返回 `COMPLETED` + 安全文案「这个问题我暂时没法结合你的记录准确回答，可以换个问法，或到健康页查看具体数据。」
- 所有兜底文本都完整经过 `AssistantReplyGuard.validate`（含 `SafetyValidator`、禁句、数字接地）。
- 记录：`draftReply` 存原稿，`finalReply` 存最终文本，`safetyAction` 记 `GROUNDING_FALLBACK` / `GROUNDING_SAFE_REPLY` / `CAPABILITY_FALLBACK`（命名 P14，PENDING，阻塞编码：否）。
- SSE 顺序：`progress*` → `replace` → `done`。
- 历史兼容：旧消息为 FAILED + GROUNDING_FAIL，前端显示通用文案。

### 10.5 1-B 测试

G1～G27（目标计算，逐例对照前端）与 D1～D11（降级状态机）的内容与上一轮相同，完整列表见附录 D。

---

## 11. 测试矩阵

图例：U = 单元测试，C = 并发测试，I = 本地 HTTP 集成测试，M = 手工回归。

### 11.1 契约与并发测试（A0；PoC 已 VERIFIED，正式测试 DESIGNED）

| # | 内容 | 类型 | PoC |
| --- | --- | --- | --- |
| K1 | `tools` 与 `toolProvider` 互斥 | U | R2 |
| K2 | 规格的 name 与 description | U | R3 |
| K3 | `DefaultToolExecutor` 吞异常、空参数行为 | U | R4 |
| K4 | `provideTools` 时机 | U | R5 |
| K5 | 执行器每次新建、可回收 | U | R6 |
| K6 | **B 端并发**：同一 AiServices，两组不同 tenantId / staffId / peopleId / traceId | C | R7 |
| K7 | **C 端并发**：两组不同 accountId / peopleId | C | R7 |
| K8 | `@MemoryId` 通道并发 | C | R7b |
| K9 | 自定义执行器异常原样穿出 | U | R8 |
| K10 | 隐藏工具在 LangChain4j 内部会触发 NPE（记录现状，用于说明 K19 的必要性） | U | R9 |
| K11 | `ToolProvider` 失败关闭 | U | R9b |
| K12 | 多工具依次执行 | U | R10 |
| K13 | 监听器线程、`attributes`、吞异常 | I | R11 |
| K14 | 重试只计 1 次 | I | R12 |
| K15 | 来源标注 | I | R13 |
| K16 | ThreadLocal 不跨异步线程 | U | R16 |
| K17 | Planner 包装：请求前强制、缺上下文失败关闭 | U | R17 |
| K18 | 工具循环上限 100（PoC 调试中实际触发过） | U | 调试中观察 |
| K19 | Planner 包装白名单：`TOOL_NOT_FOUND`、`TOOL_NOT_ALLOWED`，工具未执行 | U | R18 |
| K20 | Planner 包装与真实 `OpenAiChatModel`（本地 HTTP 假服务）组合 | I | 待 A0 |

### 11.2 Harness 单元测试（DESIGNED）

| # | 内容 |
| --- | --- |
| H1 | V1～V12 各有一个违反用例；V10 覆盖有参、返回非 String、static |
| H2 | `AgentToolPolicy`：B 机构会话、B 选患者无图、B 选患者带图、C 在管、C 自用、角色表（默认表全开、自定义表收敛） |
| H3 | 前置条件拒绝：返回原文、不计 `toolCalls` |
| H4 | 参数：`{}` 与空串执行；带字段拒绝 |
| H5 | 去重：命中；失败不缓存；`NONE` 重复执行；重入拒绝；命中不计次数；指纹包含 peopleId |
| H6 | 预算：轮数、Planner 请求（含最终回答）、`toolCalls` 口径、截止时间（工具执行中到达）、`clientGone`（断开后拒绝新 Planner 与**任意**新工具含 `READ_ONLY`；多工具响应中后续工具被拒；已启动工具继续）、`enforce=false` |
| H7 | `AgentErrors`：四类异常的解包与分类；SQL、路径、堆栈片段被拦下；合法业务消息保留 |
| H8 | 上下文缺失与不符：B 不回落问答；C 不调模型 |
| H9 | 监听器计数比对告警 |
| H10 | 普通业务日志：无完整堆栈、无未脱敏 message、无手机号 / 身份证 / 健康数据 / SQL 参数 / API Key / 内部路径；完整堆栈仅出现在受控 logger |
| H11 | V13～V16 |
| H12 | `StaffReplyStatusRule`：命中样例被替换；对现有状态的描述不误伤；结构化回复不经过规则；handler 模板含「草稿」「核对」等状态词 |
| H13 | `SseChannel`：timeout、completion、error、发送失败四种情况的 `closeReason`；断开后拒绝新 Planner 与任意新工具（含 READ_ONLY）；已启动工具继续并记 `afterClientGone` |

### 11.3 回归（M 为主）

**B 端**：

| # | 场景 | 期望 |
| --- | --- | --- |
| B1 | 机构会话 | 工具集中无需患者工具 |
| B2 | 机构会话要求生成方案 | 模型拿不到方案工具（白名单）；网关改写兜底 |
| B3 | 建档 | 不落库 |
| B4 | 整理聊天记录 | 核对卡一致 |
| B5 | 生成方案 | 草稿写入；超过截止时间时返回卡片 |
| B6 | 两种芯片 | 经执行器 |
| B7 | 修订方案（有 / 无草稿） | 一致 |
| B8 | 带图软入口 | 扣一次配额 |
| B9 | 识单三种 | 一致 |
| B10 | 业务问答（三条路径） | 一致 |
| B11 | 工具抛未知异常 / 403 / 带配置信息的业务异常 / 普通业务异常 | 通用 / 无权限 / 通用 / 原文 |
| B12 | 生成方案时 SSE 超时 | 后台完成；刷新可见；日志带 `afterClientGone` |
| B13 | 模型声称「已为你生成方案」但实际没有调用工具 | 被替换为固定文案 |
| B14 | 回滚开关全关 | 与改造前一致 |
| B15 | 未配置模型 Key | 正常启动 |

**C 端**：

| # | 场景 | 期望 |
| --- | --- | --- |
| C1 | 问体征 | 预取经执行器；模型重复调用命中缓存 |
| C2 | 自用用户问目标 | 「未入组」说明 |
| C3 | 问能力 | 一致 |
| C4 | 诊断 / 改药禁句 | 拦截 |
| C5 | 每日上限 | 一致 |
| C6 | 未配置模型 Key | `runFallback` 经执行器 |

**横切**：

| # | 场景 | 期望 |
| --- | --- | --- |
| X1 | 驾驶舱简报、画像、随访小结、饮食识别 | 行为不变，标 `GENERAL_LLM` |
| X2 | 旧 C 端 `/agent/chat` | 不变 |
| X3 | 现有测试 | 全部通过 |

---

## 12. 实施顺序与回滚（DESIGNED）

```mermaid
flowchart LR
    A0 --> A1 --> A2 --> A3 --> A4 --> A5 --> A8
    A3 --> A6 --> A8
    A1 --> A7 --> A8
    A8 -. 单独审批 .-> B1 --> B2 --> B3 --> B4
```

| 步骤 | 行为变化 | 回滚 |
| --- | --- | --- |
| A0 | 无 | 删除测试 |
| A1 | 无（上下文、日志） | 回退提交 |
| A2 | 无（校验与注册表） | 回退提交；`registry-validate=false` 让校验只记录 |
| A3 | 直接调用改走执行器 | `healix.agent.harness.invoker=false` |
| A4 | `toolProvider`、`@MemoryId`、Planner 包装（白名单 + 计数） | `healix.agent.harness.tool-provider=false`：恢复 `.tools(bean)`，不套包装 |
| A5 | 强制生效 | `healix.agent.harness.enforce=false` |
| A6 | 错误文案；B 端状态约束 | 文案回退提交；`healix.agent.harness.staff-reply-rule=false` |
| A7 | 断开后不启动任何新工具（含 READ_ONLY）且不发新 Planner；方案 R：启动前提示 + 前端收尾 + 刷新入口 | `healix.agent.harness.client-gone-guard=false`；前端回退提交 |
| B1～B4 | 见 1-B | `healix.agent.patient.grounding-fallback=false`；其余回退提交 |

---

## 13. 是否具备编码条件

**A0～A6**：具备。前提是第 14 节中「阻塞编码：是」的项都没有落在这些步骤上：

- A2 的角色表默认全开，P15 不阻塞。
- A6 的词表与误判样例集在 A6 开始前定稿即可。

**A7**：P3 已定为方案 R，可与 A0～A6 顺序衔接实施（不阻塞 A0～A6）。

**A8**：随前面各步完成。

**1-B**：1-A 回归通过后单独审批；P11 阻塞 1-B。

---

## 14. 未解决项汇总

| # | 项 | 状态 | 阻塞编码 |
| --- | --- | --- | --- |
| U1 | ~~P3~~ 已定为方案 R（见 0.2、6.6） | 已决 | 否 |
| U2 | P11：公斤差额的措辞、维持目标是否展示 | PENDING | **是（仅 1-B）** |
| U3 | P6：安全消息词表；是否附 traceId 短编号 | PENDING | 否（A6 前定） |
| U4 | `ACTION_CLAIM` 词表与误判样例集 | PENDING | 否（A6 前定） |
| U5 | P15：B 端角色收敛表（默认全开） | PENDING | 否 |
| U6 | P7：识单失败文案的源头修改 | PENDING | 否 |
| U7 | P8：日志格式加 traceId | PENDING | 否 |
| U8 | P12：区间与其他指标的口径、单位换算 | PENDING | 否（确认前不派生） |
| U9 | P14：新 `safetyAction` 命名 | PENDING | 否 |
| U10 | 三个读服务内部无写入（`SAME_TURN` 的前提） | TODO | 否（A5 开启前核完） |
| U11 | 报告生成参数与配额；识单图片清理 | TODO | 否 |
| U12 | `CockpitView.vue` 对 `result` 与流结束的处理 | TODO | 否（A6 / A7 前核完） |
| U13 | Tomcat 异步超时的计时方式 | TODO | 否 |
| U14 | `summarizeOwned` 的 latest 是否受 7 天窗口限制 | TODO | 否（1-B 前） |
| U15 | 识图客户端超时值 | TODO | 否 |
| U16 | 工具耗时分布 p50 / p95 | TODO（A1 后统计） | 否 |
| R1 | 工具内部 LLM 只能软限制 | RISK | 否 |
| R2 | 已开始的写入无法撤销 | RISK | 否 |
| R3 | 断开检测有延迟 | RISK | 否 |
| R4 | 跨执行重复生成草稿（与现状相同） | RISK | 否 |
| R5 | PoC 的 jackson 版本可能与项目不同 | RISK | 否（A0 消除） |
| R6 | `ACTION_CLAIM` 存在误判 / 漏判 | RISK | 否 |

---

## 附录 A　源码依据索引

LangChain4j 0.35.0：

| 结论 | 位置 |
| --- | --- |
| `toolProvider` 每次调用、局部变量 | `DefaultAiServices` 176～187 |
| `@MemoryId` | 125、135 |
| 工具循环上限 100 | 63、236～242 |
| 执行器表无判空、无 try / catch | 258～275 |
| 模型调用方式 | 225～228 |
| `DefaultToolExecutor` 吞异常、`prepareArguments` 包内可见 | 71～79、96 |
| `OpenAiChatModel` 监听器 | 239～297 |
| `OpenAiStreamingChatModel` 监听器 | 195～269 |

项目代码依据见正文各处行号。前端依据：

- `frontend-admin/src/shared/AgentDrawer.vue` 206～253（结果覆盖）、440～453（流结束处理）；
- `frontend-admin/src/shared/agent-stream.ts` 172～217（事件分发）；
- `frontend-user/src/views/health-hub/planProgress.ts`。

## 附录 B　PoC 运行结果（2026-12-02，JDK 21，LangChain4j 0.35.0）

原始输出在 `/tmp/healix-poc/run.log`，以下为逐行摘录，个别行的括号说明有删减。R4b、R4c 的 `orgBrief:NULL` 表示方法已正常执行，只是该用例没有绑定上下文。

```text
PASS R2   tools + toolProvider 构建报错: IllegalArgumentException: Either the tools or the tool provider can be configured, but not both!
PASS R1   ToolProvider / ToolProviderResult.builder().addAll / AiServices.toolProvider 按 0.35.0 编译并构建成功
PASS R3   toolSpecificationFrom: name=orgBrief description=机构摘要 params=null
PASS R4a  arguments="{}" 正常执行无参方法
PASS R4b  arguments="" → orgBrief:NULL
PASS R4c  arguments=null → orgBrief:NULL
PASS R4d  方法抛异常时 DefaultToolExecutor 不抛出，返回值="内部细节: jdbc://secret-host"
PASS R5a  provideTools 每次 handle 恰好调用 1 次
PASS R5b  provideTools 先于第一次模型请求
PASS R5c  provideTools 在调用 handle 的线程执行
PASS R6a  两次 handle 的 ToolExecutor 实例互不相同
PASS R6b  handle 返回后上下文可被回收
PASS R7   单例 B/C AiServices，32 线程并发 400 次：工具集错误=0，工具读到他人上下文=0，回答串号=0，ThreadLocal 残留=0
PASS R7b  @MemoryId 显式传 executionId（未配置 ChatMemory）：并发 400 次串号=0，memoryId 不符=0
PASS R8   自定义 ToolExecutor 抛出的异常原样穿出 handle（同一实例）
PASS R9   模型请求被隐藏的工具 → java.lang.NullPointerException
PASS R9b  ToolProvider 抛出的异常穿出 handle，且模型一次都没被调用
PASS R10  一次响应两个工具调用按顺序、在调用线程依次执行
PASS R11a OpenAiChatModel：onRequest 在调用线程；onResponse 能读到 attributes
PASS R11b 监听器 onRequest 抛异常时模型调用照常返回
PASS R12  maxRetries=3、前两次 500：HTTP 请求 3 次，onRequest 1 次
PASS R11c 流式：onRequest 在调用线程；onNext / onResponse 在 OkHttp 线程且 ThreadLocal 为空，attributes 中 traceId 可读
PASS R13  同一模型实例与监听器：来源依次为 AGENT_PLANNER、TOOL_LLM_TEXT、AGENT_PLANNER
PASS R13b 不标注来源时，3 次请求在监听器中无法区分
PASS R16  ThreadLocal 不跨 CompletableFuture 异步线程
PASS R17a Planner 包装在第 4 次请求发出前抛出：实际 Planner 请求=3，已执行工具=3
PASS R17b 正常流程（1 轮工具 + 1 次最终回答）计数=2
PASS R17c Planner 包装取不到执行上下文时抛出，底层模型调用数=0
PASS R18-TOOL_NOT_ALLOWED  模型请求 generateCarePlan → 包装抛出 TOOL_NOT_ALLOWED（不是 NPE），工具执行次数=0
PASS R18-TOOL_NOT_FOUND  模型请求 deleteAllData → 包装抛出 TOOL_NOT_FOUND（不是 NPE），工具执行次数=0
PASS R18-ALLOWED  允许的工具正常执行并返回最终回答，工具执行次数=1
TOTAL failures=0
```

## 附录 C　前置条件提示原文（VERIFIED（阅读））

| toolCode | 缺患者 | 缺图 |
| --- | --- | --- |
| `extractChatRecords` | ERROR: 未选患者，不能整理记录。若是新患者建档请改用 createArchiveDraft。 | — |
| `generateCarePlan` | ERROR: 未选患者，不能生成方案。 | — |
| `reviseCarePlan` / `carePlanFromChip` | ERROR: 未选患者，不能修订方案。 | — |
| 点评 3 个 | ERROR: 未选患者，不能写报告点评。 | — |
| `ocrLab` / `ocrExam` / `ocrMed` | ERROR: 未选患者，不能识别单据。 | ERROR: 当前消息没有图片。请让用户上传后再识别。 |
| `ocrAutoClassify` | ERROR: 未选患者，不能识别单据。 | ERROR: 当前消息没有图片。 |
| `patientContext` | 当前是机构会话，没有焦点患者。 | — |

## 附录 D　1-B 测试用例

**目标计算**（B = 基线，T = 目标，C = 当前值）：

| # | 输入 | 期望 | 与前端 |
| --- | --- | --- | --- |
| G1 | 减重 B=80 T=75 C=78 | LOSE，remaining=3.0，pct=40 | 一致 |
| G2 | C=74.6 | reached，pct=100 | 一致 |
| G3 | C=81 | remaining=6.0，pct=0 | 一致 |
| G4 | 增重 B=50 T=55 C=52 | GAIN，remaining=3.0，pct=40 | 一致 |
| G5 | C=55.2 | reached，pct=100 | 一致 |
| G6 | 维持 B=60 T=60 C=60.9 | drift=0.9，不输出 pct | 前端 75（差异） |
| G7 | B=60 T=60.04 | MAINTAIN | 一致 |
| G8 | B=80 T=79.94 | LOSE | 一致 |
| G9 | B=80 T=79.9 C=79.95 | pct=50 | 一致 |
| G10 | B=80 T=75 C=77.25 | remaining=2.3，pct=55 | 一致 |
| G11 | B=80 T=70 C=79.95 | pct=1 | 前端可能为 0（差异） |
| G12～G14 | 缺基线 / `NEEDS_DATA` / `NEEDS_BASELINE` | missing=缺少阶段基线 | 「监测中」 |
| G15 | 缺当前值 | missing=近期没有体重记录 | 「监测中」 |
| G16 | 当前值 20 天前 | 不计算 | 前端仍计算（差异） |
| G17 | 正好 14 天前 | 计算 | 一致 |
| G18 | 未来时间 | missing=记录时间异常 | 差异 |
| G19 | 斤 vs kg | missing=单位不一致 | 差异 |
| G20 | 公斤 vs kg | 计算 | 一致 |
| G21 | 区间 | 只输出 min / max / current | 「监测中」 |
| G22 | 血压 | 只输出目标与当前 | — |
| G23 | 行为目标 | 只输出 name | — |
| G24 | `pendingDoctorConfirm` | 不输出数值 | — |
| G25 | 交换顺序 | factId 不变 | — |
| G26 | 无 goalId | 用 `goalMatchKey` | — |
| G27 | `items:[]` + `goalSummary` | `goals.summary` | — |

**降级状态机**：

| # | 场景 | 期望 |
| --- | --- | --- |
| D1 | 原稿通过 | COMPLETED，replace → done |
| D2 | 有相关事实 | COMPLETED，事实说明，`GROUNDING_FALLBACK` |
| D3 | 相关切片全为空 | COMPLETED，安全文案 |
| D4 | 事实与本轮工具无关 | 安全文案 |
| D5 | 事实说明含禁句（测试桩） | 安全文案 |
| D6 | 安全文案常量 | 通过 validate |
| D7 | 能力兜底文案（在管 / 自用） | 通过 validate |
| D8 | 诊断 / 改药禁句 | BLOCKED |
| D9 | SSE 顺序 | replace → done，没有 error |
| D10 | 历史 FAILED 消息 | 通用文案 |
| D11 | 审计 | `draftReply` / `finalReply` / `safetyAction` 正确 |
