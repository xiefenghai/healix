# Healix AI Full Trace — Phase 3-B.0-PERF-1-S1 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S1** |
| 状态 | **PHASE_3B0_PERF1_S1_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | Mode-M · **仅 A 轨** · `S1_NORMAL`（并发1 / 请求100 / 无突发） |
| 遵守 | 未扩至 S2～S7；未连外部 DB/Redis/Kafka；未启 Mode-D；未开生产成功明细；未冻容量 |

---

## 1. 运行参数与 runId

| 参数 | 值 |
| --- | --- |
| mode | M（InMemory/Noop） |
| scenario | S1_NORMAL |
| concurrency | **1** |
| maxRequests | **100** |
| burstMultiplier | **1.0** |
| trackB | **false** |
| models/tools per trace | 1 / 1 |

**runId：** `perf-S1_NORMAL-2026-12-04T11-35-32-497212Z-076792ec`

## 2. 隔离检查

| 项 | 结果 |
| --- | --- |
| Isolation Guard（执行前） | **PASS** |
| 失败即停 | 未触发 |

## 3. 采集指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 56 |
| throughputRps | ≈ 1785.71（Mode-M 内存微跑；**非**生产定容结论） |
| requestSuccess / requestFailed | 100 / 0 |
| exceptions / timeouts | 0 / 0 |
| latency P50 / P95 / P99 (ns) | 8625 / 27417 / 57917 |
| peakCore / Sample / Keep / Staging | 0 / 0 / 0 / 0 |
| peakRegistry | 1 |
| detailOfferAccepted / detailsPersisted | 200 / 200（分列；ACCEPTED≠仅报表字段混用） |
| writeFail / detailShutdownDiscarded | 0 / 0 |
| queueDropped* | 全 0 |

## 4. 数据完整性与统计一致性

| 检查 | 结果 |
| --- | --- |
| attempted = success + failed | 100 = 100 + 0 |
| P50 ≤ P95 ≤ P99 | 是 |
| trackA.source | `REAL_MODE_M_PIPELINE` |
| trackB.enabled / simulated | false / false；无 L2 模拟字段 |
| capacityFrozen | false |
| successDetailCollectionProduction | false |
| 无 combinedSuccessRate | 是 |

## 5. 原始 JSON

- `docs/observability/s1/PERF1_S1_LAST_RESULT.json`
- `docs/observability/s1/PERF1_S1_SUMMARY.txt`
- 模块：`backend/health-app/target/perf-s1-results/`

## 6. 清理

| 项 | 结果 |
| --- | --- |
| Mode-M active | **null** |
| 残留 perf 进程 | **无** |
| Mode-D / 外部资源 | **未使用** |

## 7. 构建

```text
mvn -pl health-app -am test -Dtest=PerfS1RunnerTest -Dsurefire.failIfNoSpecifiedTests=false
→ Tests run: 1, Failures: 0  BUILD SUCCESS (2026-12-04T19:35:32+08:00)
```

## 8. 变更

- 新增 `PerfS1RunnerTest.java`
- 新增本报告与 `docs/observability/s1/*` 产物

---

**PHASE_3B0_PERF1_S1_COMPLETE — AWAITING_REVIEW**

**STOP。** 不得自行进入 S2～S7。
