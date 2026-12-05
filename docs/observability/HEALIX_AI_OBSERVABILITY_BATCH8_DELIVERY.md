# Healix AI 链路观测 — 批次 8 交付报告

| 项 | 内容 |
| --- | --- |
| 批次 | 8 — Ops 查询 API 与观测页面 |
| 日期 | 2026-12-04 |
| 范围 | 只读查询 + Ops 前端；不改采集/写入/Schema |
| 验收建议 | **PASS WITH WARNINGS** |

---

## 1. 新增文件清单

### 后端

| 文件 | 说明 |
| --- | --- |
| `backend/health-app/src/main/java/com/healix/web/ops/OpsAiObsController.java` | `/api/ops/v1/ai-obs/**` 只读 API |
| `backend/health-app/src/main/java/com/healix/security/OpsSecurity.java` | `requireSuperAdmin()` |
| `backend/health-app/src/main/java/com/healix/obs/query/ObsOpsQueryService.java` | 查询编排与权限入口 |
| `backend/health-app/src/main/java/com/healix/obs/query/JdbcObsOpsRepository.java` | 观测库 JDBC 只读查询 |
| `backend/health-app/src/main/java/com/healix/obs/query/ObsOpsDtos.java` | 请求/响应 DTO（无 Prompt/peopleId） |
| `backend/health-app/src/main/java/com/healix/obs/query/ObsQueryLimits.java` | 时间窗与 pageSize 护栏 |
| `backend/health-app/src/test/java/com/healix/obs/query/ObsOpsQueryAuthTest.java` | SUPER_ADMIN 放行 / 其它角色拒绝 |
| `backend/health-app/src/test/java/com/healix/obs/query/ObsQueryLimitsTest.java` | 范围与分页上限 |
| `backend/health-app/src/test/java/com/healix/obs/query/ObsOpsPrivacyDtoTest.java` | DTO 敏感字段名排查 |

### 前端

| 文件 | 说明 |
| --- | --- |
| `frontend-admin/src/portals/ops/ai-obs/AiObsOverviewView.vue` | 运行总览 |
| `frontend-admin/src/portals/ops/ai-obs/AiObsTracesView.vue` | 链路追踪列表 |
| `frontend-admin/src/portals/ops/ai-obs/AiObsTraceDetailView.vue` | Trace 详情（Tab） |
| `frontend-admin/src/portals/ops/ai-obs/AiObsAgentsView.vue` | Agent 分析 |
| `frontend-admin/src/portals/ops/ai-obs/AiObsToolsView.vue` | Tool 分析 |
| `frontend-admin/src/portals/ops/ai-obs/AiObsModelsView.vue` | 模型分析 |
| `frontend-admin/src/portals/ops/ai-obs/AiObsGuardsView.vue` | 安全拦截 |
| `frontend-admin/src/portals/ops/ai-obs/AiObsSettingsView.vue` | 观测配置（只读） |
| `frontend-admin/src/portals/ops/ai-obs/ObsRangeBar.vue` | 统一时间范围条 |
| `frontend-admin/src/portals/ops/ai-obs/obsTime.ts` | 时间/数字格式工具 |

---

## 2. 修改文件清单及理由

| 文件 | 理由 |
| --- | --- |
| `frontend-admin/src/portals/ops/OpsLayout.vue` | 一级菜单组「AI 链路观测」；仅 `isOpsSuperAdmin()` 可见 |
| `frontend-admin/src/router/index.ts` | 注册 `/ops/ai-obs/*` 子路由；`meta.opsRole=SUPER_ADMIN` + `beforeEach` 校验 |

未改动：批次 1～7 采集/队列/事务/脱敏/Sidecar/分区维护语义、Schema/索引、Prompt/Guard/Tool 业务逻辑、Phase 1 Runtime。

---

## 3. 菜单与路由结构

```
Ops（AdminShell / OpsLayout）
├── 平台
│   ├── /ops/tenants
│   ├── /ops/jobs
│   └── /ops/patients
└── AI 链路观测          ← 仅 SUPER_ADMIN 菜单
    ├── /ops/ai-obs/overview      运行总览
    ├── /ops/ai-obs/traces        链路追踪
    ├── /ops/ai-obs/traces/:id    Trace 详情
    ├── /ops/ai-obs/agents        Agent 分析
    ├── /ops/ai-obs/tools         Tool 分析
    ├── /ops/ai-obs/models        模型分析
    ├── /ops/ai-obs/guards        安全拦截
    └── /ops/ai-obs/settings      观测配置
```

路由守卫：`meta.opsRole === 'SUPER_ADMIN'`，否则重定向 `/ops/tenants`。菜单隐藏不替代后端校验。

---

## 4. 后端 API 清单及 DTO

基路径：`GET /api/ops/v1/ai-obs`  
Spring Security：`ROLE_OPS`；Service 入口再校验 `SUPER_ADMIN`。

| Method | Path | 说明 | 主要响应 |
| --- | --- | --- | --- |
| GET | `/overview?from&to` | 运行总览（小时汇总） | `OverviewResponse` |
| GET | `/traces?from&to&…` | Trace 列表分页 | `TraceListResponse` |
| GET | `/traces/{traceId}` | Trace 详情 | `TraceDetailResponse` |
| GET | `/agents?from&to` | Agent 分析 | `AgentAnalysisResponse` |
| GET | `/tools?from&to` | Tool 分析 | `ToolAnalysisResponse` |
| GET | `/models?from&to` | 模型分析 | `ModelAnalysisResponse` |
| GET | `/guards?from&to` | 安全拦截 | `SecurityResponse` |
| GET | `/settings` | 观测配置只读 | `SettingsResponse` |

DTO 定义见 `ObsOpsDtos`。列表筛选：`traceId / tenantId / agentType / status / hasError / page / pageSize`。

---

## 5. 权限校验与测试证据

实现：

1. `SecurityConfig`：`/api/ops/v1/**` → `ROLE_OPS`
2. 每个 Service 方法首行：`OpsSecurity.requireSuperAdmin()`
3. 前端：菜单 `isOpsSuperAdmin()` + 路由 `opsRole`

单元测试（`ObsOpsQueryAuthTest`，RequestContext stub，非真实 JWT）：

| 角色 | 结果 |
| --- | --- |
| SUPER_ADMIN | 允许 overview（采集关闭时返回空态说明） |
| OPERATOR | 403 |
| AUDITOR | 403 |
| TENANT_ADMIN（字面角色） | 403 |

---

## 6. 各页面功能及截图

| 页面 | 功能要点 |
| --- | --- |
| 运行总览 | 小时汇总 KPI、状态饼图、失败趋势（ECharts）、Agent 分布；口径标注 |
| 链路追踪 | 7 天窗、多条件过滤、分页、明细采样标记 |
| Trace 详情 | 头信息 + Tab（Span/Model/Tool/Event/Error）；无父子则平铺不伪造树；未采样仅头 |
| Agent 分析 | 按类型状态表 + 小时趋势图 |
| Tool / 模型分析 | 头表全量合计 + 明细拆解（采样免责声明）；Token 空→「未知」 |
| 安全拦截 | 覆盖说明 + 已有 SECURITY 事件 / 技术错误；Guard 未接线如实标注 |
| 观测配置 | 开关、状态、写计数、内核队列、维护任务只读 |

**截图**：本批交付时本地无 Ops 前端运行态与 SUPER_ADMIN 会话，**页面截图未采集**（见 Warning）。静态构建已通过。

---

## 7. 查询 SQL、索引与分页限制

| 护栏 | 值 |
| --- | --- |
| 小时汇总 / Agent | `MAX_HOURLY_RANGE = 31d`；`obs_trace_hourly.bucket_start` |
| Trace 列表 / Tool / Model / Guards | `MAX_TRACE_RANGE = 7d`；`obs_agent_trace.start_time` |
| pageSize | clamp ≤ 100，默认 20 |
| Trace 详情 | `obs_trace_lookup.trace_id` → 分区键 `start_time` + `trace_id` |
| 明细 | 一律带 `start_time`（分区键） |
| 大范围统计 | 优先 `obs_trace_hourly`，不以采样明细当全量 Trace |

索引：复用批次 2 已有设计，本批未 DDL。异常经 `GlobalExceptionHandler` 对外统一 `internal error`，不回传 SQL。

---

## 8. 隐私字段排除及脱敏

- SELECT / DTO **不含**：Prompt 原文、思维链、peopleId、accountId、API Key、堆栈原文。
- Trace 头暴露：`error_message`（批次 4 写入时已脱敏）、`staffId`/`sessionId`（运维排障需要）。
- 前端：`ElMessage` 仅展示错误 message；无 `console.log` 敏感体。
- `ObsOpsPrivacyDtoTest` 校验 DTO 组件名。

---

## 9. 未覆盖数据能力说明

| 能力 | 状态 |
| --- | --- |
| Guard / INPUT_GUARD 生产事件 | **未接线**；安全页文案标明不虚构 |
| P13 / GROUNDING_FALLBACK | 生产不产生 |
| 成功明细全量拆解 | 仅采样 Trace 有明细；页面声明「明细行数≠全量」 |
| Token 缺失 | 展示「未知」/「不完整」，不合成 0 |
| Span 树 | 无可靠 `parent_span_id` 时平铺 |
| 租户中心本租户小时汇总 | **批次 9**，本批不开放 |
| 观测配置写操作 | **禁止**；页只读 |

---

## 10. 测试数量

### A. 批次 8 新增（单元 / Mock）

| 类 | 通过 | 失败 | 跳过 |
| --- | --- | --- | --- |
| ObsQueryLimitsTest | 4 | 0 | 0 |
| ObsOpsQueryAuthTest | 4 | 0 | 0 |
| ObsOpsPrivacyDtoTest | 1 | 0 | 0 |
| **小计** | **9** | **0** | **0** |

### B. `com.healix.obs.**` 回归（含 1～7 + 8）

| | 数量 |
| --- | --- |
| 运行 | 116 |
| 失败 | 0 |
| 跳过 | 3（MySQL IT：`ObsCoreTxnWriterMysqlIT`×2、`ObsPartitionMysqlIT`×1，无真实库） |

### C. `health-agent` harness / observation 回归

| | 数量 |
| --- | --- |
| 运行 | 196 |
| 失败 | 0 |
| 跳过 | 0 |

### D. 前端

| 项 | 结果 |
| --- | --- |
| `vue-tsc -b` | 通过 |
| `vite build` | 通过 |
| `npm run build`（含 sensitive-words prebuild） | **预存在** Prompt 文案命中，与本批无关；本批用 tsc+vite 验收构建 |

### E. 真实数据库查询验收

**未执行**（本批无连观测库的集成查询断言）。不得将 Mock/空态结果描述为真实数据查询验收。

---

## 11. 批次 1～7 回归结果

- `com.healix.obs.**`：116 / 0 失败 / 3 跳过（IT）→ **通过**
- `health-agent` observation + harness 相关：196 / 0 失败 → **通过**
- 原 Ops 路由/菜单：仅增量挂载 AI 观测；既有 tenants/jobs/patients 未改逻辑

---

## 12. git status --short（摘录）与批次 8 变更文件

```
# 批次 8 核心
?? backend/health-app/src/main/java/com/healix/web/ops/OpsAiObsController.java
?? backend/health-app/src/main/java/com/healix/security/OpsSecurity.java
?? backend/health-app/src/main/java/com/healix/obs/query/
?? backend/health-app/src/test/java/com/healix/obs/query/
?? frontend-admin/src/portals/ops/ai-obs/
 M frontend-admin/src/portals/ops/OpsLayout.vue
 M frontend-admin/src/router/index.ts
?? docs/observability/HEALIX_AI_OBSERVABILITY_BATCH8_DELIVERY.md
```

工作区仍含批次 1～7 及无关设计文档未提交文件（见完整 `git status --short`），本批不自动 commit。

---

## 13. Warning / Deferred

1. **页面截图缺失**：无运行中的 Ops + SUPER_ADMIN 会话，未出截图。
2. **真实库查询未验**：列表/统计 SQL 正确性依赖人工连库或后续 IT。
3. **`npm run build` prebuild**：既有 Agent Prompt 敏感词检查失败点仍在，与本批无关。
4. **耗时分布细粒度**：Agent/Tool 页无独立 histogram 图，概览用小时 hist 近似 P95。
5. **批次 9**：租户本租户小时汇总 / TENANT_ADMIN 观测 — Deferred。
6. **Guard 接线、采样哈希、Token 合成、Streaming 回调** — 仍为既有 Deferred，本批未触碰。

---

## 14. 验收建议

**PASS WITH WARNINGS**

理由：SUPER_ADMIN 查询 API、菜单/路由、7 个页面、权限与护栏、隐私 DTO 约束、批次 1～7 单元回归均完成；警告项为截图与真实库查询未做、前端全量 `npm run build` 受既有敏感词脚本影响。

---

**停止点**：批次 8 交付完成，等待用户单独验收。不自动进入批次 9。
