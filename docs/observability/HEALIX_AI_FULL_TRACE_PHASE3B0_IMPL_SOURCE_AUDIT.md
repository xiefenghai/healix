# Healix AI Full Trace — Phase 3-B.0-IMPL-0 生产源码接入核查

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-IMPL-0**（生产源码接入核查） |
| 状态 | **PHASE_3B0_IMPL0_SOURCE_AUDIT_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 类型 | **只读**源码级实施清单；**零**代码 / 配置 / Schema / DB 变更 |
| 约束 | D12～D16、C1～C3；**不**开启 D13；**不**接入生产采集；**不**启动 PERF/IMPL 编码 |
| 目的 | 为 Full Trace 详情功能正式实施建立源码级改造点清单 |

**声明：** 本批仅核查。仓库内 `PHASE3B0_SUCCESS_DETAIL_COLLECTION_ADR.md` 文件头状态字段仍可能显示 DRAFT；本报告按本批授权将 **D12～D16 / C1～C3 作为实施约束** 对齐，不改写 ADR 正文。

---

## 0. 总览：生产现网 vs 目标契约

```text
【现网事实】
AgentExecutionContext.open/close
  → AgentExecutionLog → ObservationSidecar
  → ObservationPipeline → ObservationKernel
  → PendingCoreTxnHandler / BatchingDetailSink → JDBC Writers

成功 Model/Tool：NeverSample → NOT_SAMPLED（不入 sample 队列）
QueueOfferResult：Sidecar safeOffer 后调用方丢弃
CompletenessLedger / TraceScopeManager / CollectionProfile：未接生产
Writer writeAll 返回值：Sink 忽略；无 per-detail Evidence 回传

【目标（D12 ON 后，另批授权实施）】
成功明细 Bounded Full Attempt 入队
保留 QueueOfferResult → Drop / Registry clear(C1) / Ledger
Writer 逐条 WRITTEN Evidence（C2；主闭环属 3-B.7）
L2 publishedStatus 门禁（D15；OFF 亦禁误 COMPLETE）
```

| 缺口 ID | 摘要 | 阻塞 IMPL？ |
| --- | --- | --- |
| G1 | Runtime 硬编码 `NeverSampleSuccessDetails`；无 D13 配置键 | **IMPL-1 已关闭**（`CollectionPolicy` + D13 配置，默认 OFF） |
| G2 | `offerSuccessDetail` **先 register 再 sample**；`NOT_SAMPLED`/`FULL` 不 clear Registry | **IMPL-2 已关闭**（markAccepted/clear/tombstone） |
| G3 | Sidecar `safeOffer` 丢弃 `QueueOfferResult` | **全量实施已关闭**（保留结果 → `FullTraceBridge`） |
| G4 | Kernel `discardStaged` / staging overflow **不**清 Registry | **IMPL-2 已关闭**（`DetailSink.abandon`） |
| G5 | Ledger / Orphan Aggregate **未接线** | **全量实施已关闭**（`FullTraceBridge` + `OrphanAggregate`） |
| G6 | Sink 忽略 `writeAll`；无逐条成功回传 | **全量实施已关闭**（`writeAllDetailed` + Listener） |
| G7 | 无 `CollectionProfile` 类型 / 固定版本钉扎 | **IMPL-1 已关闭**；L2 Gate 已接线 |
| G8 | Patient/Staff 归属与 Guard 差异须分别验收 | Harness E2E 已覆盖；Guard 事件仍不伪造 |

> **全量实施（2026-12-04）：** 见 `HEALIX_AI_FULL_TRACE_PHASE3B_FULL_IMPLEMENTATION_ACCEPTANCE.md`。生产 D13 仍默认 OFF。

---

## 1. ObservationRuntime：CollectionPolicy / D13 开关接入点

### 真实源码路径及类/方法

| 路径 | 类 / 方法 |
| --- | --- |
| `backend/health-app/.../obs/sidecar/ObservationRuntime.java` | `bootstrap(...)` L81–142；`forTest(...)` L148–156 |
| `backend/health-app/.../obs/NeverSampleSuccessDetails.java` | `sampleSuccessDetail` 恒 `false` |
| `backend/health-agent/.../observation/DetailSampleStrategy.java` | 策略接口 |
| `backend/health-app/.../obs/ObservationProperties.java` | 仅 `healix.obs.enabled` + datasource；**无**成功明细开关 |
| `backend/health-app/.../obs/sidecar/ObservationSidecarConfig.java` | Spring 装配 Runtime |

**不存在**名为 `CollectionPolicy` 的生产类。现网「采集策略」实质是注入 Sidecar 的 `DetailSampleStrategy` 单例。

### 当前行为

- `ObservationRuntime.bootstrap` **硬编码**：

```119:120:backend/health-app/src/main/java/com/healix/obs/sidecar/ObservationRuntime.java
        DetailSampleStrategy sampleStrategy = NeverSampleSuccessDetails.INSTANCE;
        ObservationSidecar sidecar = new ObservationSidecar(pipeline, sampleStrategy, clock);
```

- `healix.obs.enabled=false` → Runtime `DISABLED`，整旁路不装；**不等于** D13 OFF（D13 是成功明细 Bounded Full Attempt 开关）。
- 无配置项可切换成功明细采样；测试路径 `forTest` 可注入自定义策略（Mode-M / harness）。

### 目标行为（D12 / D13）

- D13 **OFF（推荐默认）**：成功明细行为与现网等价（NeverSample 或显式等价）；**L2 禁止**因缺成功明细而 COMPLETE（D15）。
- D13 **ON**：成功 Model/Tool 走 Bounded Full Attempt；保留 offer 结果；拒绝入队按 C1 clear；丢弃按 D16。
- 开关**不**改变业务 Agent 结果；不单独充当完整性结论。

### 最小改造范围

1. `ObservationProperties` 增加 D13 键（命名实施批敲定；例：`healix.obs.success-detail.bounded-full-attempt`，默认 **false**）。
2. `ObservationRuntime.bootstrap`：按开关选择 `NeverSampleSuccessDetails` vs `AlwaysSampleSuccessDetails`（或等价 Bounded 策略实现）；**禁止**默认改 ON，直至 PERF+IMPL 授权。
3. 文档区分 `healix.obs.enabled`（旁路总闸）与 D13（成功明细策略）。

### 关联 ADR

D12、D13、D15（OFF 防误 COMPLETE）、D14（`detail_sampled`≠完整性）。

### 测试要求

- 默认 OFF：成功明细 `NOT_SAMPLED`；Header 仍可写；无 sample 落库。
- ON（仅测试/授权环境）：成功明细可 `ACCEPTED` 入 sample。
- 开关翻转**不**追溯提升历史 Trace。
- 业务返回值与开关无关（旁路失败吞掉契约保持）。

### 风险与依赖

- 误开 ON 未压测 → SAMPLE 队列/Writer 压力（D11/PERF 前置）。
- 仅改策略不接线 Ledger/L2 → 仍可能误读「有明细=完整」（须 D15 门禁并行设计）。

---

## 2. 成功 Model/Tool Detail：产生 → Queue → Staging → Writer

### 真实源码路径及类/方法

| 阶段 | 路径 | 方法 |
| --- | --- | --- |
| 产生（Harness） | `AgentExecutionContext` / `AgentModelTraceListener` / `AgentToolInvoker` | `MODEL_RESPONSE`、`TOOL_CALL_COMPLETED` |
| 旁路消费 | `ObservationSidecar` | `onModelResponse` L165–199；`onToolFinished` L229–265（`OK`→`offerSuccess`） |
| 入队封装 | `ObservationSidecar.offerSuccess` | L425–429 |
| Pipeline | `ObservationPipeline.offerSuccessDetail` | L85–87：`register` + `kernel.offerSuccessDetail` |
| 内核队列 | `ObservationKernel.offerSuccessDetail` / `offerDetail` | L133–144、L176–185 → `sampleQueue` |
| Tick 排水 | `ObservationKernel.tick` → `drainDetails` → `acceptDetail` | L152–163、L257–298 |
| Staging | `stageOrOverflow` / `flushCommitted` | L316–336 |
| Sink | `BatchingDetailSink.insert` / `flushDue` / `flushNow` | L50–119 |
| Writer | `ObsDetailBatchWriter.writeAll` | L46–83 |

失败路径对照：`MODEL_ERROR` / Tool 非 OK / `TOOL_CALL_REJECTED` / `EXECUTION_FAILED` 错误明细 → `offerKeep` → **keep** 队列（不受 NeverSample 影响）。

### 当前行为

1. Sidecar 构建 `ObsModelDetail` / `ObsToolDetail`（新 `detailId`）。
2. `offerSuccess`：若策略返回 true 则置 `buf.detailSampled=true`；再 `safeOffer(offerSuccessDetail)`。
3. Pipeline **先** `detailRegistry.register(payload)`，**再** `kernel.offerSuccessDetail`。
4. 现网 NeverSample → Kernel 返回 `NOT_SAMPLED`，**不入** `sampleQueue`。
5. 若将来 ACCEPTED：`tick` 排水 → 无 COMMITTED 则 staging；COMMITTED 则 `detailSink.insert` → `registry.take` → buffer → `writeAll`。

### 目标行为（D12）

- ON：成功明细尝试入 sample（有界）；ACCEPTED ≠ WRITTEN。
- 队满 / staging 溢出 / shutdown：可测试证据（Trace Drop 或 Orphan，D16/C3）。
- OFF：等价 NeverSample；不得伪造成功 Evidence。

### 最小改造范围

- 路径本身可复用；改造集中在：**策略开关（§1）**、**offer 结果处理（§3）**、**Registry 生命周期（§4）**、**Ledger/Evidence（§5–6）**。
- 不改业务 Listener 事件名；不引入 MQ/WAL（D12）。

### 关联 ADR

D12、D16、D9/D14（`detail_sampled` 在 Sidecar TraceBuffer / Header 字段语义）。

### 测试要求

- 端到端（harness）：`MODEL_RESPONSE`/`TOOL_CALL_COMPLETED(OK)` 在 ON 时进入 sample→COMMITTED 后可写库。
- OFF：零 sample 写；keep 失败路径不受影响。
- ACCEPTED 后 kill Writer / shutdown：不得记 WRITTEN；L2≠COMPLETE。

### 风险与依赖

- 流式回调丢 ThreadLocal：Sidecar **不伪造**明细（现网契约）→ Expect 可能永不满足 → fail-closed。
- Staging 容量与 SAMPLE 队列须联合压测（PERF）。

---

## 3. QueueOfferResult：丢弃位置与保留真实结果改造点

### 真实源码路径及类/方法

| 路径 | 说明 |
| --- | --- |
| `QueueOfferResult` / `QueueOfferStatus` | `ACCEPTED` / `REJECTED_FULL` / `NOT_SAMPLED` / `REJECTED_SHUTDOWN` |
| `ObservationSidecar.safeOffer` | L436–444：捕获异常返回 `null`；**正常路径返回结果但调用方忽略** |
| 调用方 | `offerSuccess` L429；`offerKeep` L433；`onExecutionFinished`→`safeOffer(offerCore)` L367 |

Perf 驱动 `PerfLoadDriver` **会**保留结果（测试轨，非生产）。

### 当前行为

- `safeOffer` 有返回值，但 `offerSuccess` / `offerKeep` / core offer **均不分支处理** status。
- 仅 Throwable 时 `offerFailures++`；`NOT_SAMPLED`/`REJECTED_FULL` **不**计入 offerFailures，也 **不**触发 Registry clear / Ledger Drop。

### 目标行为（D12 / D16 / C1）

| Status | 目标处理 |
| --- | --- |
| `ACCEPTED` | 保留；**禁止**随后 clear 该 `detailId`（C1） |
| `NOT_SAMPLED` | ≠ Evidence；Registry **按 detailId clear**；可记策略拒绝计数；L2 禁 COMPLETE（若 Expect 含成功明细） |
| `REJECTED_FULL` | Trace-attributed `QUEUE_DROPPED` 或 Orphan（C3）；clear Registry；L2≠COMPLETE |
| `REJECTED_SHUTDOWN` | `SHUTDOWN_DISCARD` 语义；clear；L2≠COMPLETE |
| `safeOffer` 异常/`null` | 保持不阻断业务；记失败计数；不得伪造 WRITTEN |

### 最小改造范围

1. `offerSuccess`（及必要时 `offerKeep`/core）：消费 `QueueOfferResult`，按上表分支。
2. 抽取小型 `OfferOutcomeHandler`（可选）避免 Sidecar 膨胀；**仍属观测旁路**。
3. **不要**把结果抛回业务线程。

### 关联 ADR

D12 §6（ACCEPTED≠WRITTEN）、D13 ON 路径、D16、C1。

### 测试要求

- 单元：各 status → clear / 不 clear / Drop 登记断言。
- 竞态：ACCEPTED 后并发 clear 不得发生（C1）。
- `NOT_SAMPLED` 不得调用 `markDetailResult(SUCCESS)`。

### 风险与依赖

- 在 Sidecar 业务线程做 Ledger 登记需评估耗时（PERF 业务线程指标）。
- Ledger 未接线前，至少完成 Registry clear + counters，避免 F7 泄漏。

---

## 4. DetailRegistry：注册 / take / clear / 并发 / 迟到明细

### 真实源码路径及类/方法

| 路径 | API |
| --- | --- |
| `ObsDetailRegistry` | `register` / `take` / `peek` / `clear` / `size`；键 = **`detailId` only** |
| `ObservationPipeline.offerSuccessDetail` | **先** `register` **再** offer |
| `BatchingDetailSink.insert` | `take(detailId)`；disabled/closed 时 `clear(detailId)` |
| Kernel | `discardStaged` **只**丢 staging id，**不**调 Registry |

### 当前行为

- `ConcurrentHashMap`：`put`/`remove` 原子；**无** ACCEPTED 状态位；**无**按 `traceId` 批量清理 API（符合 C1「禁止按 traceId 盲目清理」的方向，但拒绝路径也未按 detailId 清）。
- **关键缺陷：** `NOT_SAMPLED` / `REJECTED_FULL` 时 payload 已 `register`，无人 `clear` → Registry **滞留**（Survey F7）。
- Staging overflow（`stageOrOverflow` 满）直接 return，**既不入 staging 也不 clear Registry** → 泄漏。
- Kernel discard / late-after-window：counters++，Registry 仍可能持有 payload。
- `take` 与迟到 `register`：同 `detailId` 极低概率（UUID）；迟到**新** detailId 可再 register；已 `take` 走写入的条目无法「复活」——但若错误 `clear` 后再有同 id 写入，现网无防重放成功语义（C1：迟到已清理 id 不得复活成功）。

### 目标行为（C1）

1. 仅按本次 `detailId` 清理；`clear` 幂等。
2. **ACCEPTED 后不得 clear**。
3. 与 `take` 竞争不得伪造 WRITTEN（take 空 → 记失败/缺失，不写库冒充成功）。
4. 禁止按 `traceId` 盲目清理。
5. 迟到已清理 `detailId` 不得复活成功 Evidence。

### 最小改造范围

1. **Pipeline 顺序调整（首选）：** sample/offer **成功后再 register**；或 offer 前 staging 决策——须保持「内核只传 id、写入前必须登记」不变量。更稳妥：**register → offer → 若非 ACCEPTED 则 clear(detailId)**。
2. Kernel discard / overflow 路径回调 Registry clear（需 Pipeline/Sink 协作接口，避免 Kernel 依赖 app 模块——可用 `DetailSink` 扩展 `discard(detailId)` 或旁路 Handler）。
3. 可选：Registry 记录 `accepted` 位，防御误 clear（C1）。

### 关联 ADR

C1、D12、D16。

### 测试要求

- NOT_SAMPLED / FULL / SHUTDOWN → `size` 回落；clear 幂等。
- ACCEPTED → clear 被拒绝或测试断言无 clear。
- take 后 clear 为空操作；缺失 payload → 不计 SUCCESS。
- 并发：多线程 register/take/clear 同 id。

### 风险与依赖

- Kernel 在 `health-agent`、Registry 在 `health-app`：清理回调边界设计勿循环依赖。
- 容量：泄漏不修则 ON 后内存上涨（PERF S 场景）。

---

## 5. CompletenessLedger：Expect / Evidence / Drop / Orphan 接入点

### 真实源码路径及类/方法

| 路径 | API |
| --- | --- |
| `CompletenessLedger` | `open` / `expect` / `evidence` / `markDetailResult` / `markHeaderCommitted` / `markQueueDropped` / `markContextLost` / `markLedgerLost` / `seal` / `query` / `reconcile` |
| `LedgerEventKind` / `EvidenceOutcome` / `CompletenessReasonCode` | DETAIL/HEADER/SPAN/QUEUE_DROP 等 |
| 生产接线 | **无**：Runtime/Sidecar/Pipeline/Writer **均未**持有 Ledger |
| Orphan/Aggregate 类型 | **观测包内不存在**专用实现（C3 仅为契约） |

`TraceScopeManager` / `SpanHandle` 同属 `fulltrace`，仅单测/集成测使用。

### 当前行为

- Phase 3-A 内核完整、进程内、线程安全；**调用方须显式编排**。
- 生产旁路完整性：**无** L0 账本、**无** L2 Bridge。
- Perf Mode-M **B 轨**可在驱动内 new Ledger（模拟，非生产）。

### 目标行为（D15 / D16 / C3）

| 接入点 | 建议时机 | Ledger API |
| --- | --- | --- |
| Trace 开账 | REQUEST_RECEIVED / Sidecar buffer 创建 | `open(traceId)` + Profile Expect 集合 |
| 成功明细 Expect | offerSuccess 前/时 | `expect(DETAIL, detailId)` |
| 入队 Drop | `REJECTED_FULL` 等 | `markQueueDropped`；满则 **Orphan**（C3） |
| Header | Core COMMITTED 回调 | `markHeaderCommitted`（≠ Detail WRITTEN） |
| 明细 Evidence | Writer 逐条成功/失败（§6） | `markDetailResult` / `evidence` |
| Shutdown | Sink/Kernel shutdown | reason `SHUTDOWN_DISCARD` + seal |
| Orphan | `markQueueDropped` 抛错/拒登 / 无 trace 关联 | **独立** Aggregate；不挂其它 Trace |

L0=`reconcile`；对外唯一权威 = **L2 publishedStatus**（Bridge，多属 3-B.1）；未实施前禁止发布 COMPLETE。

### 最小改造范围（IMPL 可分期）

1. **3-B.0-IMPL 最小：** Sidecar/Handler 持有可选 Ledger 引用；OFF 时仍可 open+seal 禁 COMPLETE，或 Bridge 直接因 Profile 无能力而禁 COMPLETE。
2. **Orphan Aggregate：** 新建旁路组件（非业务表强依赖）；计数+原因即可起步。
3. **完整 Span Expect：** 依赖 TraceScope 接线（3-B.1），勿在本批假装 Span=明细。

### 关联 ADR

D15、D16、C3、D2（继承）。

### 测试要求

- 已有 `CompletenessLedgerTest` / `CompletenessIntegrationTest` 保持。
- 新增：Sidecar 模拟 FULL → Drop；Ledger 满 → Orphan 不挂错 Trace。
- L0 COMPLETE **不得**自动变成对外 COMPLETE（无 Bridge 时断言无发布）。

### 风险与依赖

- 双容器（Sidecar TraceBuffer vs Full Trace Buffer）协调属 Survey R2/R7；Ledger 容量耗尽语义未在生产编码。
- 业务线程同步写 Ledger 的耗时未知（PERF）。

---

## 6. Writer：逐条成功证据回传能力

### 真实源码路径及类/方法

| 路径 | 行为 |
| --- | --- |
| `DetailSink.insert` | `void`；无结果 |
| `BatchingDetailSink.flushDue/flushNow` | 调用 `writer.writeAll(toWrite)` **忽略 int 返回值** |
| `ObsDetailBatchWriter.writeAll` | `@return` 成功条数（含 1062 幂等）；整批失败可改逐行 |
| `BatchingDetailSink.shutdown` | 丢弃 buffer；`addDetailShutdownDiscarded`；**不**回传 per-detail |

### 当前行为

- 批写成功数仅局部返回，Sink **丢弃** → **无**路径调用 `CompletenessLedger.markDetailResult`。
- `writeAll == batch.size()` 只证明**本批**条目成功（C2）；现网连这层都未上送。
- 逐行失败只 `incrementWriteFail`，无 `(traceId, detailId)` 失败 Evidence。

### 目标行为（C2 / D16 / 3-B.7）

- Evidence 粒度 **`(traceId, detailId)`**。
- 一批可多 Trace；一 Trace 可跨多批。
- `writeAll == size` **禁止**等同「某 Trace 全部 Expect 已满足」。
- SUCCESS / DEFINITE_FAILURE 可回传；`WRITE_UNCERTAIN` **仅**白名单真实不确定路径（PV-2；禁止启发式）。
- Shutdown 未刷：`SHUTDOWN_DISCARD`，非 SUCCESS。

### 最小改造范围

1. `ObsDetailBatchWriter`：增加逐条结果回调或返回 `List<DetailWriteResult>`（id + outcome）。
2. `BatchingDetailSink`：flush 后按条通知 `EvidenceListener` / Ledger。
3. **完整生产 COMPLETE 闭环标为 3-B.7**；3-B.0-IMPL 可先留接口，但 L2 仍禁 COMPLETE直至闭环。

### 关联 ADR

C2、D12 §7、D15、D16、R6-FINAL。

### 测试要求

- 批中部分行失败：仅成功 id → SUCCESS；失败 id → FAILED；其它 Expect 仍 MISSING。
- 1062 → SUCCESS（幂等）。
- shutdown discard → 无 SUCCESS；计数匹配。

### 风险与依赖

- 忽略返回值是 Evidence 主缺口；只开 D13 不开 3-B.7 → 仍不得 COMPLETE。
- 跨模块回调勿在 Writer 线程调用阻塞业务库。

---

## 7. Trace 创建 / 关闭及 CollectionProfile 固定版本

### 真实源码路径及类/方法

| 路径 | 作用 |
| --- | --- |
| `AgentExecutionContext.open` | 登记 + CURRENT + MDC；`REQUEST_RECEIVED` |
| `AgentExecutionContext.close` | `EXECUTION_COMPLETED` / `EXECUTION_FAILED` |
| `ObservationSidecar.onRequestReceived` | 创建内部 `TraceBuffer`（身份/token/`detailSampled`） |
| `ObservationSidecar.onExecutionFinished` | `buffers.remove`；`offerCore` |
| `TraceScopeManager` / `TraceContext` | Full Trace Scope；**未接生产** |
| `CollectionProfile` | **Java 生产代码中不存在** |

### 当前行为

- 生产 Trace 生命周期 = Harness Context + Sidecar `TraceBuffer`；**无** `collectionProfile` / rootSpanId 字段。
- Full Trace Scope/Ledger 与 Sidecar **零耦合**。
- `detailSampled` 布尔随策略预检置位，写入 Header；**≠**完整性（D14）。

### 目标行为（D15）

- `collectionProfile`：采集能力声明与**固定版本**（钉扎）；**不是**完整性结论。
- Profile 不具备成功明细全量尝试能力 / 策略未实施 / Evidence 不完整 → **不得** L2 COMPLETE。
- 历史 Trace 不因开关变更回刷 COMPLETE。

### 最小改造范围

1. 新增不可变 `CollectionProfile`（版本常量 + 能力位：如 `boundedFullAttemptSuccessDetails`）。
2. Runtime bootstrap 时按 D13 选择 Profile 版本并钉到 Trace 开账（Sidecar buffer 或 Bridge Buffer）。
3. Bridge Gate（3-B.1）读 Profile+Ledger → L2；本批只定接入点，不实施 Gate。

### 关联 ADR

D15、D13、D14、Survey R3-FINAL。

### 测试要求

- Profile 版本字符串稳定；开关 OFF 的 Profile 声明无全量成功明细能力。
- 单元：Gate 在缺能力时拒绝 COMPLETE。

### 风险与依赖

- 过早在 Header Schema 加列属独立 Schema 批；IMPL-0 可先内存字段。
- 与 Sidecar TraceBuffer / Bridge Full Trace Buffer 双结构并存（R2）。

---

## 8. Patient / Staff 两条真实生产链路差异

### 真实源码路径及类/方法

| 链路 | 入口 | ReAct | 关闭 |
| --- | --- | --- | --- |
| **Patient** | `PatientAssistantFacade`（`AgentExecutionBudget.forPatient`；`agentType=PATIENT`） | `PatientReActRunner` | `closePatientExecution` |
| **Staff** | `StaffAgentGateway.streamChat` / `doChat`（`forCareCopilot`；`CARE_COPILOT`） | `StaffReActRunner` | `closeExecution` |

观测汇合点相同：`AgentExecutionLog` → **同一** `ObservationSidecar` → Pipeline。

### 当前行为差异（影响观测字段，非两套 Pipeline）

| 维度 | Patient | Staff（Care Copilot） |
| --- | --- | --- |
| `agentType` | `PATIENT` | `CARE_COPILOT` |
| Sidecar 身份捕获 | `peopleId`；清 sessionTenant/org | `sessionTenantId` / `orgId`；清 peopleId |
| 写入线程归属 | `TenantAttributionService` → Membership `listActiveByPeople` → `resolvePatient` | `resolveCareCopilot(sessionTenantId)`；**不查** Membership |
| 内容 Guard | `AssistantInputGuard` / `AssistantReplyGuard`（**不写** ExecutionLog） | **无**对等内容 Guard；`StaffReplyStatusRule` 文本改写 |
| 配额 | 日 cap + `AiUsageGuard` 等 | 入口 `AiUsageGuard` |
| 流式 | `SseEmitter` 等 | `Consumer<AgentStreamEvent>` |

Model/Tool 明细事件源：共用 `AgentModelTraceListener` / `AgentToolInvoker`（依赖 `AgentExecutionContext.current()`）。

### 目标行为

- D12/D13 对两条链路**同一策略**；差异仅身份归属与业务 Guard。
- Expect/Evidence 规则按 agentType 无例外降级（不得 Staff「免明细」除非 Profile 显式排除且放弃 Full Trace COMPLETE 叙事）。
- Guard 不可见事件 → 不得伪造 obs 明细；完整性 fail-closed。

### 最小改造范围

- **无**需分叉 Pipeline；验收用例必须 **Patient + Staff 各至少一条** 成功路径（ON 授权后）与 OFF 对照。
- 归属回归：`TenantAttributionRules` / Pending 字段约束保持。

### 关联 ADR

D12、D15；Survey §4–5 / R4（Staff open 前拒绝等既有规则保持）。

### 测试要求

- Sidecar harness：两种 agentType 的 Header 字段与明细 offer 路径。
- Membership 多租户冲突 → UNAFFILIATED（Patient）。
- Staff 无 peopleId；Patient 无 sessionTenant 冒充。

### 风险与依赖

- 流式丢上下文对两链路均可能丢 MODEL 明细。
- Staff 无内容 Guard 事件 ≠ 观测更完整；仅业务差异。

---

## 9. 建议实施切片（仅清单，本批不编码）

| 顺序 | 切片 | 解决缺口 | 前置 |
| --- | --- | --- | --- |
| A | D13 配置 + Runtime 策略注入（默认 OFF） | G1 | ADR 约束；PERF 倾向完成后再考虑默认 ON |
| B | 保留 QueueOfferResult + Registry clear（C1） | G2–G4 | A |
| C | Ledger/Orphan 最小接线 + Profile 钉扎 | G5、G7 | B；L2 COMPLETE 仍禁 |
| D | Writer 逐条 Evidence（3-B.7） | G6 | C；成功路径 COMPLETE 必要 |
| E | Bridge L2 Gate（3-B.1） | D15 对外权威 | D 或并行但禁 COMPLETE 至 D∧策略实施 |

**本批不启动 A～E 编码。**

---

## 10. 本批边界与证据

| 项 | 结果 |
| --- | --- |
| 修改生产/测试代码 | **否** |
| 修改配置 / Schema / DB | **否** |
| 开启 D13 / 成功明细采集 | **否** |
| 启动容器 / D-SMOKE / 压测 | **否** |
| 输出文件 | `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_IMPL_SOURCE_AUDIT.md` |

### 主要只读证据源

- `ObservationRuntime` / `ObservationSidecar` / `ObservationPipeline` / `ObservationKernel`
- `ObsDetailRegistry` / `BatchingDetailSink` / `ObsDetailBatchWriter`
- `NeverSampleSuccessDetails` / `ObservationProperties`
- `CompletenessLedger` + `fulltrace/*`（未接线）
- `PatientAssistantFacade` / `StaffAgentGateway`
- 既有 Survey / ADR D12～D16 / C1～C3

---

**PHASE_3B0_IMPL0_SOURCE_AUDIT_COMPLETE — AWAITING_REVIEW**

**STOP。** 等待评审。不得自行进入 3-B.0-IMPL 编码、开启 D13 或生产采集。
