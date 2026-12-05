# Healix AI Observability Phase 3-A — Batch 1-B Delivery

**状态**：COMPLETE — STOP（不得自动进入 Batch 1-C）  
**日期**：2026-12-04  
**范围**：`TraceContext` / `SpanHandle` / `TraceScopeManager` / `TraceSnapshot` 核心上下文与 Span 生命周期  
**不含**：CompletenessLedger、ObservationSidecar/Pipeline 接入、业务链路改造

---

## 1. 新增文件清单

### 主代码（`health-agent/.../observation/fulltrace/`）

| 文件 | 职责 |
|------|------|
| `SpanState.java` | Span 生命周期枚举：`OPEN` / `CLOSED` / `FAILED` |
| `TraceContext.java` | 不可变 Trace 身份（traceId / executionId / agentType） |
| `TraceSnapshot.java` | 不可变跨线程快照（traceId + parentSpanId + currentSpanId） |
| `SpanHandle.java` | 单 Span 句柄；CAS 关闭；幂等 / CONFLICT |
| `TraceScopeManager.java` | Scope 栈、start/end/fail、capture/restore |

### 测试

| 文件 | 覆盖 |
|------|------|
| `TraceContextTest.java` | 字段约束、隔离、相等性 |
| `SpanHandleTest.java` | 正常/异常/重复/并发关闭、终态冲突 |
| `TraceScopeManagerTest.java` | 根/子 Span、父子、清理、线程复用、并行隔离 |
| `TraceSnapshotTest.java` | capture/restore、跨线程、子任务异常、缺失 Snapshot |

**修改文件清单**：无（未改动任何历史未提交文件）。

---

## 2. 核心 API 说明

### TraceContext
- `TraceContext.of(traceId)` / `of(traceId, executionId, agentType)`
- 不可变；不承载业务对象 / Prompt / 思维链
- 无全局静态 current Trace

### SpanHandle
- 工厂：`SpanHandle.open(...)`（包内，由 Manager 调用）
- `closeNormal()` / `closeFailed(errorCode)` → `CloseOutcome`：`CLOSED_NOW` | `ALREADY_CLOSED` | `CONFLICT`
- 与业务 `ToolCallSpan` 无关；不写库

### TraceScopeManager
- `open(TraceContext|traceId)` → `Scope`（`AutoCloseable`）
- `startSpan(spanType, spanName)`：父 Span = 当前栈顶（或 Snapshot 附着父）
- `endSpan(handle)` / `failSpan(handle, errorCode)`
- `currentSpanId()` / `currentTraceId()` / `currentTraceContext()`
- `captureContext()` → `TraceSnapshot`（无 Scope 时抛错，不伪造父子）
- `restoreContext(snapshot)` → 新 `Scope`；finally 恢复进入前 Frame

### TraceSnapshot
- `of(traceId, parentSpanId, currentSpanId)`
- 不可变；可跨线程多次 restore；子任务不得修改共享 Snapshot

---

## 3. 生命周期状态转换

```
OPEN ──closeNormal()──► CLOSED
OPEN ──closeFailed()──► FAILED

CLOSED + closeNormal()  → ALREADY_CLOSED（幂等，不二次跃迁）
FAILED + closeFailed()  → ALREADY_CLOSED
CLOSED + closeFailed()  → CONFLICT（状态不变）
FAILED + closeNormal()  → CONFLICT（状态不变）
```

- 并发关闭：CAS 保证仅一次 `CLOSED_NOW`
- `Scope.close()`：本地栈仍 OPEN 的 Span 强制 `closeFailed("SCOPE_CLOSED")`，并清理 ThreadLocal，恢复 previous Frame
- Manager `endSpan` 在 `CONFLICT` 时抛 `IllegalStateException`

---

## 4. Snapshot 并发隔离设计

1. 父线程 `captureContext()` 冻结 `traceId` + 当时 `parentSpanId`
2. 每个并行子任务各自 `restoreContext(同一 Snapshot)` → 独立 `Frame`（`attachParentSpanId` = 捕获父）
3. 子任务 `startSpan` 得到独立 `SpanHandle`；`parentSpanId` 均等于捕获父
4. 各线程 `currentSpanId` 互不共享（每线程独立 ThreadLocal Frame）
5. 子 `Scope.close()` 只恢复本线程进入前绑定；不影响父线程栈
6. 一子异常 / fail 不关闭父 Span，不污染另一子任务 Frame
7. 禁止用单一 ThreadLocal 同时表达多个并行子 Span；必须显式 restore

---

## 5. 测试命令与结果

```bash
cd backend && mvn -pl health-agent test \
  -Dtest=TraceContextTest,SpanHandleTest,TraceScopeManagerTest,TraceSnapshotTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

**实际结果**：

```
Tests run: 22, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

- TraceContextTest: 3
- SpanHandleTest: 4
- TraceScopeManagerTest: 9（含并行双子女隔离）
- TraceSnapshotTest: 6（含跨线程 restore、子异常隔离）

**Build**：`mvn -pl health-agent -am ...` 编译通过；`health-agent` javac release 21 OK。

---

## 6. Git 工作区

### 实施前 / 后策略
- 仅新增 `fulltrace/` 下 9 个文件（5 main + 4 test）+ 本交付文档
- 未执行 reset / clean / stash / checkout
- 未修改 Batch 1-A 报告的历史脏文件（约 47 项仍保持原状）

### Diff 说明
全部为 **untracked 新增**，无对已跟踪文件的 diff：

```
?? backend/health-agent/src/main/java/com/healix/agent/observation/fulltrace/
?? backend/health-agent/src/test/java/com/healix/agent/observation/fulltrace/
?? docs/observability/HEALIX_AI_FULL_TRACE_PHASE3A_BATCH1B_DELIVERY.md
```

（`observation/` 目录本身此前已因 Phase 1/2 未提交内容而处于 `??`；本批只在其下新增 `fulltrace/`，未改动同目录既有类。）

---

## 7. 禁止范围核对

| 禁止项 | 是否触碰 |
|--------|----------|
| CompletenessLedger | 否 |
| ObservationSidecar / Pipeline / Kernel | 否 |
| AgentExecutionContext / ToolInvoker / Facade / Gateway | 否 |
| Writer / Schema / DDL / Guard / Prompt / Tool / ReAct | 否 |
| Phase 1/2 契约、队列容量、WAL/MQ | 否 |
| Ops / Tenant API / 前端 | 否 |

---

## 8. WARNING / DEFERRED

| 项 | 说明 |
|----|------|
| DEFERRED | CompletenessLedger → Batch 1-C（待单独确认） |
| DEFERRED | Sidecar / Pipeline 接入 → 后续批次 |
| DEFERRED | 真实 Tool 并行执行器 / AgentToolInvoker 改造 → 不在本批 |
| WARNING | `Scope.close()` 对未 end 的本地 Span 强制 `SCOPE_CLOSED`；生产接入仍须 try/finally 显式 end/fail |
| WARNING | `knownTraces` ConcurrentMap 仅为轻量登记，非跨线程权威栈，不对外暴露 |
| WARNING | Maven `-Dtest=...fulltrace.*` 对 reactor 上游模块需配合 `-Dsurefire.failIfNoSpecifiedTests=false` |

---

## 9. 停止条件

**Batch 1-B 已完成并停止。**  
Batch 1-C（CompletenessLedger）须用户单独确认后方可开始。
