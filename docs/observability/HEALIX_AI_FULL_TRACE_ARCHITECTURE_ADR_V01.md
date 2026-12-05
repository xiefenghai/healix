# Healix AI Full Trace Phase 3 — 架构决策记录（ADR）v0.1

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_ADR` |
| 版本 | v0.1（**定向修订：D1～D11 决策状态**） |
| 文档状态 | **ADR_DRAFT** |
| 日期 | 2026-12-04 |
| 关联主设计 | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_DESIGN.md` **v0.2** |
| 关联评审 | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_REVIEW_V02.md` |
| 性质 | 架构决策记录 |
| 授权范围 | 架构决策整理与状态修订；**不包含编码实施** |
| Phase 3-A | **NOT AUTHORIZED** |

### 修订说明

1. 2026-12-04 架构负责人已确认 **D1～D11** → 全部 **ACCEPTED**（≠已实现）。  
2. **最终定向修订**：仅修正 D6 权限措辞、D2 状态生命周期与原因码、D8 Streaming 生命周期语义；**不重新设计** D1～D11，不重新征求确认。

源码接入点保留 **PENDING_VERIFICATION**。历史 Warning / Deferred 不擅自关闭。Phase 3-A **NOT AUTHORIZED**。

---

## 0. 状态定义

| 状态 | 含义 |
| --- | --- |
| **ACCEPTED** | 架构决策已由负责人确认；**≠** 已实现 |
| **PENDING_VERIFICATION** | 架构目标已确认，**源码接入点待核查** |
| **PROPOSED** | 尚待确认（本轮 D1～D11 不再使用） |
| **DEFERRED** | 明确推迟的**实现手段**（如 WAL 落地），不是推翻已确认的首期边界 |
| **REJECTED** | 明确否决 |

---

## D1：Full Trace 采集策略

**决策状态：ACCEPTED**  
**实现状态：未完成**

1. 成功请求不主动采样。  
2. 失败请求不主动采样。  
3. 符合白名单的事件均尝试进入观测链路。  
4. **不承诺**物理零丢失。  
5. 可识别丢弃须尽可能关联 `traceId`。  
6. 采集失败不得影响业务请求结果。

须区分：全量采集策略 ≠ 入队成功率 ≠ 明细持久化成功率 ≠ Trace 完整性。

---

## D2：Trace 完整性判定

**决策状态：ACCEPTED**  
**实现状态：未完成**

### 状态分层（与 Phase 3 v0.2 / TerminalStatusCalculator 对齐）

| 层次 | 取值 | 说明 |
| --- | --- | --- |
| 业务/执行终态（头 `status`） | `SUCCESS` / `FAILED` / `BLOCKED` / `DEGRADED` / `ABORTED` 等 | **以既有 `TerminalStatusCalculator` 语义为准**；本 ADR **不改变**其既有语义 |
| 进程内瞬时 | `RUNNING` | **仅进程内**；不是最终持久化终态，不落库为完整性主状态 |
| 明细进度原因/标记 | `DETAILS_PENDING` | Header 已提交但**明细尚未完成**时的原因/待完成标记；**不是**最终完整性主状态 |
| **最终完整性主状态**（单选） | `COMPLETE` / `PARTIAL` / `UNKNOWN` | 观测完整性结论 |

| 最终完整性主状态 | 含义 |
| --- | --- |
| `COMPLETE` | 全部适用预期均有成功证据，且无未解决丢弃/未闭合/写失败/写不确定/上下文丢失/账本丢失 |
| `PARTIAL` | 有部分证据，但 expect 未齐或存在已确认失败类原因 |
| `UNKNOWN` | 无法判定（含 Ledger 丢失且无法恢复完整证据、写结果不确定、历史 LEGACY、观测关闭期） |

**硬性规则：**

- 明细未完成（含 `DETAILS_PENDING`）→ **不得**判定 `COMPLETE`。  
- 进程重启后 Ledger 丢失且无法恢复完整证据 → **必须**判定 `UNKNOWN`（并附 `LEDGER_LOST`）。  
- `UNKNOWN` **不代表**业务请求失败。

### 原因码（可多选，独立于主状态）

至少包含：`MISSING_DETAIL`、`CONTEXT_LOST`、`WRITE_FAILED`、`WRITE_UNCERTAIN`、`LEDGER_LOST`、`SPAN_NOT_CLOSED`、`QUEUE_DROPPED`、`DETAILS_PENDING`、`CORE_FAILED`、`LEGACY`、`SHUTDOWN_DISCARD` …

| 情形 | 主状态 + 原因 |
| --- | --- |
| 已确认数据库写入失败 | `PARTIAL` + `WRITE_FAILED` |
| 数据库提交结果不确定 | `UNKNOWN` + `WRITE_UNCERTAIN` |
| Ledger 丢失且无法恢复完整证据 | `UNKNOWN` + `LEDGER_LOST` |

### 预期事件账本

每个 Trace 记录 expect ↔ evidence（幂等键），至少覆盖：AGENT/MODEL/TOOL Span 起止、Model/Tool 明细持久化、**仅当真实发生时**的 Guard、Trace 级丢弃、未闭合 Span、异步写入完成/失败/不确定。

**Guard：** 预期事件**仅在真实 Guard 决策或执行发生时**登记；不得将未发生的 Guard 登记为预期事件，也不得用「缺失 Guard 证据」反推未发生或已完整。

### COMPLETE 禁止项

禁止用 Span 行数、仅 Header COMMITTED、单个异步成功、最终业务终态、或「缺失 Guard 事件」反推完整/未发生。

### 生命周期摘要

1. 预期登记先于对应事件异步入队。  
2. Header COMMITTED 且明细未齐 → 保留/标记 `DETAILS_PENDING`；主状态不得为 `COMPLETE`。  
3. 明细写入结束后 reconcile → `COMPLETE` / `PARTIAL` / `UNKNOWN`。  
4. Ledger 丢失且无法恢复 → **必须** `UNKNOWN` + `LEDGER_LOST`。  
5. 迟到证据不得随意将已终结 `PARTIAL` 升为 `COMPLETE`。  

---

## D3：Completeness Ledger 首期策略

**决策状态：ACCEPTED**  
**实现状态：未完成**

| 项 | 已确认 |
| --- | --- |
| 首期形态 | **进程内存** Completeness Ledger |
| WAL/Spool | **首期不引入**（实现手段 DEFERRED；边界已 ACCEPTED） |
| Ledger 丢失 | 无法恢复完整证据时，Trace **必须**为 **`UNKNOWN` + `LEDGER_LOST`** |
| 持久化区分 | 内存 Ledger **≠** Trace Header / Span / Model / Tool 等 **数据库持久化**；后者仍按既有 Writer/分区设计落库 |
| Ledger 落库 | 不在首期；若需要则后续独立 ADR |

**不得**再将「首期是否用内存 Ledger」列为待用户拍板。

---

## D4：Token 统计口径

**决策状态：ACCEPTED**  
**实现状态：与现网一致（保持）**

- 透传可获得的 input/output Token。  
- `tokenTotal = null`。  
- `tokenComplete = false`。  
- 不将旧夹具 prompt+completion 合成迁入生产。  
- 不修改历史数据口径。  

Token 准确性与 Trace 完整性为不同维度。

---

## D5：统一观测内核与双端适配

**决策状态：ACCEPTED**  
**实现状态：未完成**  
**源码接入：PENDING_VERIFICATION（适配层接线）**

| 项 | 已确认 |
| --- | --- |
| 观测内核 | **统一**一套（Kernel / Pipeline / Sidecar / Writer / Ledger / Scope）；不建第二套内核 |
| Patient | **独立适配**（Facade / Guard / Streaming 边界旁路接入） |
| Staff | **独立适配**（Gateway / Runner / 既有规则旁路接入） |
| 首期范围 | Patient **与** Staff **均属** Full Trace 首期目标；Staff 基础 Trace **不得整体排除** |

共用 harness（`AgentExecutionContext`、`AgentToolInvoker`、`AgentModelTraceListener`）不等于业务适配层相同；禁止假设两端 Guard 类名/语义完全对等。

---

## D6：Trace 明细查询权限边界

**决策状态：ACCEPTED**  
**实现状态：批次 8/9 边界保持；Full Trace 详情增强未完成**

| 角色 | 边界 |
| --- | --- |
| SUPER_ADMIN | Ops **完整 Trace 明细**（增强后） |
| OPERATOR / AUDITOR | **不开放完整 Trace 明细**；其他既有观测权限**保持现状**（本决策不扩大、不缩小） |
| TENANT_ADMIN | **仅**查看**本租户** `obs_trace_hourly` 汇总（批次 9）；**不开放**租户 Trace 明细 |

补充约束（与批次 8/9 一致，不得放宽）：

1. 租户身份**只**从可信 JWT / 已验证登录上下文获取。  
2. 请求参数、Header、路由参数**不得**覆盖租户身份。  
3. 不允许通过 Trace ID 猜测或跨租户读取。  
4. TENANT_ADMIN 查询必须在 SQL/服务层强制本租户条件。  
5. 禁止复用 Ops Trace 明细接口给租户。

**不得扩大或缩小**现有权限范围。

---

## D7：Guard 观测范围

**决策状态：ACCEPTED（架构目标）**  
**实现状态：未完成**  
**源码接入：见下表**

| 目标 | 架构 | 源码接入 | 说明 |
| --- | --- | --- | --- |
| Patient Input Guard | 首期目标 | 接入点已确认（`PatientAssistantFacade` + `AssistantInputGuard`）；Harness 事件仍 **PENDING_VERIFICATION**（需旁路） | 旁路观测，不改业务结果 |
| Patient Reply Guard | 首期目标 | 接入点已确认（`AssistantReplyGuard`）；事件旁路 **PENDING_VERIFICATION** | 同上 |
| Staff Input Guard | **首期目标** | **PENDING_VERIFICATION**（当前无对等 `AssistantInputGuard`；是否映射既有检查点待核查） | 不得伪造；不得整体排除 Staff |
| Staff Reply Guard | **首期目标** | **PENDING_VERIFICATION**（现有 `StaffReplyStatusRule` 是否作为 Reply 观测点待核查） | 同上 |
| Tool Guard | 条件采集 | **PENDING_VERIFICATION** | **仅当**真实存在独立 Guard 决策或执行结果时采集；无则不造事件 |
| Output Guard | 条件采集 | **PENDING_VERIFICATION** | 同上；不得与 Reply 强行拆成假节点 |

禁止为补齐 Trace 树伪造 Guard 事件。

---

## D8：Streaming 事件策略

**决策状态：ACCEPTED**  
**实现状态：未完成（Snapshot 传播）**  
**源码接入：PENDING_VERIFICATION（跨线程 Snapshot；Sidecar 事件接线）**

- 复用现有 `MODEL_RESPONSE`、`SSE_CLOSED`、`EXECUTION_COMPLETED`、`EXECUTION_FAILED` 等。  
- Snapshot 传播上下文；丢失记 `CONTEXT_LOST`。  
- **不新增**同义 `STREAMING_COMPLETED` / `STREAMING_ABORTED` 事件。  
- 不改变现有 Streaming 业务语义。

### Streaming 生命周期（须按真实事件语义判定）

| 情形 | 要求 |
| --- | --- |
| 正常结束 | 依据真实完成类证据（如模型 `MODEL_RESPONSE` + 执行 `EXECUTION_COMPLETED` 等），不得单凭连接关闭推断 |
| 异常结束 | 依据错误/失败类证据（如 `MODEL_ERROR`、`EXECUTION_FAILED`） |
| 超时 | 依据超时类关闭/中止证据（如 `SSE_TIMEOUT` / 对应 abort） |
| 用户或业务取消 | 依据取消/client-gone 类证据（如 abortive `SSE_CLOSED` + `CLIENT_GONE` 等） |
| Snapshot 上下文丢失 | 记 `CONTEXT_LOST`；不得伪造 Span/事件补齐 |

**禁止**把 SSE 连接关闭**一律**解释为正常执行完成。`SSE_CLOSED` 的 `closeReason` 等字段必须参与语义判断（abortive vs 正常收尾）。

所有尚未完成的 Sidecar Streaming/相关事件接线继续标记 **PENDING_VERIFICATION**。

---

## D9：`detail_sampled` 兼容策略

**决策状态：ACCEPTED**  
**实现状态：查询门闸改造未完成**

- 保留历史字段与历史含义。  
- 新增独立完整性字段。  
- Ops 明细查询不得只依赖 `detail_sampled`。  
- 是否删除该字段及兼容期 → 后续独立 ADR。  
- 不自动修改历史数据；历史不自动 COMPLETE。

---

## D10：`sequence_no`

**决策状态：ACCEPTED**  
**实现状态：不适用（首期不加列）**

- 首期不增加 `sequence_no`。  
- 排序用已有时间字段与 `span_id`；不假装严格全局事件序。  
- 若后续审计要求严格顺序，再独立评估 DDL。

---

## D11：队列容量及性能门槛

**决策状态：ACCEPTED（原则）**  
**实现状态：数字未冻结；压测未完成**

- 队列容量、丢弃率、业务线程观测耗时等**性能参数以真实压测为准**，本 ADR **不冻结**具体数字。  
- 压测须覆盖：正常 / 峰值 / 突发 / 队满 / DB 不可用 / Shutdown / 持续积压 / 观测额外耗时。  
- 分别衡量：入队成功率、明细持久化成功率、Trace 完整率、丢弃率、队列最大深度、业务线程耗时。  
- 首期可靠性手段仍为有界内存方案 A；**不引入** WAL/Spool / Kafka。

---

## 首期范围汇总（修订后）

| 能力 | 架构范围 | 决策 | 实现 | 源码接入 |
| --- | --- | --- | --- | --- |
| 成功/失败全量尝试采集 | 支持 | ACCEPTED | 未完成 | — |
| 统一观测内核 | 支持 | ACCEPTED (D5) | 部分已有 | — |
| Patient Full Trace | 首期目标 | ACCEPTED | 未完成 | 部分 PENDING_VERIFICATION |
| Staff 基础 Trace | **首期目标，不得排除** | ACCEPTED (D5) | 未完成 | PENDING_VERIFICATION |
| Agent / Model / Tool Span | 支持 | ACCEPTED | 未完成 | PENDING_VERIFICATION |
| Patient Input/Reply Guard | 首期目标 | ACCEPTED (D7) | 未完成 | 旁路 PENDING_VERIFICATION |
| Staff Input/Reply Guard | **首期目标** | ACCEPTED (D7) | 未完成 | **PENDING_VERIFICATION** |
| Tool / Output Guard | 仅真实独立决策时 | ACCEPTED (D7) | 未完成 | PENDING_VERIFICATION |
| Streaming Snapshot | 支持 | ACCEPTED | 未完成 | PENDING_VERIFICATION |
| 内存 Completeness Ledger | 支持 | ACCEPTED (D3) | 未完成 | — |
| WAL/Spool | 首期不引入 | ACCEPTED 边界 | 不实施 | — |
| Trace 明细权限不扩大 | SUPER_ADMIN 明细；OPERATOR/AUDITOR 不开放完整明细且其它既有权限保持现状；租户仅本租户 hourly | ACCEPTED (D6) | 保持 | — |
| Token total 合成 | 不做 | ACCEPTED (D4) | 保持现网 | — |
| sequence_no | 首期不加 | ACCEPTED (D10) | — | — |
| 队列/性能数字 | 压测后定 | ACCEPTED (D11) | 未压测 | — |

### 三态区分（强制）

1. **架构目标已确认** → D1～D11 ACCEPTED。  
2. **源码接入待核查** → PENDING_VERIFICATION。  
3. **实际实现尚未完成** → 上表「实现」列。

---

## 风险与依赖（不关闭历史项）

| 风险 | 等级 | 说明 | 是否关闭 |
| --- | --- | --- | --- |
| 内存 Ledger 重启 → UNKNOWN | 中 | 已接受边界 | 保持 |
| 全量导致队列压力 | 高 | D11 压测后定容 | 保持 |
| Streaming Snapshot 丢失 | 高 | CONTEXT_LOST | 保持 |
| Guard 旁路误改业务 | 高 | 接线验收 | 保持 |
| Staff Guard 接入不明 | 中 | PENDING_VERIFICATION | **不关闭** |
| Tool/Output 是否独立 Guard | 中 | 仅真实存在时采集 | **不关闭** |
| 真实压测未完成 | 高 | 阻塞容量冻结与上线 | 保持 |

---

## 实施阶段建议（仍非授权）

Phase 3-A … 3-H 顺序建议见设计 v0.2；**任一阶段须另行授权**。

| 项 | 状态 |
| --- | --- |
| Phase 3-A | **NOT AUTHORIZED** |
| 本 ADR 文档 | **ADR_DRAFT** |

---

## 一致性检查

| 检查 | 结果 |
| --- | --- |
| Phase 1 FROZEN | 不冲突（旁路） |
| Phase 2 已签收 | 不冲突 |
| 批次 1～9 | 不扩大租户 Trace |
| TerminalStatusCalculator | 不改语义 |
| Token / WAL / 权限 / detail_sampled / Streaming / sequence_no | 与本轮「保持不变」一致 |
| D1～D11 | 全部 ACCEPTED（架构）；实现未完成 |

### 源码差异（记录，不改生产）

1. 生产仍 `NeverSampleSuccessDetails`。  
2. Sidecar 未消费 `TOOL_CALL_STARTED` / `SSE_CLOSED`。  
3. Patient Guard 无 Harness 事件；Staff 无对等 Input/Reply Guard 类 → **PENDING_VERIFICATION**。  
4. 无 `STREAMING_*` 同名事件（按 D8 不新增）。  
5. 头表尚无 completeness 列（设计建议，未 DDL）。

---

## 禁止与停止

- 不重新征求 D1～D11 确认。  
- 不修改生产代码 / 测试 / Schema / DDL / DML。  
- **不启动 Phase 3-A**。  
- 不改变 Phase 1/2 契约。  
- 不擅自关闭历史 Warning / Deferred 实现项。

**停止。** 等待最终架构评审。
