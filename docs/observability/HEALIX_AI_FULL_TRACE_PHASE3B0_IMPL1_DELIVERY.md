# Healix AI Full Trace — Phase 3-B.0-IMPL-1 交付

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-IMPL-1** |
| 状态 | **PHASE_3B0_IMPL1_READY — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 目标 | 成功明细采集策略（D13）+ `CollectionProfile` 能力声明与 Trace 钉扎 |
| 遵守 | D12～D16；默认 D13 OFF；不改 Schema/DB/业务工具；不接 Ledger；不改 Writer；不开生产 D13；不压测 |

---

## 1. 实现摘要

| 能力 | 实现 |
| --- | --- |
| `CollectionProfile` | 版本 + 策略码 + 成功/Model/Tool 能力位；OFF 明确无成功明细采集能力 |
| `CollectionPolicy` | 替代 Runtime 硬编码 `NeverSampleSuccessDetails`；D13 OFF/ON |
| D13 配置 | `healix.obs.success-detail.bounded-full-attempt`（默认 `false`）；**不**复用 `healix.obs.enabled` |
| Trace 钉扎 | Sidecar `TraceBuffer.collectionProfile` 在 REQUEST_RECEIVED / 补建时 `snapshotProfile()`；明细 offer 只用钉扎策略 |
| 生产默认 | OFF → NeverSample 等价；ON 仅 warn + 测试验证 |

### Profile 版本

| 状态 | version | strategy | success/model/tool capable |
| --- | --- | --- | --- |
| OFF | `ft-collection/v1/off` | `NEVER_SAMPLE` | 全 `false` |
| ON | `ft-collection/v1/bounded-full-attempt` | `BOUNDED_FULL_ATTEMPT` | 全 `true` |

---

## 2. 变更清单

| 文件 | 说明 |
| --- | --- |
| `.../obs/collection/CollectionProfile.java` | **新增** |
| `.../obs/collection/CollectionPolicy.java` | **新增** |
| `.../obs/AlwaysSampleSuccessDetails.java` | **新增**（ON / 测试） |
| `.../obs/ObservationProperties.java` | `SuccessDetail.boundedFullAttempt` |
| `.../resources/application.yml` | D13 默认 false |
| `.../sidecar/ObservationRuntime.java` | 经 Policy 装配；ON 打 warn |
| `.../sidecar/ObservationSidecar.java` | Policy + Profile 钉扎 |
| `.../test/.../CollectionProfileTest.java` | OFF 能力声明 / 版本 |
| `.../test/.../CollectionPolicyTest.java` | OFF/ON、与 enabled 正交、切换快照 |
| `.../test/.../CollectionPolicyPinHarnessTest.java` | 在途钉扎 vs 新 Trace |
| `.../test/.../ObservationSidecarHarnessTest.java` | 改用 Policy |

**未改：** Schema、DB、Ledger、Writer、`BatchingDetailSink` 证据回传、业务工具。

---

## 3. 配置

```yaml
healix.obs:
  enabled: ${HEALIX_OBS_ENABLED:false}   # 旁路总闸（既有）
  success-detail:
    bounded-full-attempt: ${HEALIX_OBS_SUCCESS_DETAIL_BOUNDED_FULL_ATTEMPT:false}  # D13
```

| 约束 | 状态 |
| --- | --- |
| 默认 OFF | **是** |
| 生产 application.yml 未开 ON | **是** |
| ON 时 bootstrap warn | **是** |

---

## 4. 测试结果

```text
cd backend && mvn -pl health-app -am test \
  -Dtest=CollectionProfileTest,CollectionPolicyTest,CollectionPolicyPinHarnessTest,ObservationSidecarHarnessTest \
  -Dsurefire.failIfNoSpecifiedTests=false

Tests run: 21, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

覆盖：OFF/ON、Profile 版本固定、开关切换前后在途/新 Trace、OFF 无成功明细能力、既有 Sidecar harness。

---

## 5. 明确不在本批

- Registry clear / 保留 `QueueOfferResult`（后续 IMPL）
- Ledger / Orphan / L2 Bridge
- Writer 逐条 Evidence（3-B.7）
- 生产开启 D13 / 压测 / 定容

---

## 6. 设计文档关系

- 本交付落实 ADR **D12 策略可切换骨架** + **D13 开关** + **D15 Profile 声明与钉扎**（完整性门禁仍未接线）。
- 源码审计缺口 G1/G7：**部分关闭**；G2～G6 仍开放。

---

**PHASE_3B0_IMPL1_READY — AWAITING_REVIEW**

**STOP。**
