# Healix AI Full Trace — Phase 3-B.0-PERF-1-S2 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S2** |
| 状态 | **PHASE_3B0_PERF1_S2_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | PERF-1-S1 **PASS WITH WARNINGS**（已签收） |
| 范围 | Mode-M · **仅 A 轨** · `S2_PEAK` **预设**负载 |
| 遵守 | 未扩 S3～S7；未连外部资源；未启 Mode-D；未开生产成功明细；未冻容量 |

---

## 1. 运行参数与 runId

| 参数 | 值（S2 预设 + trackB 强制 false） |
| --- | --- |
| scenario | S2_PEAK |
| concurrency | **4** |
| maxRequests | **40** |
| modelsPerTrace / toolsPerTrace | **2 / 2** |
| burstMultiplier | **1.0** |
| trackB | **false** |
| mode | M（InMemory/Noop） |

**runId：** `perf-S2_PEAK-2026-12-04T11-37-42-048997Z-e061da6d`

## 2. 隔离检查

Isolation Guard（执行前）→ **PASS**；失败即停未触发。

## 3. 指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 58 |
| throughputRps | ≈ 689.66（Mode-M 内存微跑；**非**容量依据） |
| requestSuccess / failed | 40 / 0 |
| exceptions / timeouts | 0 / 0 |
| P50 / P95 / P99 (ns) | 41167 / 5241209 / 5242708 |
| peakCore/Sample/Keep/Staging | 0 / 0 / 0 / 0 |
| peakRegistry | 4 |
| writeFail / shutdownDiscard | 0 / 0 |
| queueDropped* | 全 0 |

## 4. 明细数量口径（承接 S1 WARNING）

| 口径 | 含义 | 本次值 |
| --- | --- | --- |
| requestsAttempted | Trace/请求次数 | **40** |
| detailOfferAccepted | 成功明细**入队**条数 | **160** |
| detailsPersisted | 内存 store **持久化**明细行数 | **160** |

关系：`detailsPerRequest = M+T = 2+2 = 4`  
→ 全成功时 `persisted ≈ requests × (M+T) = 40 × 4 = 160`。  
**不得**把 `detailsPersisted` 直接当成「请求成功数」；入队率与持久化率字段已分列。

S1 对照：并发1×100 请求、M=T=1 → persisted=200 = 100×2，同口径。

## 5. 完整性与清理

| 检查 | 结果 |
| --- | --- |
| attempted = success + failed | 40 = 40 + 0 |
| P50 ≤ P95 ≤ P99 | 是 |
| trackB 无模拟 L2 字段 | 是 |
| Mode-M active after | **null** |
| 残留 perf 进程 | **无** |

## 6. 产物

- `docs/observability/s2/PERF1_S2_LAST_RESULT.json`
- `docs/observability/s2/PERF1_S2_SUMMARY.txt`
- `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_S2_REPORT.md`
- 测试：`PerfS2RunnerTest` → **PASS / BUILD SUCCESS**

---

**PHASE_3B0_PERF1_S2_COMPLETE — AWAITING_REVIEW**

**STOP。** 不得自行进入 S3～S7。
