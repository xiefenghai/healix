# Healix AI Full Trace 架构设计 — v0.1 → v0.2 修订评审记录

| 项 | 内容 |
| --- | --- |
| 文档 | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_REVIEW_V02` |
| 日期 | 2026-12-04 |
| 主设计 | `HEALIX_AI_FULL_TRACE_ARCHITECTURE_DESIGN.md` **v0.2** |
| 性质 | 修订说明 / 未决 / 风险；**非实施授权** |
| 范围 | 仅设计文档；未改生产代码、测试、Schema、DDL/DML |

---

## 1. 本轮修订摘要

| 主题 | v0.1 | v0.2 |
| --- | --- | --- |
| 完整性 | 单层枚举混用主状态与原因 | **主状态** COMPLETE/PARTIAL/UNKNOWN + **多选原因**；引入 **预期事件账本**；禁止用 Span 行数推断 COMPLETE |
| 可靠性 | 方案 A/B/C 比较 + 公式 | 方案 A 补充容量依据、峰值、队满、DB 不可用、Shutdown、业务耗时上限、丢弃率验收；明确全量≠零丢失 |
| 并行 Tool | 一句话 | 分叉快照、独立 Handle、禁止共享 TL 指针、父收敛、时序图 |
| 事件接入 | 原则性 Guard 描述 | **源码级接入表**（路径/时机/现成日志/是否旁路） |
| detail_sampled | 建议改门闸/重定义 | **历史含义不变**；新完整性独立字段；Ops **不再仅依赖**该字段读明细；废弃另 ADR |
| 终态 | 口语多状态 | **对齐** `TerminalStatusCalculator`；RUNNING 仅内存 |

未推翻：复用内核、全量不采样、显式 Snapshot、租户不开放 Trace、禁止 MQ、Token/WAL 不擅自决定。

---

## 2. 分项结论

### 2.1 完整性账本

- 进程内 expect/evidence；Header COMMITTED 后 `DETAILS_PENDING`；异步写完 reconcile。  
- 丢弃必须带 `traceId`。  
- 证据幂等，防重复计数。  
- **风险**：状态窗 300s / shutdown 驱逐账本后只能 UNKNOWN/PARTIAL，无法补 COMPLETE —— 可接受且符合「历史/过期不升级」。

### 2.2 状态模型

- 多原因并存已定。  
- 历史默认 UNKNOWN(+LEGACY)，不自动 COMPLETE。  
- **未决**：原因集合最终枚举列表；是否落库 `completeness_reasons` 格式（VARCHAR vs JSON）。

### 2.3 队列方案 A

- 公式与验收门槛为**建议值**，改容数字压测后 ADR。  
- WAL 仍评估项，**未授权实施**。

### 2.4 并行 Tool

- 设计不依赖「当前业务已并行」；`AgentToolInvoker` 主路径同步，但 VT/未来并行必须按 Handle 模型。  
- **风险**：若框架层并行且未传 Snapshot，仍会 CONTEXT_LOST —— 测试矩阵必覆盖。

### 2.5 事件接入盘点

| 事件 | 结论 |
| --- | --- |
| TOOL_CALL_STARTED/COMPLETED/FAILED/REJECTED | **已确认** Context/Invoker 日志；STARTED 待 Sidecar 消费 |
| INPUT_GUARD / REPLY_GUARD | **业务点确认**（PatientAssistantFacade）；**无** Harness 事件 → 需旁路 |
| TOOL_GUARD / OUTPUT_GUARD | **源码无独立名** → 待盘点 / 可能与 Rejected、ReplyGuard 合并 |
| STREAMING_COMPLETED/ABORTED | **无同名事件**；用 MODEL_RESPONSE、SSE_CLOSED、EXECUTION_* |
| Staff 侧 Input/Reply Guard | **待盘点** |

### 2.6 detail_sampled

兼容策略已写入设计 §11.2。是否 DROP 列 → **独立 ADR**。

### 2.7 同步检查项

| 检查 | 结论 |
| --- | --- |
| 终态 vs Calculator | 持久化 status 以 Calculator 为准 |
| Core vs Detail 次序 | 保持：暂存 → COMMITTED → 明细；PENDING 不标 COMPLETE |
| 幂等 | 账本键 + 既有 1062/upsert |
| 多原因 | reasons 数组 |
| 分区增量 | 建议头表三列；不改分区键 |
| Phase 1/2 | 旁路；Guard 接线不得改业务结果 |

---

## 3. 未决决策清单（需用户/评审拍板）

1. **Token 合成 ADR**（v0.2 vs v0.2.1 vs 维持生产 null total）。  
2. **是否启用 WAL/Spool（方案 B）** 及触发条件。  
3. **`detail_sampled` 是否废弃**（兼容期长度）。  
4. **Completeness Ledger 是否落库**（跨进程/重启后能否 COMPLETE）。  
5. **队列目标容量与丢弃率正式门槛**（压测后）。  
6. **TOOL_GUARD / OUTPUT_GUARD** 是否独立观测类型，或映射到现有 Rejected/ReplyGuard。  
7. **STREAMING_*** 是否引入别名事件，或仅文档映射现有事件。  
8. **`sequence_no` 是否 DDL**。  
9. **Staff 路径**安全观测对等范围。

---

## 4. 风险清单

| 风险 | 等级 | 缓解 |
| --- | --- | --- |
| 成功全量打满 SAMPLE/KEEP | 高 | 压测改容；丢弃可见+Trace 关联 |
| COMPLETE 误报 | 高 | 硬性证据清单；禁止行数推断 |
| Streaming TL 丢失 | 高 | Snapshot 强制传播；CONTEXT_LOST |
| Guard 旁路误改业务 | 中 | 只增观测事件；契约测试 |
| 账本仅内存 | 中 | 重启后 UNKNOWN；文档诚实 |
| 门闸改造读到敏感明细 | 中 | 继续 Redactor；权限 SUPER_ADMIN |
| 并行污染 | 中 | Handle 模型 + 测试 |

---

## 5. 对生产代码的影响

**本轮零影响。** 未修改 Java/Vue/SQL/库。

---

## 6. 建议的下一步（仍需单独授权）

1. 架构评审关闭 §3 未决项（至少 Token、Ledger 持久化、队列门槛）。  
2. 授权后方可进入编码批次（建议仍按设计 §13 分期）。  
3. 不自动开工。

---

**停止。** 等待用户架构评审与单独授权。
