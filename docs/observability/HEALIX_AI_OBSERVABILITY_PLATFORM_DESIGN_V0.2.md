# Healix AI 链路观测平台 — 产品与技术架构设计 v0.2

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AI_OBSERVABILITY_PLATFORM_DESIGN_V0.2` |
| 产品名称 | Healix AI 链路观测平台 |
| 英文名称 | Healix AI Observability Platform |
| 版本 | v0.2 |
| 日期 | 2026-12-04 |
| 状态 | **DESIGN_DRAFT** |
| 前版 | `docs/observability/HEALIX_AI_OBSERVABILITY_PLATFORM_DESIGN_V0.1.md`（保留，不覆盖、不删除） |
| 评审清单 | `docs/observability/HEALIX_AI_OBSERVABILITY_REVIEW_CHECKLIST_V0.2.md` |
| 性质 | 架构设计修订稿。未经正式评审签收，不得升级为 SIGNED，不得进入编码 |
| 明确不做 | 不修改 Java / Vue / Prompt / Guard / Tool；不改数据库；不执行 SQL；不新增 API；不改 Phase 1 Runtime 冻结契约；不改已签收的 Phase 2-B / 2-C / 2-D / 2-E 契约；不启动 Phase 1 采集实施 |

v0.1 的代码盘点、页面线框、Harness 旁路边界仍然有效。本版只改 v0.1 里无法落地或口径不完整的部分。盘点证据以 v0.1 §3 为准，本版不重开「类名即实现」的推断。

---

## 0. v0.1 → v0.2 修订记录

| 问题 | 修改章节 | 最终决策 |
| --- | --- | --- |
| MySQL 分区表唯一索引未包含分区键，`UNIQUE(trace_id)` 不能建 | §8.3、§8.4 | 分区明细表的主键都含分区时间列。`trace_id` 的全局唯一由**不分区**的 `obs_trace_lookup` 保证。精确查询先查映射表，再带 `start_time` 裁剪分区 |
| 异步采集只有一句「队列满丢成功样本」 | §8.5 | 补齐容量、保留名额、丢弃、批量写、失败重试上限、幂等、退出 flush、丢弃计数、独立连接池。观测故障不得影响助手响应。不引入 MQ / Kafka / ES / Loki |
| Trace 终态会被中间失败写死 | §9.3 | 只在收尾时归类。优先级：已提交的业务结果优先于断开；未提交时 ABORTED > FAILED > BLOCKED > DEGRADED > SUCCESS |
| Token 没有累计和缺 usage 的规则 | §7.4、§9.4 | 按 `model_call_id` 记绝对值；缺 usage 为 null；Trace 用内存里的去重汇总；缺失不改变终态；不为统计改 Prompt |
| 采样和全量指标可能混用 | §8.6、§4.1 | 核心计数 100% 写入 Trace 头与小时汇总。成功请求的 Span / Tool / Model 明细 10%。非成功明细 100%。成功率、请求量、P95、Token 只来自全量头，不来自明细样本 |
| 权限仍是待确认 | §11 | 本期只有 `SUPER_ADMIN` 有完整观测。`OPERATOR` 暂不开放。`AUDITOR` 本期不开放。租户只读小时汇总 |
| 保留期与停用删除 | §13 | 原始 30 天、小时汇总 180 天，暂定。租户停用后走合规删除工单，没有自助清空 |
| P13 / GROUNDING、冻结契约、旁路授权 | §9.2、§10.6、§16 | 维持 v0.1：不恢复已删除的降级路径；不改已签收契约；日志旁路仍须另行实施授权 |

未写入上表的 v0.1 结论（产品入口、两套意图分开记、不 join 审计原文表、默认采集关闭、不把 Zipkin / vitals Influx 当 Agent 存储）继续有效。

---

## 1. 产品定位

与 v0.1 §1 相同，补充三条口径：

- 平台回答「这次请求最终怎样」，依据收尾状态，不依据链路中途某一次 Tool 或模型错误。
- 总览数字是全量计数。打不开的成功请求明细，表示它没有被抽进详细链路，不表示这次请求没发生。
- 租户管理员只看小时汇总。完整 Trace 只给本期授权的 `SUPER_ADMIN`。

观测对象仍然是业务事件、工具调用、模型调用、结构化结果和系统决策。不保存、不展示模型隐藏思维链。

---

## 2. 菜单与功能架构

菜单结构与 v0.1 §2 相同。

Ops 一级菜单 **AI 链路观测**：运行总览、链路追踪、Agent 运行记录、Tool 调用分析、模型调用分析、安全与拦截记录、观测配置。链路详情从列表进入。

租户管理中心只预留 **AI 服务 → AI 使用分析**。数据只读 `obs_trace_hourly`。不读 Span，不读模型明细，不读 Trace 原文摘要。

```mermaid
flowchart TB
  subgraph hot [请求线程]
    AG[Patient / Care Copilot]
    SINK[ObservationSink 入队即返回]
  end
  subgraph mem [进程内]
    Q[有界队列]
    W[单线程批量写入]
  end
  subgraph db [同一 MySQL 独立连接池]
    MAP[obs_trace_lookup 不分区]
    HDR[obs_agent_trace 按月分区]
    DET[Span / Tool / Model / Event / Error 按月分区]
    H[obs_trace_hourly]
  end
  AG --> SINK
  SINK --> Q
  Q --> W
  W --> MAP
  W --> HDR
  W --> DET
  W --> H
```

采集默认关闭。关闭时不建队列、不取观测连接。

---

## 3. 现有代码盘点

结论不变，详见 v0.1 §3。本版设计依赖的事实：

| 事实 | 对 v0.2 的约束 |
| --- | --- |
| `traceId` 只在日志和 `AgentExecutionContext` 内存里 | 全局唯一必须由新的映射表承担，不能假设日志系统会去重 |
| Tool / Model 事件已有字段，没有 `spanId` | Span 主键由观测侧生成，不改 `ToolCallSpan` |
| Patient 审计的 token 列目前恒为 null | Token 以模型响应里的 usage 为准，缺了就是 null |
| Guard、规划、Contribution 没有 Harness 事件 | 终态规则使用「若将来记到这些事件」；没记到时不得臆造成 BLOCKED 或 DEGRADED |
| P13 与 `GROUNDING_FALLBACK` 生产路径已删除 | 不恢复，不计入降级 |
| `AgentExecutionLog` 是唯一结构化出口 | 旁路仍是建议，需另行授权后才能编码 |

---

## 4. 页面信息架构

页面清单与 v0.1 §4、§6 线框相同。下面只改统计口径。原型里的 Mock 仍然只说明列结构，不填假的生产数字。

### 4.1 五个状态与六个全量计数

| 计数 | 状态 | 是否进入成功率分子 |
| --- | --- | --- |
| 请求总量 | 全部已收尾的 Trace 头 | 分母 |
| 成功数量 | `SUCCESS` | 是 |
| 失败数量 | `FAILED` | 否 |
| 拦截数量 | `BLOCKED` | 否 |
| 降级数量 | `DEGRADED` | 否 |
| 中断数量 | `ABORTED` | 否 |

成功率 = 成功数量 / 请求总量。五个状态之和等于请求总量。拦截、降级、中断各自展示，不并进失败，也不算成功。

这些计数来自 `obs_trace_hourly`，而小时行来自**每一条** Trace 头。它们不来自 Span 行数，也不来自 10% 成功明细。

### 4.2 指标从哪张表读

| 指标 | 口径 | 禁止的算法 |
| --- | --- | --- |
| 请求量、成功、失败、拦截、降级、中断、成功率 | 小时汇总的全量计数 | 对 `obs_agent_span` 或抽样明细 `COUNT(*)` |
| 平均耗时 | 小时汇总里全量 duration 之和 / 请求总量 | 只用抽到的成功 Trace 做平均 |
| P95 | 小时汇总上的全量耗时直方图，取累计达到 95% 的桶上界，页面标明「近似 P95」 | 把 100% 失败明细和 10% 成功明细混在一起做分位 |
| Token | 小时汇总里全量 Trace 头的 token 合计；若该小时存在 `token_complete = 0` 的请求，标「部分调用无 usage」 | 把 null 当 0；把抽样留下的 Model 行相加当成全平台消耗 |
| 模型调用次数、Tool 调用次数 | Trace 头上的计数字段再汇总。头上的次数在收尾时从内存计数写入，与明细是否落库无关 | 用明细表行数代表全量次数 |

总览在采集未开启时仍显示「待建设 / 观测采集尚未启用」。有采集之后，若窗口内 `dropped_core > 0`，总览显示「本时段有核心计数被丢弃，数字偏少」，不把样本按比例放大去补。

链路列表读 Trace 头，因此未抽中详细链路的成功请求仍然能按 traceId 找到。详情页若没有明细，展示头信息，并写明「详细链路未采样」。

租户「AI 使用分析」只读小时汇总里本租户的六个计数、平均耗时、近似 P95、Token 合计和 Agent 分布。没有 Trace 列表。

---

## 5. 页面交互

与 v0.1 §5 相同，增加两条：

- 从总览点失败数，列表筛 `status=FAILED`。这个列表来自全量头，不依赖失败明细是否写成功。
- 详情缺明细时不补节点。树下说明未采样或该阶段没有事件。

---

## 6. 核心页面原型

线框沿用 v0.1 §6，数据继续标注 Mock。v0.2 只改图例说明：

- 指标卡的数字来自全量小时汇总；没有采集时写「待建设」，不写 0。
- Token 卡在 usage 不全时带「部分缺失」，不显示一个看起来完整的整数。
- P95 卡标题为「近似 P95」。
- 安全页四个页签仍然分开。P13、`GROUNDING_FALLBACK` 脚注保持「当前生产不产生」。

---

## 7. 逻辑数据模型

实体与 v0.1 §7 相同。v0.2 增加标识、Token 和质量字段。物理列名用下划线，对应这里的逻辑名。

### 7.1 AgentTrace（头，全量）

在 v0.1 字段上增加：

| 字段 | 含义 |
| --- | --- |
| detailSampled | 这条成功或非成功请求的明细是否写入明细表 |
| tokenPrompt / tokenCompletion / tokenTotal | 见 §9.4。未知为 null |
| tokenComplete | 全部模型调用都有 total，或本轮没有模型调用，则为 true |
| modelCallCount / toolCallCount | 收尾时的内存计数，供全量指标使用 |
| durationMs | 全量都有，供直方图 |

头表每一条已收尾请求一行。不因为没抽中明细而少一行。

### 7.2 明细实体

`AgentSpan`、`ModelCallRecord`、`ToolCallRecord`、`AgentEvent`、`AgentError` 只在 `detailSampled = true` 时写入。

每条明细带不可变的 `traceStartTime`，与头的 `startTime` 相同，用作分区键。

模型行增加 `modelCallId`。同一调用的请求和响应共用这个 id，Token 用覆盖写入，不用累加。

### 7.3 映射与汇总

| 逻辑名 | 作用 |
| --- | --- |
| TraceLookup | 一行一个 `traceId`。存 `startTime`、`tenantId`、`agentType`、终态。不分区 |
| TraceHourly | 租户 × Agent × 小时。六个计数、duration 和、Token 和、token 不全的请求数、耗时直方图、本小时丢弃的核心计数 |

直方图桶（毫秒上界，设计默认）：100、300、1000、3000、10000、30000、60000、以及 60000 以上。每个请求按头上的 `durationMs` 进入恰好一个桶。

---

## 8. 物理存储与采集

### 8.1 仍然否决的方案

与 v0.1 §8.2 相同：不把观测写入 `c_ai_turn_audit` 或 `agent_interaction_log`；不用 vitals Influx；v0.2 不引入 OpenTelemetry Collector、Elasticsearch、Loki、Kafka 或其他消息队列。HTTP Brave 追踪保持现状，不作为 Agent 查询面。

### 8.2 MySQL 分区与唯一索引

InnoDB 分区表上，每一个唯一索引（含主键）都必须包含分区表达式里的全部列。因此：

- 分区表上不能建单独的 `UNIQUE(trace_id)` 或 `UNIQUE(span_id)`。
- v0.1 §8.3 写的「唯一 `trace_id`」以及明细表上单独的 `(trace_id)` 唯一索引，**不能实施**，本版作废。
- 非唯一二级索引可以不带分区键，但按 traceId 查明细时若不带时间，会扫全部月份。查询路径不允许这样做。

#### 方案对比

| | A. 分区表 `UNIQUE(trace_id, start_time)` | B. 不分区的 Trace ID 映射表 |
| --- | --- | --- |
| 能否在 MySQL 创建 | 能。主键为 `(start_time, trace_id)` 时，分区键在唯一索引里 | 能。映射表不分区，主键就是 `trace_id` |
| `trace_id` 是否全局唯一 | 不能。同一 `trace_id` 配两个 `start_time` 可以插进两个月 | 能。第二次插入同一 `trace_id` 被主键拒绝 |
| 只拿 traceId 查询 | 必须扫所有分区，除非调用方同时还知道 `start_time` | 映射表主键定位一次，得到 `start_time`，再查对应月份 |
| 异步重放会不会写双份 | 会。重放若重新取了「现在」当开始时间，约束挡不住 | 不会。映射表冲突后，明细仍用第一次的 `start_time` |
| 保留期 | 可以直接 `DROP PARTITION` | 映射表要按 `start_time` 批量删除；明细表按月 `DROP PARTITION` |

**采用方案 B。** 方案 A 只保证「traceId + 开始时间」这对组合唯一，满足不了「一次请求一个 traceId」。

#### 表与索引

分区一律 `RANGE COLUMNS(时间列)`，按自然月。以下主键就是唯一约束，都含分区键。除此之外不再声明不含分区键的唯一索引。

| 表 | 分区 | 主键 | 其他索引 |
| --- | --- | --- | --- |
| `obs_trace_lookup` | 不分区 | `(trace_id)` | `(start_time)`，供到期删除；`(tenant_id, start_time)` |
| `obs_agent_trace` | `start_time` | `(start_time, trace_id)` | `(tenant_id, start_time, status)`；`(agent_type, start_time)` |
| `obs_agent_span` | `trace_start_time` | `(trace_start_time, trace_id, span_id)` | `(trace_start_time, trace_id)` 已由主键左前缀覆盖，不再单建 `trace_id` |
| `obs_model_call` | `trace_start_time` | `(trace_start_time, trace_id, model_call_id)` | 分析查询走小时汇总，不在明细上按模型做全局唯一 |
| `obs_tool_call` | `trace_start_time` | `(trace_start_time, trace_id, tool_call_id)` | 同上 |
| `obs_agent_event` | `trace_start_time` | `(trace_start_time, trace_id, event_id)` | `(trace_start_time, tenant_id, event_category)` |
| `obs_agent_error` | `trace_start_time` | `(trace_start_time, trace_id, error_id)` | 无单独 `error_id` 唯一索引 |
| `obs_trace_hourly` | `bucket_start` | `(bucket_start, tenant_id, agent_type)` | 租户页按这个主键前缀读 |
| `obs_setting` | 不分区 | 配置键 | 行数极少，不分区 |

`span_id`、`model_call_id`、`tool_call_id`、`event_id`、`error_id` 在一条 Trace 内唯一即可。它们的全局唯一靠「映射表先钉死 traceId + 明细主键带上该 Trace 唯一的 `trace_start_time`」。同一对 `(trace_start_time, trace_id, 子 id)` 只会落在同一个月分区里，MySQL 可以在分区内完成唯一检查。

#### 查询

1. **traceId 精确查找：** `SELECT start_time, tenant_id, agent_type, status FROM obs_trace_lookup WHERE trace_id = ?`。没有行就是没有这条 Trace。有行再用 `start_time` 与 `trace_id` 读 `obs_agent_trace` 和明细，分区只打开对应月份。
2. **列表：** 直接查 `obs_agent_trace`，条件里必须带时间范围，从而裁剪分区。筛选租户、Agent、状态使用二级索引。列表不先扫映射表。
3. **详情树：** 仅当头上 `detail_sampled = 1` 时，用 `trace_start_time + trace_id` 读四张明细表。
4. **总览与租户分析：** 只读 `obs_trace_hourly`。

租户接口的 `tenant_id` 来自 JWT，写入 SQL 条件。Ops 精确查 traceId 时，映射表上的 `tenant_id` 仍然返回给授权角色，不因为走了映射表就去掉租户字段。

#### 写入顺序与幂等

1. `INSERT INTO obs_trace_lookup`。主键冲突则读出已有 `start_time`，后续明细一律用这个时间，禁止改用本次事件里另一个时间再插一头。
2. `INSERT IGNORE INTO obs_agent_trace`。新插入成功（受影响行是新行）时，才把六个计数、duration 桶和 Token 加进对应小时行。主键冲突说明这条收尾已经计过数，**小时计数不加第二次**。
3. 明细 `INSERT IGNORE`。冲突则忽略。模型行若已存在且 Token 列仍为 null、新事件带来了 usage，执行一次按绝对值的 `UPDATE`，不执行 `token = token + ?`。

`event_id` 使用稳定算法：`traceId + eventType + spanId + eventCode` 的摘要，重放得到同一个主键。`model_call_id` 在观测侧于 `MODEL_REQUEST` 时分配一次：`source + 本轮序号`，响应沿用同一个 id。

### 8.3 保留与映射表清理

明细和头按月 `DROP PARTITION`（原始 30 天，见 §13）。`obs_trace_lookup` 不分区，同一任务按 `start_time` 批量删除已过期行。先删映射、再删分区，或反过来都可以；查询若发现映射指向已删除的月份，返回「已过保留期」，不跨月搜索别的租户数据。

小时汇总保留 180 天，同样按月 `DROP PARTITION`。主键已含 `bucket_start`，符合分区唯一索引规则。

观测表不做业务软删除，不用 `is_deleted`。这与业务表惯例不同，实施时单独评审，不套 `EntityMeta`。本次设计不执行任何 SQL。

### 8.4 与 v0.1 索引句子的关系

v0.1 的存储选型（同实例 MySQL、`obs_` 前缀、小时汇总、直方图）保留。唯一被替换的是「分区表上单独唯一 `trace_id`」这一句。

### 8.5 ObservationSink 可靠性

目标：Patient Agent 与 Care Copilot 的响应路径上，观测代码没有阻塞等待，也没有向外抛出的异常。

#### 调用方契约

请求线程只做三件事：在内存里组装白名单对象、决定它属不属于明细样本、`offer` 进队列。`offer` 等待时间为 0。队列拒绝、采集器未启动、组装失败，都吞掉并增加内部计数。不拿数据库连接，不加入 `StaffAgentGateway` 的业务事务。

#### 队列

| 参数 | 设计默认 |
| --- | --- |
| 容量 | 4096 条事件 |
| 成功明细可用水位 | 3072。达到后新的成功明细直接丢弃 |
| 保留名额 | 后 1024 个位置只接受核心头事件，以及 BLOCKED / DEGRADED / FAILED / ABORTED 的明细 |
| 入队等待 | 0 |
| 批量大小 | 200 |
| 批次最长等待 | 200ms，未满 200 条也刷出 |
| 数据库单批重试 | 最多 3 次 |
| 单批重试总等待 | 不超过 1000ms（例如 100ms、300ms 后停止） |
| 进程退出 flush | 停止接收新事件后最多再刷 2000ms |

事件分三类：

| 类 | 内容 | 队列满时 |
| --- | --- | --- |
| CORE | Trace 头收尾（含六个计数所需字段、duration、Token 汇总、是否抽样） | 先尝试挤掉队列里一条成功明细。挤不掉则丢弃这条 CORE，`dropped_core + 1`。仍然立即返回 |
| DETAIL_KEEP | 非 SUCCESS 的 Span、Tool、Model、Event、Error | 与 CORE 共用保留名额。保留名额也满且没有成功明细可挤时，丢弃并 `dropped_keep + 1` |
| DETAIL_SAMPLE | 抽中的成功请求明细 | 水位超过 3072 即丢，`dropped_sample + 1`。不影响已经决定写入的 Trace 头 |

丢弃的是观测事件，不是用户请求。助手回复已经在另一条路径上返回。

成功请求是否进入 DETAIL_SAMPLE：在入队前用 traceId 做稳定抽样（同一 traceId 永远同一结果），比例 10%。未抽中则不产生明细事件，头仍然作为 CORE 入队。

#### 写入线程

单线程消费，避免观测自己打满数据库。批量插入使用观测专用连接池，不使用业务 Hikari 池。

| 连接池参数 | 设计默认 |
| --- | --- |
| 最大连接 | 2 |
| 获取连接等待 | 200ms |
| 语句超时 | 1000ms |

获取连接失败、超时、主键以外的 SQL 错误：整批按上面的次数重试。超过 1000ms 或 3 次后丢弃该批，`write_fail + 1`，把本批里的 CORE 条数计入 `dropped_core`。不把失败批放回队列头部无限重试，避免一条坏数据堵住保留名额。

幂等见 §8.2：`INSERT IGNORE` 与 Token 的绝对值更新。小时计数只在头插入首次成功时增加。

#### 进程退出

应用关闭时：Sink 拒绝新 `offer`；写入线程继续刷队列，最多 2000ms；时间到仍剩下的事件丢弃并记 `dropped_shutdown`。不延长进程退出去等数据库恢复。已经返回给用户的助手结果不依赖这次 flush。

#### 内部监控

复用已有 Micrometer，不新增监控系统。计数器：

- `healix.obs.queue.dropped.core`
- `healix.obs.queue.dropped.keep`
- `healix.obs.queue.dropped.sample`
- `healix.obs.queue.dropped.shutdown`
- `healix.obs.write.fail`
- `healix.obs.queue.depth`（gauge）

总览只消费 `dropped_core` 在该小时的合计，用于打出「数字偏少」提示。其余计数给运维看进程指标，不进租户页。

#### 数据库保护

- 观测连接上限 2，与业务池隔离。观测慢查询占不满业务连接。
- 单线程批量，禁止请求线程同步插入。
- 不在业务事务里写 `obs_*`。观测库故障不回滚会话。
- 语句超时 1 秒。分区维护放在独立任务里，不放在请求链路。
- 采集开关关闭时，不创建队列，不初始化观测池。

### 8.6 采样和指标口径

两类数据分开。

**A. 核心计数（全量）**

每一条走到收尾的 Trace 都写头，并在首次插入时累加小时汇总：

- 请求总量
- 成功、失败、拦截、降级、中断
- duration 进入直方图
- Token 汇总值和 `token_complete`
- 头上的模型次数、工具次数

这与详细链路抽不抽中无关。`open()` 之前就返回的请求没有 Trace，不在这六个计数里（仍列为未决，见 §16）。进程崩溃前没刷出的头，也不补估。

**B. 详细链路（抽样）**

| 终态 | 明细 |
| --- | --- |
| `SUCCESS` | 10% |
| `BLOCKED`、`FAILED`、`DEGRADED`、`ABORTED` | 100% |

失败和拦截按评审要求全留。降级和中断同样全留：这两类是排障对象，若按成功的 10% 抽样，降级页会漏掉大多数回落。核心计数里它们仍然是独立的全量数字，不会因为明细全留就被重复计数。

抽样只决定明细表有没有行，不决定头在不在，不决定成功率分母。

**禁止**

- 用明细表行数或 10% 样本乘 10 当作请求量。
- 用「全量失败 + 10% 成功」的明细耗时计算 P95。
- 用抽中的 Model 行求和当作 Token 总消耗。
- 核心计数丢弃之后，按采样率把剩余样本放大回「全量」。丢了就标明偏少。

---

## 9. 事件与终态

### 9.1 已有日志事件

映射与 v0.1 §9.1 相同。`EXECUTION_COMPLETED` 不能直接标成 `SUCCESS`，要等 §9.3 收尾规则。

### 9.2 追加事件与明确不恢复的事件

追加事件仍是 v0.1 §9.2 那一组：`INPUT_GUARD_DECIDED`、`REPLY_GUARD_DECIDED`、`REQUIREMENT_PLANNED`、`FACT_CONTRIBUTION`、`EXECUTION_DEGRADED`、`FINAL_STATUS`、`STAFF_INTENT_DECIDED`。它们只在现有判定之后多记一笔，不改变返回值。是否编码，不在本设计的授权里。

`GROUNDING_FALLBACK` 与 `P13_SAFE_REPLY` 维持退役。不新增发送点，不计入降级数量。旧审计字段里若出现这两个字符串，显示为历史码，当前生产不产生。

### 9.3 终态规则

状态只有五个：`SUCCESS`、`BLOCKED`、`DEGRADED`、`FAILED`、`ABORTED`。

中间事件只置标志，不改 Trace 状态。一次 Tool 失败、一次模型错误、一次预算警告，都不能单独把 Trace 打成 `FAILED`。状态只在收尾计算一次。

#### 标志

| 标志 | 何时置位 |
| --- | --- |
| replyCommitted | 已经确定用户可见结果：固定拦截话术、回落稿、正常回复，且消息收尾不是失败 |
| outcomeBlocked | InputGuard 非 NONE，或 ReplyGuard `PHRASE_BLOCK` 且最终采用固定话术 |
| outcomeDegraded | 实际采用了 `runFallback`，或理解阶段为 `LLM_DISABLED` / `LLM_EMPTY_OR_FAILED` 且仍返回了说明性回复 |
| outcomeSuccess | 正常回复已提交，且没有走回落，也没有采用拦截话术 |
| finalTechnicalFailure | 收尾时消息状态为失败，或 `EXECUTION_FAILED`，且没有已提交的用户可见成功/拦截/回落稿 |
| abortClientGone / abortSseTimeout / abortDeadline | `close` 原因分别为 `CLIENT_GONE`、`SSE_TIMEOUT`、`DEADLINE`（含预算把本轮掐断且没有已提交回复） |
| toolFailedIntermediate / modelFailedIntermediate | 对应明细事件。只挂在 Span 上 |

能力清单被禁词误伤后，Facade 改回正面能力说明：这条记 `outcomeSuccess`，并另记 INFO 事件 `CAPABILITY_PHRASE_RECOVERED`。它不进拦截数量，也不进降级数量。

#### 收尾优先级

```text
若 replyCommitted：
    若 outcomeBlocked → BLOCKED
    否则若 outcomeDegraded → DEGRADED
    否则 → SUCCESS
    此后的断开、SSE 超时、Deadline 不再把状态改成 ABORTED
否则若 abortClientGone 或 abortSseTimeout 或 abortDeadline：
    → ABORTED
否则若 finalTechnicalFailure：
    → FAILED
否则若 outcomeBlocked：
    → BLOCKED
否则若 outcomeDegraded：
    → DEGRADED
否则：
    → SUCCESS
```

已提交的业务结果优先于断开。用户已经收到拦截话术或正常回复之后连接断开，Trace 保持 `BLOCKED` 或 `SUCCESS`，断开只作为生命周期事件，不进中断数量。

未提交结果时，中断优先于失败，失败优先于拦截和降级。这条顺序只用于「回复还没提交」的收尾；拦截和降级在现有代码里都会提交话术，因此正常会走第一支。

#### 场景

| 场景 | 中间发生了什么 | 终态 |
| --- | --- | --- |
| 正常完成 | 无 | `SUCCESS` |
| InputGuard 拦截 | 返回固定话术后收尾 | `BLOCKED` |
| ReplyGuard 禁词拦截 | 最终文本换成固定话术 | `BLOCKED` |
| 模型失败后成功回落 | 中间 `modelFailedIntermediate`，随后采用回落稿 | `DEGRADED` |
| Planner 不可用后回落 | 采用 `runFallback` | `DEGRADED` |
| Tool 失败但最终回答成功 | 工具 Span 为失败，ReAct 仍提交正常回复 | `SUCCESS`。工具失败留在明细里 |
| 最终模型失败 | 没有可提交回复，消息失败 | `FAILED` |
| 用户断开 | 尚未提交回复，原因 `CLIENT_GONE` | `ABORTED` |
| SSE 超时 | 尚未提交回复，原因 `SSE_TIMEOUT` | `ABORTED` |
| Deadline | 尚未提交回复 | `ABORTED` |
| 已提交正常回复后用户断开 | `replyCommitted` 且 `outcomeSuccess`，随后 CLIENT_GONE | `SUCCESS` |
| 回落稿又被禁词替换成固定话术 | 既有回落标志，最终采用拦截话术 | `BLOCKED` |
| 工具失败且随后整轮模型失败、没有回复 | 中间工具失败 + `finalTechnicalFailure` | `FAILED`。工具失败不单独决定，最终失败由收尾决定 |
| 理解失败且没有回落稿、消息失败 | 理解事件存在，但没有提交回复 | `FAILED` |
| 仅有预算警告，回复正常提交 | `BUDGET_WARN` | `SUCCESS` |

多种标志同时出现时，只走上面的优先级，不取「最严重的中间事件」。

本规则只给观测归类用。它不改变 Facade、Gateway、Guard、Runner 的现有分支。

### 9.4 Token 统计口径

不为了统计 Token 修改模型请求、`max_tokens` 或 Prompt。只读取供应商已经返回的 usage。

| 规则 | 决定 |
| --- | --- |
| 单次模型调用 | 一次 `MODEL_REQUEST` 分配一个 `model_call_id`。`MODEL_RESPONSE` 写入该 id 的 `promptTokens`、`completionTokens`、`totalTokens`、`source`、`modelCode` |
| Provider 不返回 usage | 这三个 Token 字段均为 null。不把字符数换算成 Token，不记 0 |
| 只返回一侧 | 返回的一侧照记，`totalTokens` 仍为 null。不用另一侧的空值去加总 |
| 两侧都有、没有 total | `totalTokens = prompt + completion` |
| 同一 Model Call 不重复累计 | 响应再次到达时按绝对值覆盖该行。小时汇总和 Trace 头只在收尾时按去重后的 map 求和一次 |
| 多次调用 | 同一 Trace 内按 `model_call_id` 去重后分别相加 |
| Planner 与 Tool 内模型 | `source = AGENT_PLANNER` 计入 planner 小计；`TOOL_LLM_TEXT` 与 `TOOL_LLM_VISION` 计入 tool 小计。Trace 的 `tokenTotal` 是两者之和（仅对 total 非 null 的调用） |
| 没有模型调用 | `tokenTotal = null`，`tokenComplete = true`，`modelCallCount = 0`。展示为「—」，不是 0 |
| 有的调用有 usage、有的没有 | 头上保存已知 total 之和，`tokenComplete = false`。页面同时显示合计和「部分调用无 usage」 |
| 全部调用都有 total | `tokenComplete = true` |
| 对终态 | Token 缺失、为 null、或部分缺失，都不参与 §9.3，不把 Trace 改成失败或降级 |

明细表里的模型行可以因抽样不存在。头上的 Token 小计在收尾时从内存 map 写入，所以未抽中明细的成功请求仍然进入全量 Token 指标。指标读头和小时汇总，不读模型明细求和。

---

## 10. Harness 集成

与 v0.1 §10 相同，本版把采集可靠性接到旁路上：

- 旁路若获实施授权，回调里只允许调用 §8.5 的非阻塞 `offer`。
- 回调抛错由 `AgentExecutionLog` 吞掉。这条吞掉行为本身也要另行授权，因为它改的是 A1 日志类。
- 观测侧 Span 栈仍放在独立 ThreadLocal，不放进 `AgentExecutionContext`。
- 不改 `close` 的 COMPLETED / FAILED 语义。观测终态是旁路归类，不回写 Harness 的 `AgentAbortReason`。
- 抽样、队列、写库全部在旁路内。Harness 预算、去重、SSE、A6、Guard 条件保持不动。

§10.6 的授权清单不因本版而变成实施项。没有那次授权，Sink 没有事件来源，本设计也不改用日志文件采集来替代。

流式回调是否与请求同线程，仍然要在实施前复核。v0.2 不把它写成已证实事实。若不同线程，优先使用 Listener 在请求线程放进 `attributes` 的 traceId，不改 Context 传播机制。该项仍是未决里的技术核对，不是本版已经授权的改动。

---

## 11. 权限矩阵

本期定案：

| 角色 | 本期 | 数据 |
| --- | --- | --- |
| `SUPER_ADMIN` | **唯一完整观测角色** | 全平台 Trace 头、被保留的明细、小时汇总、观测配置。查看 peopleId、accountId、堆栈摘要时写 `audit_log` |
| `OPERATOR` | **暂不开放** | 不给菜单，不给 API。以后是否只读，单独确认 |
| `AUDITOR` | **本期不开放** | 不给观测查询 |
| 平台研发 | 不开放 | 仓库没有这个 Ops 角色，不借用超级管理员账号代替 |
| `TENANT_ADMIN` | 仅 AI 使用分析 | 只读本租户 `obs_trace_hourly`。无 Trace 树、无明细、无 Prompt、无密钥、无 peopleId |
| 健管师、医生、C 端 | 不开放 | 无入口 |

Ops 接口仍然是 `aud=ops`，并且本期校验 `roleCode = SUPER_ADMIN`。租户接口 `aud=b`，租户 ID 只取 JWT。

配置修改只允许 `SUPER_ADMIN`，变更写入 `audit_log`。

---

## 12. 安全与脱敏

与 v0.1 §12 相同。v0.2 再约束采集可靠性相关的两点：

- 入队前就完成白名单和脱敏。队列、重试批次、退出 flush 里都没有 Prompt、思维链、健康数值、密钥。
- 丢弃计数只含条数，不含被丢事件的正文。

观测 API 不 join `c_ai_turn_audit` 和 `agent_interaction_log`。

---

## 13. 数据保留与合规删除

| 数据 | 保留 | 方式 |
| --- | --- | --- |
| Trace 头、映射、Span、Tool、Model、Event、Error | **30 天（暂定）** | 明细与头 `DROP PARTITION`；映射表按 `start_time` 批量删除 |
| 小时汇总 | **180 天（暂定）** | 按月 `DROP PARTITION` |
| 配置审计 | 跟随现有 `audit_log` | 不在本设计里缩短 |

数字是暂定默认值，签收前可以改天数，但不能改成永久保留原始明细。

租户停用后不提供管理员自助清空。需要提前删除时，走**合规删除工单**：

1. 工单写明租户 ID、范围（观测头、明细、映射、小时汇总）、提出人。
2. 仅 `SUPER_ADMIN` 执行，执行前后写 `audit_log`。
3. 删除条件必须带该 `tenant_id`。小时汇总按租户删除对应行，不整月丢掉其他租户。
4. 映射与头按 `tenant_id` 删除。明细通过这些 Trace 的 `(trace_start_time, trace_id)` 删除。
5. 工单关闭前抽查一条其他租户的 traceId，确认还在。

没有工单就只按 30 / 180 天到期删除。

---

## 14. 分阶段计划

阶段划分与 v0.1 §14 相同，且**仍然没有任何阶段获得编码授权**。实施时 Phase 1 必须同时满足本版的索引、队列、终态、Token 和采样规则。验收增加：

- 分区表上不存在不含分区键的唯一索引。
- 同一 traceId 重复投递不会让小时请求量增加两次。
- 成功请求明细约 10%，其 Trace 头仍在全量计数里。
- 工具中途失败且最终正常回复的 Trace 为 `SUCCESS`。
- 模型失败后走回落的 Trace 为 `DEGRADED`。
- usage 缺失时 Token 为 null，终态不变。
- 观测库连接失败时，助手请求仍返回。
- `OPERATOR` 与 `AUDITOR` 访问观测 API 得到拒绝。
- 租户接口读不到别的租户小时行，也读不到 Span。

数据库变更仍然只存在于未来获授权的 Phase 1，本文件不执行。

---

## 15. 验收标准

设计稿验收：

- 状态为 DESIGN_DRAFT。
- v0.1 文件仍在。
- §0 的每个问题都有章节和决定。
- 分区唯一索引都可以按 MySQL 规则创建。
- 指标口径写明全量来源，抽样不参与成功率、P95、请求量和 Token 总消耗。

实施验收不在本次执行。

---

## 16. 未决问题

本版已关闭的项不再放在这里：分区方案、队列与隔离、终态优先级、Token 空值、核心计数全量、成功明细 10%、非成功明细全留、`OPERATOR` 暂不开放、`AUDITOR` 本期不开放、`SUPER_ADMIN` 为唯一完整角色、租户只看小时汇总、30 / 180 天、合规工单、不恢复 P13 / GROUNDING、契约不改、旁路需另行授权。

仍未决：

1. `open()` 之前的拒绝（未同意、越权、空消息）是否永远留在 Trace 外。本版默认留在外，六个计数不含它们。若要纳入，会改入口顺序，需单独授权。
2. 流式模型回调是否始终与请求线程相同。实施前核对。未核对前，不能承诺每条模型调用都有明细；Token 以实际收到的 usage 为准。
3. 方案生成、OCR、旧 `HealthAgentService` 何时纳入。本版仍然不纳入。
4. 直方图桶边界（§7.3 的默认值）是否需要按线上耗时再调。在有全量头之前无法用生产数据校准。
5. 合规删除工单的审批人除 `SUPER_ADMIN` 执行者之外，是否还要第二人。本版只规定执行者与审计。

---

## 17. 风险

v0.1 §17 仍然适用。本版新增或收紧：

| 风险 | 处理 |
| --- | --- |
| 分区表上建 `UNIQUE(trace_id)` 导致实施失败 | 已改为映射表 + 含分区键的主键 |
| 重放把小时计数加两次 | 只有头插入首次成功才累加 |
| 用抽样明细计算成功率或 P95 | 指标只读小时汇总；汇总只由全量头更新 |
| 队列把核心计数丢光仍显示正常 | `dropped_core > 0` 时总览标明偏少，不放大样本 |
| 观测连接占用业务库 | 独立池，最多 2 个连接，请求线程不借用 |
| 退出 flush 拖死发布 | 最多 2000ms，然后丢弃 |
| 为了终态去改 Guard 或回落 | 终态只读已有结果，不回写执行 |

---

## 18. 文档状态

**DESIGN_DRAFT**

本修订不是设计签收，也不是 Phase 1 或任何编码的授权。v0.1 设计稿与 v0.1 评审清单保留在原路径。
