# Healix AI Full Trace — Phase 3-B.0-PERF / PERF-0 压测方案

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-0**（方案与前置核查） |
| 状态 | **PHASE_3B0_PERF_0_PLAN_READY — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | D11 可执行压测矩阵；**不施加压力**；不定容；不改代码/配置/生产 |
| 基线 | ADR v0.1 D1～D11；Phase 3-B.0 策略 SIGNED_WITH_WARNINGS；3-B.0-ADR D12～D16 **DRAFT/AWAITING_REVIEW**；C1～C3 |
| 禁止 | 生产压测；开启成功明细采集；改 Limits/Schema；引入 WAL/MQ；关闭 PV；进入 PERF-1 除非另授 |

**PERF-0 完成 ≠ 授权 PERF-1 实际压测 ≠ 授权 3-B.0-IMPL。**  
**保留 D13 推荐默认 OFF。** 容量数字 **不冻结**（现网 Limits 仅作基线参考）。

---

## 1. 环境与源码核查结果

### 1.1 契约与文档（只读）

| 来源 | 核查结论 |
| --- | --- |
| ADR D11 | 容量/耗时以真实压测为准；场景：正常/峰值/突发/队满/DB 不可用/Shutdown/积压；指标分列；有界内存、无 WAL/Kafka |
| D12 Bounded Full Attempt | 入队≠WRITTEN；策略与 Evidence 闭环分立 |
| D13 开关 | 推荐默认 OFF；ON 须 ADR 签收 + 本压测签收 + IMPL |
| D15 L2 | 不得用 L0 COMPLETE 代替 L2；ACCEPTED≠WRITTEN |
| D16 / C1～C3 | 丢弃分类、Registry 清理、批写粒度、Ledger 满→Orphan |

### 1.2 生产观测数据流（事实）

```text
业务线程: AgentExecutionLog → ObservationSidecar.onEvent（同步）
         → offerCore / offerSuccessDetail / offerKeepDetail
         → ObsDetailRegistry.register + ObservationKernel 有界队列
写线程 healix-obs-writer: 每 50ms pipeline.tick()
         → CoreTxn → COMMITTED 后 DetailSink.insert
         → BatchingDetailSink（200 条 / 200ms）→ ObsDetailBatchWriter
Shutdown: Sink 丢弃未刷缓冲；Kernel discard staging
```

| 组件 | 现网状态 | PERF 可测性 |
| --- | --- | --- |
| Queue CORE/SAMPLE/KEEP | **有**（768 / 3072 / 256） | 可测深度与 FULL |
| Staging | **有**（4096） | 可测溢出计数 |
| ObsDetailRegistry | **有**（无界 ConcurrentMap） | 可测 size；F7 滞留风险 |
| ObservationKernel states/rejection | **有** | 可测 |
| Writer / BatchingDetailSink | **有** | 可测吞吐与积压 |
| CompletenessLedger | **有代码**（Phase 3-A）；**未接生产旁路** | 仅 harness/单测可嵌；生产路径 **无 L2** |
| Bridge Full Trace TraceBuffer | **设计拟新增**；生产 Sidecar TraceBuffer ≠ Full Trace Buffer | 生产路径 **不可测** Full Trace Buffer 峰值；harness 可模拟 |
| 成功明细采集开关 | **未实施**；Runtime 仍 NeverSample | PERF **不得**改生产开关；harness 可用 Always 策略替身 |

### 1.3 异步与 Shutdown（事实）

| 项 | 证据 |
| --- | --- |
| 写线程 | `ObservationRuntime`：`healix-obs-writer`，`TICK_INTERVAL_MS=50` |
| Observer | `AgentExecutionLog.notifyObserver` 同步同线程 |
| Shutdown | `ObservationPipeline.shutdown` → Sink shutdown（丢缓冲）+ Kernel shutdown |
| Statement timeout | `ObservationProperties` / datasource statementTimeout（配置存在；本批不改） |

### 1.4 现有测试与工具（事实）

| 资产 | 能力 | 缺口 |
| --- | --- | --- |
| `ObservationDetailOrchestrationTest` | 内存 Pipeline；ALWAYS/NEVER/10% 策略替身；队满/shutdown/写序 | **非**负载发生器；无线程池压测 |
| `ObservationSidecarHarnessTest` | Sidecar+Pipeline 集成 | 无峰值模型 |
| health-agent `ObservationQueueTest` 等 | Kernel 单元 | 无 DB |
| 仓库内 jmeter/k6/gatling | **未发现**专用压测工程 | PERF-1 需新建隔离驱动或脚本（另授） |
| `deploy/docker/docker-compose.yml` | 单机 MySQL/Redis/后端 | **生产/类生产**；PERF-1 **禁止**对真实生产实例加压 |

### 1.5 核查结论：是否具备 PERF-1 执行条件

| 条件 | 状态 |
| --- | --- |
| 压测矩阵与指标定义 | **本文件提供** |
| 隔离非生产环境（专用 obs DB / 内存 harness） | **待准备**（前置条件 §7） |
| Always-sample 或 IMPL 开关在**隔离**环境可用 | 现网无开关；harness 可用 `ALWAYS` 替身（**事实**：测试已有） |
| L2 / Full Trace Buffer 生产接线 | **不具备** → PERF-1 分轨：A 轨现网组件；B 轨 harness+Ledger 模拟 L2 |
| D11 数字冻结 | **不应**在 PERF-0 冻结 |
| 对生产加压 | **禁止** → 当前**不具备**「对生产执行」条件；具备「方案评审后在隔离环境执行 PERF-1」的设计条件 |

**推断（非已验证）：** 无专用压测仓库时，PERF-1 最小可行路径是扩展 JUnit/独立 main 驱动 + 内存或隔离 MySQL。须另授实现驱动，本批不写代码。

---

## 2. 压测架构与数据流

### 2.1 推荐隔离拓扑（PERF-1，未执行）

```text
[负载驱动·隔离 JVM]
   合成 REQUEST → N× MODEL_RESPONSE/TOOL_OK → EXECUTION_*
   或直接 pipeline.offer*（绕过 LLM）
        │
        ▼
ObservationPipeline（Always 策略替身 或 未来 IMPL ON）
        │
        ├─ 指标探针：offer 结果、kernel 深度、registry.size、counters
        ├─ 可选：进程内 CompletenessLedger + 模拟 L2 Gate（B 轨）
        └─ Writer → 隔离 MySQL obs_* 或 InMemory store
```

**禁止：** 指向生产 MySQL/生产 `healix-obs-writer` 进程。

### 2.2 双轨测量

| 轨 | 目的 | 可测指标 |
| --- | --- | --- |
| **A 轨·观测管道** | Bounded Full Attempt 对 Queue/Registry/Writer 的压力 | 入队成功率、持久化成功率、丢弃、深度、Writer 吞吐、业务线程 offer 耗时 |
| **B 轨·完整性门禁模拟** | 在 Ledger+假 Bridge 下验证「不得用 L0 当 L2」与 Drop/Orphan | Trace L2 完整率（模拟 Gate）；Ledger 满→Orphan（C3） |

A 轨不依赖 3-B.1；B 轨不声称生产 L2 已存在。

### 2.3 流量模型符号（不定绝对 QPS 数字）

| 符号 | 含义 | 定值方式 |
| --- | --- | --- |
| \(R\) | Trace 到达速率（次/秒） | PERF-1 从基线探测后填写 |
| \(M\) | 每 Trace 成功 Model 明细数 | 场景参数（如 1～3） |
| \(T\) | 每 Trace 成功 Tool 明细数 | 场景参数（如 0～5） |
| \(D=M+T\) | 每 Trace 成功明细数 | 导出 |
| \(\lambda_s = R\cdot D\) | 成功明细尝试入队速率 | 导出 |
| \(B\) | 突发倍数 | 场景参数（如 3～5） |

**PERF-0 不预设 \(R\) 的生产真实值**（PV：生产流量分布未在本批度量）。

---

## 3. 完整场景矩阵

### 场景 S1 — 正常负载

| 项 | 内容 |
| --- | --- |
| 目的 | 基线：Always 尝试入队下的稳态入队/持久化/耗时 |
| 前置 | 隔离 Pipeline；Always 策略；DB 或内存 Writer 健康；开关语义=ON（仅隔离） |
| 流量 | 恒定 \(R=R_{base}\)（PERF-1 标定）；\(M,T\) 固定；持续 ≥ 稳定窗口（建议 ≥ 10 min 墙钟，数值待定） |
| 指标 | §4 全部分项；重点 p50/p95 offer 耗时、SAMPLE 深度、写吞吐 |
| 通过 | 业务路径无异常抛出；入队成功率与持久化成功率达到**预先书面目标带**（目标带在 PERF-1 开工前由评审填入，本处不编造 %）；无非预期进程 OOM |
| 失败 | 业务被观测异常阻断；静默大量 FULL 无计数；指标采集缺失 |
| 清理 | shutdown Pipeline；清空隔离 DB/内存 store；重置 counters |

### 场景 S2 — 峰值负载

| 项 | 内容 |
| --- | --- |
| 目的 | 高于基线的持续高峰下深度与丢弃 |
| 前置 | 同 S1；\(R=R_{peak}>R_{base}\)（比例待 PERF-1 定义，如 2×，**不冻结**） |
| 流量 | 持续高峰 |
| 指标 | 最大队列/staging/registry；分类型丢弃；Writer 积压；耗时 |
| 通过 | 丢弃均可归因（Trace 或 Orphan）；L2 模拟轨无误 COMPLETE；业务无阻断 |
| 失败 | 不可归因丢失；业务失败由观测引起 |
| 清理 | 同 S1 |

### 场景 S3 — 突发流量

| 项 | 内容 |
| --- | --- |
| 目的 | 短时 \(B\times\) 突发对 SAMPLE/STAGING 的冲击 |
| 前置 | S1 稳态后注入突发 |
| 流量 | 基线上叠加突发窗口（时长待定）；\(B\in[3,5]\) 为 ADR 建议范围，非已验证最优 |
| 指标 | 突发期最大深度、FULL 次数、恢复到基线深度的时间 |
| 通过 | 突发结束可恢复；Drop 分类正确；无业务阻断 |
| 失败 | 恢复失败、死锁、OOM |
| 清理 | 同 S1 |

### 场景 S4 — 队列满

| 项 | 内容 |
| --- | --- |
| 目的 | SAMPLE/KEEP/CORE FULL 与 C1 clear、D16 Drop/Orphan |
| 前置 | 降低有效容量（**测试替身 Limits 或暂停 tick**）— **不得改生产 ObservationLimits**；隔离 JVM 内测试钩子另授 |
| 流量 | 高速 offer 直至 FULL |
| 指标 | FULL 计数；Registry size（验证拒绝后 clear）；Trace Drop vs Orphan；Ledger 满时 C3 |
| 通过 | ACCEPTED 后未误 clear；拒绝路径 clear 幂等；Ledger 拒登记→Aggregate；L2≠COMPLETE |
| 失败 | 误清其它 detailId；假 WRITTEN；Drop 挂错 Trace |
| 清理 | 恢复 tick/容量；shutdown |

### 场景 S5 — DB 不可用

| 项 | 内容 |
| --- | --- |
| 目的 | Writer 明确失败时业务隔离与 DEFINITE_FAILURE Evidence 路径（3-B.7 后可断言；PERF-1 至少断言 counters/无业务抛错） |
| 前置 | 隔离 DataSource 注入失败/拒绝连接 |
| 流量 | 中等 \(R\) 持续 offer+tick |
| 指标 | write_fail；业务线程异常率=0（观测侧）；队列是否堆积 |
| 通过 | 业务不被观测失败拖垮；失败可计数；无启发式 UNCERTAIN |
| 失败 | 业务线程因观测失败中断 |
| 清理 | 恢复 DS；drain 或 shutdown |

### 场景 S6 — Writer 持续积压

| 项 | 内容 |
| --- | --- |
| 目的 | 入队 > 写出时的稳态积压与恢复 |
| 前置 | 人为减慢 Writer（测试 sleeper / 限速 DS）；Always 入队 |
| 流量 | \(\lambda_s\) 高于写出能力，持续后降回基线 |
| 指标 | 队列/Sink buffer 深度；积压峰值；恢复时间；丢弃是否出现 |
| 通过 | 可观测积压与恢复时间；降速后深度下降；业务无阻断 |
| 失败 | 无界内存增长无告警信号；恢复不可达 |
| 清理 | 恢复 Writer 速度；flush/shutdown |

### 场景 S7 — Shutdown 仍有待刷数据

| 项 | 内容 |
| --- | --- |
| 目的 | Shutdown discard 语义与 SHUTDOWN_DISCARD / L2 非 COMPLETE |
| 前置 | 缓冲内有未 flush 明细（暂停 flush 或高速灌入后立即 shutdown） |
| 流量 | 灌入后调用 `pipeline.shutdown()` |
| 指标 | shutdown discarded 计数；DB 未增加对应行；模拟 L2≠COMPLETE |
| 通过 | 与 v0.2.2 行为一致（丢弃未刷、不补头）；计数可测；无业务挂起 |
| 失败 | shutdown 阻塞过久无上限策略文档；丢弃无计数 |
| 清理 | 新 Pipeline 实例；隔离库清理 |

---

## 4. 指标与采集方式

### 4.1 必须分列（禁止合并成笼统「采集成功率」）

| 指标 | 定义 | 采集方式（计划） | 注意 |
| --- | --- | --- | --- |
| 成功明细**入队**成功率 | ACCEPTED / 成功明细尝试次数 | 对 `QueueOfferResult` 计数（现网 Sidecar **丢弃**结果→PERF-1 须在隔离驱动内直接调 Pipeline 或打桩保留结果） | ≠ WRITTEN |
| 明细**持久化**成功率 | 确认 WRITTEN 的 detailId / 适用成功明细 Expect | Sink/Writer 返回值或 store 行数（现网 Sink **忽略** writeAll→PERF-1 须探针或修前仅用 store 对账） | 按 C2 逐 detail |
| Trace **L2** 完整率 | L2=COMPLETE 的终结 Trace / 终结 Trace | **仅 B 轨**模拟 Gate；生产路径 N/A 直至 Bridge | ≠ L0 |
| 分类型丢弃率 | FULL / STAGING_OVERFLOW / SHUTDOWN / Orphan / … | `ObservationCounters` / `ObsWriteCounters` / Aggregate | |
| 业务线程额外耗时 | offer/onEvent 路径耗时分布 | 驱动侧纳秒计时 | Observer 同步 |
| 容量与峰值占用 | CORE/SAMPLE/KEEP/staging/registry/（模拟）Ledger/Buffer | `kernel.*Depth`、`registry.size`、JMX/自行采样 | Limits 不改生产 |
| Writer 吞吐 | rows/s、批次数 | store/writeCalls | |
| 积压量及恢复时间 | 深度时间序列；降载后回落到阈值的时长 | 采样序列 | |

### 4.2 硬语义

- **不得**把 ACCEPTED 当作 WRITTEN。  
- **不得**用 L0 COMPLETE 代替 L2 COMPLETE。  
- **不得**用批次成功代替某 Trace 全部适用 Expect（C2）。  
- C1～C3 为后续 IMPL/PERF 断言硬条件。

---

## 5. 通过 / 失败判据（框架）

数值阈值在 **PERF-1 开工前**由评审填入「目标带」附录；PERF-0 **不编造**通过百分比。

### 5.1 通用通过（所有场景）

1. 观测路径异常不传播为业务失败（与 Sidecar 吞异常一致）。  
2. 指标分列完整可复现。  
3. 丢弃可归因（Trace 或 Orphan），无「挂到任意 Trace」。  
4. 无启发式 WRITE_UNCERTAIN。  
5. 模拟 L2 在缺 Evidence / Drop / Shutdown 时不为 COMPLETE。

### 5.2 通用失败

1. 对生产环境误加压。  
2. 为压测修改生产 Limits/配置并残留。  
3. 指标把 ACCEPTED 计入 WRITTEN 或 L0 计入 L2。  
4. Registry 误清导致假成功（违反 C1）。

### 5.3 场景附加

见 §3 各表「通过/失败」列。

---

## 6. 风险、限制与未决 PV

### 6.1 风险与限制

| 项 | 说明 |
| --- | --- |
| 无现成压测工程 | PERF-1 需另授驱动 |
| 生产 NeverSample | 不能在生产开 Always；隔离才可 |
| Sink/Sidecar 丢弃返回值 | 入队/写成功度量需隔离探针 |
| Ledger/L2/Full Trace Buffer 未接线 | L2 完整率仅模拟轨 |
| docker-compose 类生产 | 误用即违规；须独立实例或纯内存 |
| 开启成功明细开关 | **本批禁止**；开关甚至尚未存在于生产 |

### 6.2 PV（全部保持开放，不关闭）

| ID | 与 PERF 关系 |
| --- | --- |
| PV-R2-1～3 | 线程模型影响「业务线程耗时」测点选取；PERF-1 记录测点线程 |
| PV-1 | 并行 Tool 会改变 \(T\) 分布；矩阵用参数覆盖，不假设并行 |
| PV-2 | UNCERTAIN 路径；S5 禁止启发式 |
| PV-3 | Span 明细 id；本 PERF 聚焦成功 Model/Tool detail 管道 |
| PV-4 | **本压测产出喂数**；PERF-0 不定容 |
| PV-流量 | 生产真实 \(R,M,T\) 分布未在本批度量 |

### 6.3 其它未决

- PERF-1 隔离环境负责人与数据销毁流程。  
- 目标带具体数值。  
- 是否允许隔离 JVM 使用「测试专用缩小 Limits」钩子（**不得**改生产常量源码上线）。

---

## 7. 执行前置条件及安全措施（PERF-1 门禁）

### 7.1 前置条件清单

- [ ] 本 PERF-0 方案评审通过  
- [ ] 3-B.0-ADR（D12～D16）状态至少允许压测依赖引用（建议 ADR 已签收）  
- [ ] **书面授权 PERF-1**  
- [ ] 隔离环境就绪（非生产 DB/进程）  
- [ ] 负载驱动就绪（另授）  
- [ ] 指标采集与原始数据落盘方案  
- [ ] 清理/销毁清单签字  
- [ ] 确认 **不**修改生产配置、**不**开启生产成功明细采集  

### 7.2 安全措施

1. 禁止生产主机/生产连接串。  
2. 压测账号最小权限；结束后撤权。  
3. 时间窗与回滚：异常立即 shutdown 驱动。  
4. 变更冻结：PERF-1 期间不改 ObservationLimits 生产值。  
5. 默认假设生产开关保持 OFF（D13）。

---

## 8. 与后续批次关系

```text
PERF-0（本批·方案）──审阅──► PERF-1 实际压测（另授）──► 报告签收
                                      │
                                      ▼
                            3-B.0-IMPL 前置之一（+ ADR 签收）
```

C1～C3 在 IMPL 与后续 PERF 回归中作为硬验收。

---

## 9. 声明与 STOP

| 项 | 结果 |
| --- | --- |
| 新增 | `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_PERF_PLAN.md` |
| 修改代码/测试/Schema/DB/配置/ADR 正文 | **否** |
| 实际加压 | **否** |
| 容量冻结 | **否** |
| PV | **全部保持开放** |

### 核查证据摘要

- Limits：SAMPLE=3072/CORE=768/KEEP=256/STAGING=4096（参考，非目标定容）。  
- Runtime tick=50ms；Writer 单线程。  
- 测试侧已有 ALWAYS 策略替身与编排测。  
- 无 jmeter/k6 工程；Ledger/Full Trace Buffer 未接生产。  

### 未解决问题

见 §6；最大阻塞：隔离环境与负载驱动尚未存在、L2 仅能模拟。

### 是否具备执行条件

- **PERF-0（方案）：完成。**  
- **PERF-1（加压）：条件未齐**；须评审本方案 + 另授 + 隔离环境。**禁止**对生产执行。

---

**PHASE_3B0_PERF_0_PLAN_READY — AWAITING_REVIEW**

**STOP。** 等待人工评审；不得自行进入 PERF-1。
