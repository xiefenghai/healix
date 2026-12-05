# Phase 3-A — Batch 1-A：源码核查与实施方案

| 项 | 内容 |
| --- | --- |
| 批次 | **Batch 1-A** |
| 状态 | **SURVEY COMPLETE — 待用户确认后方可进入 1-B** |
| 日期 | 2026-12-04 |
| 编码 | **未开始** |
| 基线 | Full Trace 设计 v0.2；ADR v0.1（D1～D11 ACCEPTED）；批次 1～9 |

本批仅核查与方案，**零生产代码改动**。

---

## 1. 真实类与接口清单

### 1.1 health-agent（可单测内核区）

| 类型 | 路径 | 职责 |
| --- | --- | --- |
| `ObservationKernel` | `.../agent/observation/ObservationKernel.java` | 三队列、暂存、双闸门、300s 状态窗、`offer*`/`tick`/`shutdown` |
| `ObservationLimits` | 同包 | SAMPLE=3072 / CORE=768 / KEEP=256 等常量 |
| `ObservationCounters` | 同包 | 进程级丢弃/闸门计数 |
| `DetailSampleStrategy` | 同包 | 成功明细采样接口（哈希未定） |
| `DetailSink` / `CoreTxnHandler` | 同包 | 内核依赖的写入端口 |
| `TerminalStatusCalculator` | 同包 | 纯函数 → `SUCCESS/FAILED/BLOCKED/DEGRADED/ABORTED` |
| `TerminalStatus` / `TerminalStatusFlags` | 同包 | 终态枚举与入参 |
| `AgentExecutionContext` | `.../harness/AgentExecutionContext.java` | 执行上下文：REGISTRY + ThreadLocal + MDC |
| `AgentExecutionContext.ToolCallSpan` | 同上（record） | **业务 Tool 计时句柄**：toolCode/via/effect/round/startedAtMs/toolCallId；**无**观测 `spanId`/`parentSpanId` |
| `AgentExecutionLog` / `AgentExecutionLogObserver` | harness | 日志旁路挂载点 |
| `AgentModelTraceListener` | harness | `current()==null` 则丢弃模型回调 |

### 1.2 health-app（写入与旁路）

| 类型 | 路径 | 职责 |
| --- | --- | --- |
| `ObservationPipeline` | `.../obs/ObservationPipeline.java` | 组装 Kernel + PendingCore + DetailSink；`offerCore`/`offer*Detail`/`tick` |
| `ObservationSidecar` | `.../obs/sidecar/ObservationSidecar.java` | 白名单 Harness 事件 → 缓冲 → Pipeline |
| `ObservationRuntime` | 同包 | 生产装配；**硬编码** `NeverSampleSuccessDetails` |
| `ObsCoreTxnWriter` / `PendingCoreTxnHandler` | `.../obs/core/` | 头事务；写入线程归属 |
| `ObsDetailBatchWriter` / `BatchingDetailSink` / `ObsDetailRegistry` | `.../obs/detail/` | 仅头 COMMITTED 后写明细 |
| `ObsSpanDetail` | `.../obs/detail/ObsSpanDetail.java` | **持久化载荷**已含 `spanId`/`parentSpanId`；Sidecar **当前不生产** |
| `ObsModelDetail` / `ObsToolDetail` / … | 同包 | 明细载荷；`spanId` 可空 |
| Ops / Tenant 查询 | `obs/query`、`obs/tenantusage` | 批次 8/9；本批不碰 |

### 1.3 尚不存在（Batch 1-B/C 拟新增）

| 设计名 | 现状 |
| --- | --- |
| `TraceContext` | **无** |
| `TraceScopeManager` | **无** |
| `SpanHandle` | **无**（勿与 `ToolCallSpan` 混淆） |
| `TraceSnapshot` / `TraceContextSnapshot` | **无**独立类型 |
| `CompletenessLedger` | **无** |
| 观测 Span 栈 / `currentSpanId` | **无** |

---

## 2. 依赖关系（简化）

```text
PatientAssistantFacade / StaffAgentGateway
        │
        ▼
AgentExecutionContext (REGISTRY + ThreadLocal + MDC)
        │ 日志
        ▼
AgentExecutionLog ──observer──► ObservationSidecar
                                      │
                                      ▼
                              ObservationPipeline
                         ┌────────────┼────────────┐
                         ▼            ▼            ▼
                 ObservationKernel  PendingCore  BatchingDetailSink
                         │            │            │
                         │            ▼            ▼
                         │     ObsCoreTxnWriter  ObsDetailBatchWriter
                         │            │            │
                         └────────────┴──── obs_* ─┘
```

**Batch 1 目标层**：在 `health-agent/.../observation/`（或新建子包 `fulltrace`）增加 **纯内存** Scope + Ledger，**先不接入**上图 Sidecar / Facade / Invoker。

---

## 3. AgentExecutionContext 并发与生命周期（核查结论）

| 点 | 实际行为 |
| --- | --- |
| 主通道 | `REGISTRY` by `executionId`（`ConcurrentHashMap`） |
| 辅通道 | `ThreadLocal CURRENT` + MDC `traceId/executionId/agentType` |
| open | 登记 REGISTRY → `bindThread` → `REQUEST_RECEIVED` |
| close | `EXECUTION_*` 时 CURRENT 仍绑定 → 再 `unbindThread` / 移出 REGISTRY |
| ID | `executionId`：`UUID.toString()`；`traceId`：`UUID` 去横线 |
| 模型栈 | `Deque<AgentModelSource> sourceStack`（业务来源，非观测 Span） |
| Tool | `beginToolCall`/`completeToolCall` → Harness 日志；**无观测 Span 栈** |
| 风险 | Virtual Thread + Listener 依赖 `current()`；并行 Tool 若只改 TL「当前 Span」会串扰 —— 故需独立 Scope/Snapshot（设计 §5.6） |

**与设计差异**：设计中的 TraceScope **尚未存在**；不能把 `ToolCallSpan` 当成 Full Trace `SpanHandle`。

---

## 4. Span 模型与 ID（核查结论）

| 层 | 内容 |
| --- | --- |
| DB / 载荷 | `ObsSpanDetail` 已要求非空 `spanId`，可空 `parentSpanId`；Schema `obs_agent_span` 已有对应列 |
| 生产写入 | Sidecar **不**构造 `ObsSpanDetail`；Model/Tool `spanId` 入参多为 null |
| ID 生成 | 无统一 SpanId 生成器；建议 Batch 1-B：`UUID` 去横线或 ULID 风格，**Trace 内唯一**，不改 DB |
| 排序 | 无 `sequence_no`（ADR D10）；Scope 可用 start 时间 + spanId |

---

## 5. TerminalStatusCalculator（核查结论）

- 纯函数：`decide(TerminalStatusFlags)` → `TerminalStatus` 五态。  
- **不读库、不调 Harness**。  
- 测试：`TerminalStatusCalculatorTest.java`。  
- Batch 1：**禁止修改**；Completeness 状态（COMPLETE/PARTIAL/UNKNOWN）必须是 **独立类型/枚举**，不得并入该计算器。

---

## 6. 测试框架与模块

| 项 | 实际 |
| --- | --- |
| Java | 21（`backend/pom.xml` `java.version`） |
| 构建 | Maven 多模块：`health-agent` / `health-app` / … |
| 内核单测位置 | `health-agent/src/test/java/com/healix/agent/observation/`（队列、暂存、终态、Token 夹具等） |
| 写入/旁路测 | `health-app/src/test/java/com/healix/obs/` |
| 建议 Batch 1 测试落点 | **`health-agent` 单测**（与 Kernel 同层，无 Spring/DB） |

---

## 7. Git 工作区区分

| 类别 | 内容 |
| --- | --- |
| 历史未提交（批次 1～9 等） | `backend/.../obs/**`、`observation/**`、Ops/Tenant 前端、`schema.sql`、JobCatalog、docs/observability 设计与 ADR 等 |
| 本批 Batch 1-A | **仅新增**本核查文档；**无** Java/Vue/SQL 改动 |
| 风险 | 工作区脏；后续 1-B 提交须只含 Phase 3-A 文件，勿与批次 8/9 混提（除非用户另授权） |

`git status --short` 约 47 条条目（含大量无关 design docs）。

---

## 8. 建议新增 / 修改文件清单（待 1-B/C 授权）

### 建议新增（health-agent）

| 文件（建议路径） | 用途 | 批次 |
| --- | --- | --- |
| `.../observation/fulltrace/TraceContext.java` | Trace 级上下文（traceId/executionId/agentType/…） | 1-B |
| `.../observation/fulltrace/TraceSnapshot.java` | 显式快照（含 parentSpanId / currentSpanId） | 1-B |
| `.../observation/fulltrace/SpanHandle.java` | 观测 Span 句柄（spanId、parent、type、状态） | 1-B |
| `.../observation/fulltrace/TraceScopeManager.java` | start/end/fail、capture/restore、并行分叉辅助 | 1-B |
| `.../observation/fulltrace/CompletenessStatus.java` | COMPLETE/PARTIAL/UNKNOWN | 1-C |
| `.../observation/fulltrace/CompletenessReason.java` | ADR 签收原因码枚举 | 1-C |
| `.../observation/fulltrace/CompletenessLedger.java` | 进程内 expect/evidence/reconcile | 1-C |
| `.../observation/fulltrace/*Test.java` | Scope / Snapshot / 并行 / Ledger 测试 | 1-B～1-D |

路径包名可在 1-B 微调（`fulltrace` vs 平铺于 `observation`），但须留在 **health-agent**，避免 1-B 依赖 health-app。

### 明确不修改（本阶段）

Facade、Gateway、ToolInvoker、Prompt/ReAct、Kernel 容量、Sidecar 白名单、Writer、Schema、Ops/Tenant API、前端、`detail_sampled`、Token、`TerminalStatusCalculator`。

---

## 9. 线程上下文与并行风险

| 风险 | 说明 | Batch 1 对策 |
| --- | --- | --- |
| ThreadLocal 污染 | Context / 未来 Span 栈残留 | Scope restore finally；禁止全局 static current Trace |
| 异步丢 TL | Model Listener | Snapshot 显式传递（1-B API）；**不**在 1-A/B 改 Listener |
| 并行兄弟覆盖 | 单一 currentSpan 指针 | 分叉 Snapshot + 独立 SpanHandle（1-B API + 1-D 测试）；**不改** Invoker 生产路径 |
| 与 ToolCallSpan 混淆 | 同名「Span」 | 命名隔离：`SpanHandle` ≠ `ToolCallSpan` |

---

## 10. Ledger 与现有观测链路边界

| 边界 | Batch 1 |
| --- | --- |
| Ledger 存储 | 进程内存，有界生命周期（与 Trace Scope 同寿或显式 TTL，实现细节 1-C） |
| 与 Kernel 队列 | **不接线**；不改容量 |
| 与 Writer | **不伪造** DB 写入 evidence；可提供 `recordEvidence(...)` API 供后续批次调用 |
| 与 Sidecar | **不接线** |
| Header COMMITTED | Ledger 可接受「测试/桩」调用 `onHeaderCommitted(traceId)`；生产接线后续批 |
| COMPLETE 硬约束 | 实现于 Ledger.reconcile；遵守 ADR D2 |

---

## 11. 测试计划（授权后执行）

### 1-B（Scope）

正常/异常关闭；父子；capture/restore；CONTEXT_LOST 可识别；finally 恢复；Trace 互不污染。

### 1-C（Ledger）

expect/evidence；幂等；多原因；DETAILS_PENDING；失败/未闭合阻 COMPLETE；LEDGER_LOST → UNKNOWN；历史不自动 COMPLETE。

### 1-D（并行）

兄弟不同 spanId、相同 parent；不互相覆盖 current；一失败不影响兄弟；父在全部结束后关闭；取消/超时无无法解释开放 Span。  
**用测试内并行任务驱动 Scope API**，不改生产 Tool 调度。

命令预期（1-B 起）：

```bash
cd backend && mvn -pl health-agent -am test -Dtest='com.healix.agent.observation.fulltrace.**' -Dsurefire.failIfNoSpecifiedTests=false
```

---

## 12. 可能违反授权边界的修改点（预警）

| 若有人提议… | 判定 |
| --- | --- |
| 改 `AgentToolInvoker` 以「真正并行」 | **越界** — 停止 |
| Sidecar 开始写 Span / 改白名单 | **越界**（属后续批） |
| 改 Kernel 队列常量 | **越界** |
| 改 Facade/Gateway/Guard | **越界** |
| Schema 加 completeness 列 | **越界**（本批不 DDL） |
| 把 Ledger 放进 health-app 并拉起 Spring | 非必须；增加耦合，**不建议** 1-B/C |

---

## 13. 设计 vs 源码差异摘要

1. TraceScope / Snapshot / Ledger：**设计有、源码无**。  
2. `ToolCallSpan` ≠ 观测 Span。  
3. `ObsSpanDetail` 已可承载父子，但生产未写。  
4. 成功明细仍 NeverSample（后续批，非 1-A）。  
5. ADR 原因码尚未有 Java 枚举（1-C 落地）。

---

## 14. Batch 1-A 交付结论

| 项 | 结果 |
| --- | --- |
| 实施状态 | SURVEY COMPLETE |
| 新增文件 | 本报告 `HEALIX_AI_FULL_TRACE_PHASE3A_BATCH1A_SURVEY.md` |
| 修改生产代码 | **无** |
| 触碰禁止范围 | **无** |
| 建议进入下一批 | **是** — 待用户确认后进入 **Batch 1-B**（TraceContext / ScopeManager / SpanHandle / Snapshot） |
| WARNING | 工作区含大量历史未提交改动；1-B 须隔离文件范围 |
| DEFERRED | Sidecar/Writer/业务接线、WAL、队列改容、DDL |

---

**停止。** 等待用户确认 Batch 1-A 后方可编码 Batch 1-B。
