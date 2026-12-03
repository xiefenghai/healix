# Healix Agent Phase 2-C.4 · E2E 验收与场景验证记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2C_BATCH4_ACCEPTANCE_RECORD` |
| 阶段 | Phase 2-C.4 |
| 范围 | E2E 验收、场景测试补充、验收记录整理 |
| 版本 | **v1.0** |
| 状态 | **READY_FOR_SIGN** |
| 验收结论建议 | **PASS WITH WARNINGS** |
| 验收性质 | 跨层组合行为验收（测试 + 归档） |
| 执行日期 | 2026-12-03 |
| 设计基线 | `HEALIX_AGENT_PHASE2C_HEALTH_INTENT_AND_DATA_REQUIREMENT_DESIGN.md`（v0.2，**SIGNED**） |
| 上游批次 | 2-C.1 `SIGNED_WITH_WARNINGS`；2-C.2 / 2-C.3 **SIGNED** |
| 本批生产代码修改授权 | **无** |
| Phase 2-D 授权 | **无** |

---

## 1. 验收范围与停止条件

### 1.1 已授权

验证 Phase 2-C.1～2-C.3 组合后的真实调用链：

```
用户问题
→ HealthIntentResolver
→ HealthDataRequirementPlanner
→ PatientReActRunner 计划驱动预拉
→ AgentToolInvoker
→ Tool Contribution
→ 现有 ReAct
→ ARR / Guard / Theme / soft prove
→ 最终回答或既有安全降级
```

允许修改：测试代码、必要测试辅助、本验收记录。

### 1.2 明确未授权 / 已停止

- 不启动 Phase 2-D。
- 不修改 Phase 1 Runtime 冻结契约及实现语义。
- 不修改 AgentToolInvoker / AgentToolPolicy / Budget / SSE。
- 不修改 ARR / Guard / Theme / soft prove。
- 不修改 Phase 2-B 事实模型与规则。
- 不修改 Prompt 真源与 Hash 语义。
- 不修改 Phase 2-C.2 Resolver / Planner 设计语义。
- **本批未发现需暂停验收的生产缺陷**；未对生产代码做任何修复或扩展。

---

## 2. 现有测试盘点（只读）

| 层级 | 主要测试类 | 覆盖要点 | C.4 处置 |
| --- | --- | --- | --- |
| 2-C.1 Prompt 真源 | `PatientAssistantSystemPromptSourceTest`（7） | 真源文本、`systemPromptSha256`、安全规则、AiServices 注入 | **复用** |
| 2-C.2 Resolver | `HealthIntentResolverTest`（16） | SINGLE / COMPOSITE / UNKNOWN、主题与子问题上限 | **复用** |
| 2-C.2 Planner | `HealthDataRequirementPlannerTest`（12） | Tool 规划、去重、Free/Care、unsupported | **复用** |
| 2-C.3 Runner | `PatientReActRunnerPhaseC3Test`（14） | prefetchByPlan、串行、A6 续跑/中止、envelope、可信 inCare | **复用** |
| Facade | `PatientAssistantFacadeSendContextTest`（3）、`…BusinessExceptionSync/SseTest`（2+2） | 发送上下文、业务异常路径 | **复用** |
| ARR / Guard | `AnswerRequirementResolverTest`（7）、`AssistantReplyGuardRequirementTest`（23）、`AssistantPhaseB3RequirementGateTest`（8）、`GroundingFallbackFactsRequirementGateTest`（15） | 需求门控、接地、P13 | **复用** |
| Phase 2-B 兼容 | `AssistantPhaseB2GoalProgressTest`（15）、`LatestValidWeightSelectorTest`（15）、`GoalProgressCalculatorTest`（13） | MAINTAIN、窗口、goal.current | **复用** |
| Contribution | `PatientAssistantTurnContextContributionTest`（9）、`PatientAssistantToolsContributionTest`（9） | 成功贡献、拒绝伪贡献 | **复用** |
| A6 分类 | `AgentErrorsA6TaxonomyRegressionTest`（8）、`AgentPhaseA6AbortAndOutputTest`（10） | Kind 分类与中止输出 | **复用** |

### 2.1 盘点结论：已有 vs 真正缺失

已有覆盖偏**分层单元 / Runner 孤立**；相对设计 §16 矩阵，C.4 前主要缺口为：

1. Resolver → Planner → Runner 预拉 → ReAct **同用例串联**（单主题 / 复合去重）。
2. 复合意图下 **整句 ARR=UNKNOWN** 不得因两侧贡献齐全而放行。
3. Facade 路径上 **B-compat**（`trend.WEIGHT.latest` 不能证 CURRENT_VALUE → P13）。
4. Facade 路径上预拉 **UNKNOWN / PERMISSION** 的安全失败形态（无部分事实回答）。
5. Guard 侧：规划摘要文本、失败 Contribution **不可接地**（跨层组合断言）。

以上缺口由新增 `PatientPhaseC4E2EAcceptanceTest` 补齐；不重复堆砌 C.2/C.3 已覆盖的孤立断言。

---

## 3. 场景 ↔ 设计条款 ↔ 测试映射

| 场景组 | 设计条款（摘要） | 新增 / 复用 | 结果 |
| --- | --- | --- | --- |
| **A 单主题** | §7～§9 / §16 单趋势：识别主题与需求 → 规划 VitalTrends → 预拉后进 ReAct；envelope 含 planningSummary 且非事实 | **新增** `chain_singleWeightTrend_resolvePlanPrefetchAndEnterReAct`；复用 C.3 envelope | PASS |
| **B 复合** | §8 子问题≤3；同 Tool 去重；整句 ARR/Guard；不安全→保守 | **新增** `chain_compositeWeightAndBp_dedupesOneTrendTool_entersReAct`、`chain_overThreeSubQuestions_unknown_noPrefetchTools`、`chain_compositeIntent_arrUnknown_noIndependentRequirementBypass`；复用 Resolver/Planner | PASS |
| **C Free/Care** | §11：可信 `inCare`；Free 不预拉 plan；不接受模型 peopleId | **新增** `chain_freeVsCare_planPrefetchUsesTrustedInCareOnly`；复用 C.3 `planAndPrefetch_usesTrustedInCare` / Free hint | PASS |
| **D Contribution/接地** | §9 / AD-FACT-01 / B-compat：仅成功贡献；失败不伪造成功；规划摘要≠事实；不足→P13 | **新增** `facade_bcompat_latestCannotGroundCurrentWeight_goesP13`、`guard_planningSummaryTextIsNotHealthFact`、`guard_failedToolContributionCannotGround`；复用 Contribution / Guard / B3 | PASS |
| **E A6** | BUSINESS 续独立预拉；PERMISSION/UNKNOWN/ABORT 终止；UNKNOWN 不进 ReAct；不得用部分预拉生成回答 | **新增** `runner_businessContinuesNextPrefetch`、`runner_unknownStopsEntireTurn_noReAct`、`facade_unknownFromRunner_failsSafe_noReActAnswer`、`facade_permissionFromRunner_syncRethrows_noPartialBody`；复用 C.3 A6 四态 + harness A6 | PASS |
| **F 兼容性** | Phase 1 冻结不回退；2-B 体重语义；latest≠当前；无 current→P13；MAINTAIN；7 日趋势 / 14 日进度分离 | **新增** B-compat Facade 链路；**复用** B2/B3/ARR/Guard/LatestValidWeight/GoalProgress + C.1 Prompt | PASS |

---

## 4. 本批新增与复用清单

### 4.1 新增（本批）

| 文件 | 说明 |
| --- | --- |
| `backend/health-agent/src/test/java/com/healix/agent/assistant/PatientPhaseC4E2EAcceptanceTest.java` | 12 个跨层组合用例 |
| `docs/agent/HEALIX_AGENT_PHASE2C_BATCH4_ACCEPTANCE_RECORD.md` | 本验收记录 |

### 4.2 新增用例明细（12）

1. `chain_singleWeightTrend_resolvePlanPrefetchAndEnterReAct`
2. `chain_compositeWeightAndBp_dedupesOneTrendTool_entersReAct`
3. `chain_overThreeSubQuestions_unknown_noPrefetchTools`
4. `chain_compositeIntent_arrUnknown_noIndependentRequirementBypass`
5. `chain_freeVsCare_planPrefetchUsesTrustedInCareOnly`
6. `facade_bcompat_latestCannotGroundCurrentWeight_goesP13`
7. `guard_planningSummaryTextIsNotHealthFact`
8. `guard_failedToolContributionCannotGround`
9. `facade_unknownFromRunner_failsSafe_noReActAnswer`
10. `facade_permissionFromRunner_syncRethrows_noPartialBody`
11. `runner_businessContinuesNextPrefetch`
12. `runner_unknownStopsEntireTurn_noReAct`

### 4.3 复用回归（纳入本批验收套件）

见 §5 测试类合计表。

---

## 5. 测试执行

### 5.1 命令

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
cd backend
mvn -pl health-agent -am test \
  '-Dtest=PatientPhaseC4E2EAcceptanceTest,PatientAssistantSystemPromptSourceTest,PatientReActRunnerPhaseC3Test,AgentErrorsA6TaxonomyRegressionTest,AgentPhaseA6AbortAndOutputTest,PatientAssistantFacadeBusinessExceptionSyncTest,PatientAssistantFacadeBusinessExceptionSseTest,PatientAssistantFacadeSendContextTest,HealthIntentResolverTest,HealthDataRequirementPlannerTest,AnswerRequirementResolverTest,AssistantReplyGuardRequirementTest,AssistantPhaseB2GoalProgressTest,AssistantPhaseB3RequirementGateTest,GroundingFallbackFactsRequirementGateTest,LatestValidWeightSelectorTest,PatientAssistantTurnContextContributionTest,PatientAssistantToolsContributionTest,GoalProgressCalculatorTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

环境：JDK 21；模块 `health-agent`（及依赖模块编译）。

### 5.2 结果汇总（2026-12-03）

| 测试类 | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| PatientPhaseC4E2EAcceptanceTest | 12 | 0 | 0 | 0 |
| PatientAssistantSystemPromptSourceTest | 7 | 0 | 0 | 0 |
| PatientReActRunnerPhaseC3Test | 14 | 0 | 0 | 0 |
| AgentErrorsA6TaxonomyRegressionTest | 8 | 0 | 0 | 0 |
| AgentPhaseA6AbortAndOutputTest | 10 | 0 | 0 | 0 |
| PatientAssistantFacadeBusinessExceptionSyncTest | 2 | 0 | 0 | 0 |
| PatientAssistantFacadeBusinessExceptionSseTest | 2 | 0 | 0 | 0 |
| PatientAssistantFacadeSendContextTest | 3 | 0 | 0 | 0 |
| HealthIntentResolverTest | 16 | 0 | 0 | 0 |
| HealthDataRequirementPlannerTest | 12 | 0 | 0 | 0 |
| AnswerRequirementResolverTest | 7 | 0 | 0 | 0 |
| AssistantReplyGuardRequirementTest | 23 | 0 | 0 | 0 |
| AssistantPhaseB2GoalProgressTest | 15 | 0 | 0 | 0 |
| AssistantPhaseB3RequirementGateTest | 8 | 0 | 0 | 0 |
| GroundingFallbackFactsRequirementGateTest | 15 | 0 | 0 | 0 |
| LatestValidWeightSelectorTest | 15 | 0 | 0 | 0 |
| PatientAssistantTurnContextContributionTest | 9 | 0 | 0 | 0 |
| PatientAssistantToolsContributionTest | 9 | 0 | 0 | 0 |
| GoalProgressCalculatorTest | 13 | 0 | 0 | 0 |
| **合计** | **200** | **0** | **0** | **0** |

- Surefire：`BUILD SUCCESS`
- 报告目录：`backend/health-agent/target/surefire-reports/`

**说明：** 本合计为 Phase 2-C.4 **指定验收套件**，不等于整仓 `health-agent` / `health-core` / `health-app` 全量回归。

---

## 6. 关键链路证据（抽样）

| 链路点 | 证据 |
| --- | --- |
| Intent → Plan → prefetch → ReAct | C4 `chain_singleWeightTrend_*`：`invokeDirect("getVitalTrends")` 一次；`agent.handle` 收到含 `planningSummary` / 「不是已查询到的健康数据」的 envelope；无 `peopleId=` |
| 复合去重 | C4 `chain_compositeWeightAndBp_*`：COMPOSITE 两子问 / 两主题；`prefetchTools` 仅 1 个 `getVitalTrends` |
| 子问题上限 | C4 `chain_overThreeSubQuestions_*`：IntentKind=UNKNOWN；prefetch/required 空 |
| 复合不绕过 ARR | C4 `chain_compositeIntent_arrUnknown_*`：ARR=UNKNOWN；两侧成功贡献仍 `GROUNDING_FAIL` |
| Free 不预拉 Care 数据 | C4 `chain_freeVsCare_*`：`inCare=false` 时 Planner 空预拉且 Runner `never` invoke plan Tool |
| B-compat | C4 `facade_bcompat_*`：仅 `trend.WEIGHT.latest` 时 CURRENT_VALUE → `finishAssistant(..., P13_SAFE_REPLY)` |
| 规划摘要非事实 | C4 `guard_planningSummaryTextIsNotHealthFact` → `GROUNDING_FAIL` |
| 失败贡献不可用 | C4 `guard_failedToolContributionCannotGround`（`success=false`）→ `GROUNDING_FAIL` |
| BUSINESS 续跑 | C4 `runner_businessContinuesNextPrefetch`：trends 422 后仍 `getPlanAndGoals` 并进入 ReAct |
| UNKNOWN 整轮终止 | C4 `runner_unknownStopsEntireTurn_noReAct`：不续 plan、不 `agent.handle`；Facade 路径 FAILED / 空内容 / error 事件 |
| PERMISSION | C4 `facade_permissionFromRunner_*`：同步重抛 `BusinessException(403)`，无部分成功正文 |

---

## 7. 生产代码与冻结契约声明

| 类别 | Phase 2-C.4 本批 |
| --- | --- |
| 生产代码（`src/main`） | **零修改** |
| 配置 / SQL / 依赖 / 构建脚本 | **零修改** |
| Phase 1 Runtime 冻结契约 | **未改** |
| AgentToolInvoker / Policy / Budget / SSE | **未改** |
| ARR / Guard / Theme / soft prove | **未改** |
| Phase 2-B 事实模型与规则 | **未改** |
| Prompt 真源 / Hash 语义 | **未改** |
| Resolver / Planner 设计语义 | **未改** |

> 工作区中仍可能存在 **2-C.1～2-C.3 已签收实施** 留下的生产 diff；**不属于本批变更范围**，亦不作为本批“生产修复”依据。

---

## 8. BLOCKER / WARNING / DEFERRED

### 8.1 BLOCKER

**无。** 指定验收套件 200/200 通过；未发现需暂停 C.4 场景验收的生产缺陷证据。

### 8.2 WARNING（记录，不自动转整改任务）

1. **无真实 LLM / 真库 E2E**：验收以 mock Invoker + mock Agent / Facade 桩为主，符合设计 §16「不得以真实模型偶然选对为唯一验收」；有限真模型联调仍属产品侧可选后续。
2. **跨轮 / 无关 Tool 事实补足**：本批以「失败贡献不可用 + 本轮 Guard 门控 + Contribution 既有单测」覆盖；**未**新增独立跨 Session 污染集成测。
3. **ABORT 经 Facade 的完整 SSE 形态**：Runner 层 ABORT 由 C.3 覆盖；C.4 重点补 UNKNOWN/PERMISSION 的 Facade 安全失败，未再扩一套 ABORT Facade 矩阵。
4. **整仓全量回归未跑**：仅跑指定 19 个测试类。
5. **设计文 §17.1 措辞滞后**：SIGNED 设计仍写 prefetchByPlan continue-on-failure「待实现」，而 2-C.3 已落地并由 C.3/C.4 验证；**文档索引同步**属后续文档维护，不阻断本批。
6. **Phase 2-B 既有 WARNING**（JWT 端到端隔离、`requireOwnedSession` 时序、Mapper ORDER BY SQL 契约等）**保持 OPEN**，本批不关闭、不升级。

### 8.3 DEFERRED

| 项 | 说明 |
| --- | --- |
| Phase 2-D | **未授权**；本批停止 |
| Free Policy 隐藏 plan Tool（F2） | 仍按设计默认 F1；另议 |
| 真模型抽样联调 | 可选，非本批门禁 |

---

## 9. 最终验收建议

| 项 | 建议 |
| --- | --- |
| 技术结论 | **PASS WITH WARNINGS** |
| 签收含义 | Phase 2-C.1～2-C.3 **组合调用链**在指定场景下行为符合 SIGNED 设计与既有安全/接地契约 |
| 不代表 | 整仓可发布；真实模型线上效果；Phase 2-D 启动；所有 WARNING 已关闭 |
| 下一步 | **等待人工验收与签收**；签收前**不得**自行启动 2-D 或扩大生产修改 |

---

## 10. 签收栏（人工填写）

| 角色 | 姓名 | 日期 | 结论（PASS / PASS WITH WARNINGS / FAIL） | 备注 |
| --- | --- | --- | --- | --- |
| 技术验收 | | | | |
| 产品 / Owner | | | | |

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

