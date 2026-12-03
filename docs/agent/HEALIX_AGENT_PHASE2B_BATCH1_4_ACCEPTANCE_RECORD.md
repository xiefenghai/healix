# Healix Agent Phase 2-B · Batch 1～4 测试补强验收签收记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2B_BATCH1_4_ACCEPTANCE_RECORD` |
| 阶段 | Phase 2-B |
| 范围 | Batch 1～4 **测试补强** |
| 版本 | **v1.0** |
| 状态 | **SIGNED_WITH_WARNINGS** |
| 验收结论 | **PASS WITH WARNINGS** |
| 验收性质 | 技术测试补强验收（归档签收） |
| 验收日期 | 2026-12-03 |
| 设计基线 | `HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN.md`（v0.2，**SIGNED**） |
| 生产代码修改授权 | **无** |
| Phase 2-C 授权 | **无** |
| 本记录性质 | **验收归档**；不修改业务代码、测试、SQL、Schema、配置或前端 |

---

## 1. 验收范围

本次正式签收仅覆盖 Phase 2-B **Batch 1～4 测试补强**：

| 批次 | 内容 |
| --- | --- |
| Batch 1 | B-compat 场景锁定（无目标 + `trend.WEIGHT.latest` + 「现在体重」→ CURRENT_VALUE / 不可 prove / P13） |
| Batch 2 | MAINTAIN 无 `reached`；趋势不足无 delta；单位与 14 日 / 未来 5min 窗口边界 |
| Batch 3 | `TrendSummaryService` 直接单测补齐 |
| Batch 4 | Contribution 成功/失败边界与权限隔离相关回归 |

**明确不代表：**

- Phase 2-B 全部业务 / 产品能力完成；
- Phase 2-B 生产实现全部完成；
- 整仓可发布；
- 所有 WARNING 已解决；
- Phase 2-C 已授权。

---

## 2. 验收依据

1. 用户授权：Phase 2-B Batch 1～4 **仅测试**实施。  
2. 签收设计：`docs/agent/HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN.md`（v0.2 **SIGNED**）。  
3. 实施过程分批报告 + Cursor **最终只读验收审计**（结论：`PASS WITH WARNINGS`）。  
4. 既有 Surefire 报告证据（见 §3）；最终只读审计**未**重新运行测试。  
5. Phase 1 Runtime 冻结记录、Phase 2-A SIGNED 库存、B1/B2/B3、AD-FACT-01 作为约束基线（本批次**未修改**）。

---

## 3. 最终测试证据

> 来源：Batch 1～4 实施过程中已执行的 Surefire 结果；**最终只读审计未重新运行测试**，亦**不得**将只读审计描述为重新获得 BUILD SUCCESS。  
> 本次验收**不等于**整仓 `health-agent` / `health-core` / `health-app` 全量回归通过。

| 测试类 | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| AnswerRequirementResolverTest | 7 | 0 | 0 | 0 |
| AssistantPhaseB2GoalProgressTest | 15 | 0 | 0 | 0 |
| AssistantPhaseB3RequirementGateTest | 8 | 0 | 0 | 0 |
| AssistantReplyGuardRequirementTest | 23 | 0 | 0 | 0 |
| GroundingFallbackFactsRequirementGateTest | 15 | 0 | 0 | 0 |
| LatestValidWeightSelectorTest | 15 | 0 | 0 | 0 |
| GoalProgressCalculatorTest | 13 | 0 | 0 | 0 |
| PatientAssistantTurnContextContributionTest | 9 | 0 | 0 | 0 |
| PatientAssistantToolsContributionTest | 7 | 0 | 0 | 0 |
| AgentToolInvokerTest | 7 | 0 | 0 | 0 |
| TrendSummaryServiceTest | 7 | 0 | 0 | 0 |
| AssistantAccessGuardTest | 4 | 0 | 0 | 0 |
| CAssistantSendBodyPeopleIdIsolationTest | 2 | 0 | 0 | 0 |
| **合计** | **132** | **0** | **0** | **0** |

报告路径（执行当时写入，供核对）：

- `backend/health-agent/target/surefire-reports/TEST-com.healix.agent.assistant.*.xml`（及对应 `.txt`）
- `backend/health-core/target/surefire-reports/TEST-com.healix.core.assistant.service.TrendSummaryServiceTest.xml`
- `backend/health-core/target/surefire-reports/TEST-com.healix.core.assistant.service.AssistantAccessGuardTest.xml`
- `backend/health-app/target/surefire-reports/TEST-com.healix.web.c.assistant.CAssistantSendBodyPeopleIdIsolationTest.xml`

---

## 4. 代码变更范围（仅本批次）

### 4.1 修改的测试文件（8）

1. `backend/health-agent/src/test/java/com/healix/agent/assistant/AnswerRequirementResolverTest.java`  
2. `backend/health-agent/src/test/java/com/healix/agent/assistant/AssistantPhaseB2GoalProgressTest.java`  
3. `backend/health-agent/src/test/java/com/healix/agent/assistant/AssistantPhaseB3RequirementGateTest.java`  
4. `backend/health-agent/src/test/java/com/healix/agent/assistant/AssistantReplyGuardRequirementTest.java`  
5. `backend/health-agent/src/test/java/com/healix/agent/assistant/GroundingFallbackFactsRequirementGateTest.java`  
6. `backend/health-agent/src/test/java/com/healix/agent/assistant/LatestValidWeightSelectorTest.java`  
7. `backend/health-agent/src/test/java/com/healix/agent/assistant/PatientAssistantTurnContextContributionTest.java`  
8. `backend/health-agent/src/test/java/com/healix/agent/assistant/react/PatientAssistantToolsContributionTest.java`

### 4.2 新增的测试文件（3）

1. `backend/health-core/src/test/java/com/healix/core/assistant/service/TrendSummaryServiceTest.java`  
2. `backend/health-core/src/test/java/com/healix/core/assistant/service/AssistantAccessGuardTest.java`  
3. `backend/health-app/src/test/java/com/healix/web/c/assistant/CAssistantSendBodyPeopleIdIsolationTest.java`

### 4.3 零修改声明

| 类别 | 本批次 |
| --- | --- |
| 生产代码（`src/main`） | **零修改** |
| 配置 / SQL / 依赖 / 构建脚本 | **零修改** |
| Phase 1 Runtime 冻结文档 | **无本批次修改** |
| B1 / B2 / B3 已签收决策与验收文 | **无本批次修改** |
| AD-FACT-01 已签收设计与 Round 2 验收 | **无本批次修改** |
| Phase 2-B 设计正文 / 架构语义 | **不因本验收覆盖改写**（仅允许索引链接，见设计文附录） |

**不把**工作区中与本批无关的 staged / modified / untracked 文件计入本批次变更。

---

## 5. WARNING（必须留档 · 不得自动关闭）

1. **无**完整 JWT + Security + Facade 端到端就诊人隔离集成测。  
2. `requireOwnedSession` / 解绑时序**未**自动化。  
3. Mapper `ORDER BY recorded_at DESC, pk_id DESC` **无**独立 SQL 契约测。  
4. 整仓 `health-agent` / `health-core` **未**全量重跑（仅相关类 Surefire 证据）。  
5. `CAssistantSendBodyPeopleIdIsolationTest` 中 topic 弱断言：  
   `assertTrue(topic == null || isBlank(topic) || topic.equals(topic))`  
   对 `null` 入参几乎恒真，**不能**视为有效验证；同文件「SendBody 无 peopleId/patientId 字段」断言仍有效。  
6. 工作区存在与本批**无关**的 staged / modified / untracked 文件；验收归档**未处理、未归因于本批**。

---

## 6. DEFERRED（保持原状态 · 不得自动关闭）

- 参数化 Tool（触碰 V10，须另 AD）。  
- Guard 放行 `trend.*.latest`（方案 A/C，须另 AD）。  
- EvidenceFact 扩展（P2B-AD-01）。  
- 结构化 missing 用户可见表达（P2B-AD-02）。  
- `drift` Requirement 绑定（P2B-AD-04）。  
- 其他健康指标（血压 / 血糖等）事实链路产品化。  
- **Phase 2-C**。

---

## 7. 正式验收结论

**结论：`PASS WITH WARNINGS`**

**状态词：`SIGNED_WITH_WARNINGS`（2026-12-03）**

签收范围仅为：

> **Phase 2-B Batch 1～4 测试补强技术验收。**

签收含义：

- Batch 1～4 在「仅测试、不改生产」授权下完成，相关 Surefire 证据为 **132 / 0 / 0 / 0**。  
- 与签收设计 v0.2 的 B-compat / MAINTAIN / 趋势不足 / contribution 边界在测试层已锁定。  
- **不**关闭 §5 WARNING、§6 DEFERRED。  
- **不**批准新的生产实现任务。  
- **不**授权 Phase 2-C。  
- **不**表示 Phase 2-B 全部产品能力或生产实现已完成，**不**表示整仓可发布。

---

## 8. 基线约束（签收后仍有效）

- 不修改 Phase 1 Runtime 冻结契约。  
- 不改变 B1 / B2 / B3、AD-FACT-01 已签收内容。  
- 不因本验收自动扩大编码范围或进入 Phase 2-C。  
- 不因本验收自动关闭 WARNING / DEFERRED。  
- Phase 2-B 设计文档保持既有 **SIGNED**；本记录不覆盖其签收状态。

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

