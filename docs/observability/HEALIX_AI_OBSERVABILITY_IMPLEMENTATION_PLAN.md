# Healix AI 链路观测平台 — 实施计划

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AI_OBSERVABILITY_IMPLEMENTATION_PLAN` |
| 状态 | **IMPLEMENTATION_PLAN_DRAFT** |
| 日期 | 2026-12-04 |
| 设计基线 | `HEALIX_AI_OBSERVABILITY_PLATFORM_DESIGN_V0.2.2.md`、`HEALIX_AI_OBSERVABILITY_REVIEW_CHECKLIST_V0.2.2.md`，以及 v0.2.1 中未被 v0.2.2 点名替换的决定；v0.2.1 未替换的部分继续按 v0.2，v0.2 未替换的产品与页面继续按 v0.1 |
| 本文件性质 | 实施前盘点与分批计划。不修改 Java、Vue、SQL、数据库或配置，不执行 SQL，不新增 API |
| 编码 | 用户已授权按本计划分批实施。每一批开工前仍须单独确认。本文件不把设计稿签收栏改为已签，也不把状态写成 SIGNED |

设计稿文件头仍写着 DESIGN_DRAFT，评审清单签收栏仍为空。那些句子没有在本轮被改写。后续编码以用户对本计划各批次的确认为准。

---

## 1. 设计基线怎么叠

阅读范围：v0.2.2 设计稿与评审清单全文，v0.2.1 设计稿与评审清单全文，以及二者点名「继续有效」的 v0.2、v0.1 章节（产品、菜单、页面、逻辑模型、终态、采样、权限、脱敏、Harness 接触点）。

### 1.1 v0.2.2 替换掉的内容

只替换下面两类。其余 v0.2.1 决定继续有效。

| v0.2.2 章节 | 作废的旧句子 | 现在以什么为准 |
| --- | --- | --- |
| §1 保留期 | v0.2.1 §4 的「最后一天 + 30 天」、1 月 30 日、约 60 天、30+(天数−1)、最长约 62 天；小时汇总用「之后」表示的大于。评审清单 Q4「最长约 62 天」作废 | 经过的 24 小时，比较符 `>=`。`now >= 下月 1 日 00:00 + N×24h`。原始 N=30，小时 N=180。31 天月份最长 61 与 211 个 24 小时。方案 A，整月 `DROP PARTITION`，不在分区内逐行删。`obs_trace_lookup` 与原始分区同一次任务、同一阈值删除 |
| §2 孤儿明细与 §2.4 暂存 | v0.2.1 §6「先排空核心队列再写两个明细队列」里隐含的「明细可以先落库」。v0.2 §8.5 的单队列 4096、挤掉成功明细、写失败把 CORE 条数再记入 `dropped_core` | 三个队列容量不变：成功明细 3072、核心头 768、非成功明细 256。只有核心事务提交之后才插入 Span / Tool / Model / Event / Error。头丢弃或事务最终失败时不补写头。暂存最多 4096。状态表、拒绝集合、过期标记各 16384，待拒绝列表 4096，生命周期 300 秒。双闸门与两条 300 秒观察期见 §2.4 |

v0.2.2 明确不改：产品定位、菜单、角色、观测范围、终态规则、核心事务语义、三个队列的容量。

### 1.2 v0.2.1 仍然有效、且 v0.2.2 没有替换的决定

| 编号 | 决定 | 位置 |
| --- | --- | --- |
| R1 | 一条 Trace 一次核心事务：确认 `obs_trace_lookup`、普通 `INSERT` 头、仅新行才增加 `obs_trace_hourly`。失败整笔回滚。重试重跑整笔。不把多条 Trace 包进同一个事务。1062 不加小时计数。不设「有头无汇总」补偿任务 | v0.2.1 §2 |
| R2 | Care Copilot 用会话上的 `tenantId`，空则 `TENANT_UNAFFILIATED`。Patient 只在全部有效 `PatientOrgMembership.tenantId` 非空且彼此相同时写入该租户，否则 `TENANT_UNAFFILIATED`。不读命令、上下文、JWT、`people.tenant_id`、`resolveHomeTenantId`。不改 `AgentExecutionContext` 字段，不改 `open()` | v0.2.1 §3 |
| R4 | `dropped_core` 不进小时表。总览不把 Prometheus 计数写成全平台小时账 | v0.2.1 §5 |
| R5 | 三个 `offer` 超时为 0 的队列。核心满只记 `dropped_core` 并返回。非成功明细不占用核心队列 | v0.2.1 §6；写入顺序的「先核心、后明细」仍在，但明细落库被 v0.2.2 §2 收紧 |
| N1 | 观测插入不用 `INSERT IGNORE`。1062 是幂等。1406 / 1366 等数据错误记 `write_fail` 并回滚核心事务。明细批失败改逐行，把 1062 与数据错误分开 | v0.2.1 §7.1 |
| N2 | prompt、completion、total 各自相加，缺的一侧保持 null，不互相填 0。`tokenComplete` 仅当没有模型调用，或每一次调用三个字段都非 null | v0.2.1 §7.2 |
| N3 | 不依赖入队顺序。`model_call_id` 在载荷里。后到的非 null 覆盖，null 不擦除。收尾快照之后的 usage 只补明细，不改已提交的头和小时 Token | v0.2.1 §7.3；补明细的时间被 v0.2.2 限制在该 Trace `COMMITTED` 后的 300 秒内 |

v0.2.1 §1 列出的 16 条继续有效：映射表不分区且主键 `trace_id`；分区表主键含时间列；先查映射再按 `start_time` 裁剪分区；成功明细 10%、非成功明细 100%；指标只来自全量头和小时汇总；终态优先级；Token 缺失不改终态；本期只有 `SUPER_ADMIN` 有完整观测；租户管理员只看本租户小时汇总；不恢复 P13 / `GROUNDING_FALLBACK`；不改已签收的 Phase 1 Runtime 与 Phase 2-B/2-C/2-D/2-E；不用 MQ、Kafka、Elasticsearch、Loki、OpenTelemetry Collector；观测用独立连接池，请求线程不取连接。

v0.2.1 §8 未决项继续有效，本盘点没有关闭它们：`open()` 之前的拒绝默认不进 Trace；流式回调是否同线程仍须核对；方案生成、OCR、旧 `HealthAgentService` 不纳入；直方图桶用 v0.2 §7.3 的默认值；合规删除的第二人审批仍未规定；多个有效入组租户不同则 `TENANT_UNAFFILIATED`，不取第一行。

### 1.3 从 v0.2 / v0.1 继续沿用的实施要求

这些没有被 v0.2.1 或 v0.2.2 点名作废：

- 产品与菜单：Ops「AI 链路观测」七个页面加链路详情；租户「AI 服务 → AI 使用分析」只读 `obs_trace_hourly`。页面结构见 v0.1 §2、§4、§6。统计口径见 v0.2 §4，并按 v0.2.1 §7.2 把 Token 分成「已知合计」和「完整合计」。
- 表：`obs_trace_lookup`、`obs_agent_trace`、`obs_agent_span`、`obs_model_call`、`obs_tool_call`、`obs_agent_event`、`obs_agent_error`、`obs_trace_hourly`、`obs_setting`。主键与分区见 v0.2 §8.2。小时表没有 `dropped_core` 列。
- 终态五个：`SUCCESS`、`BLOCKED`、`DEGRADED`、`FAILED`、`ABORTED`。只在收尾按 v0.2 §9.3 算一次。中间 Tool / 模型失败不单独决定终态。
- 采样：入队前用 traceId 做稳定抽样，成功 10%，同一 traceId 永远同一结果。未抽中仍写头。
- 连接池：最大 2，取连接等待 200ms，语句超时 1000ms。批量 200 或 200ms。单批重试最多 3 次、总等待不超过 1000ms。
- 采集默认关闭。关闭时不建队列、不取观测连接。
- 入队前完成白名单和脱敏。不存 Prompt、思维链、健康数值、密钥。查询不 join `c_ai_turn_audit`、`agent_interaction_log`。
- Harness 旁路若接线，只能非阻塞 `offer`。观测 Span 栈用独立 ThreadLocal，不放进 `AgentExecutionContext`，不用 `InheritableThreadLocal`。不改 `close` 的 COMPLETED / FAILED 语义，不回写 `AgentAbortReason`。
- v0.1 §10.6 把 `AgentExecutionLog` 回调列为对已签收 A1 的接触。本计划不把「可以开始分批编码」解释成已经允许修改该类、`close`、`ToolCallSpan`、Guard 或 Tool。接线单独成批，开工前再确认一次。

### 1.4 一条明细只记一个原因

实施时按这个顺序选定唯一原因，命中即停止：

1. 头已经是 `DROPPED`：`healix.obs.detail.discarded.without_committed_header{reason=core_dropped}`。不再记 `staging_overflow`、`header_wait_timeout`、`state_map_full`。
2. 头已经是最终 `FAILED`：同一指标 `{reason=core_txn_failed}`。同样不再记内存类原因。
3. 事件根本没有入队：成功明细记 `healix.obs.queue.dropped.sample`，非成功明细记 `healix.obs.queue.dropped.keep`，头记 `healix.obs.queue.dropped.core`。这三个计数的是没入队的事件，不是明细条数混用。
4. `traceId` 在过期标记里：`healix.obs.detail.discarded.memory{reason=late_after_window}`。有标记时不记 `state_map_full`。
5. 拒绝集合或待拒绝列表命中、状态表已满、任一闸门为 true、或过期标记已满因而不能新建状态：`state_map_full`，每条明细一次。状态表满导致整条 Trace 的已暂存和后续明细都走这个原因时，不改记 `staging_overflow` 或 `core_dropped`。核心事务仍可提交。
6. 暂存已有 4096 条：`staging_overflow`。
7. 头超过 300 秒仍未出现：`header_wait_timeout`。不查 `obs_agent_trace`。
8. 进程退出丢掉的未写入暂存：`shutdown`。不补头。
9. 头已提交且在 300 秒窗口内：写入，不加丢弃计数。窗口外且过期标记写成功：走第 4 步。

`dropped_core` 只表示头没能入队。`healix.obs.write.fail` 表示 SQL 数据错误或重试耗尽，不把它再加进 `dropped_core`。小时表不保存这些计数。

---

## 2. 仓库现状

盘点日期 2026-12-04。当前分支 `20260830_feature_v0.01`。近期提交是助手、Harness 与 C 端体验，没有观测入库提交。仓库里不存在 `obs_*` 表、`ObservationSink`、`healix.obs.*` 指标或 `/ops/ai-obs`、`/tenant/ai-usage` 路由。`docs/observability/` 只有 v0.1 至 v0.2.2 的设计稿和评审清单，没有半成品实现分支。

### 2.1 Harness 与两条入口

| 事实 | 位置 | 对实施的约束 |
| --- | --- | --- |
| `open()` 生成无连字符 UUID 作为 `traceId`，写入 ThreadLocal 和 MDC（`traceId`、`executionId`、`agentType`）。`close` 恢复进入前的 MDC，且只生效一次 | `AgentExecutionContext` | 观测复用这个 `traceId`。不另发一套 ID，不改 `open()` / `close()` 的契约 |
| `AgentExecutionLog.base()` 只有 traceId、executionId、agentType、sessionId、ts。没有 tenantId | `AgentExecutionLog` | 租户在观测适配器里算，不靠给 `base()` 加字段来完成隔离。给日志补 tenantId 属于 v0.1 §10.6，本计划不放进第一批 |
| 日志是 SLF4J 文本，logger `com.healix.agent.harness`，堆栈只走 `com.healix.agent.harness.diag` | 同上 | 不解析日志文本当查询面 |
| `ToolCallSpan` 是 record：`toolCode`、`via`、`effect`、`round`、`startedAtMs`、`toolCallId`。没有 `spanId` / `parentSpanId` | `AgentExecutionContext` 内嵌 record | Span 主键由观测侧生成。不改这个 record |
| 模型事件在 `AgentModelTraceListener`。`onRequest` / `onResponse` 读 `AgentExecutionContext.current()`，为空就返回。Token 字段名是 `tokenIn` / `tokenOut`，没有 `model_call_id` | `AgentModelTraceListener`、`recordModelResponse` | `model_call_id` 在观测侧于请求事件分配。不改模型请求体，不改 Prompt |
| Patient：`open()` 在同意、会话、`prepareTurn` 之后。空消息、未同意、重放在 `open()` 之前返回 | `PatientAssistantFacade.send` | 这些请求默认没有 Trace，不改入口顺序 |
| Care Copilot：`open()` 在机构校验和 `aiUsageGuard.check` 之后，位于 `@Transactional` 方法内部 | `StaffAgentGateway` | 观测 `offer` 不得取业务连接，写入线程不得加入这个事务 |
| 上下文上的 Patient `tenantId` 来自 `AssistantSendCommand`，命令来自 JWT 的 `homeTenantId` 或 `tenantId` | Facade 与 `CAssistantController` | 观测归属不使用这个值 |
| `PeopleHomeContextService.resolveHomeTenantId` 先取有效入组的**第一行**，再回退 `people.tenant_id` | `PeopleHomeContextService` | 观测禁止调用它。归属只读 `listActiveByPeople`，全部租户一致才采用 |
| 预算：Patient deadline 120 秒，Care Copilot 100 秒。`harness.enforce` 默认 false。`log-payload` 默认 false | `application.yml`、`AgentExecutionBudget` | 300 秒状态窗口覆盖这两档预算，不把 300 秒写成新的 Harness deadline |
| 虚拟线程已开启：`spring.threads.virtual.enabled: true` | `application.yml` | ThreadLocal / MDC 不能当成跨回调载体。流式回调是否仍在请求线程，本盘点没有跑通生产调用，仍是 v0.2.1 §8 的未决核对 |

已有日志事件包括 `REQUEST_RECEIVED`、`EXECUTION_COMPLETED` / `EXECUTION_FAILED`、`MODEL_*`、`TOOL_CALL_*`、`BUDGET_*`、`HEALTH_UNDERSTANDING`、`PATIENT_PLANNER_FAILED`、`PATIENT_PREFETCH_TOOL_FAILED`、`EXECUTION_ABORTED`。Guard、规划、Contribution 没有对应的 Harness 事件。P13 与 `GROUNDING_FALLBACK` 没有生产发送点。

### 2.2 数据访问、指标、任务、后台

| 事实 | 含义 |
| --- | --- |
| 没有 Flyway / Liquibase。`spring.sql.init.mode=always`，启动执行 `schema.sql` 的 `CREATE TABLE IF NOT EXISTS` | 一旦把 `obs_*` 写进 `schema.sql`，下次启动就会在本机库建表。这是数据库变更，不能跟「只加一个不被调用的类」放在同一批 |
| `schema.sql` 开头约定全表使用 `pk_id`、业务 `id`、`is_deleted`、`gmt_*` | v0.2 §8.3 写明观测表不套这套，不做软删除。实施时观测表单独形态，不改这条对业务表的约定 |
| 数据源只有一份，未写 Hikari 最大连接。Spring Boot 默认池就是业务池 | 观测第二数据源、最大 2 连接、语句超时 1 秒都还不存在 |
| Actuator 已暴露 `health,info,metrics,prometheus`。Java 代码里没有 `MeterRegistry` 业务打点，也没有 `healix.obs` | 指标沿用这个端点。不新建监控系统 |
| Zipkin / Brave 采样概率 1.0，指向本机 9411。Influx 默认关闭，桶是 `vitals` | 两者都不是 Agent Trace 的查询面，不改 |
| 定时任务是 `healix.job.tick-ms` 驱动的 `JobSchedulerTick` | 保留删除若要挂定时任务，复用这个框架，不新引入调度中台。挂上之前先解决下面的分区缺口 |
| Ops 菜单只有租户管理、平台任务、用户检索。租户菜单是机构、账号、随访排期、档案合并 | 观测菜单尚未存在 |
| `/api/ops/v1/**` 只要求 `ROLE_OPS`。`OPERATOR` 与 `AUDITOR` 也有这个权限 | 观测 API 必须再校验 `roleCode = SUPER_ADMIN`。不能靠现有匹配器挡住另外两个角色 |
| 角色枚举已有 `SUPER_ADMIN`、`OPERATOR`、`AUDITOR`。没有平台研发角色 | 与设计一致。不新增角色 |

---

## 3. 设计条款与代码模块映射

| 设计条款 | 建议落点 | 现有代码能复用什么 |
| --- | --- | --- |
| 三个队列、暂存、状态表、拒绝集合、待拒绝列表、过期标记、双闸门、两条观察期、唯一丢弃原因 | 新包 `com.healix.agent.observation`（放在 `health-agent`，不放进 `harness`） | 无。纯新代码，默认没有任何生产类调用它 |
| 终态优先级、Token 三字段、稳定抽样、保留期阈值 | 同一新包里的纯函数 | 终态的输入来自现有收尾结果，函数本身不调用 Facade |
| 核心事务与明细 JDBC | `health-app` 中的观测写入器，自有 `DataSource`，不用业务 `SqlSession` | 无现成 `obs` Mapper |
| Patient / Care 归属 | 写入器之前的纯函数 + 只读 `PatientOrgMembershipMapper.listActiveByPeople` | 禁止复用 `resolveHomeTenantId` |
| 事件来源 | 门控批次里给 `AgentExecutionLog` 增加失败即忽略的可选回调 | 现有 `info/warn/error` 是唯一结构化出口。本计划默认批次不改这个类 |
| 白名单与脱敏 | 入队前，在观测包内 | 可调用已有 `AgentExecutionLog.redact`，不替换它 |
| Ops / 租户查询与页面 | `health-app` 只读 API；`frontend-admin` 的 `OpsLayout` / `TenantLayout` | `AdminShell`、Element Plus、ECharts。权限模式参考现有 Ops / B 端 JWT |
| 保留删除 | 独立任务，调用已算出的阈值 | 可挂到现有 job tick。分区滚动见第 5 节缺口，未确认前不挂删除 |

---

## 4. 分批顺序

依赖从左到右。没有箭头的批次不并行改同一批文件。

```text
批次 1 内存内核与纯函数
    ├─► 批次 2 表结构（另有分区缺口，见第 5 节）
    │       └─► 批次 3 核心事务写入
    │               ├─► 批次 4 明细、暂存、孤儿、A1–A11
    │               └─► 批次 5 归属适配（纯函数可在批次 1 测，读库放在本批）
    └─► 批次 6 Harness 旁路（单独确认后；依赖 1，运行时依赖 3+4+5）

批次 2 ─► 批次 7 保留删除（依赖第 5 节分区缺口的确认）
批次 3+4 ─► 批次 8 Ops 查询与页面 ─► 批次 9 租户使用分析
```

建议先确认并实施**批次 1**。它不改生产路径。批次 6 在用户再次确认可以接触 A1 日志类之前不开始。

下面每一批都保持：采集开关默认关闭；不改 Prompt、Guard、Tool 返回值、Phase 1 `close` 语义、Phase 2 已签收契约。

### 批次 1 — 内存内核与可单测规则

1. **目标。** 在没有任何生产调用的前提下，把队列、暂存、状态机、双闸门、终态、抽样和保留期阈值做成可单测的纯逻辑。
2. **模块。** 新建 `backend/health-agent/src/main/java/com/healix/agent/observation/` 与对应 `src/test`。不改 `harness`、Facade、Gateway、`schema.sql`、`application.yml`、Vue。
3. **依据。** v0.2.1 §6；v0.2.2 §1、§2.4；v0.2 §8.6、§9.3；v0.2.1 §7.2、§7.3 中不依赖数据库的部分。
4. **改动范围。** 仅新增类。三个 `ArrayBlockingQueue`：3072 / 768 / 256，`offer` 等待 0。暂存上限 4096。状态表、拒绝集合、过期标记各 16384，待拒绝列表 4096，时间窗口 300 秒。`REJECTION_ADMISSION_BLOCKED` 与 `EXPIRY_ADMISSION_BLOCKED` 两个布尔量，各自的 300 秒观察期按 v0.2.2 §2.4 实现，不另存无界 traceId 列表。终态函数只吃标志，不读库。抽样函数对同一 traceId 稳定，成功比例 10%。保留期函数实现 v0.2.2 §1 的公式。丢弃原因按本文件 §1.4。Micrometer 计数器先做成内存计数接口，本批不向 Actuator 注册，避免空转进程多出指标。
5. **数据库。** 无。
6. **测试。** 单元测试覆盖：三队列互不占用；请求线程在队满时立即返回；4096 暂存溢出；无状态四条规则的顺序；双闸门置位、观察期、解除条件；A5、A6、A8 的内存行为；A9、A10、A11 的登记与计数；B1–B4 的时间点；终态表里 v0.2 §9.3 的每一行；一条明细只有一个原因。A1–A4、A7 里「是否出现数据库行」放到批次 4，本批只用假写入器断言「未提交则不调用插入」。
7. **回归。** 现有 Harness 测试应保持原样。本批不跑业务回答。
8. **验收。** 测试通过。生产类中没有对 `com.healix.agent.observation` 的引用。采集相关配置键不出现。
9. **风险与回滚。** 风险是新类被提前注入 Spring。验收要求本批不做 `@Component`。回滚是删除新包。
10. **依赖。** 无。这是建议的第一批。

Token 合成见第 5 节冲突 2。批次 1 把 v0.2.1 §7.2 与 v0.2 §9.4 那一句做成两套待选测试夹具，不把其中一套编成唯一生产实现，直到用户确认冲突 2。

进程退出见冲突 1。批次 1 只实现 v0.2.2 已经写明的「未写入暂存在退出时按 `shutdown` 丢弃、不调用补头」。v0.2 §8.5 的 2000ms flush 与 `dropped_shutdown` 不在本批编码。

### 批次 2 — 观测表结构

1. **目标。** 按设计建出可分区的 `obs_*` 表，且不含 `dropped_core` 列，不含不含分区键的唯一索引。
2. **模块。** `backend/health-app/src/main/resources/schema.sql`。不改已有业务表。
3. **依据。** v0.2 §8.2、§8.3；v0.2.1 §5.1 删除小时表上的丢弃列；v0.2.2 §1 的分区边界。
4. **改动范围。** 只追加 `CREATE TABLE IF NOT EXISTS`。`obs_trace_lookup` 不分区，主键 `trace_id`。其余表 `RANGE COLUMNS` 按自然月，主键含时间列。不用 `INSERT IGNORE`。不使用 `pk_id` / `is_deleted`。
5. **数据库。** 有。因为 `spring.sql.init.mode=always`，应用下一次启动会在配置的库执行这段 DDL。本批确认前不写文件、不启动应用。
6. **测试。** 在测试库执行建表，断言主键列、分区键、小时表没有 `dropped_core`。不在开发库上手动试跑。
7. **回归。** 启动后业务表仍在，已有数据不变。`continue-on-error` 为 false，DDL 失败会让应用起不来，所以测试库先过。
8. **验收。** 测试库中九张表与设计索引一致。映射表可以拒绝第二个相同 `trace_id`。分区表上不存在不含分区键的唯一索引。
9. **风险与回滚。** 启动即建表。回滚是在确认这些表尚无业务数据后 `DROP TABLE` 九张 `obs_*`。不执行 `schema-reset.sql`。
10. **依赖。** 不依赖批次 1 的代码。依赖第 5 节缺口 1：初始分区覆盖哪几个月、下个月由谁 `ADD PARTITION`。这两句设计没写。本批在用户书面确认分区日历之前不开始。

### 批次 3 — 核心事务写入

1. **目标。** 单线程写入器把一条收尾事件做成一次事务：锁或插入映射、普通插入头、仅新行才累加小时桶。失败整笔回滚。
2. **模块。** `health-app` 内观测写入器与第二 `DataSource`。配置项本批可以新增，默认不创建池，直到采集开关在批次 6 打开。本批测试用测试库手动构造写入器。
3. **依据。** v0.2.1 §2、§7.1；v0.2 §8.5 的连接池与重试次数；v0.2 §7.3 直方图桶。
4. **改动范围。** 最大连接 2，取连接等待 200ms，语句超时 1000ms。重试整笔事务最多 3 次、总等待不超过 1000ms。1062 不加小时计数。其他 SQL 错误记 `write_fail`。归属冲突只记 `healix.obs.attribution.conflict`，沿用已存储的 `start_time` 与租户。小时累加用 `INSERT ... ON DUPLICATE KEY UPDATE`，且只在头确认为新行之后。不写五张明细表。
5. **数据库。** 使用批次 2 的表。测试中插入并回滚，不留下手工修数脚本。
6. **测试。** v0.2.1 §9：提交前失败则重放只计数一次；同一 `trace_id` 再投递小时请求量不变；超长字段使 `write_fail` 增加且小时请求量不变；死锁回滚后重跑整笔。多条 Trace 不放进同一个事务：一条坏数据不回滚另一条。
7. **回归。** 业务数据源的连接数与现有 Mapper 测试。写入器不从 `StaffAgentGateway` 的事务里取连接。
8. **验收。** 测试库中映射、头、小时行要么都在，要么都不在。重放不双计。小时行无丢弃列。
9. **风险与回滚。** 第二数据源配错会打到业务库。验收要求 URL 可以指向同一 MySQL 实例，但池对象与业务 `DataSource` 不是同一个 Bean。回滚是停用写入器 Bean；已写入的测试行随测试库清理。
10. **依赖。** 批次 2。批次 1 的队列可以后接，本批先接受直接提交的收尾事件以便单测事务。

### 批次 4 — 明细、暂存与孤儿

1. **目标。** 把批次 1 的状态机接到批次 3 的写入器上。头未提交时，明细不成为可查询行。
2. **模块。** 观测写入器扩展。仍不改 Harness。
3. **依据。** v0.2.2 §2 全文与 §3 的 A1–A11；v0.2.1 §7.1 的逐行分离 1062；v0.2.1 §7.3 在 300 秒 `COMMITTED` 窗口内的绝对值更新。
4. **改动范围。** 写入线程先完成当前核心队列里的单条事务，再把明细队列挪入最多 4096 的暂存。只有 `COMMITTED` 才插入明细。`DROPPED` / `FAILED` 丢弃暂存且不补头。模型行按 `model_call_id` 覆盖非 null，禁止 `token = token + ?`。迟到超过 300 秒不查头表。
5. **数据库。** 写入批次 2 的明细表。
6. **测试。** A1–A7、A9–A11。A8 只断言 v0.2.2 已写明的「未写入暂存不入库、不补头、`shutdown` +1」。A4 同时断言小时表没有这条丢弃数，且调用线程没有向观测池取连接。
7. **回归。** 批次 3 的幂等测试仍然通过。核心事务成功后的重放不加第二次小时计数。
8. **验收。** A1、A2 的 `traceId` 在五张明细表中都没有行。A3 可以按 traceId 经映射表查到明细。A9 小时计数增加而明细不在。A10、A11 不把 Trace 重新登记成未决状态。
9. **风险与回滚。** 明细若误用业务事务，观测故障会回滚会话。本批测试用独立池并断言请求线程取连接次数为 0。回滚是停用明细插入路径；已提交的头保留，不补删。
10. **依赖。** 批次 1 与批次 3。进程退出的 2000ms flush 仍挂在冲突 1，不在本批实现。

### 批次 5 — 租户归属

1. **目标。** 入队前算出写入小时表和映射表的 `tenant_id`。算错或读库失败时助手回复照常返回。
2. **模块。** 观测包中的纯函数；读库适配器调用 `PatientOrgMembershipMapper.listActiveByPeople`。不改 `PeopleHomeContextService`，不改 Facade / Gateway 的业务分支，不给 `AgentExecutionContext` 加字段。
3. **依据。** v0.2.1 §3。
4. **改动范围。** Care Copilot 使用调用方已经放进上下文的会话 `tenantId`，空白则 `TENANT_UNAFFILIATED`。Patient 要求全部有效入组的 `tenantId` 非空且相同。`orgId` 只放在 Care Copilot 的头上，不进小时主键。Patient 头上的 `orgId` 保持空。
5. **数据库。** 不改表。只读已有 `people_org_membership`。
6. **测试。** 无入组、入组租户为空、多个不同租户、读库抛错，结果都是 `TENANT_UNAFFILIATED`。档案上有 `people.tenant_id` 但不进入结果。全部入组一致时写入该租户。Care Copilot 会话租户原样写入。适配器不调用 `resolveHomeTenantId`。
7. **回归。** 登录与家庭租户解析的现有测试。本批不改那个服务。
8. **验收。** 小时行主键里的租户与上面规则一致。租户管理员查询条件等于 JWT 租户时不返回 `TENANT_UNAFFILIATED`。这条查询的接口在批次 9，本批用写入结果断言。
9. **风险与回滚。** 在请求线程读入组会增加一次查询。读失败必须吞掉并记未归属，不能变成 500。回滚是适配器固定返回 `TENANT_UNAFFILIATED` 并停止读库。
10. **依赖。** 纯函数无依赖。读库适配器依赖现有 Mapper，写入依赖批次 3 的列。它不依赖批次 6，测试可以直接喂收尾事件。

### 批次 6 — Harness 旁路接线

1. **目标。** 采集关闭时行为与今天一致。采集打开时，现有日志事件以白名单对象非阻塞入队。旁路异常不影响回答。
2. **模块。** `AgentExecutionLog` 的可选回调；Facade 与 Gateway 在 `open` 之后、`close` 之前创建观测范围。可能追加的业务事件（`INPUT_GUARD_DECIDED` 等）仍按 v0.1 §10.6，每类再确认，不打包进本批默认范围。
3. **依据。** v0.1 §10；v0.2 §10；v0.2.1 §3.1「不改 open 契约」。
4. **改动范围。** 仅当本批被单独确认。回调失败即忽略。不改事件名、不改 `close` 的 FAILED/COMPLETED、不改预算、去重、Guard 条件、Tool 返回值、`ToolCallSpan` 字段。观测 Span 栈独立 ThreadLocal。入队前脱敏。采集开关默认 false：false 时不建队列、不初始化观测池。
5. **数据库。** 无新表。打开开关后才会走到批次 3、4 的写入。
6. **测试。** 开关关闭时现有 Harness 测试不变，且观测池 Bean 不创建。开关打开时一次内存中的 Patient 路径和一次 Staff 路径能入队；回调抛错时原方法仍返回。断言队列对象里没有 Prompt 全文、密钥形状、健康数值。
7. **回归。** `health-agent` 现有 Harness、Patient、Staff 测试全量。助手回复文案与 Guard 结果对照现有断言。
8. **验收。** 关闭开关时日志格式与现在一致。打开开关时请求线程不等待数据库。`OPERATOR` 仍无查询权，查询在批次 8。
9. **风险与回滚。** 这是对已签收 A1 日志类的修改。回滚是去掉回调并保持开关默认关闭。若本批不被确认，观测平台没有事件来源，批次 1–5 仍然可以留在测试里，不自动改去解析日志文件。
10. **依赖。** 批次 1。要在真实请求里落库还依赖批次 3、4、5。流式回调线程核对（第 5 节缺口 2）未完成前，模型明细允许缺失，Token 以实际收到的 usage 为准，不把同线程写成前提。

### 批次 7 — 保留删除

1. **目标。** 到达 v0.2.2 阈值才删除整月分区，并在同一次任务删除映射表中 `start_time` 落在该月的行。
2. **模块。** 独立任务类。是否挂上 `JobSchedulerTick` 在本批确认时再定。
3. **依据。** v0.2.2 §1、B1–B4；v0.2 §8.3 的同任务删除映射。
4. **改动范围。** 只实现已经写明的 `DROP PARTITION` 条件。不在分区内逐行删。不提供租户管理员自助清空。
5. **数据库。** 会删除到期分区。测试只用构造的分区名和时钟，不在开发库执行 `DROP`。
6. **测试。** B1–B4。2027-01-30 对 2026-12 原始分区的判定为不允许删；2027-01-31 00:00 允许。小时分区 2027-06-30 00:00 允许。
7. **回归。** 业务表分区不存在，任务的表白名单只能是 `obs_*`。
8. **验收。** 阈值比较符是 `>=`。文案使用「至少 30×24 / 180×24 小时，31 天月份最长 61×24 / 211×24 小时」。
9. **风险与回滚。** 误删分区不可从应用内恢复。任务默认定时关闭，直到测试通过并且分区缺口已确认。回滚是停任务；已删分区不能靠回滚代码找回来。
10. **依赖。** 批次 2，以及第 5 节缺口 1。缺口未确认时，本批只保留批次 1 里的纯函数，不挂删除。

### 批次 8 — Ops 查询与页面

1. **目标。** `SUPER_ADMIN` 能看总览、链路列表、详情、Agent / Tool / Model / 安全页和观测配置的只读部分。空采集显示「待建设 / 观测采集尚未启用」，不显示 0 冒充没有请求。
2. **模块。** `health-app` 的 `/api/ops/v1` 新控制器；`frontend-admin` 的 `OpsLayout.vue` 与新页面。
3. **依据。** v0.1 §2、§4、§5、§11、§12；v0.2 §4、§5、§11；v0.2.1 §5.2、§7.2。
4. **改动范围。** 列表查询必须带时间范围。traceId 精确查先读映射表。详情仅在 `detail_sampled = 1` 时读明细，否则显示头和「详细链路未采样」。成功率、近似 P95、请求量、Token 只读小时汇总。P95 标题为「近似 P95」。`dropped_core` 只作为进程指标说明，不写成数据库小时账。接口在 `ROLE_OPS` 之上再要求 `SUPER_ADMIN`。查看 peopleId、accountId、堆栈摘要时写 `audit_log`，不把字段值再写一遍。不 join 审计原文表。
5. **数据库。** 无新表。可能在确认后补设计里已经列出的二级索引，不另造索引。
6. **测试。** `OPERATOR`、`AUDITOR` 访问返回拒绝。无时间范围的列表被拒绝。未采样成功 Trace 仍能按 traceId 打开头。窗口内核心丢弃计数大于 0 时文案为数字偏少，不按采样率放大。
7. **回归。** 现有 `/ops/tenants`、`/ops/jobs`、`/ops/patients`。租户管理员打不开这些新路由。
8. **验收。** 从失败数进入的列表来自全量头。Token 分「已知合计」和「完整合计」。配置页保留文案与批次 7 相同。
9. **风险与回滚。** 详情把 attributes JSON 原样返回会带出不该看的键。接口白名单列。回滚是去掉菜单与控制器映射。
10. **依赖。** 批次 2 的表可以先返回空。完整数字依赖批次 3、4 已有写入。配置的修改审计若要写 `obs_setting`，放在本批的后半，且只允许 `SUPER_ADMIN`。

### 批次 9 — 租户 AI 使用分析

1. **目标。** 租户管理员只读本租户小时汇总。
2. **模块。** `/api/b/v1` 新只读接口；`TenantLayout.vue` 增加「AI 服务 → AI 使用分析」。
3. **依据。** v0.1 §2.3、§14 Phase 4；v0.2 §4.2、§11；v0.2.1 §3.4。
4. **改动范围。** `tenant_id` 只取 JWT，忽略 query。条件缺失则拒绝，不返回空列表假装没有数据。响应无 Trace 树、无 Prompt、无 peopleId、无明细。不读配额表当请求量。
5. **数据库。** 无。
6. **测试。** 换一个租户的 token 看不到上一租户的桶。`TENANT_UNAFFILIATED` 不返回给租户管理员。
7. **回归。** 现有租户机构、账号、随访、档案合并页面。
8. **验收。** 六个计数、平均耗时、近似 P95、Token 与 Agent 分布都来自 `obs_trace_hourly`。
9. **风险与回滚。** 复用 Ops 控制器只靠前端藏按钮。B 端使用单独的查询方法。回滚是去掉菜单项与 B 端映射。
10. **依赖。** 批次 3 的小时行。页面可以在批次 8 的组件之后做，不依赖 Ops 页面本身。

不纳入本波、设计仍未决、因此不排期的项：合规删除的第二审批人；告警渠道与接收人；直方图桶用生产数据再调；`open()` 之前的拒绝改入 Trace；方案生成、OCR、旧 `HealthAgentService`。

---

## 5. 冲突与缺口（只记录，不改设计）

### 5.1 版本之间互相打架、实施时不能自行选边

| # | 冲突 | 处理 |
| --- | --- | --- |
| 1 | v0.2 §8.5：进程退出后最多再刷 2000ms，剩下的记 `dropped_shutdown`。v0.2.2 §2.2 / §2.4 / A8：未提交暂存退出时丢掉，不在 flush 里插明细，不补头，原因是 `memory{reason=shutdown}` | 两句都还在各自文件里，v0.2.2 没有点名作废 2000ms。批次 1 和批次 4 只编码 v0.2.2 写明的暂存丢弃。2000ms flush 与 `dropped_shutdown` 等用户指定以哪一句为准 |
| 2 | v0.2 §9.4：两侧 Token 都有而没有 total 时，`totalTokens = prompt + completion`。v0.2.1 §7.2：缺哪侧就哪侧为 null，不互相填 0；`tokenComplete` 要求三个字段都非 null | v0.2.1 没有把 §9.4 那一行列入替换表。批次 1 不选定生产实现。用户确认前，Token 纯函数保持两套测试夹具 |

下列旧句子已经被后续版本点名替换，实施时不再采用，也不算未决冲突：分开提交映射、头、小时；`INSERT IGNORE`；单队列 4096 与挤掉成功明细；写失败再把 CORE 条数计入 `dropped_core`；小时表上的 `dropped_core`；「最后一天 + 30 天」和最长约 62 天。

### 5.2 设计没有写死、不能在实施时补上的缺口

| # | 缺口 | 影响的批次 |
| --- | --- | --- |
| 1 | 月分区要求 `RANGE`，但没有写初始要建哪几个月，也没有写下个月由谁 `ADD PARTITION`。只写了到期 `DROP PARTITION` | 批次 2、批次 7 在确认前不开始 |
| 2 | 流式模型回调是否与请求线程相同，仍未核对。本次只看到 `AgentModelTraceListener` 在 `current()` 为空时直接返回，且 `spring.threads.virtual.enabled=true`。没有跑一条生产流式调用 | 批次 6 不假设同线程。模型明细可以缺失 |
| 3 | 稳定抽样只写「用 traceId，10%，同一 id 同一结果」，没有写哈希算法 | 批次 1 把算法留成测试可替换的函数，用户确认具体函数后再固定 |
| 4 | 合规删除是否第二人审批，v0.2 §16 仍未规定 | 不排期。没有工单接口 |
| 5 | v0.1 §10.6 的日志回调会改已签收的 A1 类。本轮实施授权同时要求不改变 Phase 1 Runtime | 批次 6 单独确认。未确认则不改 `AgentExecutionLog` |

### 5.3 代码现状和设计不一致、按设计做即可，不必改设计

| 现状 | 设计要求 |
| --- | --- |
| `schema.sql` 约定业务表都有 `pk_id` 与 `is_deleted` | 观测表不套这套，不做软删除 |
| `resolveHomeTenantId` 取第一条有效入组，再回退档案租户 | 观测不调用它；多个租户归入 `TENANT_UNAFFILIATED` |
| `/api/ops/v1/**` 只校验 `ROLE_OPS`，`OPERATOR` 与 `AUDITOR` 也能进 | 观测接口再校验 `SUPER_ADMIN` |
| `StaffAgentGateway` 的 `open()` 在 `@Transactional` 内 | 观测写入使用另一条连接，请求线程不取观测连接 |
| 只有一个业务数据源；Actuator 有 Prometheus，但没有 `healix.obs` 计数器 | 第二数据源与这些计数器都是新代码 |
| 管理端没有观测菜单 | 批次 8、9 新增，不改现有菜单的路径 |

---

## 6. 本轮没有做的事

没有修改 Java、Vue、SQL、数据库或配置，没有执行 SQL，没有新增 API，没有改 Prompt、Guard、Tool 和业务回答，没有改 Phase 1 Runtime 与 Phase 2 已签收契约，没有填写设计稿签收栏。

下一批编码等用户确认。建议从**批次 1**开始。
