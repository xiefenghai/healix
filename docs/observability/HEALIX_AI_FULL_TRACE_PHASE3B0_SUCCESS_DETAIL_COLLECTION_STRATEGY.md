# Healix AI Full Trace — Phase 3-B.0 成功明细采集策略设计

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0** |
| 状态 | **REVIEW_CLARIFICATIONS_APPLIED — AWAITING_FINAL_SIGN-OFF** |
| 日期 | 2026-12-04；澄清修订同日 |
| 类型 | 策略设计 + 架构评审材料（**零代码实施**） |
| 基线 | ADR v0.1 D1～D11 ACCEPTED；Phase 3-A 1-A～1-D 签收；Phase 3-B Survey **SIGNED_WITH_WARNINGS** |
| 禁止 | 改生产/测试/Schema/采样器实现/队列/Writer/Sidecar；启动 3-B.1；关闭 PV；改 Phase 1/2/3-A 契约 |

**文档完成 ≠ 策略签收；策略签收 ≠ 实施授权（含 3-B.0-ADR / 压测 / 生产代码）。**

### 评审澄清修订记录（定向）

架构评审结论：**REVIEW_WITH_REQUIRED_CLARIFICATIONS**。方案 B 方向及五项原则已认可；本轮**仅**补充以下三点，不重做整份设计、不改 Survey/3-A：

| # | 问题 | 落点 |
| --- | --- | --- |
| C1 | F7 Registry `clear` 并发语义 | §6.1.1 |
| C2 | Writer 批量成功 Evidence 粒度（跨 Trace/跨批） | §6.2 |
| C3 | Ledger 满时 Orphan/Aggregate 与 R7 fail-closed | §6.4 |

已认可原则（维持）：方案 B；先 ADR 再实现；C 仅降级备选；成功 L2 COMPLETE 须 3-B.0 实施 + 3-B.7；NeverSample vs D1 为契约债。

---

## 1. 设计背景与问题定义

### 1.1 问题

Full Trace（ADR D1/D2）要求：白名单事件**尝试**进入观测链路；`COMPLETE` 须全部**适用预期**均有成功证据，且不得用 Header COMMITTED、Span CLOSED 或「缺少失败记录」推断明细持久化完成。

现网生产对**成功** Model/Tool 明细使用 `NeverSampleSuccessDetails`（恒 `false`）→ `offerSuccessDetail` 返回 `NOT_SAMPLED` → **不入 sample 队列**。这是**既有契约**，不是偶发 Bug；但与 D1「均尝试进入」及 D2「成功明细作为适用预期时须有持久化成功 Evidence」冲突。

### 1.2 本批目标

1. 用源码证据固化成功明细路径现状。  
2. 比较策略方案 A～D（不预先假定赢家）。  
3. 给出推荐方案、证据设计、压测计划、回滚/降级、与 3-B.1/3-B.7 依赖。  
4. **不实施**任何策略变更。

### 1.3 硬约束（继承 Survey FINAL）

- `NOT_SAMPLED` ≠ `NOT_EXECUTED` ≠ 明细 WRITTEN。  
- Span CLOSED ≠ Detail WRITTEN；Header COMMITTED ≠ Detail WRITTEN。  
- 成功路径在策略未实施且无持久化成功 Evidence 前，**不得**宣称 Full Trace COMPLETE。  
- `collectionProfile` = 能力声明，不是完整性结论。  
- **L2 `publishedStatus`** = 对外唯一权威完整性状态。  
- 禁止启发式把未知结果映射为成功 / `WRITE_UNCERTAIN`。  
- PV-1～PV-4、PV-R2-1～3 **保持开放**。

---

## 2. 源码现状与证据位置

### 2.1 端到端路径（成功 Model / Tool）

```text
[事实] AgentModelTraceListener / AgentToolInvoker
        → AgentExecutionContext.recordModelResponse / completeToolCall
        → AgentExecutionLog.info(MODEL_RESPONSE | TOOL_CALL_COMPLETED)
        → [事实·同步同线程] AgentExecutionLog.notifyObserver
        → ObservationSidecar.onModelResponse / onToolFinished(status=OK)
        → ObsModelDetail / ObsToolDetail 构建（status OK）
        → offerSuccess(detail, buf)
              ├─ sampleStrategy.sampleSuccessDetail(traceId)  // 仅置 detailSampled 标志
              └─ pipeline.offerSuccessDetail(detail, strategy)
                    ├─ [事实] detailRegistry.register(payload)   // 先登记
                    └─ kernel.offerSuccessDetail(traceId, detailId, strategy)
                          └─ [事实] NeverSample → NOT_SAMPLED，不入 sampleQueue

失败/拒绝/错误：offerKeep → keepQueue（容量 256）→ COMMITTED 后 DetailSink → 批写
```

### 2.2 证据表（事实 / 推断 / PV）

| # | 陈述 | 分类 | 证据 |
| --- | --- | --- | --- |
| F1 | Runtime 硬编码 `NeverSampleSuccessDetails.INSTANCE` | **事实** | `ObservationRuntime.bootstrap` ~L119 |
| F2 | `sampleSuccessDetail` 恒 `false` | **事实** | `NeverSampleSuccessDetails` L17–19 |
| F3 | 未抽中 → `QueueOfferResult.notSampled()`，不入队 | **事实** | `ObservationKernel.offerSuccessDetail` L140–141 |
| F4 | 成功 Model 走 `offerSuccess`；ERROR 走 `offerKeep` | **事实** | `ObservationSidecar` L199 / L226 |
| F5 | 成功 Tool（status OK）走 `offerSuccess`；否则 `offerKeep` | **事实** | 同文件 L258–264 |
| F6 | `offerSuccessDetail` **先** `registry.register` **再** kernel offer | **事实** | `ObservationPipeline` L85–87 |
| F7 | NOT_SAMPLED 时 **未见** registry `take`/`clear` | **事实** | Kernel 直接 return；Registry 无 NOT_SAMPLED 钩子 |
| F8 | Sidecar `safeOffer` **丢弃** `QueueOfferResult` | **事实** | `ObservationSidecar.safeOffer` L436–443 |
| F9 | SAMPLE=3072 / KEEP=256 / CORE=768 / STAGING=4096 | **事实** | `ObservationLimits` |
| F10 | Writer 线程 `healix-obs-writer` 调 `pipeline.tick` | **事实** | `ObservationRuntime` L122–140 |
| F11 | Header COMMITTED 后才 `detailSink.insert`；批写 200 条/200ms | **事实** | Kernel `acceptDetail`；`BatchingDetailSink` |
| F12 | `writeAll`：整批成功返回 `size`；否则逐行，返回成功条数 | **事实** | `ObsDetailBatchWriter.writeAll` |
| F13 | `BatchingDetailSink.flushDue` **忽略** `writeAll` 返回值 | **事实** | `flushDue` 调用后无使用返回值 |
| F14 | Shutdown：明细缓冲丢弃不 flush；Kernel staging discard | **事实** | `BatchingDetailSink.shutdown`；`ObservationKernel.shutdown` |
| F15 | D1 要求白名单事件均尝试进入；不承诺零丢失 | **事实（契约）** | ADR D1 |
| F16 | D11 容量数字未冻结，须压测 | **事实（契约）** | ADR D11 |
| I1 | 现网长期 NEVER 采样可能导致 Registry 中成功明细 payload 滞留增长 | **推断** | 由 F6+F7 推出；需运行时度量确认规模 |
| I2 | 打开成功入队后，SAMPLE 队列与 Writer 将成为主压力面 | **推断** | 由 F9+成功事件速率推出 |
| PV | 流式 Model 线程、SSE 线程、并行 Tool、WRITE_UNCERTAIN 白名单路径、Ledger/Buffer 容量数字 | **PV 保持** | Survey PV-R2-* / PV-1～4；本批不关闭 |

### 2.3 关键区分（必须）

| 结果 | 现网成功明细含义 |
| --- | --- |
| `NOT_SAMPLED` | 策略拒绝进入 **sample** 队列 |
| `NOT_EXECUTED`（设计语义） | 从未进入写路径；**≠** NOT_SAMPLED |
| Queue `ACCEPTED` | 进入有界队列/暂存逻辑；**≠** DB WRITTEN |
| Header `COMMITTED` | 头事务成功；**≠** 明细 WRITTEN |
| Span CLOSED | 进程内 Span 生命周期；**≠** 明细 WRITTEN |

---

## 3. D1 / D2 / D11 契约映射

| 契约 | 对成功明细策略的要求 | 与现网 NeverSample |
| --- | --- | --- |
| **D1** | 成功/失败均不「主动降采样」式丢弃意图；白名单事件**尝试**进入观测链路；可识别丢弃尽量带 `traceId`；采集失败不影响业务；区分采集/入队/持久化/完整性四层 | **冲突**：成功明细根本不尝试入队 |
| **D2** | 适用预期含成功明细持久化时，缺成功 Evidence → 不得 COMPLETE；禁止用 Header/单次异步/Span 推断 | NeverSample 下若仍把成功明细列为适用 Expect → 永久无法 COMPLETE（正确）；若从适用集删除假装完整 → **禁止** |
| **D11** | 容量与耗时以压测为准；不冻结数字；不引入 WAL/Spool/Kafka；覆盖队满/DB 不可用/突发等 | 改策略前必须压测；现网数字仅作**现状参考**非目标定容 |

**结论：** 要在成功路径上达成「可宣称的 Full Trace COMPLETE 语义」，必须变更成功明细采集策略（本批只设计），并在 3-B.7 具备可验证持久化 Evidence；**同时**保持 L2 门禁与 `collectionProfile`。

---

## 4. 策略候选方案对比

### 方案 A — 成功明细全量尝试入队（无额外有界语义强调）

**定义：** 将 `DetailSampleStrategy` 改为对成功明细恒 `true`（或 Runtime 注入 AlwaysSample），所有成功 Model/Tool 走现有 `offerSuccessDetail` → sample 队列。

| 维度 | 分析 |
| --- | --- |
| 符合 D1？ | **是**（尝试进入） |
| 服务 D2 Evidence？ | **入队后仍须** Writer 成功 Evidence；仅改策略不够 COMPLETE |
| 队满 | Kernel `offerDetail` → `FULL`；现网对 sample 满**不** `markDropped(traceId)`（与 core 满不同）→ 易成**静默/弱归属**丢弃，除非补齐 Trace 归属 |
| 静默丢失 | Registry 已 register；队满时 payload 可能滞留（同 F7 类问题） |
| 新状态/原因码 | 至少强化 `QUEUE_DROPPED` Trace 归属；未必新码 |
| CollectionProfile | 需 `SUCCESS_DETAIL_ATTEMPT=ON` 类能力位 |
| 业务线程耗时 | Observer 同步；多一次 register+offer（无锁队列 offer）；通常微秒～亚毫秒级，**须压测** |
| 内存/队列/Writer | SAMPLE 3072 与 Writer 压力显著上升 |
| 回滚 | 切回 NeverSample 开关 |
| 独立 ADR？ | **建议要**（改变生产观测契约） |

### 方案 B — 有界内存下全量尝试入队 + 队满明确丢弃证据（推荐候选）

**定义：** 与 A 相同「尝试全量入队」，但**强制**：

1. 队满 / staging 溢出 / shutdown discard → **可测试**的 Trace-attributed 或 Orphan/Aggregate 证据（Survey R5）。  
2. `safeOffer` 保留 `QueueOfferResult`。  
3. NOT_SAMPLED 不再用于成功路径（或策略恒 true）；失败仍 keep。  
4. 不引入 WAL/MQ；承认有界丢失（D1）。  
5. 定容与开关以 D11 压测为准后再实施。

| 维度 | 分析 |
| --- | --- |
| 符合 D1？ | **是**，且强化「可识别丢弃」 |
| 服务 D2？ | ACCEPTED≠WRITTEN；须 3-B.7 闭环；FULL→`QUEUE_DROPPED` 阻止 COMPLETE |
| 队满 | 显式证据；禁止挂错 Trace |
| 静默丢失 | 以设计目标消除「无结果的成功 offer」 |
| 新状态/原因码 | 优先复用 ADR 已有码；若需「REGISTRY_ORPHAN」类再 ADR |
| Profile | `PROFILE_SUCCESS_DETAIL_BOUNDED_FULL` |
| 业务耗时 | 同 A + 结果处理；须压测 |
| 压力 | 同 A；压测定容/降级 |
| 回滚 | 开关回 NeverSample；L2 禁止因关闭而 COMPLETE |
| 独立 ADR？ | **需要**（策略切换 + 丢弃归属强化） |

### 方案 C — 保留采样，重定义 Full Trace 适用范围与 COMPLETE 门禁

**定义：** 维持 NeverSample（或真采样）；`collectionProfile` **显式排除**「成功明细持久化」适用 Expect；L2 永不以「全量成功明细」为 COMPLETE 条件；对外不宣称 Full Trace 成功路径 COMPLETE。

| 维度 | 分析 |
| --- | --- |
| 符合 D1？ | **弱 / 冲突**：D1 要求白名单事件尝试进入；成功明细被策略挡在门外 |
| 服务 D2？ | 可通过缩小适用集避免「缺明细却 COMPLETE」；但 **不能**满足「Full Trace 成功明细完整」产品语义 |
| 队满 | 成功路径基本不碰 sample |
| 静默丢失 | 策略层故意不采；须文档化为能力边界而非完整 |
| Profile | 必须显式 `SUCCESS_DETAIL=EXCLUDED` |
| 业务/容量 | 压力小 |
| 回滚 | N/A（维持现状） |
| 独立 ADR？ | **需要**（重新解释 D1 适用范围或降级 Full Trace 定义） |

### 方案 D — 成功明细改走 keep 队列（有依据的替代）

**定义：** 成功 Model/Tool 改为 `offerKeepDetail`，绕过 sample 策略；或「成功也 keep」。

| 维度 | 分析 |
| --- | --- |
| 符合 D1？ | 尝试进入：**部分符合** |
| 服务 D2？ | 仍须 Writer Evidence |
| 队满 | KEEP 仅 **256**，比 SAMPLE 更易满 → 丢弃风险**更高** |
| 与现设计 | keep 本意偏失败/保留；语义混淆 |
| 独立 ADR？ | 需要；且多半劣于扩 SAMPLE 策略 |

### 4.1 对比总表

| 方案 | D1 | D2 成功明细 Evidence 潜力 | 静默丢失风险 | 容量风险 | 需 ADR | 能否支撑「Full Trace 成功 COMPLETE」叙事 |
| --- | --- | --- | --- | --- | --- | --- |
| A | 高 | 高（依赖 3-B.7） | 中（队满归属弱） | 高 | 是 | 条件具备后可以 |
| **B** | **高** | **高** | **低（设计强制证据）** | 高（可控） | **是** | **条件具备后可以** |
| C | 低 | 故意不采 | 策略性不采 | 低 | 是（降级定义） | **否**（除非改产品定义） |
| D | 中 | 中 | 中高 | 很高（KEEP 小） | 是 | 不推荐 |

---

## 5. 推荐方案及理由

### 5.1 推荐：**方案 B**（有界全量尝试 + 显式丢弃证据）

**理由（评审用，非实施）：**

1. 与 D1「均尝试进入 + 不承诺零丢失 + 可识别丢弃」一致。  
2. 为 D2 提供「可达成 COMPLETE」的前提，但不把入队误当 WRITTEN。  
3. 相对 A，强制补齐队满/溢出/shutdown 的 Trace 或 Orphan 归属，避免假完整。  
4. 相对 C，不放弃 Full Trace 成功路径语义。  
5. 相对 D，避免打爆 KEEP=256。  
6. 符合 D11：先压测再定容/开关默认值；不引入 WAL/MQ。

### 5.2 明确非宣称

- 推荐 ≠ 已签收 ≠ 已授权实施。  
- 实施前必须：策略 ADR（或 D1 实施补丁）、D11 压测报告、开关与回滚演练、Registry 在拒绝/满时的清理策略。

### 5.3 与 D1～D11 冲突清单

| 项 | 状态 |
| --- | --- |
| 现网 NeverSample vs D1 | **现存冲突**（契约性技术债） |
| 方案 B vs D1/D2 | **对齐方向** |
| 方案 C vs D1 | **需改产品/ADR 解释**才可接受 |
| 容量数字 | D11 未冻结；实施不得拍脑袋改 `ObservationLimits` |

### 5.4 是否需要补充 ADR

**需要。** 建议独立短 ADR 或 ADR v0.1 补丁：

- 成功明细策略：从 NeverSample → BoundedFullAttempt（名称待定）。  
- `QueueOfferResult` 保留与丢弃归属。  
- `detail_sampled` / Header 字段语义在新策略下的含义。  
- 默认开关（建议默认 off，压测后 on）。  
- 与 `collectionProfile` / L2 门禁关系。

---

## 6. 队列、Writer、持久化证据设计（方案 B 目标态）

> 以下为**设计目标**；实施属后续授权批次（建议并入策略实施子批 + 3-B.7）。  
> §6.1.1 / §6.2 / §6.4 含评审要求的澄清修订（C1～C3）。

### 6.1 入队层

| 结果 | Evidence / 动作 |
| --- | --- |
| `ACCEPTED` | 记「已入队」中间态（可选）；**不得**记明细 WRITTEN；Registry 条目保留至 Sink `take` |
| `NOT_SAMPLED` | 成功路径在 B 下应极少出现；若出现 → **非**成功 Evidence；须按 §6.1.1 清理**本** `detailId` |
| `FULL` / shutdown reject | 先尝试 Trace 级 Drop Evidence；失败则 Orphan/Aggregate（§6.4）；并按 §6.1.1 清理本 `detailId` |
| Registry | 仅对**未成功进入后续消费路径**的 `detailId` 清理；不得误清其它 id |

### 6.1.1 Registry 清理并发语义（澄清 C1 / F7）

现网事实：`ObsDetailRegistry` 以 `detailId` 为键的 `ConcurrentHashMap`；`clear`/`take`/`register` 均按单键操作（`ObsDetailRegistry.java`）。目标态规则如下。

| 规则 | 规定 |
| --- | --- |
| **清理键范围** | **仅** `clear(该次 offer 的 detailId)`。禁止按 `traceId` 批量盲清；禁止 clear 其它明细或「同一 Trace 全部 pending」。 |
| **幂等** | `clear(detailId)` / `remove` **幂等**：键不存在视为成功清理，不抛错、不记失败 Evidence。重复 clear 无副作用。 |
| **何时 clear** | 在确认该 `detailId` **不会**再被队列消费/`take` 写入时：`NOT_SAMPLED`、`FULL`、shutdown reject、以及明确放弃入队的路径。`ACCEPTED` 后**不得** clear（须留给 Sink `take`）。 |
| **与 `take` 的关系** | Sink 成功路径用 `take`（remove）消费；清理与 take 对同一键的竞争结果只能是「一方移除、另一方得 empty」——**不得**因此伪造 WRITTEN。若 `take` 为空：计 write_fail / 缺失载荷（现网已有 warn），该明细**不得** SUCCESS Evidence。 |
| **重复 / 迟到事件** | 新事件必须使用**新** `detailId`（现网 Sidecar `newDetailId()`）。迟到回调若携带已 clear 的 id：视为无载荷，按缺失处理，**不得**复活为成功。同一业务语义的重复 Expect/Evidence 仍走 Ledger 幂等键 `(traceId, kind, id)`，与 Registry `detailId` 分离。 |
| **误删防护** | 清理 API 签名限制为单 `detailId`；实施评审禁止引入 `clearTrace(traceId)` 除非另授权且证明不误伤 in-flight 明细。 |
| **与 Writer / 队列竞争** | 时间序目标：`register` → `offer` →（拒绝则 `clear`）或（接受则仅 tick/`take` 移除）。写线程不得在 `ACCEPTED` 后依赖「仍在 map 中」之外的旁路；若出现 register 后、offer 前崩溃等极端情况，靠 Registry 有界/TTL 度量（压测项），不得用启发式标 SUCCESS。 |
| **业务隔离** | 清理失败或竞争**不得**抛回业务线程（与 Sidecar 吞异常同级）。 |

### 6.2 Writer / Sink 层（澄清 C2：批次 ≠ Trace 适用 Expect 全集）

| 结果 | Evidence |
| --- | --- |
| Header `COMMITTED_NEW` | Header 成功 Evidence（条件满足时） |
| Header `ALREADY_COMMITTED` | 仅当幂等键与既有成功提交可确认（Survey R6-FINAL） |
| Header `FAILED` | `WRITE_FAILED` / 头失败 |
| 明细批写 | 见下方 **按 detail 粒度** 规则；**禁止**「batch 的 id 集合 = 某 Trace 全部适用 Expect」作为充分条件 |
| 逐行部分成功 | 逐条 SUCCESS / DEFINITE_FAILURE；未确认者不得 SUCCESS |
| Sink 忽略返回值 | **必须修复**（3-B.7）才能闭环 |
| Shutdown discard | `SHUTDOWN_DISCARD`（能定位 `traceId`+`detailId` 则 Trace 级；否则 Orphan） |
| WRITE_UNCERTAIN | 仅 PV-2 白名单路径；禁止启发式 |

#### 明细成功 Evidence 粒度（强制）

1. **核对粒度** = `(traceId, detailId)` ↔ 该 Trace 上对应的适用 Expect（Ledger 幂等键维度）。  
2. **一个 Writer 批次可含多个 Trace**；**一个 Trace 的明细可跨多个批次**。因此：  
   - `writeAll == batch.size()` **仅证明**：本批次所含各 `detailId` 在该次调用路径下全部写成功（含实现定义的 1062 幂等成功）。  
   - **不得**将「本批 id 集合」与「某 Trace 的全部适用 Expect 集合」做集合相等比较并据此宣称该 Trace 明细完整。  
3. 批次整体成功时：允许对**批内每一条**明细分别登记成功 Evidence（须能从 payload 读出 `traceId`+`detailId` 并映射到 Expect）。  
4. 某 Trace 的明细完整性条件：该 Trace **全部适用明细 Expect** 均已取得成功 Evidence（可能来自多次批写）；缺任一则不得因「曾有一批写成功」而满足。  
5. 部分成功批次：仅对确认成功的 `detailId` 记 SUCCESS；其余记失败或保持缺失；**禁止**批次级成功替代未确认明细。

### 6.3 完整性门禁

- L0：Ledger 原始 reconcile。  
- L2：Profile 含成功明细适用 Expect 且 3-B.0 **已实施**且 **按 §6.2 明细粒度** Evidence 齐 → 才允许 published COMPLETE。  
- 策略关闭 / Profile 排除成功明细 → L2 **不得** COMPLETE（即使 L0 因 Expect 过少返回 COMPLETE）。

### 6.4 队满、Ledger 容量与 Orphan/Aggregate（澄清 C3）

队列满时**不能假设** Ledger 仍能接受 Trace 级 `QUEUE_DROPPED` 登记（Ledger/Bridge Buffer 自身也可能满或拒绝 open——Survey R7）。

| 情形 | 处理 |
| --- | --- |
| 队列 FULL 且 Ledger **接受** `markQueueDropped(traceId, …)` | Trace-attributed Drop；该 Trace L2 ≠ COMPLETE |
| 队列 FULL 但 Ledger **拒绝**登记（未 open / 容量耗尽 / 已 `LEDGER_LOST`） | **不得**假装登记成功；记入 **Orphan/Aggregate** 进程指标；**不得**挂到任意其它 Trace |
| Orphan/Aggregate 与 Ledger | **独立**：Aggregate 计数器不依赖 Ledger 条目存在；Ledger 满时 Aggregate 仍必须可递增 |
| 无法归属的丢弃对 L2 | **不**把 Orphan 丢弃「分摊」到未关联 Trace；仅当某 Trace 已有账本且适用 Expect 未满足时，该 Trace 自身因 MISSING/DROP 等原因保持非 COMPLETE。无账本的请求：无 L2 COMPLETE 可发布（无 Trace 或 fail-closed 不发布 COMPLETE） |
| Bridge Buffer 在、Ledger 失 | 按 R7：`UNKNOWN`+`LEDGER_LOST`；Buffer 不得单独宣称完整 |
| Ledger 在、Buffer 失 | Span 传播上下文丢失 → 未闭合/CONTEXT 类风险；L2 ≠ COMPLETE |
| 双容器皆拒新 Trace | 不阻断业务；不假 open；不创建可 COMPLETE 状态；仅 Aggregate「容量拒绝」指标（R7-FINAL） |
| fail-closed | 任一侧状态丢失或 Drop 无法入 Ledger → **禁止** L2 COMPLETE；宁可 PARTIAL/UNKNOWN/不发布 |

---

## 7. 容量与性能风险 + 压测设计（D11）

### 7.1 风险（不编造数字）

- SAMPLE 队列与 staging、Registry、Writer DB 连接成为热点。  
- 业务线程同步 Observer 路径变长。  
- KEEP 路径不变；成功改走 SAMPLE，失败仍 KEEP。  
- 现网 Limits 仅作基线参考；**定容以压测为准（PV-4 相关）**。

### 7.2 压测场景（至少）

| 场景 | 目的 |
| --- | --- |
| 正常流量 | 基线入队/持久化/耗时 |
| 峰值 / 突发 3～5× | 队列深度与丢弃 |
| 队列满 | FULL 归属与业务是否无阻断 |
| DB 不可用 | Writer 失败、业务隔离、完整性 PARTIAL |
| 持续积压 | 稳态深度、延迟、内存 |
| Shutdown | SHUTDOWN_DISCARD 与 L2 |
| 成功 Model/Tool 全量尝试入队 ON | 对比 OFF |
| 采集开/关业务线程耗时对比 | D11 观测额外耗时 |

### 7.3 分项指标（禁止合并成笼统「采集成功率」）

1. 入队成功率（ACCEPTED / 尝试次数）  
2. 明细持久化成功率（WRITTEN / 适用明细 Expect）  
3. Trace 完整率（L2 COMPLETE / 终结 Trace）  
4. 丢弃率（按 QUEUE_DROPPED / STAGING / SHUTDOWN / Orphan 分列）  
5. 队列最大深度（CORE/SAMPLE/KEEP/STAGING）  
6. 内存占用（进程 RSS / Registry size）  
7. Writer 吞吐量（rows/s、批次数）  
8. 业务线程额外耗时（p50/p95/p99 Observer 路径）

### 7.4 未决（PV）

- 具体容量与开关默认值 → **压测后 ADR**。  
- PV-4 与本压测计划合并执行，本批不关闭 PV。

---

## 8. 回滚与降级设计

| 开关/状态 | 行为 |
| --- | --- |
| `healix.obs.success-detail-collection=off`（名待定） | 行为回到 NeverSample（或等价）；**L2 禁止**因「无成功明细 Expect」而 COMPLETE |
| `=on` | 方案 B 尝试入队 |
| 队列满 | 不阻断业务；能入 Ledger 则 Trace Drop，否则 Orphan/Aggregate（§6.4）；L2≠COMPLETE |
| Writer 异常 | 不阻断业务；DEFINITE_FAILURE 或（仅白名单）UNCERTAIN；L2≠COMPLETE |
| Shutdown | 丢弃未刷明细 + SHUTDOWN_DISCARD；开放 Trace PARTIAL |
| 回滚后历史 Trace | 不回刷为 COMPLETE；已落库行保持；内存 Ledger 丢失 → UNKNOWN+LEDGER_LOST |

**硬规则：** 关闭成功明细采集 **不能**把缺少成功明细的 Trace 标为 COMPLETE。

---

## 9. 与 3-B.1、3-B.7 的依赖

```text
3-B.0 策略设计（本批）──审阅/签收──► 策略 ADR + 实施授权（未来）
                                      │
3-B.1 骨架（禁 COMPLETE）◄────────────┤ 可不阻塞 3-B.1 编码，但 L2 仍禁 COMPLETE
                                      │
3-B.2/3 Model/Tool Span ◄─────────────┤ 进程内 Span≠明细 WRITTEN
                                      │
3-B.7 Writer 闭环 ◄── 强依赖 3-B.0 实施 + Sink 返回值 ──► 成功路径 L2 COMPLETE 门禁才可打开
```

| 批次 | 对 3-B.0 关系 |
| --- | --- |
| 3-B.1 | 可先做骨架；**不得**等 3-B.0 实施才开工，但也**不得** COMPLETE |
| 3-B.7 | 成功路径 published COMPLETE 的**硬前置**：3-B.0 **实施完成** + 本设计证据链 |

---

## 10. PV 与未决问题

| ID | 问题 | 处置 |
| --- | --- | --- |
| PV-R2-1～3 | 流式/SSE/progress 线程 | **保持开放** |
| PV-1 | 未知并行 Tool 入口 | **保持开放** |
| PV-2 | WRITE_UNCERTAIN 白名单路径 | **保持开放**；策略实施不发明启发式 |
| PV-3 | ObsSpanDetail 与 SpanHandle id | **保持开放** |
| PV-4 | Ledger/Buffer/队列联合定容 | **保持开放**；用 §7 压测喂数 |
| U1 | Registry 在 NOT_SAMPLED/FULL 下的清理 | **设计已澄清**（§6.1.1）；编码仍待实施授权 |
| U2 | `detail_sampled` 字段在全量尝试下的产品语义 | ADR |
| U3 | 策略开关命名与配置位置 | 实施设计 |
| U4 | 是否分期「仅 Model 成功明细」再「Tool」 | 可作实施拆分 |

---

## 11. 后续实施拆分建议（均需单独授权）

| 子包 | 内容 | 依赖 |
| --- | --- | --- |
| 3-B.0-ADR | 策略 ADR 补丁签收 | 本设计审阅 |
| 3-B.0-PERF | D11 压测报告 | ADR 草案 |
| 3-B.0-IMPL | Runtime 策略切换 + offer 结果保留 + Registry 清理 + 开关 | ADR+PERF |
| 3-B.1… | 按 Survey | L2 禁 COMPLETE 直至 3-B.0-IMPL + 3-B.7 |
| 3-B.7 | Writer/Sink Evidence 闭环 | 3-B.0-IMPL |

**本批 STOP 于设计文档；不启动上述任一子包。**

---

## 12. 架构评审与签收建议

### 请审阅人确认

1. 是否同意 **方案 B** 为战略方向（有界全量尝试 + 显式丢弃证据）？  
2. 是否同意必须先补 **策略 ADR** 再编码？  
3. 是否同意 **方案 C** 仅作为「明确降级 Full Trace 定义」的备选，而非默认？  
4. 是否同意成功路径 L2 COMPLETE 硬前门禁：`3-B.0 实施 + 3-B.7 Evidence`？  
5. 是否接受现网 NeverSample 为**契约性债务**直至 3-B.0-IMPL？

### 签收状态机

```text
本设计 REVIEW_CLARIFICATIONS_APPLIED — AWAITING_FINAL_SIGN-OFF
  → 策略设计基线最终签收（仍不实施、不授权 ADR/压测/代码）
  → 另令：3-B.0-ADR 签收
  → 另令：压测
  → 另令：3-B.0-IMPL
```

---

## 13. 声明与 STOP

### 本批变更

| 项 | 结果 |
| --- | --- |
| 新增文件 | `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_SUCCESS_DETAIL_COLLECTION_STRATEGY.md` |
| 修改其它文件 | **无**（含未改 Survey 正文，除非评审另令） |
| 生产/测试/Schema/DB | **未修改** |
| NeverSample 行为 | **未修改** |
| 3-B.1 | **未启动** |

### 源码核查摘要

见 §2.2 F1～F16。

### 推荐与未决

- **推荐方案 B**；需 ADR + 压测 + 单独实施授权。  
- 与 D1 的**现网冲突**保留至实施；方案 B 为对齐路径。  
- PV 全部保持开放。

### 建议下一批边界

审阅通过后：**仅**授权 `3-B.0-ADR` 或压测设计执行；**不要**直接授权改 `NeverSampleSuccessDetails` / Runtime，除非 ADR+PERF 已签。

---

**REVIEW_CLARIFICATIONS_APPLIED — AWAITING_FINAL_SIGN-OFF**

澄清 C1～C3 已写入 §6.1.1 / §6.2 / §6.4。  
PV-1～PV-4、PV-R2-1～3 **全部保持开放**。  
生产实现与 Phase 3-B.1 **未授权**。

即使最终签收，也**仅**确认策略设计基线，**不**授权 3-B.0-ADR、压测或生产代码。

**STOP。**
