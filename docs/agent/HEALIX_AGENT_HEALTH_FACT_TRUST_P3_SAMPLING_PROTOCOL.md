# Health Fact Trust P3 — Mapping 边界与 C 端采样协议

| 项 | 内容 |
| --- | --- |
| 版本 | v1.0 |
| 状态 | 实施中产出；**真实 C 端采样环境若不可达则记 NEEDS_VERIFICATION** |
| 上位 | Mapping v0.1 `SIGNED_WITH_WARNINGS`；不得把 PENDING/PROPOSED 升格为已授权 |

## 1. Mapping 实施边界（本轮）

| 动作 | 结论 |
| --- | --- |
| 扩权 PENDING_MAPPING（`BP_TREND` / `BMI_TREND` 整体方向） | **不做** |
| 扩权 PROPOSED factSemantic | **不做** |
| 字面 factId 授权集 | 保持 VERIFIED 可授权子集；补正反向单测 |
| `plan.task.*` | 仍不授权为完成证明 |

代码：`FactIdMappingRules` + `FactIdMappingRulesBoundaryTest`。

## 2. 离线 / Fixture 采样（可自动化）

使用单测与固定 draft/EvidenceSet 金标句（`EvidenceValidatorTest`）覆盖：

- 误放：未授权数字出现在 draft → FAIL
- 误杀：共情无数字 → PASS
- 方向错误 → DIRECTION_MISMATCH
- 身份错配 → IDENTITY_MISMATCH

**不得**将上述 Mock 结果描述为真实 LLM 或真实 C 端验收。

## 3. 真实 C 端采样清单（人工 / 预发）

环境条件：预发或受控租户、真实会话、隐私合规、可导出审计（脱敏）。

| # | 场景 | 期望 | 记录 |
| --- | --- | --- | --- |
| 1 | 体重近7日变化（有 delta） | 允许授权数字；Validator PASS 或合理 FAIL | |
| 2 | 血压「升高了」方向问句 | 不得用收缩压 delta 冒充整体血压 | |
| 3 | BMI 近7日增减 | 不得授权窗口 delta | |
| 4 | 能力清单 | 无健康闸门；无授权数字泄漏 | |
| 5 | Guard 禁词 | PHRASE_BLOCK 短路；不跑 Validator 覆盖 | |
| 6 | D4=false 重启 | 无门闩无 authorizedFacts | |

## 4. 本轮采样执行结论（2026-12-05 遗留专项）

| 项 | 结果 |
| --- | --- |
| Fixture / 单测边界 | 已落地；另增 `EvidenceValidatorWarningRemediationTest`（含跨指标泄漏） |
| Live HTTP/SSE + 真 LLM + 现行 Validator 终态 | **NEEDS_VERIFICATION**（本机后端不可达） |
| 历史真实 `agent_interaction_log` 取证 | 已记录于验收文档 §2.3（**不等于** live 管道验收） |
| PENDING/PROPOSED 升格 | **未发生**（合规） |
