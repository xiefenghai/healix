# Healix AI Observability Phase 3 — Full Trace 全量链路观测架构设计 v0.2

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_DESIGN` |
| 版本 | **v0.2** |
| 日期 | 2026-12-04 |
| 阶段状态 | **DESIGN DRAFT** |
| 当前授权 | **仅架构设计，不包含编码实施** |
| 相对 v0.1 | 补足完整性判定、可靠性边界、并行 Tool、真实事件接入点、`detail_sampled` 兼容；**不推翻** v0.1 已确认方向 |
| 采集策略 | 成功全量 + 失败全量（禁止成功路径哈希/随机采样） |
| 基线 | 批次 1～9；设计稿 v0.2.2；Phase 1 FROZEN；Phase 2-B/C/D/E |
| 明确不做 | 改生产代码；执行 DDL/DML；改 Prompt/Guard/Tool 业务语义；改 Phase 1/2；提前编码；擅自定 Token ADR；擅自启用 WAL |

本文不是签收，也不是实施授权。配套评审记录：`HEALIX_AI_FULL_TRACE_ARCHITECTURE_REVIEW_V02.md`。

---

## 0. 建设目标与不变方向（继承 v0.1）

将平台升级为完整 Agent 执行链路观测：真实 Span 树、Guard、Streaming、终态与**可证明的**完整性；观测失败不改变业务结果；不存 Prompt/思维链/健康原文。

**全量 = 不主动采样省略**，**不承诺**有界内存在任意故障下物理零丢失（见 §8）。

复用 ObservationKernel / Pipeline / Sidecar / Writer / 批次 8·9；不建第二套内核；不业务直写观测库。

---

## 1. 当前采集链路源码盘点（继承并加固）

### 1.1 组件（已落地）

| 组件 | 路径 | 现状 |
| --- | --- | --- |
| `ObservationKernel` | `health-agent/.../observation/ObservationKernel.java` | 三队列 + 暂存 + 双闸门 + 300s |
| `ObservationLimits` | 同包 | SAMPLE=3072 / CORE=768 / KEEP=256；STAGING=4096；STATE=16384 |
| `ObservationPipeline` | `health-app/.../obs/ObservationPipeline.java` | offer* / tick |
| `ObservationSidecar` | `.../obs/sidecar/ObservationSidecar.java` | 白名单事件 → 缓冲 → 入队 |
| `ObservationRuntime` | 同包 | 生产硬编码 `NeverSampleSuccessDetails` |
| `ObsCoreTxnWriter` | `.../obs/core/` | lookup + header + hourly 同事务 |
| `ObsDetailBatchWriter` | `.../obs/detail/` | **仅头 COMMITTED 后**写明细 |
| `AgentExecutionContext` | harness | ThreadLocal + REGISTRY；`beginToolCall` / `completeToolCall` |
| `AgentModelTraceListener` | harness | `current()==null` 静默丢弃 |
| `TerminalStatusCalculator` | `.../observation/TerminalStatusCalculator.java` | 纯函数；终态 SUCCESS/FAILED/BLOCKED/DEGRADED/ABORTED |
| 批次 8 / 9 | Ops / Tenant API | 无父子平铺；租户仅 hourly |

### 1.2 生产能力对照（同 v0.1）

成功明细关闭；无 Span 写入；Guard 未进观测；Streaming 易丢 TL；详情 API 在 `detail_sampled=false` 时不加载明细。

### 1.3 Sidecar 白名单

消费：`REQUEST_RECEIVED`、`MODEL_*`、`TOOL_CALL_COMPLETED|FAILED|REJECTED`、`EXECUTION_*`。  
**不消费**：`TOOL_CALL_STARTED`、`SSE_CLOSED`、`BUDGET_*`、Guard 类（尚不存在 Harness 事件名）。

---

## 2. DDL 差异与最小增量（设计稿，不执行）

### 2.1 已有

`obs_agent_span`：`span_id`、`parent_span_id`、`span_type`、生命周期字段。  
Model/Tool/Event/Error：可空 `span_id`。分区与归属规则不变。

### 2.2 建议增量（评审后另授权）

| 缺口 | 建议 |
| --- | --- |
| Trace 完整性主状态 | `obs_agent_trace.completeness_status`：`COMPLETE\|PARTIAL\|UNKNOWN` |
| 不完整原因位图/集合 | `completeness_reasons`：`VARCHAR`/`JSON`，可多值（`MISSING_DETAIL,CONTEXT_LOST,...`） |
| 埋点版本 | `instrumentation_version` |
| `sequence_no` | **可选**；首期用 `start_time` |
| 预期事件账本 | **优先进程内**（§8.0）；是否落库为独立 ADR |

历史行：新列默认 `UNKNOWN` + 原因 `LEGACY`（或空原因），**永不自动升级为 COMPLETE**。

```sql
-- 仅设计；禁止本阶段执行
ALTER TABLE obs_agent_trace
  ADD COLUMN completeness_status VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN'
    COMMENT 'COMPLETE|PARTIAL|UNKNOWN' AFTER detail_sampled,
  ADD COLUMN completeness_reasons VARCHAR(256) NULL
    COMMENT '逗号分隔原因码，可多值' AFTER completeness_status,
  ADD COLUMN instrumentation_version VARCHAR(32) NULL
    AFTER completeness_reasons;
```

---

## 3. 目标架构（同 v0.1）

业务 → `AgentExecutionContext` → `TraceContext` / `TraceScopeManager` → Span/Guard → Sidecar → Pipeline → Attribution → CoreWriter → DetailWriter → `obs_*` → Ops（完整树）/ Tenant（仅 hourly）。

约束不变：隔离、显式传播、观测不阻塞业务无限等待、不改已签收契约。

---

## 4. Trace / Span 模型（同 v0.1，终态对齐补充）

### 4.1 持久化终态与 `TerminalStatusCalculator`

**持久化头 `status` 必须以观测纯函数 `TerminalStatusCalculator.decide(TerminalStatusFlags)` 的输出为准**（现网：`SUCCESS` / `FAILED` / `BLOCKED` / `DEGRADED` / `ABORTED`）。

| 设计讨论用语 | 映射 |
| --- | --- |
| RUNNING | **仅内存 Scope**，不落库为头状态 |
| REJECTED / TIMEOUT / UNKNOWN（设计口语） | 映射到现网 ABORTED/FAILED/BLOCKED 等；**禁止**第二套互斥枚举写入 `obs_agent_trace.status` |

中间 Tool/Model 失败**不单独改写** Trace 终态（计算器注释已明确）。

### 4.2 Span 与父子

同 v0.1：父子仅来自 Scope；禁止时间推测；无 parent 则平铺。

### 4.3 TraceScopeManager API（同 v0.1）

`startSpan` / `endSpan` / `failSpan` / `currentSpanId` / `captureContext` / `restoreContext`；try/finally；无全局静态当前 Trace。

---

## 5. 上下文传播

### 5.1～5.5

继承 v0.1（Snapshot、Streaming 图、禁止唯一依赖 ThreadLocal）。

### 5.6 并行 Tool 上下文（v0.2 新增）

**现状核对**：`AgentToolInvoker` 在调用线程上 `beginToolCall`→`invoke`→`completeToolCall`，当前主路径偏同步；但 Virtual Thread / 未来并行不得用**单一 ThreadLocal「当前 Span」指针**管理全部并行生命周期。

#### 规则

1. **分叉前**：父任务 `capture()` 快照，快照内含**同一** `parentSpanId`（分叉时的 current）。  
2. **每个 Tool**：独立 `SpanHandle`（独立 `spanId`）；`startSpan(TOOL)` 时 parent 固定为分叉捕获的 parent，不读其它子任务的 current。  
3. **子任务**：入口 `restore(snapshotWithOwnSpan)`；生命周期与兄弟任务隔离；finally 恢复进入前上下文。  
4. **禁止**：子任务写回共享 ThreadLocal 覆盖兄弟的 currentSpan。  
5. **父 Span**：在全部子 Handle 结束后（成功/失败/取消）再 `endSpan(parent)`；收敛用显式 join/计数，不用「最后一个写 TL 的子任务」。  
6. **异常/超时/取消**：对未闭合 Handle 调 `failSpan`；账本记 `SPAN_NOT_CLOSED` 直至强制关闭；丢弃的旁路事件带 `traceId`（见 §8.0）。

#### 时序图

```mermaid
sequenceDiagram
  participant P as 父执行（Scope）
  participant S as TraceScopeManager
  participant T1 as Tool 任务 1
  participant T2 as Tool 任务 2
  participant Side as Sidecar

  P->>S: current = AGENT/MODEL parent
  P->>S: snap = capture(parentSpanId=P)
  par 并行
    P->>T1: submit(snap)
    T1->>S: restore(snap); h1=startSpan(TOOL) parent=P
    T1->>Side: TOOL_CALL_STARTED (spanId=h1)
    T1->>Side: TOOL_CALL_COMPLETED/FAILED
    T1->>S: endSpan(h1); finally restore
  and
    P->>T2: submit(snap)
    T2->>S: restore(snap); h2=startSpan(TOOL) parent=P
    T2->>Side: TOOL_CALL_STARTED (spanId=h2)
    T2->>Side: TOOL_CALL_COMPLETED/FAILED
    T2->>S: endSpan(h2); finally restore
  end
  P->>S: join h1,h2 后 endSpan(parent) 或继续下一阶段
```

若业务实际串行：仍使用独立 Handle，只是不并行提交；规则相同。

---

## 6. Model / Tool 生命周期（同 v0.1）

Token 双夹具 + 生产 total/complete 固定空/false → **独立 ADR，本次不决定**。  
扩展消费 `TOOL_CALL_STARTED` 以获真实 start；无 start 禁止伪造。

---

## 7. Guard 与真实事件接入点盘点（v0.2）

### 7.1 原则

只记录**源码已确认**的位置；名称不存在则标「待盘点 / 需新增旁路」，**不虚构类名**。旁路不得改变业务语义。

### 7.2 事件接入表

| 目标观测事件 | 生产位置（已核对） | 触发时机 | 现成回调/日志 | 是否需新增旁路 | 是否改业务语义 |
| --- | --- | --- | --- | --- | --- |
| `TOOL_CALL_STARTED` | `AgentExecutionContext.beginToolCall`（约 L749–765）；由 `AgentToolInvoker` 在 `invoke` 前调用（约 L233–234） | Tool 取得启动许可后、方法 invoke 前 | **已有** `AgentExecutionLog.info("TOOL_CALL_STARTED")` | Sidecar **扩白名单**即可；Span 需在此绑定 `spanId` | 否（只扩观测消费） |
| `TOOL_CALL_COMPLETED` | `AgentExecutionContext.completeToolCall`（约 L833–837，status 非 FAILED/ERROR） | Tool 正常返回 | **已有**；Sidecar **已消费** | 关联 `spanId`/账本 | 否 |
| `TOOL_CALL_FAILED` | 同上，status 为 FAILED/ERROR；另 `AgentToolInvoker` L282 `AgentExecutionLog.diag("TOOL_CALL_FAILED")`（诊断，非主路径状态事件） | 执行抛错/中止 | **已有**主事件；Sidecar **已消费** `TOOL_CALL_FAILED` | 同左 | 否 |
| `TOOL_CALL_REJECTED` | `recordToolRejected`（约 L861） | 预算/拒绝未执行 | **已有**；Sidecar **已消费** | 可记 GUARD/权限类 Event 或 Tool 拒绝 Span | 否 |
| `INPUT_GUARD` | `PatientAssistantFacade`：`inputGuard.check(content)`（约 L276–308） | `open` 后、ReAct 前 | **无** Harness 事件；仅改消息 BLOCKED + audit + `close(... EARLY_RETURN)` | **需新增**旁路观测事件（建议在 check 返回后、改业务状态旁） | **禁止**改变 check 结果 |
| `REPLY_GUARD` | `PatientAssistantFacade`：`replyGuard.validate(...)`（约 L364–384）；实现 `AssistantReplyGuard`（`SafetyValidator`+禁词） | 草稿产生后、落库/推送前 | **无** Harness 事件 | **需新增**旁路 | **禁止**改变 validate 结果 |
| `TOOL_GUARD` | **源码中无**名为 TOOL_GUARD 的类/事件 | — | 无 | **待进一步盘点**：是否用 `recordToolRejected` / `PlannerChatModelGuard`（`TOOL_REQUEST_REJECTED` L126）/ `AiUsageGuard` 配额 映射；未确认前不虚构 | 若接线仅旁路 |
| `OUTPUT_GUARD` | **无**独立 OUTPUT_GUARD；输出侧主要为 `AssistantReplyGuard` | — | 无 | **待盘点**：是否与 REPLY_GUARD 合并为同一观测类型 | 同左 |
| `STREAMING_COMPLETED` | **无**此 Harness 事件名。接近点：`LlmClient` 流式 `StreamingResponseHandler.onComplete`（约 L179–188）→ 随后 harness `recordModelResponse`→`MODEL_RESPONSE`；业务侧 SSE 正常结束走 `exec.close`→`EXECUTION_COMPLETED` | 流式模型完成 / 执行收尾 | 有 `onComplete` 与 `MODEL_RESPONSE` / `EXECUTION_COMPLETED` | 观测可用现有 `MODEL_RESPONSE`+终态；若需独立名则**新增旁路别名**（ADR） | 否 |
| `STREAMING_ABORTED` | **无**此名。接近点：`AgentExecutionContext.markClientGoneUnlocked`→`SSE_CLOSED`（约 L483–491）；`PatientAssistantFacade`/`StaffAgentGateway` close `CLIENT_GONE`/`SSE_TIMEOUT` | 客户端断开/SSE 超时 | **已有** `SSE_CLOSED`；Sidecar **未消费** | Sidecar 扩白名单 + 完整性原因 `CONTEXT_LOST`/`PARTIAL`；可选别名 STREAMING_ABORTED | 否 |

### 7.3 Guard 接线原则（不变）

- 记录类型、是否拦截、分类、时间、trace/span。  
- 禁止完整输入/健康原文/规则全文。  
- 禁止由终态反推 Guard。  
- Staff 路径无对等 Input/Reply Guard 时标「Staff：待盘点」，不强行套 Patient 类名。

---

## 8. 全量采集、完整性判定与可靠性（v0.2 重写核心）

### 8.0 Trace 级预期事件账本（Completeness Ledger）

完整性**不能**用「库里已有 Span 行数」推断。必须维护 **Trace 级预期 ↔ 证据** 账本（首期：**进程内**，与 TraceBuffer/状态窗同寿；是否持久化为 ADR）。

#### 8.0.1 登记时机

| 动作 | 账本 |
| --- | --- |
| `startSpan` | `expect(spanId, CLOSE)`；类型计数 +1 |
| `endSpan` / `failSpan` | `evidence(spanId, CLOSED)` |
| Model 开始 | `expect(modelCallId, TERMINAL)` |
| Model 终态事件入队成功 | `evidence(modelCallId, ENQUEUED)` |
| Tool STARTED | `expect(toolCallId, TERMINAL)` |
| Tool COMPLETED/FAILED/REJECTED 入队成功 | `evidence(toolCallId, ENQUEUED)` |
| Guard 旁路发出 | `expect(guardEventId, ENQUEUED)` → 入队成功则 evidence |
| Core offer 成功 | `evidence(trace, CORE_ENQUEUED)` |
| Core COMMITTED | `evidence(trace, HEADER_COMMITTED)`；进入 **DETAILS_PENDING** |
| 每条明细 insert 成功/失败 | `evidence(detailId, WRITTEN\|WRITE_FAILED)` |
| 队列丢弃 | `evidence(traceId, DROPPED, reason)`（丢弃路径必须带 traceId；无 traceId 只计进程级） |

#### 8.0.2 与异步写入的关系

1. Header COMMITTED 后明细仍可在批写中 → 主状态保持 **`PARTIAL`（或过渡 `UNKNOWN`+原因 `DETAILS_PENDING`）**，**不得**标 COMPLETE。  
2. 批写回调/tick 在该 Trace 的「预期明细集」全部终态（WRITTEN 或明确失败/丢弃）后，运行 **completeness reconcile**。  
3. reconcile 仅当：Header_COMMITTED ∧ 所有 expect 均有对应 evidence ∧ 无未闭合 Span ∧ 无 DROP/WRITE_FAIL/CONTEXT_LOST → 才可 `COMPLETE`。  
4. 300s 状态窗/shutdown 到期仍有未完成 expect → `PARTIAL` + 相应原因；**之后不自动变 COMPLETE**。

#### 8.0.3 丢弃归属

队满/暂存溢出/关闸丢弃时，payload 必须含 `traceId`（及可能的 `detailId`）。计数：`dropped{reason,traceId}` 聚合到该 Trace 账本。无法归属的计入进程 `dropped_orphan`，相关开放 Trace 标 `PARTIAL`+`UNKNOWN_LOSS`（若可关联时间窗）。

#### 8.0.4 防重复计数

- 账本键：`(traceId, kind, id)`；同一 evidence 幂等（第二次忽略）。  
- DB：延续 1062 / Model `ON DUPLICATE`（null 不擦除）。  
- 重试入队不增加 expect；只允许补 evidence。

#### 8.0.5 COMPLETE 必要证据（清单）

**同时满足**才允许 COMPLETE：

1. Core Header 已 COMMITTED；  
2. 根 AGENT Span 已 CLOSED；  
3. 账本中每个 expect 均有成功 WRITTEN（或显式「无需落库」且已 ENQUEUED 并确认批写成功——实施期定义）；  
4. 无 `SPAN_NOT_CLOSED`；  
5. 无该 Trace 的 DROP / WRITE_FAILED / CONTEXT_LOST；  
6. `instrumentationVersion` 已知且规则集完整。  

缺任一项 → 不得 COMPLETE。

### 8.1 不可能三角（重申）

全量语义、业务零阻塞、故障零丢失 → **不能无条件同时保证**。全量 = 不主动采样。

### 8.2 方案比较（同 v0.1）

首期 **A 有界内存增强**；B WAL 仅评估；C MQ 不引入。

### 8.3 完整性状态模型（v0.2 修订）

#### 主状态（单选）

| 主状态 | 含义 |
| --- | --- |
| `COMPLETE` | 满足 §8.0.5 |
| `PARTIAL` | 头或部份证据在，但 expect 未齐或有失败/丢弃/未闭合 |
| `UNKNOWN` | 无法判定（含历史未接线数据、账本已驱逐、观测关闭期） |

#### 原因标记（可多选，并存）

`MISSING_DETAIL` · `CONTEXT_LOST` · `WRITE_FAILED` · `SPAN_NOT_CLOSED` · `QUEUE_DROPPED` · `DETAILS_PENDING` · `CORE_FAILED` · `LEGACY` · `SHUTDOWN_DISCARD` …

UI/API：`completenessStatus` + `completenessReasons[]`。

#### 历史数据

- 新规则**不回刷**历史行为。  
- 历史 Trace：**不得**自动升级为 COMPLETE。  
- 默认 `UNKNOWN` + `LEGACY`（或仅 UNKNOWN）。

### 8.4 方案 A：有界队列可靠性细则（v0.2）

#### 容量计算依据

现网：`SAMPLE=3072`、`CORE=768`、`KEEP=256`（按「成功少明细」）。全量后明细速率 ≈ \(R\times(S+M+T+E)\)（§8.5）。

建议：

\[
C_{detail} \ge \lambda_{detail,peak} \times T_{drain} \times SF
\]

\(T_{drain}\)：最坏批写耗时；\(SF\)：突发安全系数（建议 ≥2）。CORE 仍按终态头速率。具体数字 **压测后**写入实施 ADR，本文不拍脑袋改常量。

#### 峰值与突发

验收场景须含：峰值 QPS、突发 3～5× 持续数秒、大 Trace（多 Tool）、DB 变慢。

#### 队列满

- 请求线程：`offer` 超时 0，**立即返回**；业务继续。  
- 记进程计数 + **Trace 账本 DROP**。  
- 不阻塞等待；不无限扩容内存。

#### DB 不可用

- Core 事务失败：不写明细；清暂存；账本 `WRITE_FAILED`/`CORE_FAILED`；头不补。  
- 明细失败：头保留；账本 `WRITE_FAILED`；不回滚头。

#### Shutdown

继承 v0.2.2：未写入暂存丢弃、不补头；原因 `SHUTDOWN_DISCARD`；开放 Trace → PARTIAL。

#### 业务线程耗时上限

观测旁路上限目标：**微秒～低毫秒**（生成 id、入队、账本更新）。禁止在请求线程同步等 DB。超限只计 `obs_overhead_warn`，不反向拖垮业务 SLA（具体阈值实施期定）。

#### 压测与丢弃率验收（建议门槛，评审可调）

| 指标 | 建议 |
| --- | --- |
| 正常负载丢弃率 | ≈ 0（除注入故障） |
| 峰值下 CORE 丢弃 | 有预算上限（如 <0.1%）并告警 |
| 明细丢弃 | 必须反映到 Trace `PARTIAL`+`QUEUE_DROPPED` |
| COMPLETE 误报 | **0**（不完整却标 COMPLETE） |
| 业务 P99 增量 | 观测引入后增幅有界（压测给数） |

### 8.5 容量与成本公式（同 v0.1）

\(\lambda_{detail}\)、磁盘估算方法保留；成功全量使成功路径明细从 ~0 升至全量。

### 8.6 Core Header 与 Detail 次序（检查项）

1. 明细可先到 → **暂存**，头未提交不落库。  
2. 头 COMMITTED → 暂存晋升写库。  
3. 头丢弃/事务失败 → 暂存丢弃，不孤儿。  
4. 查询：DETAILS_PENDING 时树可能不齐，UI 显示「明细写入中/不完整」，禁止前端补齐。

### 8.7 重复事件与幂等

- 账本幂等键见 §8.0.4。  
- DB：lookup/header 冲突、Model upsert、明细 1062。  
- 重试不得双计 hourly（已有 ALREADY_COMMITTED 不加小时）。

---

## 9. 隐私与权限（同 v0.1）

白名单/黑名单不变。SUPER_ADMIN 完整树；TENANT_ADMIN 仅批次 9；OPERATOR/AUDITOR 拒绝。

---

## 10. Phase 1 / Phase 2 兼容性（同 v0.1）

旁路观测；不改 Runtime / Tool / Guard 业务结果；批次 1～9 语义扩展不替换。

---

## 11. 查询 API、页面与 `detail_sampled` 兼容（v0.2）

### 11.1 Ops API / 页面

同 v0.1 布局；增加主状态 + 多原因展示；缺失节点不伪造。

### 11.2 `detail_sampled` 兼容策略（本次明确，废弃与否另 ADR）

| 规则 | 说明 |
| --- | --- |
| 历史含义不变 | 既有行仍表示「当时是否按成功采样策略置位」；NeverSample 时代多为 false |
| 不回写历史 | 不因新规则把旧行 `detail_sampled` 改 true，也不自动 COMPLETE |
| 新完整性独立 | 使用 `completeness_status` / `completeness_reasons`（或等价），**不** overload `detail_sampled` |
| Ops 读明细门闸 | **不得再仅以 `detail_sampled==true` 决定是否读取已存在明细**；改为：头存在则按 traceId+分区键查明细；若无行则空态；若有行则展示并标注完整性 |
| 新旧兼容 | 旧客户端可读原字段；新 UI 以完整性字段为准；文档标明 `detail_sampled` 仅历史兼容 |
| 是否废弃列 | **独立 ADR**，本次不决定 |

---

## 12. 测试矩阵（在 v0.1 上增加）

- 账本：expect/evidence 幂等；HEADER 后 DETAILS_PENDING；reconcile 后才 COMPLETE  
- 多原因并存  
- 并行 Tool：兄弟互不污染；父收敛  
- 队满丢弃归属到 Trace  
- 历史行不得被测成 COMPLETE  
- `detail_sampled=false` 但明细已存在时 API 仍可读明细  

其余同 v0.1 §12。

---

## 13. 建议实施分期（未授权，同 v0.1 顺序）

在序 1 中纳入 **Completeness Ledger**；序 6 落实方案 A 容量与丢弃归属；序 7 落实明细门闸与 `detail_sampled` 兼容。

---

## 14. Warning / Deferred（更新）

| ID | 项 | 说明 |
| --- | --- | --- |
| W1 | Token ADR | 本次不决定 |
| W2 | 终态口语映射 | 已约束以 `TerminalStatusCalculator` 为准 |
| W3 | `detail_sampled` 废弃 | 兼容策略已定；废弃另 ADR |
| W4 | 队列改容数字 | 压测后 ADR |
| W5 | Shutdown 丢弃 | 与零丢失互斥 |
| W6 | 2000ms flush | 不复活除非用户指定 |
| W7 | 采样哈希 | 全量下可关闭 |
| W8 | sequence_no | 可选 |
| W9 | TOOL_CALL_STARTED | 有日志；Sidecar 未消费 |
| W10 | 租户 Trace | 不做 |
| W11 | MQ | 不做 |
| W12 | TOOL_GUARD / OUTPUT_GUARD | **源码无独立事件；待盘点** |
| W13 | STREAMING_* 命名 | 无同名事件；用 SSE_CLOSED / MODEL_RESPONSE 等 |
| W14 | 账本是否落库 | 首期进程内；持久化 ADR |
| D1 | WAL/Spool | 仅评估，不擅自实施 |
| D2 | Staff Guard 对等物 | 待盘点 |

---

## 15. 交付勾选

| 交付物 | 位置 |
| --- | --- |
| 源码盘点 | §1、§7.2 |
| DDL 差异 | §2 |
| 完整性账本 | §8.0 |
| 状态模型 | §8.3 |
| 队列可靠性 | §8.4 |
| 并行 Tool | §5.6 |
| detail_sampled | §11.2 |
| 终态/次序/幂等 | §4.1、§8.6、§8.7 |
| 评审记录 | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_REVIEW_V02.md` |

---

## 16. 禁止事项

不改生产/测试代码；不改 Schema；不执行 DDL/DML；不改 Prompt/Tool/Guard 业务语义；不改 Phase 1/2；不编码实施；不擅自定 Token ADR；不擅自启用 WAL。

---

**状态**：DESIGN DRAFT **v0.2**。停止。等待架构评审与单独授权。

---

## 附录：ADR 索引（不修改上文设计正文）

| 文档 | 说明 |
| --- | --- |
| `docs/observability/HEALIX_AI_FULL_TRACE_ARCHITECTURE_ADR_V01.md` | Phase 3 Full Trace 架构决策记录 **ADR_DRAFT v0.1**；D1～D11 架构决策 **ACCEPTED**（≠已实现）；Phase 3-A **NOT AUTHORIZED** |
