# Healix AI 链路观测 — 批次 9 交付报告

| 项 | 内容 |
| --- | --- |
| 批次 | 9 — 租户 AI 使用分析 |
| 日期 | 2026-12-04 |
| 范围 | B 端 TENANT_ADMIN 只读；仅 `obs_trace_hourly` |
| 验收建议 | **PASS WITH WARNINGS** |

---

## 1. 新增与修改文件

### 新增

| 文件 | 说明 |
| --- | --- |
| `backend/.../obs/tenantusage/TenantAiUsageDtos.java` | 租户专用 DTO（不复用 Ops DTO） |
| `backend/.../obs/tenantusage/JdbcTenantAiUsageRepository.java` | 仅查 `obs_trace_hourly`，SQL 强制 `tenant_id = ?` |
| `backend/.../obs/tenantusage/TenantAiUsageService.java` | TENANT_ADMIN + 上下文租户校验 |
| `backend/.../web/b/aiusage/BAiUsageController.java` | `GET /api/b/v1/ai-usage/summary` |
| `backend/.../test/.../tenantusage/TenantAiUsageAuthTest.java` | 隔离 / 角色 |
| `backend/.../test/.../tenantusage/TenantAiUsageStatsTest.java` | 统计口径 |
| `backend/.../test/.../tenantusage/TenantAiUsagePrivacyAndSqlTest.java` | 隐私 + SQL 证据 |
| `frontend-admin/.../tenant/TenantAiUsageView.vue` | AI 使用分析页 |
| `docs/observability/HEALIX_AI_OBSERVABILITY_BATCH9_DELIVERY.md` | 本报告 |

### 修改

| 文件 | 理由 |
| --- | --- |
| `frontend-admin/src/portals/tenant/TenantLayout.vue` | 菜单组「AI 服务」→「AI 使用分析」 |
| `frontend-admin/src/router/index.ts` | `/tenant/ai-usage`，`meta.role=TENANT_ADMIN` |

**未修改**：批次 1～8 采集/写入/Ops 查询语义、`obs_*` Schema/索引、Phase 1 Runtime、分区任务。

---

## 2. API 清单及权限规则

| Method | Path | 权限 |
| --- | --- | --- |
| GET | `/api/b/v1/ai-usage/summary?from&to` | Spring：`ROLE_B`；Service：`TENANT_ADMIN` + 上下文 `tenantId` 非空且 ≠ `TENANT_UNAFFILIATED` |

规则：

- **不接受** `tenantId` 请求参数（Controller 未声明）。
- 租户仅来自 JWT → `RequestContext.tenantId`。
- 伪造其它租户：`summaryForTenant` 测试断言与上下文不一致则 403。
- 非 TENANT_ADMIN：403。
- 缺失 tenant：401。
- 时间窗：`ObsQueryLimits.MAX_HOURLY_RANGE`（31 天）。

前端：父路由 `/tenant` 已 `meta.role=TENANT_ADMIN`；子路由再次声明；无角色则守卫回 `/entry`。

---

## 3. tenant_id 获取与 SQL 隔离证据

### 获取

1. `JwtAuthenticationFilter`（aud=b）解析 claim `tenantId` → `RequestContext`
2. `TenantAiUsageService.requireTenantAdminTenantId()` 读取上下文并校验角色 / 非空 / 非 `TENANT_UNAFFILIATED`

### SQL（源码）

三条查询均含：

```sql
WHERE bucket_start >= ? AND bucket_start < ?
  AND tenant_id = ?
```

表：仅 `obs_trace_hourly`。  
测试 `TenantAiUsagePrivacyAndSqlTest.repositorySqlAlwaysBindsTenantIdInWhere` 断言源码含 `AND tenant_id = ?`、不含明细表名、公开方法首参为 `String tenantId`。

**不是**先查全量再 Java 过滤。

---

## 4. 指标来源与公式

数据源：`obs_trace_hourly`（当前登录租户）。

| 指标 | 字段 / 公式 |
| --- | --- |
| 请求总量 | `SUM(request_count)` |
| 成功 / 失败 / 拦截 / 降级 / 中断 | `SUM(success_count|failed_count|blocked_count|degraded_count|aborted_count)` |
| 成功率 | `request_count=0 → null（页面 —）`；否则 `success/request` |
| 平均耗时 | `duration_sum_ms / request_count`（无请求 → null） |
| 近似 P95 | 小时直方图累计桶上界 |
| Token 已知 | `token_*_sum`；为 0 时响应 `null`→「未知」 |
| Token 不完整 | `token_incomplete_count>0` → `tokenPartiallyMissing=true` |
| Agent 分布 | `GROUP BY agent_type` |
| 趋势 | `GROUP BY bucket_start` |

不使用配额表、队列丢弃计数、明细表。

---

## 5. 页面验证

| 项 | 情况 |
| --- | --- |
| 菜单 | 租户后台「AI 服务」→「AI 使用分析」 |
| 路由 | `/tenant/ai-usage` |
| 能力 | 时间范围、KPI、趋势/状态/Agent 图、Agent 表、口径说明；无 Trace/Ops 入口 |
| 截图 | **未采集**（本批以代码与构建验证为主） |
| 前端构建 | `vue-tsc` + `vite build` 通过 |

---

## 6. 测试结果

### 批次 9 新增（单元 / Mock / 源码断言）

| 类 | 通过 | 失败 | 跳过 |
| --- | --- | --- | --- |
| TenantAiUsageAuthTest | 6 | 0 | 0 |
| TenantAiUsageStatsTest | 4 | 0 | 0 |
| TenantAiUsagePrivacyAndSqlTest | 2 | 0 | 0 |
| **小计** | **12** | **0** | **0** |

覆盖：TENANT_ADMIN 放行；非管理员拒绝；缺 tenant；UNAFFILIATED；伪造 tenant-B；时间窗过大；空分母；成功率；Token null/不完整；DTO 隐私；SQL `tenant_id` 条件。

### 回归 `com.healix.obs.**`

| | 数量 |
| --- | --- |
| 运行 | 128 |
| 失败 | 0 |
| 跳过 | 1（MySQL IT，**不视为通过**） |

批次 9 + query 包联合：21 通过 / 0 失败。

### 前端

- `vue-tsc -b`：通过  
- `vite build`：通过  

---

## 7. 真实数据库验证

| 项 | 状态 |
| --- | --- |
| 双租户 A/B 真实隔离查询 | **未执行**（标记为未验证） |
| MySQL IT | **未新增**；既有 obs IT 仍可能因无库跳过，**不视为通过** |

建议验收时：用 TENANT_ADMIN 登录租户 A，确认 summary 仅含 A；用 SQL 直接对比 `WHERE tenant_id='A'`。

---

## 8. Warning / Deferred

1. 真实双租户隔离 DB 验证未做。  
2. 页面截图未采集。  
3. 观测关闭时页面为空态（预期）；需 `healix.obs.enabled=true` 且有小时行才有曲线。  
4. 不进入批次 10；不做 Trace 明细开放 / Guard / Streaming 等增强。

---

## 9. 对批次 1～8 影响

| 批次 | 影响 |
| --- | --- |
| 1～7 采集/写入/分区 | **无** |
| 8 Ops 查询 API / 页面 | **无复用、无改语义**；新建独立 B 端包与 DTO |

---

## 10. git 变更摘录

```
?? backend/health-app/src/main/java/com/healix/obs/tenantusage/
?? backend/health-app/src/main/java/com/healix/web/b/aiusage/
?? backend/health-app/src/test/java/com/healix/obs/tenantusage/
?? frontend-admin/src/portals/tenant/TenantAiUsageView.vue
 M frontend-admin/src/portals/tenant/TenantLayout.vue
 M frontend-admin/src/router/index.ts
?? docs/observability/HEALIX_AI_OBSERVABILITY_BATCH9_DELIVERY.md
```

---

**验收建议：PASS WITH WARNINGS**

完成后停止。不自动进入批次 10。
