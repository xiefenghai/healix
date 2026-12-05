# Healix AI Full Trace — Phase 3-B.0-PERF-1-S4 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-S4** |
| 状态 | **PHASE_3B0_PERF1_S4_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | S1～S3 **PASS WITH WARNINGS** |
| 范围 | Mode-M · **仅 A 轨** · `S4_QUEUE_FULL` **预设** |
| 遵守 | 未扩 S5～S7；未连外部资源；未启 Mode-D；未开生产成功明细；未冻容量 |

---

## 1. 运行参数与 runId

| 参数 | 值（S4 预设 + trackB=false） |
| --- | --- |
| scenario | S4_QUEUE_FULL |
| concurrency | **4** |
| maxRequests | **100** |
| modelsPerTrace / toolsPerTrace | **1 / 0** |
| pauseWriter | **true** |
| burstMultiplier | 1.0 |
| trackB | **false** |
| mode | M（InMemory/Noop） |

**runId：** `perf-S4_QUEUE_FULL-2026-12-04T11-40-01-325793Z-b3545fcf`

## 2. 隔离检查

Isolation Guard → **PASS**

## 3. 指标（A 轨）

| 指标 | 值 |
| --- | --- |
| wallMillis | 94 |
| throughputRps | ≈ 1063.8（内存微跑；**非**容量依据） |
| requestSuccess / failed | 100 / 0（此处 success=入队路径成功，**含未持久化**） |
| exceptions | 0 |
| P50 / P95 / P99 (ns) | 10666 / 55500 / **9717500**（P99≈9.7ms 长尾） |
| peakCore / Sample / Registry | **100 / 100 / 100** |
| peakKeep / Staging | 0 / 0 |
| detailOfferAccepted / Rejected | 100 / 0 |
| detailsPersisted | **0** |
| queueDropped* | 全 0 |
| writeFail / shutdownDiscard | 0 / 0 |

## 4. 场景解读与 WARNING

1. **pauseWriter 生效**：无 tick → header/明细未落内存 store → `detailsPersisted=0`，而 `detailOfferAccepted=100`。再次证明 **ACCEPTED ≠ WRITTEN**。  
2. **积压证据充分**：peakCore/Sample/Registry=100。  
3. **未触达 REJECTED_FULL**：现网 Limits（CORE=768 / SAMPLE=3072）远大于本次 100 条；`queueDropped*=0`、`*Rejected=0`。本预设小规模跑展示的是「写暂停积压」，**不是**已验证的「队满拒绝」极限。后续若要验证 FULL，需另授提高请求量或测试钩子（**不得**改生产 Limits 上线值）。  
4. 明细口径：M=1,T=0 → 每请求 1 条明细；accepted=100 对应 100 请求；persisted=0 因暂停写。

## 5. 清理与产物

| 项 | 结果 |
| --- | --- |
| Mode-M active | **null** |
| 残留进程 | **无** |
| JSON | `docs/observability/s4/PERF1_S4_LAST_RESULT.json` |
| 摘要 | `docs/observability/s4/PERF1_S4_SUMMARY.txt` |
| 测试 | `PerfS4RunnerTest` **PASS / BUILD SUCCESS** |

---

**PHASE_3B0_PERF1_S4_COMPLETE — AWAITING_REVIEW**

**STOP。** 不得自行进入 S5～S7。
