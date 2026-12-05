# Healix AI Observability Phase 3-A — Batch 1-C Delivery

**状态：Batch 1-C COMPLETE — STOP**  
**日期**：2026-12-04  
**范围**：纯内存 `CompletenessLedger`（Expect / Evidence / reconcile）  
**不含**：Sidecar 接入、业务链路、持久化、Batch 1-D

---

## 1. 新增文件清单

### 主代码 `health-agent/.../observation/fulltrace/`

| 文件 | 职责 |
|------|------|
| `CompletenessStatus.java` | 主状态：`COMPLETE` / `PARTIAL` / `UNKNOWN` |
| `CompletenessReasonCode.java` | ADR 原因码枚举（11 项） |
| `LedgerEventKind.java` | Expect/Evidence kind：`EVENT`/`HEADER`/`DETAIL`/`SPAN`/`QUEUE_DROP` |
| `EvidenceOutcome.java` | `SUCCESS` / `FAILED` / `UNCERTAIN` |
| `LedgerRegisterOutcome.java` | `ACCEPTED` / `DUPLICATE` / `CONFLICT` |
| `TraceCompletenessView.java` | 不可变查询/reconcile 快照 |
| `CompletenessLedger.java` | 进程内账本 API + 判定规则 |

### 测试

| 文件 | 覆盖 |
|------|------|
| `CompletenessLedgerTest.java` | 指令要求的 20 场景 + 补充（UNKNOWN 不降 COMPLETE、业务成功不清除观测失败）共 22 用例 |

### 交付

| 文件 |
|------|
| `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3A_BATCH1C_DELIVERY.md` |

---

## 2. 修改文件清单

**无。**

- 未修改 Batch 1-B 已签收类（`TraceContext` / `TraceSnapshot` / `SpanHandle` / `TraceScopeManager` / `SpanState`；mtime 仍为 1-B 时刻）。
- 未修改 ObservationKernel / Pipeline / Writer / Facade / Schema / 前端等禁止范围。
- 未执行 reset / clean / stash / checkout；历史约 47 条脏项完整保留。

---

## 3. 核心 API 与状态模型

### API（`CompletenessLedger`）

| 方法 | 语义 |
|------|------|
| `open(traceId)` | 初始化 Trace 账本（幂等） |
| `expect(traceId, kind, id)` | 登记 Expect |
| `evidence(traceId, kind, id, outcome[, note])` | 登记 Evidence |
| `addReason(traceId, code)` | 登记 sticky 不完整原因 |
| `markHeaderCommitted(traceId)` | Header COMMITTED；默认进入 `DETAILS_PENDING` |
| `markDetailsPending(traceId)` | 显式明细待完成 |
| `markDetailResult(traceId, detailId, outcome)` | 明细完成/失败/不确定 |
| `expectSpanClose` / `markSpanClosed` | Span 未闭合期望与闭合证据 |
| `markQueueDropped` | 队列丢弃 → `QUEUE_DROPPED` + seal |
| `markContextLost` | → `CONTEXT_LOST` |
| `markLedgerLost` | → `UNKNOWN` + `LEDGER_LOST`；清空证据链 |
| `seal(traceId)` | 封印：禁止升 `COMPLETE` |
| `query` / `reconcile` | 查询 / 确定性判定 |

线程安全：按 Trace 账户 `synchronized`；登记结果不暴露内部可变集合。无 Spring/DB/MQ/ThreadLocal 证据传递。

### 状态模型

- **主状态（单选）**：仅 `COMPLETE` / `PARTIAL` / `UNKNOWN`
- **原因码（可多选）**：见第 6 节
- **与业务终态正交**：不触碰 `TerminalStatusCalculator`

---

## 4. Expect / Evidence 幂等语义

- 幂等键：`(traceId, kind, id)`（实现内 `LedgerKey(kind, id)`，账户已按 trace 隔离）
- 重复 Expect（同键）→ `DUPLICATE`，不新增
- 重复 Evidence（同键且 outcome/note 一致）→ `DUPLICATE`
- 同键不同 outcome/note → `CONFLICT`，**不覆盖**原记录
- 失败不得登记为 `SUCCESS` Evidence；观测失败原因不因业务成功证据被清除

---

## 5. COMPLETE / PARTIAL / UNKNOWN 判定

### COMPLETE（须同时）

- 至少有 Expect，且**全部**有 `SUCCESS` Evidence
- 无未解决原因（含 `DETAILS_PENDING` / `SPAN_NOT_CLOSED` / `MISSING_DETAIL` / 丢弃 / 写失败等）
- 未 `sealed`、未 `ledgerLost`
- **禁止**仅凭 Header COMMITTED、缺失败记录、单次异步成功推断

### PARTIAL

- 有明确不完整原因或 Expect 未齐，且无 UNKNOWN 强制原因
- 硬失败原因（`WRITE_FAILED` / `QUEUE_DROPPED` / `CORE_FAILED` / `SHUTDOWN_DISCARD`）reconcile 时**自动 seal**

### UNKNOWN

- `LEDGER_LOST` / `WRITE_UNCERTAIN` / `CONTEXT_LOST` / `LEGACY` 任一存在
- 账本缺失（从未 open）→ `query`/`reconcile` 返回 `UNKNOWN` + `LEDGER_LOST`
- **不得**自动解释/降级为 `COMPLETE`

### 迟到证据

- `seal()` 或硬失败/UNKNOWN 自动封印后：即使后续补齐成功 Evidence，主状态**不得**升为 `COMPLETE`（符合 ADR）

### Header / 明细 / Span

- Header COMMITTED 且明细未齐 → `DETAILS_PENDING`，不得 COMPLETE
- 明细成功后可清除 pending 再 reconcile
- 明细 `FAILED` → `PARTIAL` + `WRITE_FAILED`；`UNCERTAIN` → `UNKNOWN` + `WRITE_UNCERTAIN`
- 未闭合 Span → `SPAN_NOT_CLOSED`；闭合成功后可 COMPLETE（未封印时）

---

## 6. 原因码覆盖清单

| 原因码 | 覆盖 |
|--------|------|
| `MISSING_DETAIL` | Expect 无成功 Evidence |
| `CONTEXT_LOST` | `markContextLost` / `addReason` |
| `WRITE_FAILED` | 明细/Header 确认失败 |
| `WRITE_UNCERTAIN` | 写入结果不确定 |
| `SPAN_NOT_CLOSED` | SPAN Expect 未成功闭合 |
| `QUEUE_DROPPED` | `markQueueDropped` |
| `DETAILS_PENDING` | Header 后明细未齐 |
| `CORE_FAILED` | 通用 EVENT 失败 Evidence |
| `LEGACY` | sticky 原因 |
| `SHUTDOWN_DISCARD` | sticky 原因 |
| `LEDGER_LOST` | `markLedgerLost` / 账本缺失 |

---

## 7. 测试结果

```bash
cd backend && mvn -pl health-agent -am test \
  -Dtest=CompletenessLedgerTest,TraceContextTest,SpanHandleTest,TraceScopeManagerTest,TraceSnapshotTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

```
CompletenessLedgerTest: Tests run: 22, Failures: 0, Errors: 0
TraceContextTest: 3
TraceSnapshotTest: 6
SpanHandleTest: 4
TraceScopeManagerTest: 9
总计: Tests run: 44, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

场景 1–20 均有对应断言；另含 UNKNOWN 不降 COMPLETE、业务成功不清除观测失败。

---

## 8. Maven 构建结果

`health-common` / `health-core` / `health-agent` reactor：**BUILD SUCCESS**（javac release 21）。

说明：单独 `mvn -pl health-agent`（无 `-am`）时可能因本地 reactor/依赖解析差异触发与本批无关的既有 assistant 源码编译噪声；验收以 `-pl health-agent -am` 为准。

---

## 9. Git 工作区对比

| 项 | 结果 |
|----|------|
| 实施前 `git status --short` | 47 行 |
| 实施后 `git status --short` | 47 行（顶层条目不变：`observation/` 本已 `??`） |
| 本批实质新增 | `fulltrace/` 下 7 个主类 + 1 个测试 + 本报告 |
| Batch 1-B 五文件 | 未改动（仍为 17:40 时间戳） |
| diff --stat（已跟踪文件） | 无变更 |

---

## 10. 禁止范围逐项确认

| 禁止项 | 触碰？ |
|--------|--------|
| ObservationSidecar / Kernel / Pipeline | 否 |
| ObsCoreTxnWriter / ObsDetailBatchWriter | 否 |
| PatientAssistantFacade / StaffAgentGateway / AgentModelTraceListener | 否 |
| AgentExecutionContext / Guard / 业务事件生产 | 否 |
| TerminalStatusCalculator | 否 |
| Ops / Tenant API / detail_sampled 查询 | 否 |
| Schema / DDL / DML / WAL / Spool / Kafka | 否 |
| 队列容量/超时/丢弃策略 | 否 |
| Batch 1-A / 1-B 签收实现 | 否 |
| 历史批次 1～9 文件 | 否 |
| 全仓格式化 / 无关重构 | 否 |

---

## 11. WARNING / DEFERRED

| 项 | 说明 |
|----|------|
| DEFERRED | Batch 1-D 及 Sidecar / 生产链路接入（须单独授权） |
| DEFERRED | §8.0.5 中 `instrumentationVersion` / 规则集版本门闩（本批内存规则未强制；接入期补） |
| DEFERRED | Ledger 持久化 / WAL（ADR 已接受首期内存边界） |
| WARNING | `seal` 后即使证据齐仍保持 PARTIAL——符合「不随意升级」；生产需明确封印触发点（硬失败自动 seal + 超时窗） |
| WARNING | `markLedgerLost` 清空 Expect/Evidence，故意禁止残片推断 COMPLETE |
| WARNING | 本批不改造 Tool 并行执行器；Span 父子仍以 1-B Scope 为准，Ledger 只记账 |

---

## 12. STOP

**Batch 1-C COMPLETE — STOP**

不得自动进入 Batch 1-D；不得接入 Sidecar；不得做生产集成。  
等待用户与架构评审验收。
