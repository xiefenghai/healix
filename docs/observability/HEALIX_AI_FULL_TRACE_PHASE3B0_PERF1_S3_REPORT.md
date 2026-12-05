# Healix AI Full Trace — Phase 3-B.0-PERF-1-S3 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S3** |
| 状态 | **PHASE_3B0_PERF1_S3_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | S1/S2 **PASS WITH WARNINGS** |
| 范围 | Mode-M · **仅 A 轨** · `S3_BURST` **预设** |
| 遵守 | 未扩 S4～S7；未连外部资源；未启 Mode-D；未开生产成功明细；未冻容量 |

---

## 1. 运行参数与 runId

| 参数 | 值（S3 预设 + trackB=false） |
| --- | --- |
| scenario | S3_BURST |
| concurrency | **2** |
| maxRequests | **30** |
| burstMultiplier / burstWindowMs | **3.0 / 50** |
| modelsPerTrace / toolsPerTrace | **1 / 1** |
| trackB | **false** |
| mode | M（InMemory/Noop） |

**runId：** `perf-S3_BURST-2026-12-04T11-39-14-776455Z-b4923814`

## 2. 隔离检查

Isolation Guard → **PASS**

## 3. 指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 54 |
| throughputRps | ≈ 555.56（内存微跑；**非**容量依据） |
| requestSuccess / failed | 30 / 0 |
| exceptions / timeouts | 0 / 0 |
| P50 / P95 / P99 (ns) | 12667 / 2929667 / 2940459 |
| P95≈P99 约 | **~2.93 ms**（相对 P50 ~0.013 ms 长尾明显） |
| 队列峰值 | 全 0；peakRegistry=0 |
| writeFail / shutdownDiscard | 0 / 0 |

### 延迟长尾（承接 S2 WARNING）

突发窗口内加速 offer；总量仍受 `maxRequests=30` 封顶，故 **attempted=30**，长尾主要体现在 **P95/P99 ≫ P50**，需在后续汇总中保留观察，不定容。

## 4. 明细口径

| 口径 | 值 |
| --- | --- |
| requests | 30 |
| M+T per request | 2 |
| detailOfferAccepted / detailsPersisted | **60 / 60** = 30×2 |

入队与持久化分列；非请求数。

## 5. 清理与产物

| 项 | 结果 |
| --- | --- |
| Mode-M active | **null** |
| 残留进程 | **无** |
| JSON | `docs/observability/s3/PERF1_S3_LAST_RESULT.json` |
| 摘要 | `docs/observability/s3/PERF1_S3_SUMMARY.txt` |
| 测试 | `PerfS3RunnerTest` **PASS / BUILD SUCCESS** |

---

**PHASE_3B0_PERF1_S3_COMPLETE — AWAITING_REVIEW**

**STOP。** 不得自行进入 S4～S7。
