# Healix AI Full Trace — Phase 3-B 全量实施最终验收

| 项 | 内容 |
| --- | --- |
| 任务 | **PHASE-3B-FULL-IMPLEMENTATION** |
| 状态 | **PHASE_3B_FULL_IMPLEMENTATION_READY — AWAITING_FINAL_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | IMPL-1～7 + 3-B.7 Evidence 对账 + 3-B.8 L2 publishedStatus |
| 生产 D13 | **OFF**（`healix.obs.success-detail.bounded-full-attempt=false`） |
| Schema / 生产 DB | **未修改**；**未连接生产库** |
| 签收状态 | **不得**自行改为 SIGNED |

---

## 1. 端到端结论

在**不开启生产 D13**、不改 Schema、不接生产库的前提下，已完成：

- 成功明细策略与 Profile 钉扎（IMPL-1）
- Registry C1 生命周期（IMPL-2）
- QueueOfferResult 真实保留与 Drop/Orphan（IMPL-3）
- CompletenessLedger 生产接线（IMPL-4）
- Profile / Bridge TraceBuffer 生命周期与 OFF 禁 COMPLETE（IMPL-5）
- Writer 逐条 Evidence（IMPL-6 / C2）
- Patient/Staff 统一 Sidecar 路径收口（IMPL-7）
- Evidence 对账报告（3-B.7）
- L2 `publishedStatus` 门禁（3-B.8）

**端到端完整性验收（测试环境 ON 路径）：** 具备成功明细能力的 Profile + 真实 WRITTEN Evidence + 无阻断原因 → L2 允许 `COMPLETE`；OFF / FULL / UNCERTAIN / 丢容器等 → **禁止** COMPLETE。

---

## 2. 全部变更文件清单（本全量实施相关）

### 2.1 核心生产代码

| 路径 | 角色 |
| --- | --- |
| `.../obs/collection/CollectionProfile.java` | 能力声明 + 版本 |
| `.../obs/collection/CollectionPolicy.java` | D13 策略门面 |
| `.../obs/AlwaysSampleSuccessDetails.java` | ON 策略 |
| `.../obs/NeverSampleSuccessDetails.java` | OFF 策略（注释更新） |
| `.../obs/ObservationProperties.java` | D13 配置项 |
| `.../resources/application.yml` | D13 默认 false |
| `.../obs/detail/ObsDetailRegistry.java` | C1 状态机 |
| `.../obs/detail/DetailWriteResult.java` | 逐条写结果 |
| `.../obs/detail/DetailEvidenceListener.java` | Evidence 回调 |
| `.../obs/detail/ObsDetailBatchWriter.java` | `writeAllDetailed` |
| `.../obs/detail/BatchingDetailSink.java` | abandon + Evidence 分发 |
| `.../obs/ObservationPipeline.java` | offer→Registry mark/clear |
| `.../agent/observation/DetailSink.java` | `abandon` |
| `.../agent/observation/ObservationKernel.java` | discard/shutdown→abandon |
| `.../obs/fulltrace/OrphanAggregate.java` | C3 Orphan |
| `.../obs/fulltrace/FullTraceBuffer.java` | Bridge TraceBuffer |
| `.../obs/fulltrace/FullTraceBufferEntry.java` | 条目（钉扎 Profile） |
| `.../obs/fulltrace/FullTraceBridge.java` | Ledger+Offer+Evidence+L2 |
| `.../obs/fulltrace/PublishedCompleteness.java` | L2 发布体 |
| `.../obs/fulltrace/EvidenceReconcileReport.java` | 3-B.7 对账 |
| `.../obs/sidecar/ObservationSidecar.java` | Offer 保留 + Bridge 钩子 |
| `.../obs/sidecar/ObservationRuntime.java` | 装配 Bridge + Listener |

### 2.2 测试

| 路径 |
| --- |
| `.../obs/collection/CollectionProfileTest.java` |
| `.../obs/collection/CollectionPolicyTest.java` |
| `.../obs/collection/CollectionPolicyPinHarnessTest.java` |
| `.../obs/detail/ObsDetailRegistryC1Test.java` |
| `.../obs/detail/DetailWriteEvidenceTest.java` |
| `.../obs/fulltrace/FullTraceBridgeMatrixTest.java` |
| `.../obs/fulltrace/FullTraceEndToEndHarnessTest.java` |
| 既有 `ObservationSidecarHarnessTest` / `ObservationDetailOrchestrationTest` 等已适配 |

### 2.3 文档

| 路径 |
| --- |
| `HEALIX_AI_FULL_TRACE_PHASE3B0_IMPL1_DELIVERY.md` |
| `HEALIX_AI_FULL_TRACE_PHASE3B0_IMPL2_DELIVERY.md` |
| `HEALIX_AI_FULL_TRACE_PHASE3B0_IMPL_SOURCE_AUDIT.md`（缺口更新） |
| **本文件** `HEALIX_AI_FULL_TRACE_PHASE3B_FULL_IMPLEMENTATION_ACCEPTANCE.md` |

---

## 3. 各模块实现情况

| 模块 | 状态 | 说明 |
| --- | --- | --- |
| IMPL-1 Profile/Policy/D13 | **完成** | 默认 OFF；Trace 钉扎 |
| IMPL-2 Registry C1 | **完成** | PENDING/ACCEPTED/TERMINAL |
| IMPL-3 QueueOfferResult | **完成** | Sidecar 保留结果 → Bridge |
| IMPL-4 Ledger | **完成** | Expect/Evidence/Drop；满载/拒登→Orphan |
| IMPL-5 Buffer/Profile | **完成** | Bridge Buffer + OFF 禁 COMPLETE |
| IMPL-6 Writer Evidence | **完成** | `(traceId,detailId)` 逐条回调 |
| IMPL-7 Patient/Staff | **完成** | 统一 Sidecar；业务入口未改语义 |
| 3-B.7 对账 | **完成** | `reconcileEvidence`；禁止计数相等推导 |
| 3-B.8 L2 | **完成** | `publish()` 唯一权威 |

---

## 4. Patient / Staff 真实接入证据

| 证据 | 位置 |
| --- | --- |
| Patient `AgentExecutionContext.open(PATIENT)` → Sidecar | `FullTraceEndToEndHarnessTest.patientOffProfile...` |
| Staff `CARE_COPILOT` → Sidecar → Bridge ON COMPLETE | `FullTraceEndToEndHarnessTest.staffOnPath...` |
| 生产装配挂 Observer | `ObservationRuntime.bootstrap` → `AgentExecutionLog.setObserver(sidecar)` |
| 业务 Facade/Gateway | **未改**业务工具/Guard；仍经既有 ExecutionLog 事件 |

不制造不存在的 Guard 事件；Input/Reply Guard 仍不可见（符合 Survey）。

---

## 5. Registry 生命周期证据

见 `ObsDetailRegistryC1Test`：幂等 clear、ACCEPTED 禁 clear、take/abandon 竞争、迟到 tombstone、NOT_SAMPLED、FULL、shutdown abandon。

---

## 6. QueueOfferResult 真实路径证据

| 路径 | 行为 |
| --- | --- |
| Sidecar `offerSuccess`/`offerKeep` | 保留 `safeOffer` 返回值 → `FullTraceBridge.onDetailOffer` |
| Pipeline | ACCEPTED→`markAccepted`；否则 `clear` |
| ACCEPTED ≠ WRITTEN | Bridge 仅 Expect，WRITTEN 等 Writer 回调 |
| 无 Buffer | Orphan（不挂错 Trace） |

---

## 7. Writer 逐条 Evidence 证据

| 项 | 证据 |
| --- | --- |
| API | `ObsDetailBatchWriter.writeAllDetailed` → `List<DetailWriteResult>` |
| 分发 | `BatchingDetailSink.dispatchWrite` → `DetailEvidenceListener` |
| 单批多 Trace | `DetailWriteEvidenceTest.singleBatchMultipleTraces...` |
| 单 Trace 多批 | `DetailWriteEvidenceTest.singleTraceAcrossBatches` |
| UNCERTAIN | 测试经 `DetailWriteResult.uncertain` → L2 UNKNOWN（禁止启发式生产路径） |

---

## 8. Ledger 与 Orphan 证据

| 项 | 实现 |
| --- | --- |
| Expect DETAIL | Profile 具备能力时 onDetailOffer |
| Evidence | `markDetailResult` via Writer 回调 |
| Drop | `markQueueDropped`；失败→Orphan |
| 满载拒 open | Buffer/活跃 Trace 上限 → `ledgerOpenRejected` Orphan |
| 双容器丢失 | `markBufferLost` / `markLedgerLost` → L2 UNKNOWN |

---

## 9. 3-B.7 对账结果

`FullTraceBridge.reconcileEvidence(traceId)` 返回：

- L0 `TraceCompletenessView`（原始事实）
- L2 `PublishedCompleteness`
- Orphan 总计

`countsEqualButNotProofOfComplete` 显式禁止「Expect 数=Evidence 数 ⇒ COMPLETE」。

---

## 10. L2 publishedStatus 规则

| 条件 | L2 |
| --- | --- |
| Profile 无成功明细能力（OFF） | **PARTIAL**（`PROFILE_OFF_OR_NO_CAPABILITY`） |
| Buffer / Ledger 丢失 | **UNKNOWN** |
| QUEUE_DROPPED / WRITE_FAILED / WRITE_UNCERTAIN / SHUTDOWN_DISCARD / MISSING_DETAIL / … | **非 COMPLETE** |
| L0≠COMPLETE | **非 COMPLETE** |
| Profile 有能力 ∧ L0 COMPLETE ∧ 无阻断 | **COMPLETE**（`GATE_PASS`） |

L0 不得原样外泄为对外 COMPLETE。

---

## 11. 测试矩阵与实际结果

### 构建

```text
cd backend && mvn -pl health-app,health-agent -am test \
  '-Dtest=com.healix.obs.**,com.healix.agent.observation.**' \
  -Dsurefire.failIfNoSpecifiedTests=false

Tests run: 207, Failures: 0, Errors: 0, Skipped: 1
BUILD SUCCESS
```

**未声称整仓全量测试**（仅 `obs` + `agent.observation` 包）。

### 矩阵映射

| 类别 | 覆盖用例（代表） | 结果 |
| --- | --- | --- |
| A 生命周期 | C1Test：NOT_SAMPLED/FULL/shutdown/clear/take/迟到 | PASS |
| B Writer | DetailWriteEvidenceTest；UNCERTAIN 矩阵 | PASS |
| C Ledger | BridgeMatrix：Drop/Orphan/丢失/重复路径 | PASS |
| D Trace | EndToEnd：Patient OFF、Staff ON、CLIENT_GONE、Profile 钉扎 | PASS |
| E L2 | BridgeMatrix：COMPLETE 门禁全集 | PASS |

---

## 12. 未解决 WARNING / DEFERRED

| 项 | 说明 |
| --- | --- |
| PV-2 WRITE_UNCERTAIN 生产白名单 | 仅测试可注入 UNCERTAIN；无额外启发式 |
| PV-4 容量数字 | Buffer/Ledger 界 4096 为保护值，**未**容量冻结 |
| Span Expect 全量 | Bridge 未强制 Root Span Expect；Span≠Detail WRITTEN 仍成立 |
| completeness 列持久化 | **无 Schema**；L2 仅进程内 |
| 生产 D13 ON | **禁止**直至单独授权 + PERF |
| Sidecar TraceBuffer vs Bridge Buffer TTL 协调 | 有界拒绝→Orphan；长期淘汰策略 DEFERRED |
| 流式丢 ThreadLocal | 仍不伪造明细（既有契约） |

---

## 13. 生产 D13 开关状态

```yaml
healix.obs.success-detail.bounded-full-attempt: false  # 默认
```

Runtime 若读到 ON 仅打 warn，**本交付未在生产配置开启**。

---

## 14. 是否达到端到端完整性验收标准

| 标准 | 判定 |
| --- | --- |
| 采集→Registry→Queue→Writer→Evidence→Ledger→L2 闭环（测试可证） | **是** |
| OFF 不得误 COMPLETE | **是** |
| ACCEPTED ≠ WRITTEN | **是** |
| C1/C2/C3 行为可测 | **是** |
| Patient/Staff 统一旁路 | **是** |
| 生产默认安全（D13 OFF、无 Schema、无生产库） | **是** |
| 可对外宣称生产已开启 Full Trace COMPLETE 采集 | **否**（D13 OFF；需单独授权） |

---

**PHASE_3B_FULL_IMPLEMENTATION_READY — AWAITING_FINAL_REVIEW**

**STOP。** 等待最终评审；不得自行 SIGNED。
