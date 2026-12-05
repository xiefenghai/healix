# Healix AI Full Trace — Phase 3-B.0-IMPL-2 交付

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-IMPL-2** |
| 状态 | **PHASE_3B0_IMPL2_READY — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 目标 | 落实 ADR **C1**：修复 `ObsDetailRegistry` 生命周期 |
| 遵守 | D12～D16、C1～C3；不改 Schema/DB/Writer 持久化；不开生产 D13；不接 Ledger / 3-B.7；不压测 |

---

## 1. 生命周期（成功明细）

```text
register(PENDING)
    ├─ REJECTED_TERMINAL / REJECTED_ACCEPTED → 不入队（禁止复活）
    └─ REGISTERED
         → kernel.offer*
              ├─ ACCEPTED → markAccepted(ACCEPTED)  ※此后 clear 禁止
              │                 → tick → insert → take → buffer → writeAll
              │                 → 丢弃路径 → abandon(TERMINAL)  ※非 WRITTEN / 非 WRITE_UNCERTAIN
              └─ NOT_SAMPLED / REJECTED_FULL / REJECTED_SHUTDOWN
                    → clear(PENDING→TERMINAL)  ※幂等
```

| 规则 | 落实 |
| --- | --- |
| 仅按 `detailId` 清理 | API 无按 `traceId` 清理 |
| `clear` 幂等 | `CLEARED` / `IDEMPOTENT` |
| ACCEPTED 后禁止 `clear` | `FORBIDDEN_ACCEPTED` |
| `take` 竞争不伪造 WRITTEN | 空 `Optional`；Sink 不计成功写入 |
| 迟到已清理不得复活 | tombstone → `REJECTED_TERMINAL` |
| NOT_SAMPLED / FULL / SHUTDOWN | Pipeline `clear` 或 Kernel `abandon` 队列/暂存 |
| WRITE_UNCERTAIN 分立 | Registry **无** UNCERTAIN/WRITTEN/SUCCESS 相位 |

---

## 2. 变更清单

| 文件 | 变更 |
| --- | --- |
| `ObsDetailRegistry.java` | 状态机 PENDING/ACCEPTED/TERMINAL；`register`/`markAccepted`/`clear`/`take`/`abandon` |
| `ObservationPipeline.java` | offer 后按结果 markAccepted / clear；tombstone 拒绝入队 |
| `DetailSink.java` | 新增 `abandon(detailId)` 默认方法 |
| `ObservationKernel.java` | staging/相位拒绝/shutdown 队列 → `abandon` |
| `BatchingDetailSink.java` | 关闭路径改 `abandon`；实现 `abandon` |
| `ObsDetailRegistryC1Test.java` | **新增** C1 并发/幂等/迟到/终态测试 |

**未改：** Schema、DB、`ObsDetailBatchWriter` 持久化逻辑、Ledger、生产 D13（仍默认 OFF）。

---

## 3. 测试结果

```text
cd backend && mvn -pl health-app,health-agent -am test \
  -Dtest=ObsDetailRegistryC1Test,ObservationDetailOrchestrationTest,\
ObservationSidecarHarnessTest,CollectionPolicyPinHarnessTest,\
ObservationQueueTest,ObservationStagingTest,AdmissionScenarioTest \
  -Dsurefire.failIfNoSpecifiedTests=false

Tests run: 43, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

C1 专项覆盖：幂等 clear、ACCEPTED 禁 clear、take/abandon 竞争、迟到复活拒绝、NOT_SAMPLED、SAMPLE FULL、shutdown abandon、无 WRITE_UNCERTAIN 相位、并发 clear。

---

## 4. 明确不在本批

- Ledger / Orphan 接线（C3 生产路径）
- Writer 逐条 Evidence / WRITE_UNCERTAIN 白名单（3-B.7 / PV-2）
- Sidecar `safeOffer` 结果上报 Ledger（结果已在 Pipeline 层消费于 Registry）
- 生产开启 D13、压测、下一批 IMPL

---

## 5. 审计缺口更新

| 缺口 | IMPL-2 后 |
| --- | --- |
| G2 Registry 拒绝后不 clear / 先 register | **关闭**（Pipeline 终态 clear + tombstone） |
| G4 discard/overflow 不清 Registry | **关闭**（Kernel `abandon`） |
| G3 Sidecar 丢弃 QueueOfferResult | **部分**：Pipeline 已按结果处理 Registry；Ledger 仍未接 |
| G5 / G6 | 仍开放 |

---

**PHASE_3B0_IMPL2_READY — AWAITING_REVIEW**

**STOP。**
