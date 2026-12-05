# Healix AI Full Trace — Phase 3-B.0-PERF-1-S5 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S5** |
| 状态 | **PHASE_3B0_PERF1_S5_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | S1～S4 **PASS WITH WARNINGS** |
| 范围 | Mode-M · **仅 A 轨** · `S5_DB_UNAVAILABLE` **预设** |
| 遵守 | 未扩 S6～S7；未加队满钩子；未改生产 Limits；未连外部 DB/Redis/Kafka；未启 Mode-D；未冻容量 |

---

## 1. 运行参数与 runId

| 参数 | 值（S5 预设 + trackB=false） |
| --- | --- |
| scenario | S5_DB_UNAVAILABLE |
| concurrency | **2** |
| maxRequests | **20** |
| modelsPerTrace / toolsPerTrace | **1 / 1** |
| injectDetailWriteFailure | **true**（InMemory `ALWAYS_DATA_ERROR`，**非**外部 DB） |
| pauseWriter | false |
| trackB | **false** |
| mode | M |

**runId：** `perf-S5_DB_UNAVAILABLE-2026-12-04T11-40-52-115347Z-6605da76`

## 2. 隔离检查

Isolation Guard → **PASS**

## 3. 指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 69 |
| throughputRps | ≈ 289.9（内存微跑；**非**容量依据） |
| requestSuccess / failed | 20 / 0（入队路径成功；**不等于**明细已写） |
| exceptions / timeouts | **0 / 0**（写失败未拖垮业务/统计线程） |
| detailOfferAccepted | **40**（20×2） |
| detailsPersisted | **0** |
| writeFail | **40** |
| coreHeadersPersisted | 20（核心头仍可写；失败注入在明细侧） |
| P50 / P95 / P99 (ns) | 12625 / 3786875 / 3787125（P95≈**3.79ms**） |
| 队列峰值 | 深度约 0；registry=1 |
| queueDropped* | 0（本批未做队满） |

## 4. 场景解读与 WARNING

1. **写失败信号成立**：`writeFail=40` 且 `detailsPersisted=0`，同时 `detailOfferAccepted=40` → 再次分列 **入队 ≠ 持久化**。  
2. **非真实 DB 不可用**：注入为 Mode-M 内存 FailMode；**不得**宣称已验证生产 JDBC/MySQL 宕机路径（Mode-D 未启）。  
3. **业务隔离**：`exceptions=0`，请求侧仍记入队成功；符合「观测写失败不传播为业务异常」的冒烟预期。  
4. 明细口径：M+T=2 → 期望明细尝试 40；与 S1/S2/S3 汇总口径一致（行数 ≠ 请求数）。  
5. 长尾：P95≈3.79ms，继续保留观察，不定容。

## 5. 清理与产物

| 项 | 结果 |
| --- | --- |
| Mode-M active | **null** |
| 残留进程 | **无** |
| JSON | `docs/observability/s5/PERF1_S5_LAST_RESULT.json` |
| 摘要 | `docs/observability/s5/PERF1_S5_SUMMARY.txt` |
| 测试 | `PerfS5RunnerTest` **PASS / BUILD SUCCESS** |

---

**PHASE_3B0_PERF1_S5_COMPLETE — AWAITING_REVIEW**

**STOP。** 不得自行进入 S6～S7。
