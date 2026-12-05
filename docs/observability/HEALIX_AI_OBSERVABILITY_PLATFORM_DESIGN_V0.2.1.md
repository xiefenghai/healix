# Healix AI 链路观测平台 — 设计修订 v0.2.1

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AI_OBSERVABILITY_PLATFORM_DESIGN_V0.2.1` |
| 版本 | v0.2.1 |
| 日期 | 2026-12-04 |
| 状态 | **DESIGN_DRAFT** |
| 基线 | `docs/observability/HEALIX_AI_OBSERVABILITY_PLATFORM_DESIGN_V0.2.md` |
| 前版保留 | v0.1、v0.2 设计稿与各自评审清单均不覆盖、不删除 |
| 性质 | 小范围修订。只改数据一致性、租户归属、保留期口径、丢弃统计和队列结构。不调整产品定位和菜单 |
| 明确不做 | 不修改 Java / Vue / Prompt / Guard / Tool；不执行 SQL；不改数据库；不新增 API；不改 Phase 1 Runtime 与 Phase 2-B / 2-C / 2-D / 2-E 已签收契约；不授权编码 |

v0.2 仍然有效，除本文件点名替换的段落。实施时以本文件覆盖那些段落；其余继续按 v0.2。

本修订不是签收，也不是实施授权。观测旁路仍须另行授权后才能编码。

---

## 0. 本版只改什么

| # | 问题 | 替换 v0.2 的位置 | 决定 |
| --- | --- | --- | --- |
| R1 | Trace 头已写入、小时汇总未写入时，重放不再计数 | §8.2 写入顺序、§8.5 批量写入 | 同一条 Trace 的映射确认、头插入、小时增量放在**同一个事务**里。事务失败全部回滚。明细不进这个事务 |
| R2 | Patient 请求的 tenantId 没有闭环 | §7.3、§8.2 小时主键、§11 租户查询 | 只有已确认的归属才写入真实租户。无法确认时写入保留编码 `TENANT_UNAFFILIATED`，不用 SQL NULL，也不使用就诊人档案上的租户 |
| R3 | 自然月分区做不到精确 30 天 | §8.3、§13 | 采用方案 A。30 天是最短保留，不是精确删除点。分区在该月最后一天满 30 天之后才删除 |
| R4 | `dropped_core` 从 Micrometer 到小时表没有数据链 | §4.2、§7.3、§8.5 | 丢弃数只留在进程级 Micrometer / 已有 Prometheus。总览不再声称数据库里有全平台小时丢弃计数。小时表去掉 `dropped_core` |
| R5 | 保留名额无法用一个 `ArrayBlockingQueue(4096)` 实现 | §8.5 队列 | 三个独立队列：成功明细 3072、核心头 768、非成功明细 256。核心队列满则记 `dropped_core` 并立即返回 |

同时写清三个非阻塞项：不用 `INSERT IGNORE` 吞掉数据错误；Token 三个字段分开汇总；模型请求、响应、收尾不依赖入队顺序。

---

## 1. 继续有效、本版不重开的决定

以下内容保持 v0.2，不再讨论：

1. `obs_trace_lookup` 不分区，主键 `trace_id`，保证全局唯一。
2. 分区明细表和 Trace 头的主键包含分区时间列。
3. 精确查询先读映射表得到 `start_time`，再查对应月份。
4. 成功请求的 Span / Tool / Model 明细采样 10%。
5. `BLOCKED` / `FAILED` / `DEGRADED` / `ABORTED` 的明细全部保留。
6. 请求量、成功率、近似 P95、Token 指标只来自全量 Trace 头和小时汇总，不来自抽样明细。
7. 已经提交给用户的结果优先于之后的断开。
8. Tool 中途失败但最终正常回答，终态是 `SUCCESS`。
9. 模型失败后成功回落，终态是 `DEGRADED`。
10. Token 缺失不改变终态。
11. 本期只有 `SUPER_ADMIN` 拥有完整观测。`OPERATOR` 暂不开放。`AUDITOR` 本期不开放。
12. 租户管理员只看本租户小时汇总。
13. 不恢复 P13 与 `GROUNDING_FALLBACK`。
14. 不修改已签收的 Phase 1 Runtime 和 Phase 2-B / 2-C / 2-D / 2-E。
15. 不引入 MQ、Kafka、Elasticsearch、Loki、OpenTelemetry Collector。
16. 观测写入使用独立连接池，请求线程不取连接、不等待。

---

## 2. R1 — Trace 头与小时汇总的原子性

### 2.1 被替换的流程

v0.2 §8.2 的三步是分开提交的：先写映射，再 `INSERT IGNORE` 写头，头首次成功后再加小时汇总。进程在头提交之后、小时更新之前崩溃时，重放会碰到头的主键冲突，于是跳过小时增量。Trace 头还在，请求发生过，汇总少一次，重放修不回来。

本版废止这个分开提交的顺序。

### 2.2 一条 Trace 一次核心事务

每条收尾事件单独一个数据库事务。队列里的一批事件可以连续处理，但**不**把多条 Trace 包进同一个事务，避免一条坏数据回滚同批其他请求的计数。

```text
BEGIN
  1. 确认 obs_trace_lookup（插入，或锁住已有行）
  2. 插入 obs_agent_trace
  3. 仅当步骤 2 是新行：
        按增量更新 obs_trace_hourly
COMMIT
```

规则：

- 步骤 1、2、3 要么一起提交，要么一起回滚。
- 事务失败（死锁、连接中断、约束错误、超时）后，映射、头、小时增量都不留半成品。
- 重试重新执行整笔事务，而不是从小时更新单独补跑。
- 同一 `trace_id` 已经提交过时，步骤 2 发现主键冲突，步骤 3 不执行，小时计数不增加。
- 明细的 Span、Tool、Model、Event、Error 使用另外的事务批量写入，失败不回滚核心计数，核心事务也不等待明细。

### 2.3 怎样判断「首次插入」

核心事务里不用 `INSERT IGNORE`。原因见 §6。

步骤 2 使用普通 `INSERT`：

- 插入成功：受影响行为新行，继续步骤 3。
- 主键冲突（MySQL 1062）：头已经存在。回滚或直接结束本事务都可以，因为步骤 3 还没执行；若步骤 1 在本事务里新插入了映射，必须与头一起回滚，避免留下没有头的映射。已提交过的完整事务在重试时步骤 1 和步骤 2 都是主键冲突，小时增量不执行。
- 其他 SQL 错误：整笔回滚，计入 `healix.obs.write.fail`，不当成重复事件。

步骤 3 的小时行使用 `INSERT ... ON DUPLICATE KEY UPDATE`，把本条 Trace 的计数、耗时桶、Token 已知值**加上去**。这条语句只出现在步骤 2 确认是新行之后。小时主键冲突是同一小时已有其他请求，属于正常累加，不是幂等冲突。

步骤 1：

- 映射不存在：插入 `trace_id`、`start_time`、归属编码、`agent_type`。
- 映射已存在：`SELECT ... FOR UPDATE` 读出已提交的 `start_time` 和归属编码。头和小时都用这一行里的值，不用本次事件里另一套时间或另一个租户再写一行。
- 已存储的归属与本次计算不一致：保持已存储的值，小时桶不改道，并增加进程计数 `healix.obs.attribution.conflict`。不因此把请求失败返回给用户。

### 2.4 崩溃与重放

| 时刻 | 数据库里有什么 | 重放整笔事务 |
| --- | --- | --- |
| COMMIT 之前崩溃 | 映射、头、小时增量都没有 | 重新插入并计数一次 |
| COMMIT 之后崩溃 | 三步都在 | 头主键冲突，小时不增加 |
| 明细事务尚未开始 | 核心计数已经在 | 明细以后单独补写；补写失败不改小时计数 |

不设「扫描有头无汇总再补偿」的修复任务。原子事务使这个窗口不再出现。补偿任务会在重放规则之外另开一条计数路径，本版不做。

---

## 3. R2 — 请求属于哪个租户

### 3.1 约束

小时汇总主键是 `(bucket_start, tenant_id, agent_type)`。`tenant_id` 是主键列，不能用 SQL NULL：InnoDB 主键列不能为空；多个 NULL 也无法表示「同一种未归属」。

观测归属在将来的采集适配器里计算，发生在入队之前。不往 `AgentExecutionContext` 增加字段，不改 `open()` 的契约，不改 Patient / Staff 的业务分支。

未确认归属的请求禁止写入任何一个真实 `tenant_id`。租户管理员的查询条件是 JWT 里的租户，等于 `TENANT_UNAFFILIATED` 的行不会返回。不能因为用户当前选中了某个就诊人，就把这次请求算进该就诊人档案上的租户。

### 3.2 三种归属

| 场景 | 写入小时表和映射表的 `tenant_id` | 来源 |
| --- | --- | --- |
| Care Copilot | 当前机构会话上的租户 | `StaffAgentGateway` 已经放进执行上下文的 `tenantId`。它来自 B 端登录会话的当前机构，不是从 `peopleId` 反查 |
| Patient，且能确认机构归属 | 该就诊人**有效入组**上的租户 | 仅当全部有效 `PatientOrgMembership` 的 `tenantId` 非空且彼此相同 |
| Patient，且不能确认 | `TENANT_UNAFFILIATED` | 没有有效入组、入组租户为空、有效入组指向多个租户、或读取入组失败 |

Care Copilot 的 `orgId` 仍只放在 Trace 头上，供超级管理员筛选。它不进入小时主键。Patient 头上的 `orgId` 保持为空，本版不补机构字段。

Care Copilot 若会话上的 `tenantId` 为空，同样写入 `TENANT_UNAFFILIATED`，不用患者档案填空。

### 3.3 Patient 确认规则

现有代码里的家庭租户不能直接当观测归属：

- `CAssistantController.toCommand` 使用 JWT 的 `homeTenantId` 或 `tenantId`，可以为空。注释写明未入组仍可对话。
- `JwtAuthenticationFilter` 在令牌没有租户时，会调用 `PeopleHomeContextService.resolveHomeTenantId`。
- `resolveHomeTenantId` 的顺序是：有效入组的租户，否则 `people.tenant_id`。第二条是档案上的租户，不是观测要的「已确认机构归属」。
- `AgentExecutionContext.tenantId` 只是 Facade 从命令抄进去的那个值。日志 `base()` 目前也不输出它。

因此 Patient 的观测归属**不读取**下列值作为最终租户：

- `AssistantSendCommand.tenantId`
- `AgentExecutionContext.tenantId()`
- JWT 的 `homeTenantId`
- `PeopleProfile.tenantId`
- `resolveHomeTenantId` 的返回值（因为它包含档案回退）

确认归属只看有效入组：与 `PeopleHomeContextService.hasActiveMembership` 使用的同一类数据，即 `listActiveByPeople` 的结果。全部有效行的 `tenantId` 相同且非空时，使用这个租户。否则使用 `TENANT_UNAFFILIATED`。

这次读取放在观测适配器中，不放进 Phase 1 Harness。读取失败时记 `TENANT_UNAFFILIATED`，助手回复照常返回。

`TENANT_UNAFFILIATED` 是保留编码，不是租户主数据。开通租户时不得使用这个标识。页面上显示「未归属」，不显示成某个客户的名称。

### 3.4 谁能看见这些行

| 调用方 | 可见范围 |
| --- | --- |
| `SUPER_ADMIN` | 真实租户与「未归属」都能筛 |
| 租户管理员 | 仅 `tenant_id` 等于 JWT 租户的小时汇总。看不到 `TENANT_UNAFFILIATED`，也看不到其他租户 |
| 其他角色 | 与 v0.2 相同，本期不开放 |

---

## 4. R3 — 月分区与 30 天保留

采用方案 A。不做分区内逐行删除来逼近精确 30 天。

30 天是**最短保留**，不是 `DROP PARTITION` 的删除时刻。自然月分区不能在月初删当月分区，否则会删掉尚未满 30 天的数据。

删除条件：月份 M 的分区，只在 `今天 >= M 的最后一天 + 30 天` 时 `DROP PARTITION`。

| 例子 | 结果 |
| --- | --- |
| 12 月 1 日的 Trace | 12 月分区最早在 1 月 30 日删除（12 月 31 日 + 30 天）。这条数据实际保留约 60 天 |
| 12 月 31 日的 Trace | 同一天删除，实际保留 30 天 |

实际保留区间是 **30 天到 30 +（该月天数 − 1）天**，也就是大约 30 到 61 天。不会短于 30 天，也不是精确 30 天。

小时汇总的 180 天用同一规则：月份 M 在 `M 的最后一天 + 180 天` 之后删除。实际保留大约 180 到 211 天。180 天同样是最短保留，不是精确 TTL。

`obs_trace_lookup` 不分区。它不按精确 30 天单独删除，而与对应月份的明细分区在同一次保留任务里删除。这样在分区还在时，traceId 仍能定位；分区删除后，映射不指向已丢弃的月份。

文档和界面里的「保留 30 天」应写成「至少 30 天，按自然月分区删除，最长约 62 天」。

---

## 5. R4 — 丢弃计数的数据链

### 5.1 不再写入小时表

v0.2 §4.2 要求总览从 `obs_trace_hourly` 读 `dropped_core`。v0.2 §8.5 又把丢弃记在进程内的 Micrometer 计数器上。核心事件是因为队列满才丢的，不能再假设同一条队列会把丢弃数写进数据库。现有 Actuator 也不会把 Prometheus 计数回写成 `obs_*` 行。

本版删除小时汇总上的 `dropped_core` 列。总览**不**显示「本小时全平台少计 N 次」这种来自数据库的数字。

### 5.2 进程级信号

下列计数只存在于发生丢弃的那个 JVM：

- `healix.obs.queue.dropped.core`
- `healix.obs.queue.dropped.keep`
- `healix.obs.queue.dropped.sample`
- `healix.obs.queue.dropped.shutdown`
- `healix.obs.write.fail`
- `healix.obs.queue.depth`

它们通过已经暴露的 Prometheus 端点被抓取（`application.yml` 里 Actuator 已包含 `prometheus`）。这不是新的监控系统。

多实例时，每个进程一条时间序列。若运维要看总和，在 Prometheus 里按 `instance` 相加。进程重启后计数从 0 开始；两次抓取之间崩溃会丢掉尚未被抓到的增量。因此它**不是**可验收的全平台小时账。

产品总览只放进程级告警说明：核心队列发生过丢弃时，提示去看 `healix.obs.queue.dropped.core`，并写明这不是数据库中的全平台小时计数。告警不参与成功率、请求量和 P95。

---

## 6. R5 — 三个队列

一个 `ArrayBlockingQueue(4096)` 不能保留「后 1024 个位置只给核心事件」，也不能在队满时从中间摘掉一条成功明细。v0.2 的「挤掉成功明细」取消。

| 队列 | 容量 | 放入什么 | 满了以后 |
| --- | --- | --- | --- |
| `detailSampleQueue` | 3072 | 抽中的成功请求明细 | `dropped_sample + 1`，立即返回 |
| `coreQueue` | 768 | Trace 头收尾事件 | `dropped_core + 1`，立即返回 |
| `detailKeepQueue` | 256 | `BLOCKED` / `FAILED` / `DEGRADED` / `ABORTED` 的明细 | `dropped_keep + 1`，立即返回 |

768 + 256 = 1024，对应原来的保留名额。成功明细与核心头不共享容量。非成功明细有自己的队列，不能占用 `coreQueue`，因此不能把 Trace 头挤掉。

请求线程对三个队列都是 `offer`，等待时间为 0。

写入线程的顺序：先排空 `coreQueue` 并完成 §2 的核心事务，再写 `detailKeepQueue`，最后写 `detailSampleQueue`。核心队列持续有数据时，明细可以等待，用户请求不等待。

---

## 7. 非阻塞补充

### 7.1 主键冲突和其他插入错误

全部分区表和映射表的插入都不用 `INSERT IGNORE`。`INSERT IGNORE` 会把字段超长、非法日期、截断等错误变成警告并继续，调用方分不清「重复」和「数据坏了」。

| 结果 | 处理 |
| --- | --- |
| 主键或唯一键冲突（1062） | 幂等成功。核心事务不加小时计数。明细行保持已有值 |
| 数据超长、非法值、截断、非空约束（例如 1406、1366） | 整笔语句失败。核心事务回滚。`write_fail + 1`。不记成重复事件 |
| 死锁或锁等待超时 | 核心事务回滚后，允许按 §8.5 的次数重试整笔事务。超过次数则 `write_fail + 1` |
| 小时汇总的 `ON DUPLICATE KEY UPDATE` | 只用于同一小时已有桶时的累加，只在头确认是新行之后执行 |

明细批量插入若整批失败，改成逐行插入，把 1062 与其他错误分开计。不得因为批里有一条主键冲突就忽略同批的超长错误。

### 7.2 Token 三个字段分开汇总

一次模型调用里，`promptTokens`、`completionTokens`、`totalTokens` 哪个缺就那个为 null，不互相填 0。

Trace 头上三个合计各自独立：

- `tokenPrompt` = 所有 `promptTokens != null` 的调用之和。某次没有 prompt，不把这次从 completion 合计里去掉。
- `tokenCompletion` 按同样规则只加 `completionTokens`。
- `tokenTotal` 只加 `totalTokens != null` 的调用。某次没有 total，仍然保留它已经拿到的 prompt 或 completion。
- 没有任何一侧数据时，对应合计为 null，不是 0。

`tokenComplete = true` 仅当本轮没有模型调用，或每一次调用的三个字段都非 null。

页面分成两个数，不要合成一个看起来完整的 Token：

| 展示 | 条件 |
| --- | --- |
| 已知 Token 合计 | 至少一个字段合计非 null。旁边标明「已知」，并列出 prompt / completion / total 各自是否齐全 |
| 完整 Token 合计 | 仅当 `tokenComplete = true`。否则这一格为空，不用已知合计顶替 |

小时汇总分别累加三个已知合计，并计「Token 不完整的请求数」。该小时只要有不完整请求，总览就不把 Token 卡标成完整消耗。

### 7.3 不依赖入队顺序

流式回调是否与请求同线程，仍是未决核对项。在核对完成之前，同一条 Trace 的模型请求、模型响应、收尾事件允许来自不同线程，也允许后发先至。

一致性靠事件里的稳定标识，不靠队列先后：

- `model_call_id` 在发起调用时生成，写在请求事件和响应事件里。响应不需要等请求行先落库。
- 明细行主键是 `(trace_start_time, trace_id, model_call_id)`。后到的事件按绝对值填写非 null 字段：新的非 null 覆盖旧值；新的 null 不擦掉已有 usage。禁止 `token = token + ?`。
- 请求事件晚于响应到达时，只补 model、source 等仍为空的列，不把已写入的 Token 改回 null。
- Trace 头上的 Token 是收尾事件构建时，按 `model_call_id` 去重后的快照，随 §2 的核心事务写入。快照之后才到达的 usage 可以补明细行，**不再修改**已经提交的头和小时 Token。头上的 `tokenComplete` 保持 false。这样不会第二次累加小时计数。
- `parentSpanId` 写在子事件载荷里。写明细时不根据「队列里谁先到」推断父子。

---

## 8. 未决问题

v0.2 §16 里尚未关闭的项继续有效，并加上一条更窄的限制：

1. `open()` 之前的拒绝仍默认不进 Trace。
2. 流式回调是否同线程仍须在实施前核对。核对之前按 §7.3 处理乱序，不把同线程写成前提。
3. 方案生成、OCR、旧助手仍不纳入。
4. 直方图桶边界仍用 v0.2 的默认值。
5. 合规删除是否第二人审批，仍未规定。
6. 有效入组若跨多个租户，本版归入 `TENANT_UNAFFILIATED`，不取列表第一行。若产品以后要指定「主租户」，另开决定，不在采集器里默认取第一条。

---

## 9. 验收时多看的几条

将来若授权实施，在 v0.2 的验收之外增加：

- 头插入成功后、小时更新前杀掉写入线程，事务回滚；重放后小时计数只增加一次。
- 同一 `trace_id` 再投递一次，小时请求量不变。
- 没有有效入组的 Patient 请求，小时行的 `tenant_id` 为 `TENANT_UNAFFILIATED`，租户管理员查不到。
- 档案上有 `people.tenant_id` 但没有有效入组时，不进入该租户的小时汇总。
- 12 月 1 日的分区不会在 12 月 31 日被删除。
- 总览文案不把 Prometheus 丢弃计数写成数据库小时账。
- 字段超长的插入使 `write_fail` 增加，并且不增加小时请求量。
- 模型响应先于请求落库时，Token 仍在，随后的请求事件不把 Token 清掉。

---

## 10. 文档状态

**DESIGN_DRAFT**

v0.2.1 不表示设计签收，不表示可以编码。v0.1 与 v0.2 保留在原路径。
