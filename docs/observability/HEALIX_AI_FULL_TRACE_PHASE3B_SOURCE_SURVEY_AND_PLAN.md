# Healix AI Observability Phase 3-B — 源码接线盘点与实施方案

| 项 | 内容 |
| --- | --- |
| 阶段 | **Phase 3-B Survey** |
| 状态 | **FINAL_REVIEW_REVISION — AWAITING SIGN-OFF** |
| 交付标记 | **Phase 3-B Survey Final Revision COMPLETE — STOP** |
| 日期 | 2026-12-04（初稿）；评审修订；**最终修订 2026-12-04** |
| 类型 | 源码只读盘点 + 架构设计 + 分批实施计划 + 架构评审定向修订 |
| 编码 | **禁止；本次零生产/测试代码改动** |
| 基线 | ADR v0.1 SIGNED；Phase 3-A Batch 1-A～1-D ACCEPTED（1-C WITH WARNINGS） |

Phase 3-A 已签收的 Full Trace 接口、数据模型与状态契约 **全部保持不变**。若接线发现缺口，列为架构问题，**不得擅自改 3-A API**。  
**本轮文档修订完成 ≠ Phase 3-B Survey 已签收；≠ 授权启动 3-B.0/3-B.1。**

---

## 0. 架构评审修订记录

### 0.1 首轮 R1～R7

| 修订项 | 处理结果 | 落点 |
| --- | --- | --- |
| **R1** 成功明细采样 vs ADR D1/D2 | **已修订（FINAL 维持）**：`NOT_SAMPLED`≠完整；Span≠明细 Evidence；**3-B.0** 前置；策略变更前禁止成功路径 COMPLETE | §3.1、§11.0、§17 |
| **R2** TraceScope 创建/线程绑定 | **已修订 → 见 R2-FINAL** | §17.R2 |
| **R3** 防止虚假 COMPLETE | **已修订 → 见 R3-FINAL** | §17.R3 |
| **R4** Staff open 前拒绝 | **已修订（FINAL 维持）** | §17.R4、§11.5 |
| **R5** Queue Drop 归属 | **已修订（FINAL 维持）** | §17.R5 |
| **R6** Writer 不确定性 | **已修订 → 见 R6-FINAL** | §17.R6、§9 A3 |
| **R7** Ledger 容量与生命周期 | **已修订 → 见 R7-FINAL** | §17.R7 |

### 0.2 最终轮 FINAL

| 修订项 | 处理结果 | 落点 |
| --- | --- | --- |
| **R2-FINAL** | 区分生产 Sidecar `TraceBuffer` vs **拟新增** Bridge-owned Full Trace TraceBuffer；明确与 Ledger 职责；Root Span 跨线程关闭规则；PV 不升格 | §17.R2、§1.1 |
| **R3-FINAL** | `collectionProfile`≠完整性结论；**唯一对外权威**为 Bridge 门禁后状态；fail-closed；禁止泄露不合格 COMPLETE；A7 维持 | §17.R3 |
| **R6-FINAL** | 删除「启发式映射」；`NOT_SAMPLED` 与 `NOT_EXECUTED` 分立；批写粒度与 `ALREADY_COMMITTED` 证据条件 | §9 A3、§17.R6 |
| **R7-FINAL** | 双容器协调；容量耗尽语义；活跃 Trace 不得静默驱逐；PV-4 不编造数字 | §17.R7 |

原始源码证据保留在 §2～§9；推测一律标 **PENDING_VERIFICATION**，不升格为事实。

---

## 1. 盘点范围

| 域 | 主要路径 |
| --- | --- |
| Observation Kernel | `health-agent/.../observation/ObservationKernel.java` 及 Limits/Counters/Queues |
| Pipeline / Sidecar / Runtime | `health-app/.../obs/ObservationPipeline.java`、`obs/sidecar/*`、`NeverSampleSuccessDetails` |
| Full Trace 内核（已签收） | `health-agent/.../observation/fulltrace/*` |
| Patient | `PatientAssistantFacade`、`PatientReActRunner`、`AssistantInputGuard`、`AssistantReplyGuard` |
| Staff | `StaffAgentGateway`、`StaffReActRunner`、`StaffReplyStatusRule`、`AiUsageGuard` |
| Model / Tool / Context | `AgentModelTraceListener`、`AgentToolInvoker`、`AgentExecutionContext`、`AgentExecutionLog*` |
| Writer | `ObsCoreTxnWriter`、`PendingCoreTxnHandler`、`ObsDetailBatchWriter`、`BatchingDetailSink` |

### 1.1 结构分层（事实 vs 设计，R2-FINAL）

| 层级 | 结构 | 性质 |
| --- | --- | --- |
| **当前生产已存在** | `AgentExecutionContext` REGISTRY + `CURRENT` ThreadLocal + MDC；`ObservationSidecar` 内部 `ConcurrentMap<String, TraceBuffer>`（身份/token/openModelCalls/`detailSampled` 等，**无** rootSpanId/parentSpanId/`collectionProfile`）；`ObservationPipeline`/`Kernel`/Writers | **事实**（源码） |
| **Phase 3-A 已实现** | `TraceContext` / `TraceSnapshot` / `SpanHandle` / `TraceScopeManager` / `CompletenessLedger` / `TraceCompletenessView`（`fulltrace` 包；未接生产） | **事实**（已签收） |
| **Phase 3-B 拟新增** | Bridge-owned **Full Trace TraceBuffer**（跨线程 Trace/Span/Parent/Profile 上下文）；Bridge 完整性门禁与双容器协调；Sidecar↔Ledger/Scope 接线 | **设计方案，非现有生产实现** |

工作区：Survey/修订前后顶层 `git status --short` ≈ **47** 行；全程只读设计文档；未改生产/测试代码。

---



## 2. 当前生产链路架构图

```text
PatientAssistantFacade.send* / StaffAgentGateway.streamChat|doChat
        │
        ▼
AgentExecutionContext.open  ──► REQUEST_RECEIVED (AgentExecutionLog)
        │  REGISTRY + ThreadLocal CURRENT + MDC(traceId/executionId/agentType)
        │
        ├─ Patient: InputGuard → PatientReActRunner → ReplyGuard → close*
        └─ Staff:   AiUsageGuard → StaffReActRunner → StaffReplyStatusRule(文本) → close*
                │
                ├─ AgentModelTraceListener (ChatModelListener)
                │     current()==null → 丢弃记账（不伪造）
                │     MODEL_REQUEST / MODEL_RESPONSE / MODEL_ERROR
                │
                └─ AgentToolInvoker
                      ToolCallSpan(业务计时) + TOOL_CALL_STARTED/COMPLETED/FAILED/REJECTED
        │
        ▼ close() → EXECUTION_COMPLETED | EXECUTION_FAILED
        │  (SSE 断连路径另发 SSE_CLOSED，见 §6)
        ▼
AgentExecutionLog ──observer──► ObservationSidecar
        │  白名单事件；异常一律吞掉（safeOffer）
        ▼
ObservationPipeline
   offerCore / offerSuccessDetail / offerKeepDetail
        │
        ▼
ObservationKernel（三队列 + 暂存 + 双闸门 + 300s 窗）
        │ tick()
        ├─ PendingCoreTxnHandler → ObsCoreTxnWriter → Header COMMITTED|FAILED
        └─ BatchingDetailSink → ObsDetailBatchWriter → 明细批写
                 （仅 phase==COMMITTED 后 flush；成功采样当前恒为 false）
```

**关键事实：Full Trace（`TraceScopeManager` / `CompletenessLedger`）尚未接入上述任何生产路径。**  
Phase 3-A 内核仅存在于 `fulltrace` 包与单测/集成测；与 Sidecar **零耦合**（Batch 1-D WARNING 已确认：调用方须显式编排）。

---

## 3. 成功请求明细为何被「关闭」？

### 证据

1. `ObservationRuntime.bootstrap`（`health-app/.../obs/sidecar/ObservationRuntime.java` ~L117–120）硬编码：

   ```text
   DetailSampleStrategy sampleStrategy = NeverSampleSuccessDetails.INSTANCE;
   ```

2. `NeverSampleSuccessDetails.sampleSuccessDetail` **恒返回 `false`**（`NeverSampleSuccessDetails.java` L17–19）。注释写明：稳定抽样哈希算法未确认，本批不得擅自选定。

3. `ObservationKernel.offerSuccessDetail`（L133–144）：策略未抽中 → `QueueOfferResult.notSampled()`，**不入 sample 队列**。

4. Sidecar 成功 Model/Tool 走 `offerSuccess` → `pipeline.offerSuccessDetail`（`ObservationSidecar.java` L425–429）；失败/拒绝/错误走 `offerKeep` → keep 队列（仍可能落库）。

### 结论（现行行为）

| 请求类型 | Header（core） | 成功明细（sample） | 失败/拒绝/错误明细（keep） |
| --- | --- | --- | --- |
| 业务成功且执行 close | 终态仍可 `offerCore` | **不采样、不入队** | 通常无 |
| 业务失败 / Tool FAILED / MODEL_ERROR / REJECTED | 可 `offerCore` | — | **可入 keep 并在 Header COMMITTED 后写库** |

因此 Ops/查询侧看到「成功 Trace 几乎无 Model/Tool 明细」是 **现行契约行为**，不是偶然 bug。

### 3.1 与 ADR D1/D2 的冲突及修订结论（R1）

**ADR D1（ACCEPTED）**：成功/失败请求均不「主动采样」意义上的降采样——符合白名单事件均应尝试进入观测链路；并明确区分：全量采集策略 ≠ 入队成功率 ≠ 明细持久化成功率 ≠ Trace 完整性。

**ADR D2（ACCEPTED）**：`COMPLETE` 要求全部**适用预期**均有**成功证据**，且无未解决丢弃/未闭合/写失败/写不确定/上下文丢失/账本丢失；明细未完成（含 `DETAILS_PENDING`）→ 不得 COMPLETE；禁止用单次异步成功或仅 Header COMMITTED 推断完整。

| 规则（修订后强制） | 说明 |
| --- | --- |
| 适用预期含成功 Model/Tool 明细持久化时 | 缺少**持久化成功 Evidence** → **不得 COMPLETE** |
| Span 关闭 Evidence | **不得替代**明细持久化 Evidence（进程内 Span CLOSED ≠ DB 明细 WRITTEN） |
| `NOT_SAMPLED` | **仅表示未进入 sample 队列**；**不得**解释为「已完整采集」或成功 Evidence |
| 策略变更 | 列为独立前置工作包 **Phase 3-B.0**（设计 + 授权）；与 Span/Ledger 接线解耦 |
| 3-B.0 完成前的完整性限制 | 成功路径上凡将「成功明细持久化」列入适用 Expect 的 Trace：**最高 PARTIAL**（或因策略显式排除该 Expect 类别——见 R3，排除须在 `collectionProfile` 中显式声明，且此时**不得宣称 Full Trace COMPLETE 语义已达成**） |

**不得**在未完成 3-B.0 的情况下，通过「不登记明细 Expect」假装可 COMPLETE（见 R3）。

---

## 4. Patient 执行链路

### 入口

| 步骤 | 位置 | 证据 |
| --- | --- | --- |
| 打开执行 | `PatientAssistantFacade` ~L243–260 | `AgentExecutionContext.builder().agentType(PATIENT)` → `open` |
| 工具策略 | ~L273–275 | `toolPolicy.resolve` → `replaceAllowedTools` |
| 输入 Guard | ~L276–308 | `AssistantInputGuard.check`；阻断则 `EARLY_RETURN` close |
| ReAct | ~L347–356 | `patientReActRunner.run(...)` |
| 回复 Guard | ~L364–384 | `AssistantReplyGuard.validate`；`PHRASE_BLOCK` 可改写/阻断 |
| 正常/失败 close | `closePatientExecution` ~L486–499 | `COMPLETED`/`FAILED`/`CLIENT_GONE`/`SSE_TIMEOUT`/`DEADLINE` |
| finally 兜底 | ~L480–482 | 未 close 则 `FAILED` |

### 特点（相对 Staff）

- 有 **内容向** Input/Reply Guard（禁词/SafetyValidator）。
- Guard **不写** `AgentExecutionLog`（`*Guard.java` 无 `AgentExecutionLog` 调用）→ Sidecar **看不到** Guard 事件。
- Guard 结果进会话 audit（`safetyAction`）与消息状态（`BLOCKED`），属业务侧，非 obs_*。
- Streaming：可选 `SseEmitter`；`clientGone` / `closeReason` 注入 builder；progress 经 `attachProgressEmitter`。

---

## 5. Staff 执行链路

### 入口

| 步骤 | 位置 | 证据 |
| --- | --- | --- |
| 流式入口 | `StaffAgentGateway.streamChat` L80–91 | 包一层 try/catch，错误仍 emit error+done |
| 配额 Guard | `doChat` L111 | `AiUsageGuard.check`（功能开关/月配额）— **非内容安全 Guard** |
| 打开执行 | L137–144 | `agentType=CARE_COPILOT` → `open` |
| ReAct | L157 | `staffReActRunner.run` |
| 回复规则 | `StaffReActRunner` ~L229 | `StaffReplyStatusRule.apply(reply)` — **纯文本改写**，防「已提交」类虚假状态话术 |
| close | `closeExecution` L262–279 | 与 Patient 类似的 clientGone/deadline 分支 |

### 与 Patient 的真实差异（不得假设对等）

| 维度 | Patient | Staff |
| --- | --- | --- |
| agentType | `PATIENT` | `CARE_COPILOT` |
| 内容 Input Guard | `AssistantInputGuard` | **无**对等组件 |
| 内容 Reply Guard | `AssistantReplyGuard` | **无**；仅有 `StaffReplyStatusRule` 文本规则 |
| 配额 | `AiUsageGuard` + dailyCap（Patient 路径内） | `AiUsageGuard`（入口） |
| 归属字段 | Sidecar：`peopleId` | Sidecar：`sessionTenantId`/`orgId`（Care Copilot 规则） |
| 流式 API | SseEmitter map events | `Consumer<AgentStreamEvent>` |

**不得**为统一观测虚构 Staff Input/Reply Guard 事件。

---

## 6. Model / Tool / Guard / Streaming 事件链路

### 6.1 Model

| 事件 | 生产 | Sidecar | 备注 |
| --- | --- | --- | --- |
| `MODEL_REQUEST` | `AgentExecutionContext.recordModelRequest` ← `AgentModelTraceListener.onRequest` | 缓冲 openModelCalls | `current()==null` 则 Listener **直接 return**，Sidecar 也不伪造 |
| `MODEL_RESPONSE` | `recordModelResponse` ← `onResponse` | `offerSuccess`（当前永不入 sample） | Token 只透传 in/out；**不填 total**；`tokenComplete=false` |
| `MODEL_ERROR` | `recordModelError` ← `onError` | `offerKeep` | |

多次调用：Sidecar 用 `openModelCalls` 队列按 `source` 匹配；匹配失败则新 UUID `modelCallId`。

### 6.2 Tool

| 事件 | 生产 | Sidecar |
| --- | --- | --- |
| `TOOL_CALL_STARTED` | `beginToolCall` | **忽略**（default 分支） |
| `TOOL_CALL_COMPLETED` / `FAILED` | `completeToolCall` | `onToolFinished` → success→offerSuccess / else→offerKeep |
| `TOOL_CALL_REJECTED` | `recordToolRejected` | `offerKeep` status=REJECTED |
| `TOOL_CALL_DEDUPED` / `REENTRANT` | 有日志 | **忽略** |

**业务 `ToolCallSpan`**（`AgentExecutionContext` record）：toolCode/via/effect/round/startedAtMs/toolCallId；**无** `spanId`/`parentSpanId`。  
**观测 `SpanHandle`**（Phase 3-A）：独立生命周期；**禁止**复用 `ToolCallSpan`。

并行：`AgentToolInvoker.invokeAll`（L113–126）为 **顺序 for 循环**，非线程池并行。  
LangChain4j `ToolExecutor` 路径（`AgentRuntimeToolProvider`）亦未见显式并行编排。  
→ **当前生产默认顺序 Tool**；「并行 Tool 隔离」能力由 3-A Scope/Snapshot **预备**，真实并行执行器改造属后续批次（DEFERRED / PENDING_VERIFICATION：若他处存在未检索到的并行入口，须再核）。

### 6.3 Guard

| Guard | 位置 | 是否适合观测事件 | 风险 |
| --- | --- | --- | --- |
| `AssistantInputGuard` | Patient open 后、ReAct 前 | 适合：真实决策时登记 Expect/Evidence（仅发生时） | 勿在未调用时造事件；勿与 audit 双计混乱 |
| `AssistantReplyGuard` | Patient ReAct 后 | 适合：outcome/safetyAction | 能力说明 PHRASE_BLOCK 回落路径勿标虚假「安全拦截」 |
| `AiUsageGuard` | Patient/Staff 配额 | 可选：配额拒绝是业务前置，非 Trace Span 树核心 | 与内容 Guard 分类不同 |
| `StaffReplyStatusRule` | Staff 回复后处理 | **弱**：文本改写规则，非决策 Guard | **不要**登记为 Guard Span；可作 EVENT 说明「rewritten」若产品需要 |
| 独立 Tool/Output Guard | — | **未发现** | — |

### 6.4 Streaming / 终态

| 信号 | 触发 | Sidecar |
| --- | --- | --- |
| `SSE_CLOSED` | `markClientGoneUnlocked`（`AgentExecutionContext` ~L483–491） | **忽略** |
| `EXECUTION_COMPLETED` / `FAILED` | `close` ~L244–248 | `onExecutionFinished` → `offerCore`（+ FAILED 时 error detail keep） |
| 用户取消 / 连接断开 | clientGone 信号 → close 时改写为 `CLIENT_GONE`/`SSE_TIMEOUT` | 反映在 Header terminal（`TerminalStatusCalculator`） |
| Deadline | close 时若 `COMPLETED` 且 past deadline → `DEADLINE` | 同上 |

**硬规则（ADR）：不得把 SSE 关闭直接解释为业务成功。**  
现网：`SSE_CLOSED` 仅观测连接；业务终态仍以 `close(reason)` 的 EXECUTION_* 为准。Full Trace 接线时应：

- Snapshot 在可能切线程的 progress/SSE 边界显式传递；
- Ledger：`CONTEXT_LOST` / `CLIENT_GONE` 类原因与 COMPLETE 禁止项对齐；
- 扩 Sidecar 白名单消费 `SSE_CLOSED` 仅作为 **完整性/连接证据**，不映射 SUCCESS。

---

## 7. Writer 与持久化链路

```text
EXECUTION_* → Sidecar.offerCore → PendingCoreTxnHandler.registerPending
     → kernel.offerCore → tick → txnHandler.apply
     → ObsCoreTxnWriter.commit → COMMITTED_NEW | ALREADY_COMMITTED | FAILED

明细：registry.register(payload) + offer*Detail
     → kernel acceptDetail：仅 COMMITTED 时 detailSink.insert
     → BatchingDetailSink 缓冲 → ObsDetailBatchWriter.writeAll
     → shutdown：丢弃未刷库缓冲（SHUTDOWN_DISCARD 计数），不补头
```

### 能可靠反馈 Ledger 的位置（设计目标，**现网尚未接 Ledger**）

| 位置 | 可提供的证据 | 现状缺口 |
| --- | --- | --- |
| `QueueOfferResult`（Sidecar offer 返回） | ACCEPTED / FULL / NOT_SAMPLED / SHUTDOWN | Sidecar `safeOffer` **丢弃返回值**（仅计 offerFailures） |
| `ObsCoreTxnWriter.commit` 返回值 | COMMITTED_* / FAILED | 经 Kernel `onCommitted`/`onFailed`；**无** per-trace 回调给 Ledger；**无** `UNCERTAIN` 枚举 |
| `ObsDetailBatchWriter.writeAll` / 逐行失败 | 成功条数 / write_fail | `BatchingDetailSink.flushDue` **忽略**返回值；无 per-detail 成功回调 |
| Kernel `discardStaged` / queue full | 丢弃原因计数 | 进程级 counters；**无**强制带 traceId 回写 Ledger |
| `BatchingDetailSink.shutdown` | shutdown discard 条数 | 仅计数；开放 Trace 完整性需补 `SHUTDOWN_DISCARD` |

**不得**把 Header COMMITTED 当成明细完成（Kernel 在 COMMITTED 后才 flush staging；批写仍异步）。  
**不得**把 Span CLOSED 当成明细 WRITTEN。  
**不得**把 `NOT_SAMPLED` 当成已完整采集或成功 Evidence。

`WRITE_UNCERTAIN`：现网 Writer API **无**显式 UNCERTAIN 结果（`CoreTxnOutcome` 仅 COMMITTED_NEW / ALREADY_COMMITTED / FAILED）。  
**禁止**适配层启发式映射。仅当存在**源码确认且可测试**的「提交不确定」路径时才可产生 `WRITE_UNCERTAIN`；当前无可靠证据 → 保留 **PV-2**。若需扩展 Writer 结果枚举或回调 → **单独评估并授权**（见 §9 A3、§17.R6）。

---

## 8. 接线矩阵

图例：✅ 已有可用钩子 · ⚠️ 部分/旁路 · ❌ 无 · PV = PENDING_VERIFICATION

| 能力 | Patient 接入点 | Staff 接入点 | 当前状态 | 建议接入位置 | 风险 |
| --- | --- | --- | --- | --- | --- |
| Trace 创建 | `AgentExecutionContext.open`（已生成 traceId） | 同左 | ✅ harness；❌ Full Trace Bridge | Sidecar 事件旁路 → Bridge：`CompletenessLedger.open` + **拟新增** Full Trace TraceBuffer | 勿改 open 业务语义；观测失败须吞掉；容量满见 §17.R7 |
| Root Span | Facade open 后 | Gateway open 后 | ❌ | Bridge：同步窗口创建 Span + Snapshot 入 Buffer；跨线程须 restore 再关闭 | Ledger Evidence ≠ Span 关闭；无法关闭→SPAN_NOT_CLOSED |
| Model Span | `AgentModelTraceListener` / `recordModel*` | 同（共享 Listener） | ⚠️ 有事件无观测 Span | Listener 或 Sidecar MODEL_*：Scope start/end + Expect/Evidence | TL 丢失时不得伪造；与业务计数对齐 |
| Tool Span | `beginToolCall`/`completeToolCall` | 同（共享 Invoker） | ⚠️ ToolCallSpan≠SpanHandle | Invoker 旁路或 Sidecar TOOL_* + 显式 parent Snapshot | 禁止复用 ToolCallSpan；顺序 invokeAll |
| Guard 事件 | Input/Reply Guard 返回点 | **无对等**；AiUsageGuard 可选 | ❌ 无 Harness 事件 | Patient 专用批次：仅真实决策时 ledger EVENT | Staff 勿虚构；重复计 audit 风险 |
| Streaming Snapshot | Facade SSE/progress 线程切点 | Gateway sink/progress | ❌ Full Trace Snapshot 未用 | 切线程前 `captureContext`；子任务 `restoreContext` | 勿靠 TL 自动传播 |
| Span 关闭 | close/finally；Tool complete；Model response/error | 同 | ❌ | 与 endSpan/failSpan + markSpanClosed 成对 | Scope.close 强制 SCOPE_CLOSED；Ledger 仍需 SUCCESS 证据 |
| Expect 登记 | — | — | ❌ 仅单测 | 事件**入队前** expect（ADR） | 与 offer 顺序：expect → offer |
| Evidence 登记 | — | — | ❌ | offer ACCEPTED / Writer 成功 / keep 失败路径 | Sidecar 需保留 QueueOfferResult |
| Ledger reconcile | — | — | ❌ | Header COMMITTED 后 DETAILS_PENDING；明细批写结束 tick reconcile | 封印后不升 COMPLETE |
| 明细持久化反馈 | — | — | ❌ | BatchingDetailSink / BatchWriter 成功失败回调 | 忽略 writeAll 返回值是主缺口 |
| 丢弃反馈 | Kernel counters | 同 | ⚠️ 进程级 | offer FULL / staging overflow / shutdown → markQueueDropped | 无 traceId 的 orphan 丢弃 PV |

---

## 9. 源码证据索引（文件 / 类 / 方法）

| 主题 | 证据 |
| --- | --- |
| 成功明细关闭 | `NeverSampleSuccessDetails#sampleSuccessDetail`；`ObservationRuntime.bootstrap`；`ObservationKernel#offerSuccessDetail` |
| Sidecar 白名单 | `ObservationSidecar#onEvent` switch（无 SSE_CLOSED / TOOL_CALL_STARTED / Guard） |
| Sidecar 吞异常 | `safeOffer`；`onEvent` catch Throwable |
| Pipeline 组装 | `ObservationPipeline` ctor + `tick`/`shutdown` |
| TraceId 生成 | `AgentExecutionContext.open` L123–125 |
| 上下文边界 | REGISTRY + `CURRENT` ThreadLocal + MDC；`find(executionId)` |
| Model TL 丢失 | `AgentModelTraceListener` onRequest/onResponse/onError 首行 `current()==null return`；Sidecar 注释 L42–43 |
| Tool 顺序 | `AgentToolInvoker#invokeAll` for 循环 |
| ToolCallSpan | `AgentExecutionContext#beginToolCall` / record `ToolCallSpan` |
| Patient Guard | `PatientAssistantFacade` L276+、L364+ |
| Staff 差异 | `StaffAgentGateway`；`StaffReplyStatusRule.apply`；无 Input/Reply Guard |
| SSE_CLOSED | `markClientGoneUnlocked` L483–491 |
| EXECUTION_* | `AgentExecutionContext#close` L244–248 |
| Header vs 明细 | `ObservationKernel#onCommitted`→`flushCommitted`；`BatchingDetailSink#insert` |
| Shutdown 丢明细 | `BatchingDetailSink#shutdown` L121–134 |
| Core 结果 | `ObsCoreTxnWriter#commit` → `CoreTxnOutcome` |
| 3-A 内核 | `fulltrace/TraceScopeManager`、`CompletenessLedger`；Batch 1-D 集成测 |

---

## 10. 架构风险（12 项）

1. **TraceId 生成与传播**：两端均在 `open` 生成 UUID（去连字符）；经 CURRENT/MDC/日志 fields 传播。Full Trace 应 **复用** harness `traceId`，禁止第二套 ID。
2. **AgentExecutionContext vs TraceContext**：前者承载业务身份与预算；后者仅观测身份。边界：旁路适配，**不改** ExecutionContext 字段语义。
3. **ThreadLocal vs Snapshot**：Model 异步回调依赖 CURRENT；丢失则双边丢弃。并行/切线程必须 Snapshot，禁止「多子任务共用一个 TL currentSpan」。
4. **并行 Tool 父子 Span**：现网顺序 invoke；若未来并行，必须每子任务 restore 父 Snapshot（3-A 已证）。改造 Invoker **另批授权**。
5. **Span 泄漏**：未 end 依赖 Scope.close→`SCOPE_CLOSED`；Ledger 仍记 `SPAN_NOT_CLOSED` 除非 SUCCESS evidence。Facade/Gateway finally 必须关 Root。
6. **Expect 与入队顺序**：ADR 要求 expect 先于异步入队；Sidecar 当前无 Ledger。接线时 `expect` 失败不得阻断 offer，但须记完整性原因。
7. **Header vs 明细缺口**：COMMITTED + DETAILS_PENDING 至批写结束；现网无 reconcile。
8. **Writer 回调竞态**：Ledger 进程内、Writer 写线程；须线程安全 API（3-A 已具备）。reconcile 触发点建议：tick 后明细 flush 完成回调 / 终态后延迟 reconcile。
9. **Ledger 过期与重启**：内存丢失 → `UNKNOWN`+`LEDGER_LOST`；与 Kernel 300s 窗独立。重启不推断 COMPLETE。
10. **观测不影响业务**：Sidecar 已吞异常；Full Trace 接线须同级隔离（try/catch、独立线程结构、禁止抛回 ReAct）。
11. **Patient/Staff 串线**：共享 Sidecar/Pipeline/Listener；靠 traceId 隔离。Ledger/Scope 按 traceId 分账；禁止静态全局 current Trace（3-A 已禁）。
12. **历史 `detail_sampled`**：Header 字段与 NeverSample 现状绑定；Full Trace 完整性列（设计稿）**未落库**。不得回刷历史为 COMPLETE；LEGACY→UNKNOWN。

### 相对 Phase 3-A 的架构问题（不改代码，仅登记）

| ID | 问题 | 建议 |
| --- | --- | --- |
| A1 | Sidecar 丢弃 `QueueOfferResult` | 3-B.1 适配层保留结果 → Evidence/丢弃 |
| A2 | Writer/Sink 无 per-trace 完成回调 | 3-B.7 最小回调接口；尽量不改 3-A Ledger 签名 |
| A3 | 无 `CoreTxnOutcome.UNCERTAIN`；现网无已核实的「提交不确定」可测试路径 | **禁止启发式映射**；保留 PV-2；若扩展 Writer 结果/回调须单独授权（R6-FINAL） |
| A4 | 全量 Trace vs NeverSample 冲突 | **3-B.0** 独立策略包；与 Span 接线解耦；3-B.0 未实施前不得宣称成功明细已满足 Full Trace 完整性 |
| A5 | Guard 无 Harness 事件 | Patient Guard 批次直接调 Ledger，或新增旁路日志事件（需授权） |
| A6 | `ObsSpanDetail` 载荷已有 span 字段但 Sidecar 不生产 | 3-B.2/3 开始填充；与 SpanHandle id 对齐 |
| **A7（R3 / R3-FINAL）** | Phase 3-A Ledger **无** `collectionProfile`；`reconcile()` 可能返回 COMPLETE 但采集能力未达 Full Trace | Bridge **fail-closed 门禁**为对外唯一权威；禁止泄露不合格 COMPLETE；Ledger 一等公民字段须另 ADR（见 §17.R3） |
| **A8（R2 / R2-FINAL）** | `TraceScopeManager` TL 与 Sidecar 生命周期不匹配 | 跨线程上下文用 **拟新增** Bridge-owned Full Trace TraceBuffer；Scope 仅短生命周期 restore；**不得**把生产 Sidecar `TraceBuffer` 误认为 Full Trace Buffer |
| **A9（R7-FINAL 新增）** | Bridge TraceBuffer 与 CompletenessLedger 为两份独立状态；容量/TTL/淘汰须协调 | 见 §17.R7；容量数字 PV-4，不编造 |

---

## 11. Phase 3-B 分批实施计划（修订后顺序）

原则：每批可独立授权、独立测试、独立验收；**默认不改 Schema、不改业务 Guard/ReAct 语义**。  
**采样策略**升格为独立前置包 **3-B.0**。**任何批次在适用 Expect 未满足前禁止 COMPLETE。**

### Phase 3-B.0 — 成功明细采集策略设计与授权（前置；R1）

| 项 | 内容 |
| --- | --- |
| 目标 | 解决 `NeverSampleSuccessDetails` 与 ADR D1/D2 冲突；定义 Full Trace 下成功 Model/Tool 明细是否/如何进入观测链路；明确 `NOT_SAMPLED` 不得充当 Evidence |
| 类型 | **设计 + 决策 + 授权**（可含后续实施子批，但本包先签策略） |
| 涉及 | `DetailSampleStrategy` / `NeverSampleSuccessDetails` / Runtime 装配；**不**在本 Survey 改代码 |
| 前置 | ADR D1/D2；本 Survey 签收 |
| 产出 | 策略 ADR 补丁或独立决策：全量入队 / 有界全量 / 其它；容量与 D11 压测关系；回滚开关 |
| 验收 | 书面确认：成功明细适用 Expect 的持久化 Evidence 规则；与 3-B.7 COMPLETE 门禁对齐 |
| Schema | 否（策略本身） |

### Phase 3-B.1 — Observation 旁路最小接线（骨架；禁止 COMPLETE）

| 项 | 内容 |
| --- | --- |
| 目标 | Sidecar/Bridge：REQUEST_RECEIVED→Ledger.open + Root Span id（见 §17.R2 Buffer 设计）；EXECUTION_*→Root 关闭证据骨架 + reconcile；观测异常全吞 |
| `collectionProfile` | `PROFILE_SKELETON`：适用 Expect 仅限「Trace 已打开 + Root Span 闭合意图」等骨架项；**显式不包含** Model/Tool 明细持久化、Guard、Streaming 全量 |
| 涉及文件（预计） | `ObservationSidecar`、`ObservationRuntime`；可选 `FullTraceBridge` |
| 前置 | Phase 3-A；**不**依赖 3-B.0 完成（因本批禁止成功路径 COMPLETE） |
| 不包含 | Model/Tool/Guard 全量；改采样；改 Facade/Gateway；宣称 Full Trace 完整 |
| 验收 | 有 Ledger 条目；**L2 publishedStatus 不得为 COMPLETE**（即使 L0 原始 reconcile 偶发 COMPLETE，门禁必须挡掉）；业务无回归 |
| Schema/API | 否 |

### Phase 3-B.2 — Model Trace

| 项 | 内容 |
| --- | --- |
| 目标 | MODEL_* → Span/Expect/Evidence（进程内）；失败 keep 路径可对齐 Writer |
| Profile | `PROFILE_MODEL`：在骨架上增加 Model Span；成功明细持久化 Expect **仅当 3-B.0 已生效**才纳入适用集，否则显式排除并文档化「非 Full COMPLETE」 |
| 前置 | 3-B.1 |
| 验收 | 失败模型有失败证据且非 COMPLETE；成功路径在 NeverSample 下 **不得**因 Span 关闭而 COMPLETE |

### Phase 3-B.3 — Tool Trace

| 项 | 内容 |
| --- | --- |
| 目标 | TOOL_* 与 SpanHandle 对齐；不复用 ToolCallSpan |
| Profile | `PROFILE_MODEL_TOOL` |
| 前置 | 3-B.1；建议 3-B.2 |
| 验收 | 失败/拒绝阻止 COMPLETE；顺序路径父子正确 |

### Phase 3-B.4 — Patient Guard Trace

| 项 | 内容 |
| --- | --- |
| 目标 | 仅真实 Input/Reply Guard 决策登记；不改业务结果 |
| Profile | `PROFILE_PATIENT_GUARD`（仅 Patient） |
| 前置 | 3-B.1 |
| 验收 | 无虚假 Guard 事件；BLOCKED 行为不变 |

### Phase 3-B.5 — Staff Trace 对齐（含 open 前拒绝边界）

| 项 | 内容 |
| --- | --- |
| 目标 | 共享 3-B.1～3；**显式不覆盖** `AiUsageGuard` 在 `open` 前拒绝的请求（§17.R4）；不虚构 Staff 内容 Guard |
| 前置 | 3-B.1～3 |
| 验收 | open 后路径与 Patient 对等；open 前拒绝无 Trace、无伪造 REQUEST；可选后续「前置拒绝指标」独立方案 |

### Phase 3-B.6 — Streaming Trace

| 项 | 内容 |
| --- | --- |
| 目标 | SSE_CLOSED 作连接/完整性证据（非成功）；Snapshot 传播；取消/超时 |
| 前置 | 3-B.1；线程模型验证（§17.R2 PV）尽量先于或并行 |
| 验收 | 断连≠SUCCESS；不得 COMPLETE（除非其它适用 Expect 已满足且策略允许） |

### Phase 3-B.7 — Writer 与 Completeness 闭环

| 项 | 内容 |
| --- | --- |
| 目标 | offer/Header/明细写结果/丢弃 → Ledger；reconcile；`DETAILS_PENDING` |
| 前置 | 3-B.1 + 建议 2/3；**成功路径 COMPLETE 额外前置：3-B.0 已实施** |
| 验收 | 分类映射符合 §17.R6；Trace 归属 Drop 符合 §17.R5；封印不升 COMPLETE；无依据不得标 WRITE_UNCERTAIN |
| Schema | 默认否；完整性列另批 |

### 修订后建议授权顺序

```text
3-B.0（策略设计/授权，可与 3-B.1 设计并行，但成功 COMPLETE 门禁依赖 3-B.0 实施）
  → 3-B.1（骨架，禁止 COMPLETE）
  → 3-B.2 → 3-B.3
  → 3-B.6（可与 2/3 并行评估，依赖 R2 线程结论）
  → 3-B.4 → 3-B.5
  → 3-B.7（Writer 闭环；成功 COMPLETE 须 3-B.0 已落地）
```

**Schema 完整性列**、**Invoker 并行化**、**open 前拒绝观测** 仍为独立授权项。

---

## 12. Schema 影响评估

| 项 | 评估 |
| --- | --- |
| 本 Survey / 默认 3-B.1～6 | **无 Schema 变更** |
| 设计稿 `completeness_status` / `completeness_reasons` | 未实施；3-B.7 若持久化结论 → **独立 DDL 批次** |
| `detail_sampled` | 保持现义；不回刷历史；不 overload 为完整性 |
| Mapper/Entity | 本阶段禁止 |

---

## 13. 回滚策略（实施期通用）

1. **Feature flag**：`healix.obs.fulltrace.enabled`（建议；实施批引入）默认 off。  
2. Bridge 异常吞掉，不影响 `AgentExecutionLog` 主路径。  
3. 回滚 = 关 flag / 还原 Sidecar 挂载；不回滚业务库 Trace 头（观测数据可残留 PARTIAL/UNKNOWN）。  
4. 禁止用 migrate-down 清历史完整性列（若尚未建列则无此问题）。

---

## 14. WARNING / DEFERRED / PENDING_VERIFICATION（修订后）

### WARNING

- 成功明细被 `NeverSampleSuccessDetails` 关闭是现网契约；与 ADR D1/D2 冲突 → 由 **3-B.0** 解决；**3-B.0 未实施前不得宣称成功明细采集已满足 Full Trace 完整性**；成功路径禁止 COMPLETE。  
- `NOT_SAMPLED` ≠ 已采集完整；≠ 成功 Evidence；≠ `NOT_EXECUTED`。  
- Span CLOSED ≠ 明细 WRITTEN；Header COMMITTED ≠ 明细 WRITTEN。  
- Sidecar 同步回调可用，但 **不得**假设 ThreadLocal Scope 跨 SSE/写线程自动可用（§17.R2）。  
- 生产 Sidecar `TraceBuffer` ≠ Full Trace TraceBuffer（后者为 3-B **拟新增**）。  
- `collectionProfile` 是能力声明，不是完整性结论；对外完整性以 Bridge 门禁为准（§17.R3）。  
- 3-B.1 **不得产生或暴露 COMPLETE**。  
- Ledger 丢失 → UNKNOWN+`LEDGER_LOST`，不得推断 COMPLETE。  
- 无依据不得标记 `WRITE_UNCERTAIN`（禁止启发式）。  
- Sidecar 忽略 `SSE_CLOSED`/`TOOL_CALL_STARTED`；完整性叙事目前不完整。  
- `BatchingDetailSink` 忽略 `writeAll` 返回值 → 无可靠 per-detail 成功 Evidence 源。  
- Staff `AiUsageGuard` 在 `open` 前拒绝 → **明确不在 Full Trace 覆盖内**（§17.R4）。  
- 无 traceId 的 Drop 只能进 Orphan/Aggregate，禁止挂 Trace（§17.R5）。

### DEFERRED

- **3-B.0** 策略实施（哈希/全量入队/定容）与 D11 压测。  
- Completeness 列 DDL 与 Ops UI。  
- `AgentToolInvoker` 真并行改造。  
- open 前拒绝的独立观测方案。  
- WAL/Spool/MQ（禁止引入作为本阶段手段）。  
- 合成 tokenTotal（禁止）。  
- 修改 Phase 3-A 已签收 API（A2/A3/A7 若强制，先 ADR）。

### PENDING_VERIFICATION（含 R2 新增）

| ID | 项 |
| --- | --- |
| PV-R2-1 | LangChain4j **流式**模型回调是否与发起 `chat` 的线程相同（阻塞调用路径倾向同线程，但未在本仓库做运行时探针） |
| PV-R2-2 | `AgentSseSupport` 的 `onTimeout`/`onError`/`onCompletion` 实际容器线程 vs Agent 执行线程；`markClientGone` 经 REGISTRY 找到 ctx，**不依赖** CURRENT（已核实调用链，线程身份未探针） |
| PV-R2-3 | Patient/Staff progress emitter 回调线程是否总持有 CURRENT |
| PV-1 | 是否存在未检索到的并行 Tool 入口（静态证据：`invokeAll` 顺序） |
| PV-2 | Writer「提交不确定」的可观测信号集合（须按 §17.R6 白名单，禁止随意映射） |
| PV-3 | `ObsSpanDetail` 与 SpanHandle id 存量兼容 |
| PV-4 | Ledger 容量数值与 Kernel 300s 窗的联合压测阈值 |

---

## 15. 声明

### 初稿 Survey / 首轮修订

- 仅设计文档；未改生产/测试代码。

### 本轮 Final Architecture Review Corrections

- **仅修改**本设计文档：`docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B_SOURCE_SURVEY_AND_PLAN.md`。  
- **未修改**任何生产 Java 代码、测试代码、Schema、DDL/DML、Mapper/Entity、API、Prompt、Guard、采样实现、队列参数。  
- **未修改** Phase 3-A 已签收实现与历史批次 1～9 文件。  
- **未启动** 3-B.0 / 3-B.1 或任何实施批次。  
- 历史未提交工作区顶层条目保持约 **47** 行，完整保留。  
- **文档修订完成 ≠ Survey 已签收。**

---

## 16. STOP

**Phase 3-B Survey Final Revision COMPLETE — STOP**

文档状态：**FINAL_REVIEW_REVISION — AWAITING SIGN-OFF**

等待最终架构评审与用户单独授权。  
不要将本标记解释为 Phase 3-B Survey 已签收，或授权启动任何实施批次。

---

## 17. R1～R7 详细设计修订（含 FINAL）

### R1 — 成功明细采样与 D1/D2

**已处理。** 见 §3.1。

补充：

1. Full Trace 将「成功 Model/Tool 明细持久化」列为适用预期时：须有 Writer 侧成功 Evidence（或 3-B.0 定义的等价「确认入 keep/全量队列并批写成功」证据），否则不得 COMPLETE。  
2. 进程内 `markSpanClosed(SUCCESS)` / SpanHandle CLOSED **只证明 Span 生命周期**，不证明明细行落库。  
3. 工作包 **3-B.0** 为独立前置；完成前成功路径完整性上限见 §3.1。  
4. `QueueOfferStatus.NOT_SAMPLED`：观测语义 = 策略拒绝入 sample 队列；**非**成功、**非**完整。

---

### R2 — TraceScope 创建与线程绑定

#### 已核实证据（事实）

| 项 | 证据 | 结论 |
| --- | --- | --- |
| Observer 调用方式 | `AgentExecutionLog.notifyObserver`（L122–131）：在 `info/warn/error` **同一调用栈**内同步 `o.onEvent(...)`；异常吞掉 | **同步、同线程**；非异步队列投递 |
| REQUEST_RECEIVED 线程 | `AgentExecutionContext.open`（L148）在 Facade/Gateway 执行线程调用 `AgentExecutionLog.info` | 与 **Agent 执行入口线程**一致（该请求的 open 线程） |
| EXECUTION_* 线程 | `close`（L244–248）由 Facade/Gateway `closePatientExecution`/`closeExecution`/finally 调用 | 与 **发起 close 的线程**一致；通常为 Agent 执行线程，但若未来异线程 close 则随之迁移 |
| Sidecar 与写线程 | `ObservationRuntime.bootstrap`：`healix-obs-writer` 调度 `pipeline.tick()`（L122–140）；Sidecar `onEvent` **不**在该写线程 | offer 在请求/回调线程；tick/写库在 **独立写线程** |
| SSE → markClientGone | `AgentSseSupport`：`emitter.onTimeout/onError/onCompletion` → `ctx.markClientGone`（经 `bindExecution`+REGISTRY） | 回调来自 **SSE 容器线程**（典型）；通过 REGISTRY 找 ctx，**不要求** CURRENT 已绑定 |
| Model Listener | `AgentModelTraceListener` 使用 `AgentExecutionContext.current()`；无 CURRENT 则丢弃 | 依赖 TL；阻塞路径上通常由执行线程调用 Listener——**流式是否同线程：PV-R2-1** |

#### 不可假设

- **不得**假设 ThreadLocal（`TraceScopeManager` Frame 或 `AgentExecutionContext.CURRENT`）在 SSE 回调、写线程、或未核实的流式模型线程上自动可用。  
- **不得**假设在 Sidecar `onRequestReceived` 里 `scopes.open()` 后不 `close`、即可跨后续异步回调保持 Scope（即使 Observer 同步：Scope 的 AutoCloseable 语义与「请求线程返回后线程复用」冲突风险高）。

#### Sidecar 单独创建 Scope 是否可靠？

| 场景 | 判定 |
| --- | --- |
| 仅在 `onRequestReceived`/`onExecutionFinished` 同步窗口内短生命周期操作 | **可用**（同线程、同步） |
| 指望 REQUEST 时 open 的 ThreadLocal Scope 存活到 MODEL/TOOL/SSE 回调 | **不可靠** → 设计禁止 |
| 写线程 tick 内访问 TraceScopeManager.current* | **不可靠** |

#### R2-FINAL：两类 TraceBuffer 与职责

| 名称 | 性质 | 内容（摘要） |
| --- | --- | --- |
| **生产 Sidecar `TraceBuffer`** | **现有事实**（`ObservationSidecar` 私有内部类 + `ConcurrentMap`） | `traceId`、身份字段、token 累计、`openModelCalls`、`detailSampled`、`coreOffered` 等。**不含** Full Trace 的 `rootSpanId` / `parentSpanId` / `collectionProfile` / `TraceSnapshot` |
| **Bridge-owned Full Trace TraceBuffer** | **Phase 3-B 拟新增（设计）** | 跨线程传播所需：`traceId`、root/current parent Span id、可序列化 Snapshot 字段、`collectionProfile` / instrumentation 版本、与 Ledger 条目的关联键 |

**不得**将生产 Sidecar `TraceBuffer` 表述为「已有 Full Trace TraceBuffer」。

| 组件 | 职责 | 不可替代 |
| --- | --- | --- |
| Bridge Full Trace TraceBuffer | 跨线程 Trace/Span/Parent/Profile **上下文** | 不保存 Expect/Evidence，不做 COMPLETE 判定 |
| Phase 3-A `CompletenessLedger` | Expect/Evidence、原因码、reconcile 原始完整性计算 | 不做跨线程 Span 栈传播 |
| `TraceScopeManager` / `SpanHandle` | 短生命周期 Scope 与 Span 状态机 | Ledger Evidence ≠ Span 真实关闭 |

生命周期/容量/淘汰必须与 Ledger **协调**（§17.R7），但容器独立。

#### 明确设计（创建 / 捕获 / 恢复 / 关闭）

```text
跨线程上下文权威（拟新增）：Bridge Full Trace TraceBuffer by traceId
  - 与生产 Sidecar TraceBuffer 并存时：Sidecar 继续服务 obs 入队；Bridge Buffer 服务 Full Trace

TraceScopeManager：
  - 仅在「已知绑定线程」短生命周期：
      restoreContext(snapshotFromBridgeBuffer) → startSpan/endSpan → Scope.close
  - 禁止全局静态 current Trace（3-A 已禁）

CompletenessLedger：
  - 按 traceId；不依赖 ThreadLocal
  - Writer 线程只调 Ledger，不调 scopes.current*
```

#### Root Span 跨线程关闭规则（R2-FINAL）

1. **不得默认**持有 `SpanHandle` 引用即可在任意线程 `closeNormal`/`endSpan`；跨线程生命周期操作须经 **合法 `TraceSnapshot` + `restoreContext`**（或其它**已验证**的同线程绑定方式）。  
2. **Ledger 闭合 Evidence 不得替代**真实 Span 关闭（`SpanHandle` 仍须进入 CLOSED/FAILED）。  
3. 若 close 发生在与创建不同的线程且无法安全 restore → 按 D2 记 `SPAN_NOT_CLOSED`（或等价未闭合），**不得 COMPLETE**。  
4. 推荐：在同步窗口创建 Root 并将 id+Snapshot 写入 Bridge Buffer；在 close 线程 restore 后 endSpan，再写 Ledger Evidence。  
5. 未经运行时验证的线程行为保持 **PV-R2-***，不升格为事实。

---

### R3 — 防止虚假 COMPLETE（含 R3-FINAL）

**已处理 + FINAL 加强。**

| 规则 | 说明 |
| --- | --- |
| `collectionProfile` | **采集能力声明与适用范围版本**；**不是**完整性结论 |
| 分批适用 Expect | 每批定义 profile 与适用 Expect 集合（§11）；排除须**显式** |
| 禁止造 COMPLETE | 禁止减 Expect、隐式排除适用事件、或下调 Profile 伪装 Full Trace |
| Phase 3-A API | **不变**；缺口 **A7** |

#### 完整性唯一权威（R3-FINAL）

系统**不允许**同时存在两个互相矛盾的对外权威完整性状态。

| 层 | 名称 | 含义 |
| --- | --- | --- |
| L0 | `ledgerRawStatus` | `CompletenessLedger.reconcile()` / `query()` 的**原始**计算结果（3-A API 原样） |
| L1 | `bridgeGate` | 基于 `collectionProfile`、3-B.0 是否落地、批次能力范围的门禁（fail-closed） |
| L2 | `publishedStatus` | **对外唯一权威**：查询、事件、后续处理、Ops（若接）**只读 L2** |

**冲突处理（Ledger COMPLETE 但 Profile 不满足 Full Trace）：**

1. Bridge **不得**把 L0=`COMPLETE` 原样外泄。  
2. fail-closed：`publishedStatus` = `PARTIAL`（或在 Profile 明确为「非 Full 评估模式」时仍禁止对外宣称 Full Trace COMPLETE；3-B.1 一律禁止 COMPLETE）。  
3. 可追溯：Bridge 记录 `(ledgerRawStatus, bridgeGateReason, publishedStatus, collectionProfile, instrumentationVersion)`；审计可查 L0，但 API/事件载荷默认只含 L2。  
4. 所有读路径强制经 Bridge 发布函数；禁止旁路直接暴露 `TraceCompletenessView.status()` 给生产查询（实施约束）。  
5. 若未来需 Ledger 一等公民 Profile 字段 → **另开 ADR + 授权**；本阶段不改 3-A。

3-B.1 验收：不得产生或暴露 COMPLETE（对 L0 若因 Expect 过少出现 COMPLETE，测试仍须断言 **L2 ≠ COMPLETE**，并视为门禁必测项）。

---

### R4 — Staff 入口前置拒绝

**已核实**：`StaffAgentGateway.doChat` 中 `aiUsageGuard.check`（约 L111）在 `AgentExecutionContext.open`（约 L144）**之前**。拒绝时抛错 → **无** `REQUEST_RECEIVED` → Sidecar/Ledger **无 Trace**。

| 边界 | 决策 |
| --- | --- |
| 业务顺序 | **不得**为观测把 Guard 移到 open 之后 |
| Full Trace 覆盖 | **不含** open 前配额拒绝 |
| 表达 | 文档与验收写明「前置拒绝 = Out of Full Trace scope」 |
| 后续 | 若需观测，独立方案（进程计数/业务审计），**不**伪造 harness Trace |

Patient 路径中部分配额在 open **之后**（Facade 内）——与 Staff 不同；不得混用结论。

---

### R5 — Queue Drop Trace 归属

| 类型 | 定义 | Ledger |
| --- | --- | --- |
| **Trace-attributed Drop** | `QueueOfferResult`/discard 路径携带有效 `traceId`，且该 Trace Ledger 仍存在 | `markQueueDropped(traceId, dropId)` → `QUEUE_DROPPED`；可阻止 COMPLETE |
| **Orphan Drop** | 事件无 traceId，或 buffer/Ledger 已不存在且无法安全关联 | **仅**进程级 counters / 聚合指标；**禁止**写入任意其它 Trace |
| **Aggregate Drop** | 闸门/容量类全局丢弃统计 | 同 Orphan：不上挂单 Trace |

Sidecar `safeOffer` 今日丢弃返回值 → 3-B.1/7 须保留结果才能做 Trace-attributed Drop。Kernel 部分 `discardStaged` 有 traceId 时可归属；`refuseStateless` 等路径须逐条审计（实施批核对），不确定时标 Orphan。

---

### R6 — Writer 结果分类（含 R6-FINAL）

**禁止启发式映射。** 只有经过源码确认、具有可测试证据的路径才可产生对应结果；当前无可靠「提交不确定」证据 → **PV-2**；扩展 Writer 结果/回调须单独授权（A3）。

| 结果类 | 含义 | 允许的证据（须可测试） | Ledger / 完整性 |
| --- | --- | --- | --- |
| **SUCCESS** | 确认持久化成功 | 见下方批写粒度与 Header 规则 | 成功 Evidence |
| **DEFINITE_FAILURE** | 确认失败 | `CoreTxnOutcome.FAILED`；逐行写明确失败；非重试数据错误等 | `WRITE_FAILED` / `CORE_FAILED`；PARTIAL |
| **NOT_EXECUTED** | **从未进入**写路径（未 offer / 未 register / 未进入 Sink） | 代码路径证明未调用 Writer | **不是** `NOT_SAMPLED`；**不是** `WRITE_UNCERTAIN`；适用 Expect → `MISSING_DETAIL` 等 |
| **NOT_SAMPLED** | **独立策略结果**：`DetailSampleStrategy` 拒绝入 sample 队列（`QueueOfferResult.notSampled`） | `ObservationKernel.offerSuccessDetail` 返回 NOT_SAMPLED | **不得**作成功 Evidence；**不得**解释为完整采集；与 NOT_EXECUTED 分立 |
| **SHUTDOWN_DISCARD** | 关闭时丢弃未刷缓冲 | `BatchingDetailSink.shutdown` 丢弃 | `SHUTDOWN_DISCARD`；PARTIAL |
| **WRITE_UNCERTAIN** | 提交结果无法确认 | **仅**白名单、源码确认、可测路径；**禁止**普通异常映射 | `UNKNOWN` + `WRITE_UNCERTAIN` |

#### 批写成功证据粒度（R6-FINAL）

源码事实（`ObsDetailBatchWriter.writeAll`）：

- `writeBatchOnce` 无异常返回 → 返回 `batch.size()`，表示**本批一次事务路径下整批调用成功**（含实现内 1062 幂等成功语义，以 Writer 实现为准）。  
- 失败后走 `writeRowByRow` → 返回值为**成功行数**，可 `< batch.size()`（**部分成功**）。  
- 现网 `BatchingDetailSink.flushDue` **忽略**返回值 → 今日**无** per-detail 回调给观测上层。

因此：

1. **不得**在未保留 per-detail 结果时，用「某次 batch 曾成功」无条件替代**每条适用明细**的成功 Evidence。  
2. 若实施批仅能获得批次级 `writeAll == size`：仅当能证明该批 payload 集合与适用 Expect 明细 id **一一对应且全部在批内**时，才可批量记成功；否则必须扩展逐条结果（单独授权）。  
3. 部分成功必须能识别失败/未确认明细，否则未确认者不得记 SUCCESS。

#### Header `ALREADY_COMMITTED`（R6-FINAL）

仅当同时可确认：幂等键、目标记录、既有提交结果为成功提交时，方可视为 Header 成功 Evidence。  
否则不得仅凭枚举名推断 SUCCESS。

---

### R7 — 双容器生命周期与容量（含 R7-FINAL）

在 **不引入 WAL/Spool/MQ** 前提下：

**是的：两份独立状态容器**（拟新增 Bridge Full Trace TraceBuffer Map + Phase 3-A CompletenessLedger 内部 accounts Map）。

| | Bridge Full Trace TraceBuffer | CompletenessLedger |
| --- | --- | --- |
| 保存 | Span/Parent/Snapshot/Profile 等传播上下文 | Expect/Evidence/原因/seal/ledgerLost |
| 权威 | 跨线程上下文 | Expect↔Evidence 与 **原始** reconcile（L0） |
| 容量 | 有界 Map；数字 **PV-4** | 3-A 无独立容量 API；由 Bridge 协调 open 拒绝或 `markLedgerLost` |
| TTL | 终结后保留供迟到 Snapshot 使用 | 终结后保留供迟到 Evidence |
| 淘汰 | 与 Ledger **成对**协调；禁止只删一边造成「假完整」 | 淘汰未恢复 → `LEDGER_LOST` |
| 并发 | ConcurrentMap + 文档化锁策略 | 3-A 已 per-trace synchronized |
| 迟到 Writer | 先查 Buffer/Ledger 是否仍在 | TTL 内幂等 Evidence；已淘汰 → 进程指标 only，不升 COMPLETE |
| 不一致 | Buffer 在而 Ledger 失 → 按 Ledger 丢失处理（UNKNOWN+LEDGER_LOST），Buffer 不得单独宣称完整；Ledger 在而 Buffer 失 → Span 传播上下文丢失，未闭合/CONTEXT 类原因，不得 COMPLETE |

#### 容量耗尽时新 Trace（R7-FINAL）

1. **不得阻断业务**（观测旁路失败吞掉，与 Sidecar 同级）。  
2. **不得假装** `CompletenessLedger.open` / Buffer 创建成功。  
3. **不得**创建可 COMPLETE 的假状态。  
4. 记录容量拒绝计数 + **Orphan/Aggregate** 指标。  
5. **不得**把容量拒绝挂到任意其它 Trace。  

#### 活跃 Trace

- **不得静默驱逐**仍可能接受 Writer/Span 回调的活跃 Trace。  
- 若账本确实丢失/必须淘汰 → 必须 `UNKNOWN` + `LEDGER_LOST`（D2），不得推断 COMPLETE。  

容量具体数字：**仅 PV-4**，联合压测后写入实施 ADR；**本轮不编造**。

---

## 18. R1～R7 最终处理状态表

| 项 | 最终状态 | 说明 |
| --- | --- | --- |
| R1 | **CLOSED（文档）** | 3-B.0 前置；`NOT_SAMPLED`≠完整；Span≠明细 WRITTEN；成功路径 COMPLETE 门禁 |
| R2 | **CLOSED（文档）+ PV** | Observer 同步事实已核；Full Trace TraceBuffer 为**拟新增**；Root 跨线程须 Snapshot/restore；PV-R2-1/2/3 保留 |
| R3 | **CLOSED（文档）** | Profile≠结论；L0/L1/L2；对外唯一 L2；fail-closed；A7 |
| R4 | **CLOSED（文档）** | open 前 AiUsageGuard = Out of scope |
| R5 | **CLOSED（文档）** | Trace Drop vs Orphan/Aggregate |
| R6 | **CLOSED（文档）+ PV-2** | 禁止启发式；`NOT_SAMPLED`⊥`NOT_EXECUTED`；批写粒度；`ALREADY_COMMITTED` 条件 |
| R7 | **CLOSED（文档）+ PV-4** | 双容器；容量耗尽语义；禁止静默驱逐活跃 Trace |

**尚未解决（不得写成已实施事实）：** PV-R2-1/2/3、PV-1～4、A3/A7/A8/A9 的**编码实施**、3-B.0 策略拍板。

---

## 19. 全文一致性检查结果（Final Revision）

检索关键词：`启发式映射`、`NOT_SAMPLED`、`TraceBuffer`、`collectionProfile`、`COMPLETE`、`LEDGER_LOST`、`WRITE_UNCERTAIN`。

| 检查项 | 结果 |
| --- | --- |
| 「启发式映射」作为允许手段 | **已清除**；仅出现在「禁止启发式」表述中 |
| 生产 Sidecar TraceBuffer 被误写成 Full Trace Buffer | **已纠正**（§1.1、§17.R2-FINAL） |
| `NOT_SAMPLED` vs `NOT_EXECUTED` | **已分立**（§14、§17.R6） |
| `collectionProfile` vs 完整性结论 | **已区分**；对外权威为 Bridge L2（§17.R3-FINAL） |
| 3-B.0 未实施前成功明细 Full Trace 完整性 | **禁止宣称**（§3.1、§11、§14） |
| 3-B.1 暴露 COMPLETE | **禁止**（L2 门禁 + 验收） |
| Span CLOSED = 明细 WRITTEN | **否定**，全文一致 |
| Header COMMITTED = 明细 WRITTEN | **否定**，全文一致 |
| `NOT_SAMPLED` = 完整采集 | **否定**，全文一致 |
| Ledger 丢失 → COMPLETE | **否定**（`LEDGER_LOST`→UNKNOWN） |
| 无依据 `WRITE_UNCERTAIN` | **禁止**；保留 PV-2 |
| §3.1 / §7 / §9 / §11 / §14 / §17 冲突 | **本轮对齐后无已知矛盾**；实施时若改 3-A API 须另授权 |

---

## 20. 最终 STOP 重申

**Phase 3-B Survey Final Revision COMPLETE — STOP**

状态：**FINAL_REVIEW_REVISION — AWAITING SIGN-OFF**

- 未修改生产代码、测试代码、Schema、DDL/DML 或历史批次文件。  
- 未启动 3-B.0 / 3-B.1。  
- 等待用户最终签收与单独授权后再进入任何实施批次。
