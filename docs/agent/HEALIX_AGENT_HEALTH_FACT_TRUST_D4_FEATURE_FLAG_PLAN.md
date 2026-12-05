# Healix Agent Health Fact Trust — D4 Feature Flag 实施方案

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_HEALTH_FACT_TRUST_D4_FEATURE_FLAG_PLAN` |
| 版本 | **v1.0** |
| 状态 | **READY_TO_IMPLEMENT**（总体授权已覆盖；本方案为独立实施边界） |
| 配置键 | `healix.agent.patient.evidence-set.enabled` |
| 上位 | P0 验收 D4 DEFERRED；P1 设计 v0.1.3 §4.2 / §9；盘点 `HEALTH_FACT_TRUST_REMAINING_WORK_INVENTORY` §5 |

## 1. 目标

为 P0 常开的 EvidenceSet 门闩与 `authorizedFacts` 注入提供**配置关断**能力，便于回滚，而不依赖代码 revert。

## 2. 配置项

| 项 | 约定 |
| --- | --- |
| 键名 | `healix.agent.patient.evidence-set.enabled` |
| 类型 | boolean |
| 默认值 | **`true`**（与现网 P0 常开行为兼容；关断需显式配置 `false`） |
| 环境变量建议 | `AGENT_PATIENT_EVIDENCE_SET_ENABLED`（可选映射） |
| 读取方式 | `PatientReActRunner` / Facade 侧通过 `@Value` 注入；**每个请求**在进入门闩/finalize 时读取字段当前值 |
| 热更新 | 与既有 `healix.agent.patient-enabled` 一致：**进程重启后对新请求生效**。不引入 `@RefreshScope`。已进入本轮 `run()` 的请求以进入时字段值为准（单轮内不中途翻转）。 |

写入位置：`backend/health-app/src/main/resources/application.yml` 的 `healix.agent` 段。

## 3. 开关语义

### 3.1 `enabled=true`（默认）

保持 P0 行为：

- `mountEvidenceAndAllowHandle`：健康闸门且不足 → 阻断回答模型
- `recheckEvidenceBeforeHandle`：闸门路径再确认
- `appendAuthorizedFacts`：向 envelope 注入授权事实
- P1 起：`shouldGate = true && healthFactGateRequired`

### 3.2 `enabled=false`

| 行为 | 约定 |
| --- | --- |
| EvidenceSet 构建 | **可跳过**（不构建 / 不挂载），降低开销 |
| 门闩阻断 | **不阻断**；允许调用回答模型（回到「无强制 EvidenceSet 门闩」） |
| `authorizedFacts` 注入 | **跳过** |
| `healthFactGateRequired` 字段 | 仍可按 plan **如实记录**意图（审计），不因开关改写 |
| Facade `shouldGate` | **`false`**（唯一允许的「因开关退回仅 Guard」） |
| progress/ack | 仍禁止粘贴未校验健康数值结论（既有契约） |

## 4. 与 always-on P0 Gate 的兼容

- 默认 `true` ⇒ **零行为变化**（相对当前常开）。
- `false` ⇒ 显式关断门闩与授权块，等价于 P0 验收记录中「关闭后应恢复无强制门闩、无授权事实块注入」。
- 不改变 `FactIdMappingRules`、`EvidenceFact` 契约、ReplyGuard 职责。

## 5. 测试与部署验证

| 层级 | 内容 |
| --- | --- |
| 单测 | `enabled=false`：insufficient 健康闸门问句 **允许** handle（或 mount 返回 true）；envelope **无** `authorizedFacts:`；`enabled=true`：既有 EvidenceGate 单测仍通过 |
| 配置冒烟 | yml 默认 true；设 false 后 Runner 行为符合 §3.2 |
| 部署 | 生产关断：配置 `healix.agent.patient.evidence-set.enabled=false` 并**重启**应用；本仓外部署覆盖 → NEEDS_VERIFICATION |

## 6. 非目标

- 不引入租户级 FeatureFlag 表（本 D4 为进程级配置，与 `patient-enabled` 同级）
- 不在本阶段做 `@RefreshScope` 热更新
- 不扩 Staff 路径

## 7. 实施清单

1. `application.yml` 增加键与默认 true  
2. `PatientReActRunner` 注入并在门闩 / envelope /（后续）应闸门路径尊重开关  
3. Facade `shouldGate` 读取同一配置（P1-c）  
4. 单测覆盖 on/off  

**评审结论（本轮）：** 用户已授权剩余工作全部实施；本方案与 P1 v0.1.3 / 盘点一致 → **通过，立即编码**。
