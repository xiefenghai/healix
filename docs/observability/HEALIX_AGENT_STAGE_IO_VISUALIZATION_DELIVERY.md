# Healix Agent 全链路 I/O 可视化 — 交付说明

| 项 | 内容 |
| --- | --- |
| 日期 | 2026-12-05 |
| 范围 | Patient Agent 节点真实 I/O 采集 + Ops 查询/详情页 |
| Full Trace 契约 | **未改** CompletenessLedger / D13 状态机；Stage I/O 为旁路通道 |

## 1. 修改文件清单

### health-agent
- `observation/stageio/*`：`AgentStage` / `IoCaptureLevel` / `AgentStageIo` / `AgentStageIoRecord` / `StageIoPayloads` 等
- `PatientAssistantFacade`：INPUT / OUTPUT / SSE 事件采集 + Trace 钉扎
- `PatientReActRunner`：PLANNER / PREFETCH / EVIDENCE_SET / MODEL_INPUT / MODEL_OUTPUT / 门闩 FALLBACK
- `PatientReplyFinalizer`：GUARD / VALIDATOR / FINALIZER / FALLBACK

### health-app
- `obs/stageio/*`：存储、脱敏、异步写入、查询
- `OpsAiObsController`：`/traces/{id}/stages`、`/stages/{spanId}`
- `schema.sql`：`obs_agent_stage_io`
- `application.yml` / `application-dev.yml`：`healix.obs.stage-io.*`

### frontend-admin
- `AiObsTraceDetailView.vue`：节点时间线 + Input/Output JSON + 复制

## 2. 数据模型

表 `obs_agent_stage_io`（独立大载荷表，不扩 `obs_agent_span.attributes`）：

- 关联：`trace_id` + `span_id`（复用现有 Harness TraceId）
- 字段：stage / status / reason_code / started_at / finished_at / duration_ms
- 载荷：`input_payload` / `output_payload`（MEDIUMTEXT JSON）
- 元数据：payload_type/version、sensitivity_level、redaction_status、capture_status

## 3. 节点接入点

| 节点 | 接入位置 | Input 要点 | Output 要点 |
| --- | --- | --- | --- |
| INPUT | Facade exec open 后 | 用户原文、身份、session、channel | accepted |
| PLANNER | `planAndPrefetch` | userMessage / topic / inCare | understanding + plan |
| PREFETCH | 同上末尾 | prefetchTools | queryFailures / toolTrace |
| EVIDENCE_SET | mount 后 / 门闩阻断 | plan | 真实 EvidenceSet 投影 |
| MODEL_INPUT | `handle()` 前 | 实际 envelope（标明 sent） | note |
| MODEL_OUTPUT | `handle()` 后 | rawModelResponse | draft / draftOrigin / modelUsed |
| GUARD | Finalizer | draft 长度 | outcome / safetyAction / text |
| VALIDATOR | Finalizer | draft + EvidenceSet + identity | outcome / failureCodes / claimDetails |
| FINALIZER | Finalizer 各出口 | reason | FinalReply 全字段 |
| FALLBACK | Finalizer / degrade | triggered + 授权事实 | fallbackText 或 SKIPPED 原因 |
| OUTPUT | Facade 收尾 | channel / sse 计数 | 最终可见文本 + sseEvents |

未发生的节点不伪造；FALLBACK 未触发记 `SKIPPED`。

## 4. 采集 Profile

`healix.obs.stage-io.capture-level`：

| 值 | 行为 |
| --- | --- |
| OFF | 不采集 |
| METADATA | 仅元数据；载荷 `NOT_CAPTURED` |
| REDACTED_DETAIL | 脱敏真实 I/O（dev 默认） |
| FULL_DETAIL | 更完整内部诊断（仍剥密钥） |

Trace 创建时 `pinLevelForCurrentTrace()` 钉扎；中途改配置不影响在途 Trace。

与 D13 `CollectionProfile` **正交**，不进入 CompletenessLedger Expect。

## 5. 后端接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/ops/v1/ai-obs/traces` | 既有列表 |
| GET | `/api/ops/v1/ai-obs/traces/{traceId}` | 既有 Trace 头/Span/Model… |
| GET | `/api/ops/v1/ai-obs/traces/{traceId}/stages` | **节点时间线** |
| GET | `/api/ops/v1/ai-obs/traces/{traceId}/stages/{spanId}` | **节点 I/O 详情** |

均 `OpsSecurity.requireSuperAdmin()`。

## 6. 前端

Ops → AI 观测 → Trace 详情：

- 节点时间线表格（点击行加载详情）
- Input / Output 格式化 JSON
- 复制 Input / Output
- 与既有 Span/Model/Tool Tab 并存；即使 `detailSampled=false` 仍可看 Stage I/O

## 7. 测试结果

```bash
cd backend && mvn -pl health-agent,health-app -am test \
  -Dtest=AgentStageIoTest,StageIoRedactorTest,PatientReplyFinalizerTest,PatientReActRunnerEvidenceGateTest,PatientReActRunnerD4FlagTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

- `AgentStageIoTest`：OFF / METADATA / 钉扎 / sink 爆炸不抛 — PASS  
- `StageIoRedactorTest`：密钥剥离 / 约数截断 — PASS  
- Evidence Gate / Finalizer 既有回归 — PASS  

### 真实链路（非 Mock）

本地 `dev` + 真 MySQL + DeepSeek，端口 8081：

- TraceId 例：`57d5b6675cf24f238c2f8b53ead96026`
- 落库 11 节点：INPUT → PLANNER → PREFETCH → EVIDENCE_SET → MODEL_INPUT → MODEL_OUTPUT → GUARD → VALIDATOR(PASS) → FINALIZER → FALLBACK(SKIPPED) → OUTPUT

## 8. Mock vs 真实边界

| 覆盖 | 方式 |
| --- | --- |
| Profile / 钉扎 / 脱敏 / 采集失败不抛 | 单测 |
| 节点写入与真实对象快照 | 真实 C 端请求 + DB |
| Ops 权限 | 沿用 SUPER_ADMIN（接口层） |
| 前端联调 | 页面已接真实 API；需 Ops 登录后打开 Trace |

## 9. 未完成 / 警告

1. Validator **逐声明对照结构**目前以 `claimDetails` 字符串列表落库；结构化 ClaimCheck 记录可再增强。  
2. Staff / CARE_COPILOT 已接 Stage I/O（`StaffAgentGateway` INPUT/OUTPUT + `StaffReActRunner` PLANNER/PREFETCH/MODEL_*/GUARD/FALLBACK）；无 Evidence/Validator/Finalizer 节点（业务侧无对等物）。单测：`StaffReActRunnerStageIoTest`。  
3. 生产默认 `capture-level=OFF`；开启前需 Ops 权限与脱敏评审。  
4. 观测池 `autoCommit=false`：Stage I/O 写入已显式 `commit`。  
5. 异步写入下 `started_at` 相同的节点顺序以 DB `ORDER BY started_at, span_id` 为准。  
6. 租户页仍不展示 Trace 详情（设计隔离）。

## 10. 本地验收步骤

1. 确保表 `obs_agent_stage_io` 已建（`schema.sql` 或手工 DDL）。  
2. `healix.obs.stage-io.capture-level=REDACTED_DETAIL`（dev 已默认）。  
3. 发一条 C 端助手消息，从日志或 DB 取 `trace_id`。  
4. Ops 打开 `/ops/ai-obs/traces/{traceId}`，查看「节点时间线」与 Input/Output。  
