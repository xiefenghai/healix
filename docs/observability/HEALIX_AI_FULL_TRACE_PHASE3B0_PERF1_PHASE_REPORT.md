# Healix AI Full Trace — Phase 3-B.0-PERF-1 阶段汇总报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1（阶段汇总）** |
| 状态 | **SIGNED_WITH_WARNINGS**（最终评审通过，2026-12-04） |
| 日期 | 2026-12-04 |
| 范围 | 汇总已签收 SMOKE + S1～S7 Mode-M / A 轨小规模结果 |
| 本批动作 | **只整理**；不重跑、不加压、不改生产代码、不定容、不开生产成功明细 |
| 统一环境 | Mode-M（InMemory/Noop）；**trackB=false**；无外部 DB/Redis/Kafka；无 Mode-D |

**PERF-1 SIGNED_WITH_WARNINGS ≠ 生产容量结论 ≠ 授权 3-B.0-IMPL / 开 D13 开关。**  
**保留限制：** Mode-M 不外推定容；FULL 未测；真实 DB/生产 L2 未测；D13 OFF；持续积压/全链路 Shutdown 丢弃/长尾 SLA 未闭环。

---

## 1. 阶段结论（总览）

| 场景 | 评审结论 | 一句话 |
| --- | --- | --- |
| SMOKE | 前置通过 | 最低负载（1×10）驱动/落盘可用 |
| S1 | **PASS WITH WARNINGS** | 稳态入队+持久化正常；吞吐非定容 |
| S2 | **PASS WITH WARNINGS** | 并发峰值可用；P95 长尾出现 |
| S3 | **PASS WITH WARNINGS** | 突发可完成；长尾保留 |
| S4 | **PASS WITH WARNINGS** | 写暂停积压 + ACCEPTED≠WRITTEN；**未**触达 FULL |
| S5 | **PASS WITH WARNINGS** | 内存写失败可计数且不拖垮线程；**非**真实 DB |
| S6 | **PASS WITH WARNINGS**（不重复验收） | 慢写最终追平；**未**见持续积压峰值 |
| S7 | **PASS WITH WARNINGS** | Shutdown 前有积压且未落库；Sink discard 计数≠全链路丢弃 |

**共同成立：** Isolation Guard 均 PASS；Mode-M 均清理（active=null）；业务/统计线程 exceptions=0；A/B 未混算；容量**未冻结**。

---

## 2. 指标口径（汇总时必须遵守）

| 字段 | 含义 | 禁止误用 |
| --- | --- | --- |
| `requestsAttempted` / `requestSuccess` | Trace/请求次；success=入队路径成功 | 当作「已持久化」 |
| `detailOfferAccepted` | 成功明细**入队**条数 | 当作 WRITTEN |
| `detailsPersisted` | 内存 store **明细行**数 | 当作请求数 |
| 期望关系（全成功写路径） | `persisted ≈ requests × (M+T)` | — |
| `writeFail` | Writer/明细写失败计数 | 与入队失败混加 |
| `detailShutdownDiscarded` | **仅** Sink 缓冲内 COMMITTED 未刷丢弃 | 代表全链路 Shutdown 丢弃 |
| `throughputRps` | Mode-M 墙钟吞吐 | 生产/容量依据 |
| P50/P95/P99 | offer 路径延迟（ns） | 单独冻结 SLA |

**硬语义（全程）：** ACCEPTED ≠ WRITTEN；L0 ≠ L2；本阶段 **无生产 L2**（trackB 关闭）。

---

## 3. 分场景：验证了什么 / 没有验证什么

### S1_NORMAL（并发1 · 请求100 · M=T=1）

| | |
| --- | --- |
| runId | `perf-S1_NORMAL-2026-12-04T11-35-32-497212Z-076792ec` |
| 关键数 | success 100/100；accepted/persisted **200/200**；P95≈27µs；RPS≈1786 |
| **已验证** | 基线入队+内存持久化；口径 `200=100×2`；无异常/写失败 |
| **未验证** | 生产 QPS/容量；长时稳态；真实 JDBC；L2 |
| 风险/注 | 吞吐仅内存微跑 |

### S2_PEAK（并发4 · 请求40 · M=T=2）

| | |
| --- | --- |
| runId | `perf-S2_PEAK-2026-12-04T11-37-42-048997Z-e061da6d` |
| 关键数 | 40/40；accepted/persisted **160/160**；P95≈**5.24ms**；RPS≈690 |
| **已验证** | 更高并发与每 Trace 更多明细下管道可完成；明细口径 `160=40×4` |
| **未验证** | 生产峰值容量；队列压力极限 |
| 风险/注 | **P95≫P50** 长尾需后续观察 |

### S3_BURST（并发2 · 请求30 · 突发×3/50ms · M=T=1）

| | |
| --- | --- |
| runId | `perf-S3_BURST-2026-12-04T11-39-14-776455Z-b4923814` |
| 关键数 | 30/30；accepted/persisted **60/60**；P95≈**2.93ms**；RPS≈556 |
| **已验证** | 突发参数下总量封顶仍可完成；无队列积压残留 |
| **未验证** | 突发导致 FULL/丢弃；生产突发模型 |
| 风险/注 | 长尾保留；突发未抬高 attempted（受 maxRequests 约束） |

### S4_QUEUE_FULL（并发4 · 请求100 · M=1,T=0 · pauseWriter）

| | |
| --- | --- |
| runId | `perf-S4_QUEUE_FULL-2026-12-04T11-40-01-325793Z-b3545fcf` |
| 关键数 | 入队 100/100；accepted **100** / persisted **0**；peak core/sample/registry=**100**；queueDropped=**0**；P99≈**9.7ms** |
| **已验证** | 写暂停积压；**ACCEPTED ≠ WRITTEN** |
| **未验证** | **队满拒绝（REJECTED_FULL）**——100 ≪ CORE=768/SAMPLE=3072 |
| 风险/注 | 不得宣称 FULL 路径已测；加深需另授（不改生产 Limits 上线） |

### S5_DB_UNAVAILABLE（并发2 · 请求20 · 内存写失败注入）

| | |
| --- | --- |
| runId | `perf-S5_DB_UNAVAILABLE-2026-12-04T11-40-52-115347Z-6605da76` |
| 关键数 | accepted **40** / persisted **0** / writeFail **40**；exceptions **0**；headers 仍可写；P95≈**3.79ms** |
| **已验证** | 明细写失败可计数；失败不转化为业务/统计线程异常 |
| **未验证** | **真实 MySQL/JDBC 宕机**；Mode-D；连接池耗尽 |
| 风险/注 | 名称含 DB，实为 InMemory FailMode |

### S6_WRITER_BACKLOG（并发4 · 请求40 · writerDelayMs=5）

| | |
| --- | --- |
| runId | `perf-S6_WRITER_BACKLOG-2026-12-04T11-41-57-562960Z-da634b3f` |
| 关键数 | 40/40；accepted/persisted **80/80**；peak*=**0**；P95≈**3.14ms** |
| **已验证** | 限速写配置可跑通且最终追平、无写失败 |
| **未验证** | **持续积压不可恢复**；生产背压/恢复时间 |
| 风险/注 | 相对 S4，本预设积压证据弱；维持 PASS WITH WARNINGS |

### S7_SHUTDOWN_PENDING（并发2 · 请求20 · pauseWriter + shutdown）

| | |
| --- | --- |
| runId | `perf-S7_SHUTDOWN_PENDING-2026-12-04T11-43-14-031642Z-abdf9149` |
| 关键数 | accepted **40** / persisted **0**；peak sample/registry=**40**；`detailShutdownDiscarded=**0**`；P95≈**3.17ms** |
| **已验证** | Shutdown 时仍有队列/Registry 积压且未落库；ACCEPTED≠WRITTEN |
| **未验证** | Sink 缓冲层 SHUTDOWN_DISCARD 计数路径（明细未进 Sink）；生产优雅停机全链路 |
| 风险/注 | **不能**用 Sink discard=0 否定「有数据未落库」 |

---

## 4. 跨场景对照表（摘录）

| 场景 | req OK | detail accepted | persisted | writeFail | peak 信号 | P95 | 主缺口 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| S1 | 100 | 200 | 200 | 0 | 弱 | ~27µs | 非定容 |
| S2 | 40 | 160 | 160 | 0 | registry=4 | ~5.2ms | 长尾 |
| S3 | 30 | 60 | 60 | 0 | 无 | ~2.9ms | 突发未打满 |
| S4 | 100* | 100 | **0** | 0 | **100** | P99~9.7ms | **未 FULL** |
| S5 | 20* | 40 | **0** | **40** | 弱 | ~3.8ms | **非真 DB** |
| S6 | 40 | 80 | 80 | 0 | **无** | ~3.1ms | **无持续积压** |
| S7 | 20* | 40 | **0** | 0 | **40** | ~3.2ms | Sink discard 口径 |

\* `requestSuccess` 表示入队路径成功，不表示明细已 WRITTEN。

---

## 5. 遗留风险与后续门槛（不自动开工）

1. **容量/Limits**：全程未冻结；现网 Limits 仅参考；FULL 路径未测。  
2. **Mode-D / 真实 JDBC**：未启；S5 不可外推生产库故障。  
3. **生产 L2 / Bridge TraceBuffer / Ledger 接线**：未测（B 轨关闭）。  
4. **D13 成功明细开关**：生产仍 NeverSample；本阶段未授权开启。  
5. **延迟长尾**：S2～S7 多次 P95 毫秒级 vs P50 微秒级，需后续专项，不定 SLA。  
6. **Shutdown 丢弃可观测性**：需区分队列丢弃 vs Sink `detailShutdownDiscarded`（S7 WARNING）。  
7. **正式加压**：需书面授权、目标带、隔离环境签核；本报告不授权。

---

## 6. 产物索引

| 场景 | JSON | 单场景报告 |
| --- | --- | --- |
| SMOKE | `docs/observability/smoke/` | `...PERF1_SMOKE_REPORT.md` |
| S1 | `docs/observability/s1/` | `...PERF1_S1_REPORT.md` |
| S2 | `docs/observability/s2/` | `...PERF1_S2_REPORT.md` |
| S3 | `docs/observability/s3/` | `...PERF1_S3_REPORT.md` |
| S4 | `docs/observability/s4/` | `...PERF1_S4_REPORT.md` |
| S5 | `docs/observability/s5/` | `...PERF1_S5_REPORT.md` |
| S6 | `docs/observability/s6/` | `...PERF1_S6_REPORT.md` |
| S7 | `docs/observability/s7/` | `...PERF1_S7_REPORT.md` |
| 驱动说明 | — | `...PERF1_DRIVER.md` |
| 环境/Mode-M | — | `...PERF1_ENV_PLAN.md` |

本汇总：**不重跑**；数字均来自上述已落盘 SUMMARY/JSON。

---

## 7. 声明

| 项 | 结果 |
| --- | --- |
| 重跑 / 加压 | **否** |
| 改生产代码/配置/Schema | **否** |
| 冻容量 / 开成功明细 | **否** |
| 新增 | `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_PHASE_REPORT.md` |

---

**PHASE_3B0_PERF1 — SIGNED_WITH_WARNINGS**

后续见 `HEALIX_AI_FULL_TRACE_PHASE3B0_PERF2_MODED_PLAN.md`（Mode-D 方案，另审）。
