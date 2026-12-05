# Healix AI Full Trace — Phase 3-B.0-PERF-1-PREFLIGHT

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-PREFLIGHT** |
| 状态 | **PHASE_3B0_PERF1_PREFLIGHT_READY — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | 核实 PERF-1 **实际压测**所需条件是否齐备；**只核查，不施压** |
| 基线 | `HEALIX_AI_FULL_TRACE_PHASE3B0_PERF_PLAN.md`（PERF-0）；ADR v0.1 D1～D11；3-B.0-ADR D12～D16 **DRAFT**；C1～C3 |
| 禁止 | 实际加压；改生产/测试代码、Schema、DB、配置；开启成功明细采集；冻结容量；关闭 PV；将 B 轨描述为真实 L2 |

**本批完成 ≠ 授权 PERF-1 加压 ≠ 授权 3-B.0-IMPL。**  
**结论先行：当前不具备 PERF-1 实际执行条件。**

---

## 1. 环境隔离证据

### 1.1 本机核查快照（2026-12-04，开发机）

| 项 | 实测 / 证据 | 说明 |
| --- | --- | --- |
| OS | macOS 26.3.1 (Build 25D771280a) | `sw_vers` |
| CPU | Apple M4，10 核（4P+6E） | `system_profiler SPHardwareDataType` |
| 内存 | 16 GB | 同上 |
| JDK | Java 21.0.5 LTS（HotSpot） | `java -version` |
| Docker | Client 29.1.3 已安装；**当时无运行中容器** | `docker` / `docker ps` |
| 本地 MySQL 客户端 | **未安装**（`mysql` command not found） | — |
| TCP 3306 | **无监听** | `lsof -iTCP:3306` 空 |
| TCP 8080 | 有本地 `java` 进程监听（http-alt） | **未验证**是否为 Healix 生产后端；PERF-1 **禁止**对其加压 |
| `deploy/docker/data` | **不存在** | 本机无 compose 持久化数据卷副本 |
| `deploy/docker/.env` | **不存在** | compose 凭据未落本仓 |

### 1.2 仓库内「部署拓扑」与生产边界

| 资产 | 事实 | 隔离判定 |
| --- | --- | --- |
| `deploy/docker/docker-compose.yml` | 标注「腾讯云轻量 2C4G」；MySQL+Redis+backend（`SPRING_PROFILES_ACTIVE=prod`）；CORS 含 `115.159.102.24` / `*.healixapp.com` | **类生产 / 生产部署编排**，**不是** PERF 专用隔离栈 |
| `application.yml` `healix.obs` | 默认 `HEALIX_OBS_ENABLED=false`；观测 JDBC 默认同业务 `spring.datasource`（localhost:3306/healix） | 若误开并指向共享库，**可污染**业务/观测表 |
| `ObsCoreTxnWriterMysqlIT` | 硬编码 `jdbc:mysql://127.0.0.1:3306/healix`，用户/密码 `healix`；读写 `obs_*` 后删除测试行 | **依赖本地是否恰有同名库**；**未证明**该库与云上生产隔离。PERF-1 **不得**默认复用此连接串对「未知归属」库加压 |
| 消息中间件 | 观测路径无 Kafka/MQ；仓库未为 PERF 引入 WAL/Spool | 无「生产消息资源」可误连于观测旁路；**仍须**禁止误连生产 MySQL |

### 1.3 隔离边界结论（事实 vs 缺口）

| 检查项 | 状态 | 证据性质 |
| --- | --- | --- |
| 已存在**已命名、已签核**的 PERF 专用环境（独立 DB/JVM） | **否** | 仓库与本机均未发现 `perf`/`load-test` 专用栈 |
| 可证明「不连接生产 DB / 生产消息」的运行配置 | **未齐备** | 仅有「禁止生产」的方案约束；无已部署隔离实例与连接串白名单 |
| 纯内存 A 轨路径（无外部 DB） | **技术上可用** | `ObservationDetailOrchestrationTest` / Sidecar harness 使用 `InMemoryObs*Store` |
| 对真实 MySQL 的 Writer 压测路径 | **环境未就绪** | 本机 3306 无监听；compose 属类生产，不可直接当 PERF 靶标 |

**推断（非已验证）：** 若评审批准「仅内存 A 轨 + 进程内 B 轨」作为 PERF-1 第一刀，则可不依赖独立 MySQL；但 **DB 不可用（S5）与真实 JDBC 批写路径仍未覆盖**，须在报告中显式降级声明。该路径仍须**另授驱动实现**后才能执行。

### 1.4 资源限制（开发机参考，不定容）

| 资源 | 观察值 | PERF 含义 |
| --- | --- | --- |
| 物理内存 | 16 GB | 驱动 + 被测 JVM 须自设堆上限，避免拖垮本机；**不**据此冻结 Queue Limits |
| CPU | 10 核 | 可支撑中等并发合成负载；峰值模型仍待标定 |
| `ulimit -n` | 1048575 | 文件描述符充裕（本机） |
| compose 参考后端堆 | `-Xms512m -Xmx1g` | **仅**生产编排参考，**非** PERF 目标 |
| 观测池 | `maximum-pool-size: 2`；`statement-timeout-ms: 1000` | 生产/默认配置事实；PERF-1 **不得**为加压改生产配置 |

**容量数字：本批不冻结。** `ObservationLimits`（SAMPLE=3072 / CORE=768 / KEEP=256 / STAGING=4096）仅作现网参考基线。

---

## 2. 压测驱动能力核查

### 2.1 现有 ALWAYS / 编排 harness（事实）

| 资产 | 已具备能力 | **不具备**的能力 |
| --- | --- | --- |
| `ObservationDetailOrchestrationTest` | 进程内 `ObservationPipeline`；`ALWAYS` / `NEVER` / ~10% 策略替身；队满、shutdown 丢缓冲、写序、明细故障注入（`InMemoryObsDetailStore.FailMode`）；可控时钟 `SettableObservationClock` | **无**并发线程池负载发生器；**无**持续时间墙钟模型；**无**突发波形；**无**可重复压力参数化；**无**结果 CSV/时序落盘 |
| `ObservationSidecarHarnessTest` | Sidecar+Pipeline；默认 NeverSample；`setUpWithSampleStrategy(traceId -> true)` 验证成功明细可写；单次人工 `tick`/`flush` 写线程 | 同上；非压测驱动 |
| health-agent `ObservationQueueTest` / `AdmissionScenarioTest` / `ObservationStagingTest` | Kernel 深度与丢弃语义 | 无 Writer/DB；无负载模型 |
| `CompletenessLedgerTest` / `CompletenessIntegrationTest` | Ledger Expect/Evidence / L0≠COMPLETE 语义 | **未**接生产旁路；**无**负载发生器；可作为 **B 轨**内核替身，**不是**真实 L2 |
| 仓库 jmeter / k6 / gatling / 专用 perf 工程 | **未发现** | — |

### 2.2 可复用性判断

| 问题 | 结论 |
| --- | --- |
| 能否直接把现有 JUnit 当 PERF-1 驱动？ | **不能**（功能/编排验收 ≠ 负载发生器） |
| 是否必须引入新外部压测框架？ | **不必优先**；最小路径是**另授**隔离 JVM 内驱动（复用 Pipeline + InMemory 或隔离 JDBC），扩展现有 ALWAYS 替身与 counters 探针 |
| 生产 Runtime 能否切 Always？ | **否**。`ObservationRuntime` 硬编码 `NeverSampleSuccessDetails.INSTANCE`；成功明细开关**尚未实施**；本批**禁止**开启/改造生产开关 |

### 2.3 场景控制与停止（计划能力 vs 现有缺口）

| 能力 | PERF-0 要求 | 现有状态 |
| --- | --- | --- |
| 恒定速率 \(R\) | S1/S2 | **无**驱动级速率控制器 |
| 突发（短窗放大） | S3 | **无** |
| 队满诱导 | S4 | 单测可填满队列；**无**持续对抗 Writer 的并发生产者 |
| DB 不可用 | S5 | 内存 store 可注入失败；真实 JDBC 靶标**未就绪** |
| Writer 积压与恢复 | S6 | 无深度时序采样驱动 |
| Shutdown 未刷尽 | S7 | 单测有 `pipeline.shutdown()` + `detailShutdownDiscarded`；**无**加压下的停机脚本 |
| 停止 / 超时保护 | 安全门禁 | **无**统一 stop latch / 墙钟 deadline / 堆阈值熔断实现 |

**每种负载如何控制与停止（设计要求，驱动未实现）：**

1. **启动**：显式 `--scenario=Sx` + 时长/并发参数；连接串白名单校验（禁止生产主机）。  
2. **运行**：生产者线程按模型 offer；写线程 `tick` 或真实 `healix-obs-writer` 等价调度（仅隔离 JVM）。  
3. **停止**：墙钟到期 / 错误率熔断 / 手动 SIGINT → `pipeline.shutdown()` → 落盘指标 → 清理。  
4. **禁止**：对生产 `ObservationRuntime` 或生产 JDBC 发压。

---

## 3. 指标采集映射

### 3.1 硬语义（再次确认）

- **ACCEPTED ≠ WRITTEN**  
- **L0 COMPLETE ≠ L2 COMPLETE**  
- **A 轨与 B 轨分列，不得混算**  
- B 轨结果**不得**描述为生产真实 L2  

### 3.2 A 轨（真实观测管道组件 · 隔离进程）

| 指标 | 采集方式（可基于现有 API） | 缺口 / 注意 |
| --- | --- | --- |
| 成功明细**入队**成功率 | 驱动侧对 `pipeline.offerSuccessDetail(...)` 的 `QueueOfferResult` 计数（ACCEPTED / FULL / NOT_SAMPLED / SHUTDOWN） | Sidecar `safeOffer` **丢弃**返回值 → PERF-1 **应直调 Pipeline** 或仅在隔离桩保留结果；**不得**用生产 Sidecar 路径冒充入队统计 |
| 明细**持久化**成功率 | `InMemoryObsDetailStore.writeLog()` / `writeCalls()` 与 detailId 对账；或隔离 MySQL 行数 | `BatchingDetailSink.flushDue/flushNow` **忽略** `writer.writeAll` 返回值 → 须以 store/DB 对账，**不得**假定 flush 调用 = WRITTEN |
| 分类型丢弃率 | `ObservationCounters`（queueDropped* / stagingOverflow / shutdown / …）+ `ObsWriteCounters`（writeFail / detailShutdownDiscarded） | D16 分类到 Evidence/Orphan 的完整映射依赖后续 IMPL；PERF-1 先按 counters 分列 |
| 业务线程额外耗时 | 驱动在 offer /（可选）`onEvent` 外包 `System.nanoTime()` | 记录测点线程名（关联 PV-R2）；Observer 同步 |
| Queue / Staging 深度峰值 | `kernel.coreQueueDepth()` / `sampleQueueDepth()` / `keepQueueDepth()` / `stagingCount()` / `stateCount()` 周期采样 | 需驱动采样循环 |
| Registry 峰值 | `ObsDetailRegistry.size()` | Registry **无界** ConcurrentMap（事实）；峰值可观测，容量**不冻结** |
| Writer 吞吐 / 积压 / 恢复 | writeCalls 差分；队列深度回落墙钟 | 需时序落盘；恢复阈值由评审填目标带（未填） |

### 3.3 B 轨（L2 / Ledger **模拟** · 不得称真实 L2）

| 指标 | 采集方式 | 明确限制 |
| --- | --- | --- |
| Trace L2 完整率（模拟） | 进程内 `CompletenessLedger` + 驱动定义的模拟 Gate（仅 harness） | Ledger **未接**生产旁路；Full Trace TraceBuffer **仅设计**；**禁止**写成生产 L2 完整率 |
| Ledger 满 → Orphan（C3） | 模拟账本容量耗尽路径（若驱动实现） | 生产路径**不可测**直至 Bridge 接线 |
| Bridge TraceBuffer 峰值 | **不可测于生产**；仅当驱动内假 Buffer 存在时可报「模拟峰值」 | 与 Sidecar 身份/token TraceBuffer **不是**同一对象 |

### 3.4 混算禁令检查表

| 错误做法 | 本 preflight 要求 |
| --- | --- |
| 用入队 ACCEPTED 填「持久化成功率」 | **禁止** |
| 用 header COMMITTED / L0 填「L2 完整率」 | **禁止** |
| 把 B 轨模拟 COMPLETE 计入 A 轨管道成功 | **禁止** |
| 在 NeverSample 生产路径上宣称成功明细管道已压测 | **禁止** |

---

## 4. 测试安全与恢复方案

### 4.1 数据清理（按靶标类型）

| 靶标 | 清理方式 | 现状 |
| --- | --- | --- |
| 纯内存 store | JVM 退出即消失；用例 `@BeforeEach` 重建 | harness **已具备** |
| 隔离 MySQL（若未来提供） | 仅删除压测 `traceId` 前缀行；禁止 DROP 库/DDL；结束后撤权 | **环境未提供**；清理 runbook **未签字** |
| 类生产 / 生产库 | **禁止作为靶标** | 硬门禁 |
| Registry / Kernel | `shutdown` + 新 Pipeline 实例 | 单测模式可用 |

### 4.2 停止条件、超时与异常恢复（要求）

1. **硬停止**：墙钟超时；驱动进程收到中断；错误率或堆使用超过评审阈值（阈值**未填**，不得本批编造）。  
2. **有序停止**：停生产者 → 可选 drain 窗口 → `pipeline.shutdown()` → 记录 `detailShutdownDiscarded` 与队列残留 → 落盘。  
3. **异常恢复**：隔离 JVM 崩溃则只影响测试进程；**不得**留下改过的生产配置（本批也不允许改）。  
4. **生产保护**：连接串/主机白名单；默认假设 `HEALIX_OBS_ENABLED=false` 且 D13 成功明细 **OFF**；禁止对监听中的未知 8080 服务发观测压测流量。

### 4.3 不影响生产的证据边界

| 措施 | 状态 |
| --- | --- |
| 本批未改代码/配置/DB | **是**（仅新增本文档） |
| 本批未施加压力 | **是** |
| 已部署且签核的隔离环境 | **否** → 仍为阻塞 |
| 生产成功明细采集保持未开启 | **事实**：Runtime 仍 NeverSample；开关未实施 |

---

## 5. 门禁核对（相对 PERF-0 §7）

| # | 前置条件 | 状态 |
| --- | --- | --- |
| 1 | PERF-0 方案评审通过 | **未关闭**（文档仍为 AWAITING_REVIEW） |
| 2 | 3-B.0-ADR D12～D16 至少可引用 | **DRAFT / AWAITING_REVIEW**（未 SIGNED） |
| 3 | **书面授权 PERF-1** | **无** |
| 4 | 隔离环境就绪 | **未就绪** |
| 5 | 负载驱动就绪 | **未就绪**（仅有功能 harness） |
| 6 | 指标采集与原始数据落盘方案 | **映射已设计**；**采集器/落盘未实现** |
| 7 | 清理/销毁清单签字 | **无** |
| 8 | 不改生产配置、不开生产成功明细 | **约束明确**；执行侧待授权遵守 |
| 9 | 通过/失败目标带数值 | **未填**（PERF-0 明确不编造） |
| 10 | PV 保持开放；容量不冻结；D13 默认 OFF | **本批遵守** |

---

## 6. 未满足条件及阻塞项

### 6.1 阻塞项（任一未解除则不得加压）

1. **无书面 PERF-1 执行授权**  
2. **无已签核隔离环境**（独立 DB/JVM 或书面批准的「仅内存降级范围」）  
3. **无负载驱动实现**（并发 / 时长 / 突发 / 停止 / 统计落盘）  
4. **PERF-0 与 ADR D12～D16 仍待评审闭环**（至少明确「允许压测引用」）  
5. **目标带未填** → 无法判定场景通过/失败数值  
6. **清理责任人与销毁清单未签字**（若涉及任何持久化靶标）

### 6.2 非阻塞但必须降级声明的限制

| 项 | 说明 |
| --- | --- |
| 真实 L2 / Bridge TraceBuffer | 生产未接线 → 仅 B 轨模拟 |
| Sidecar 丢弃 QueueOfferResult | A 轨入队率须绕开生产 Sidecar 统计方式 |
| Sink 忽略 writeAll 结果 | 持久化率以 store/DB 为准 |
| 本机 8080 未知 Java 服务 | 禁止对其施压直至身份与隔离确认 |
| MysqlIT 默认库名 | 不得当作已隔离 PERF DB |

### 6.3 未决 PV（全部保持开放，不关闭）

沿用 PERF-0：PV-R2-1～3、PV-1～4、PV-流量等。本批**不**关闭、**不**改写其结论。

---

## 7. 是否具备 PERF-1 实际执行条件

| 问题 | 判定 |
| --- | --- |
| 是否具备对**生产**执行 PERF-1？ | **否**（硬禁止且环境未隔离） |
| 是否具备在**已就绪隔离环境**立即加压？ | **否**（环境、驱动、授权、目标带均未齐） |
| 是否具备「仅方案/核查层面」继续评审？ | **是**（本文档 + PERF-0） |
| 最小未来路径（须另授，本批不实施） | ① 评审通过 PERF-0/本 preflight → ② 书面授权 → ③ 交付隔离驱动（优先复用 ALWAYS+Pipeline+InMemory）→ ④ 可选隔离 MySQL → ⑤ 填目标带 → ⑥ 再执行 PERF-1 |

**总结：PERF-1 实际执行条件 = 未具备。**

---

## 8. 声明与 STOP

| 项 | 结果 |
| --- | --- |
| 新增 | `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_PREFLIGHT.md` |
| 修改生产/测试代码、Schema、DB、配置、已签收 ADR | **否** |
| 实际加压 | **否** |
| 开启成功明细采集 | **否** |
| 容量冻结 | **否** |
| 关闭 PV | **否** |
| 将 B 轨称为真实 L2 | **否** |

### 核查证据摘要

- 开发机：M4 / 16GB / JDK 21.0.5；Docker 可用但无容器；3306 无监听。  
- compose = 类生产编排；obs 默认关闭；Runtime = NeverSample。  
- ALWAYS 仅存在于测试替身；无 jmeter/k6；无并发压测驱动。  
- 深度/计数/Registry.size/内存 store 可支撑 A 轨指标探针设计；L2 仅能 B 轨模拟。  

### 未解决问题

见 §6 阻塞项；最大三项：**隔离环境、负载驱动、书面授权**。

---

**PHASE_3B0_PERF1_PREFLIGHT_READY — AWAITING_REVIEW**

**STOP。** 等待人工评审；**不得**自行执行 PERF-1 实际压测。
