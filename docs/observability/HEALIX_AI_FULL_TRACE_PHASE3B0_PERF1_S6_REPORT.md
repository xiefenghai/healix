# Healix AI Full Trace — Phase 3-B.0-PERF-1-S6 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S6** |
| 状态 | **PHASE_3B0_PERF1_S6_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | S1～S5 **PASS WITH WARNINGS** |
| 范围 | Mode-M · **仅 A 轨** · `S6_WRITER_BACKLOG` **预设** |
| 遵守 | 未扩 S7；未连外部资源；未启 Mode-D；未开生产成功明细；未冻容量 |

---

## 1. 运行参数与 runId

| 参数 | 值（S6 预设 + trackB=false） |
| --- | --- |
| scenario | S6_WRITER_BACKLOG |
| concurrency | **4** |
| maxRequests | **40** |
| modelsPerTrace / toolsPerTrace | **1 / 1** |
| writerDelayMs | **5**（写线程限速） |
| pauseWriter | false |
| trackB | **false** |
| mode | M（InMemory/Noop） |

**runId：** `perf-S6_WRITER_BACKLOG-2026-12-04T11-41-57-562960Z-da634b3f`

## 2. 隔离检查

Isolation Guard → **PASS**

## 3. 指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 49 |
| throughputRps | ≈ 816.3（内存微跑；**非**容量依据） |
| requestSuccess / failed | 40 / 0 |
| exceptions | 0 |
| detailOfferAccepted / detailsPersisted | **80 / 80**（=40×2） |
| writeFail / shutdownDiscard | 0 / 0 |
| P50 / P95 / P99 (ns) | 26417 / 3138750 / 3147042（P95≈**3.14ms**） |
| peakCore/Sample/Keep/Staging/Registry | **全 0**（采样未见持续积压峰值） |
| queueDropped* | 0 |

## 4. 场景解读与 WARNING

1. **限速写已配置并跑通**：`writerDelayMs=5`，最终 `persisted=80`、无写失败 → 结束后恢复完整。  
2. **持续积压峰值未在本规模显现**：peak* 采样为 0。原因可能是请求总量小、内存 Pipeline 消化快，写线程采样间隙错过瞬态深度。  
   → **不得**宣称已验证「Writer 持续积压不可恢复」或生产级背压极限。  
3. 与 S4（pauseWriter）对比：S4 有明确 peak=100 与 persisted=0；S6 本预设更偏「慢写仍可追平」。  
4. 明细口径正确：80 行 = 40 请求 × (M+T=2)。  
5. 长尾 P95≈3.14ms，继续保留观察，不定容。

## 5. 清理与产物

| 项 | 结果 |
| --- | --- |
| Mode-M active | **null** |
| 残留进程 | **无** |
| JSON | `docs/observability/s6/PERF1_S6_LAST_RESULT.json` |
| 摘要 | `docs/observability/s6/PERF1_S6_SUMMARY.txt` |
| 测试 | `PerfS6RunnerTest` **PASS / BUILD SUCCESS** |

---

**PHASE_3B0_PERF1_S6_COMPLETE — AWAITING_REVIEW**

**STOP。** 不得自行进入 S7。
