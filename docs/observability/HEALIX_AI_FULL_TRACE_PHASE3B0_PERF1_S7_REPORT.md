# Healix AI Full Trace — Phase 3-B.0-PERF-1-S7 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S7** |
| 状态 | **PHASE_3B0_PERF1_S7_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | S1～S5 PASS WITH WARNINGS；**S6 维持原结论（不重复验收）** |
| 范围 | Mode-M · **仅 A 轨** · `S7_SHUTDOWN_PENDING` **预设** |
| 遵守 | 未连外部资源；未启 Mode-D；未开生产成功明细；未冻容量；未重跑 S6 |

---

## 1. 运行参数与 runId

| 参数 | 值（S7 预设 + trackB=false） |
| --- | --- |
| scenario | S7_SHUTDOWN_PENDING |
| concurrency | **2** |
| maxRequests | **20** |
| modelsPerTrace / toolsPerTrace | **1 / 1** |
| pauseWriter | **true** |
| shutdownAtEnd | **true** |
| trackB | **false** |
| mode | M（InMemory/Noop） |

**runId：** `perf-S7_SHUTDOWN_PENDING-2026-12-04T11-43-14-031642Z-abdf9149`

## 2. 隔离检查

Isolation Guard → **PASS**

## 3. 指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 43 |
| throughputRps | ≈ 465.1（内存微跑；**非**容量依据） |
| requestSuccess / failed | 20 / 0（入队路径） |
| exceptions | 0 |
| detailOfferAccepted | **40**（=20×2） |
| detailsPersisted | **0** |
| detailShutdownDiscarded | **0**（见 WARNING） |
| writeFail | 0 |
| peakCore / Sample / Registry | **20 / 40 / 40** |
| P50 / P95 / P99 (ns) | 16083 / 3166333 / 3174542（P95≈**3.17ms**） |

## 4. 场景解读与 WARNING

1. **Shutdown 前有待处理数据**：pauseWriter → 队列/Registry 积压（peakSample=40、peakRegistry=40），随后 `shutdownAtEnd` → **persisted=0**。  
2. **ACCEPTED ≠ WRITTEN** 再次成立：accepted=40，persisted=0。  
3. **`detailShutdownDiscarded=0` 的口径**：该计数仅覆盖已进入 `BatchingDetailSink` 缓冲、COMMITTED 后未刷库的丢弃。本预设无 tick，明细停在 SAMPLE 队列/Registry，未进 Sink 缓冲，故 Sink 侧 shutdown discard 为 0；丢失发生在 **Kernel/队列路径**，不是 Sink 缓冲计数。  
   → **不得**用「shutdownDiscard=0」否定「有待刷数据在 shutdown 时未落库」。  
4. 明细口径：40 行尝试 = 20 请求 × 2；非请求数。  
5. 长尾 P95≈3.17ms，保留观察，不定容。

## 5. 清理与产物

| 项 | 结果 |
| --- | --- |
| Mode-M active | **null** |
| 残留进程 | **无** |
| JSON | `docs/observability/s7/PERF1_S7_LAST_RESULT.json` |
| 摘要 | `docs/observability/s7/PERF1_S7_SUMMARY.txt` |
| 测试 | `PerfS7RunnerTest` **PASS / BUILD SUCCESS** |

---

**PHASE_3B0_PERF1_S7_COMPLETE — AWAITING_REVIEW**

**STOP。** 等待人工评审。
