# Healix Agent Phase 2-E / E2：多指标与复合问题业务验收记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2E_E2_COMPOUND_ACCEPTANCE_RECORD` |
| 阶段 | Phase 2-E / E2 |
| 范围 | 多指标趋势并列、趋势+目标混合降级、Tool 去重、因果边界 |
| 版本 | **v1.0** |
| 状态 | **READY_FOR_SIGN** |
| 验收结论建议 | **PASS WITH WARNINGS** |
| 执行日期 | 2026-12-03 |
| 库存依据 | `HEALIX_AGENT_PHASE2E_BUSINESS_ACCEPTANCE_INVENTORY.md` |
| E1 基线 | `HEALIX_AGENT_PHASE2E_E1_WEIGHT_BUSINESS_ACCEPTANCE_RECORD.md`（SIGNED_WITH_WARNINGS） |
| Prompt | `PatientAssistantSystemPrompt` **2.3.0**（本批**未改**） |
| 生产代码修改 | **零** |
| E3/E4 授权 | **无** |

---

## 1. 修改文件清单

| 文件 | 动作 |
| --- | --- |
| `backend/health-agent/src/test/java/com/healix/agent/assistant/PatientPhaseE2CompoundBusinessAcceptanceTest.java` | **新增**（6 用例：E2-01、E2-02、E2-03a/b/c、E2-04） |
| `docs/agent/HEALIX_AGENT_PHASE2E_E2_COMPOUND_ACCEPTANCE_RECORD.md` | **新增**（本记录） |

生产代码、Prompt、ARR/Guard/Theme/soft prove/P13、Invoker、Planner、Runtime：**零修改**。

---

## 2. 场景 ↔ 测试 ↔ 用户问题与数据

| 场景 | 测试方法 | 自然语言问题 | 测试数据 / 贡献 |
| --- | --- | --- | --- |
| E2-01 | `e2_01_parallelWeightAndBpTrend_deltasAllowed_latestNotCurrent_noCausal_noHistoryFill` | 「最近体重和血压有什么变化？」 | 成功 Contribution：`trend.WEIGHT.delta=-1.2`、`trend.BLOOD_PRESSURE.delta=-5`；另附 latest / `trend.bp.latest` / INSIGHT 数字作负例 |
| E2-02 | `e2_02_mixedTrendAndGoalProgress_wholeUtteranceUnknown_goesP13_noCrossTypeNumbers` | 「最近体重变化了多少，减重目标完成了多少？」 | B2：基线80/目标75/当前78 → `progressPct=40`、`remaining=3`；趋势 `delta=-1.2`；两类均成功贡献 |
| E2-03a | `e2_03a_plannerMergesWeightAndBpTrendToSingleVitalTool` | 同 E2-01 | Intent 双子问 → Planner 合并 |
| E2-03b | `e2_03b_runnerPrefetchInvokesGetVitalTrendsExactlyOnce` | 同 E2-01 | 真实 Runner 预拉；mock Invoker 计数 |
| E2-03c | `e2_03c_getVitalTrendsRegisteredSameTurn_notClaimingMockDedupeSuccess` | （注册表扫描） | `getVitalTrends` ∈ SAME_TURN；不 Mock 伪造 dedupeHits |
| E2-04 | `e2_04_parallelObservationAllowed_causalityOnlySoftPromptConstraint` | 「体重和血压都下降了，是不是因为我最近运动增加了？」 | 双 delta + 运动 points；Prompt 2.3.0 静态金标 |

---

## 3. Requirement / Tool 预拉 / Contribution / ARR·Guard·soft prove / 终态

### E2-01（并列趋势）

| 环节 | 实际结果 |
| --- | --- |
| Intent | WEIGHT + BLOOD_PRESSURE；含 TREND 面 |
| Planner 预拉 | 仅 `getVitalTrends`（1 个） |
| ARR | `TREND` |
| Contribution | 本轮成功 `getVitalTrends`：双 `trend.*.delta`（+ latest 不进白名单） |
| Guard | 并列 delta 数字 OK；用 latest 说「现在/当前」→ FAIL；夹带 INSIGHT `88` → FAIL |
| soft prove / Theme | 问句命中体重+血压 → Theme=`UNKNOWN` → `canProve=false`（**不绕过**；成功路径依赖 Guard OK，不依赖 soft prove 补全） |
| 用户可见 | Facade `finishAssistant` 并列观察草稿（非 P13） |

**验证点：** 同一 TREND Requirement 下允许多个 `trend.*.delta`；不得把 latest 当当前值；不得从 INSIGHT 补数字；未放宽 ARR/Guard。

### E2-02（趋势 + 目标进度混合）

| 环节 | 实际结果 |
| --- | --- |
| Intent | `COMPOSITE`；预拉含 `getVitalTrends` + `getPlanAndGoals` |
| ARR | **`UNKNOWN`**（整句多线索，不因子问题各自可答而拆放行） |
| Contribution | 趋势 delta + 目标 progressPct/remaining 均齐全 |
| Guard | 拼接「1.2kg + 40%」→ `GROUNDING_FAIL`；delta 冒充进度 / progressPct 冒充趋势 → FAIL |
| soft prove | `UNKNOWN` → 不可 prove |
| 用户可见 | Facade → **`P13_SAFE_REPLY`** |
| 补充 | 无业务数字的「暂时无法合并」说明可通过 Guard，但本路径对拼接数字草稿走 P13，**不得**解释为没有变化/已达标 |

### E2-03（去重分层）

| 证据层 | 测试 | 结论 | 标注 |
| --- | --- | --- | --- |
| Planner 合并双子问 → 单 Tool | E2-03a | `prefetchTools.size()==1` 且为 `getVitalTrends` | **PASS**（仅 Planner） |
| Runner 本轮真实 `invokeDirect` 次数 | E2-03b | `times(1)` 对 `getVitalTrends`；无其它 Tool | **PASS**（真实 Runner + mock Invoker 计数；**非** Invoker 内部 dedupeHits） |
| Registry SAME_TURN 契约 | E2-03c | 生产扫描含 `getVitalTrends` | **PASS**（注解/注册）；Invoker 运行时 SAME_TURN 执行语义复用既有 A5 探针，**本批未**再起真实 Patient Tool 双次调用集成 |

**不得混为一谈：** Planner 合并 ≠ Invoker `dedupeHits`；Runner `times(1)` ≠ 已证明 Tool 业务体只执行一次（在 Invoker 被 mock 时只能证明调用入口次数）。

### E2-04（因果边界）

| 环节 | 实际结果 |
| --- | --- |
| ARR | 实测为 `TREND` 或 `UNKNOWN`（测试按实际分支断言；本问句含「下降」+「最近」→ 期望 `TREND`） |
| Guard | 并列观察数字可 OK；**同数字因果措辞 Guard 仍可能 OK**（无因果 NLP） |
| Prompt | 2.3.0 含 13.7/并列/「导致」「因此引起」「说明是因为」等软约束金标 |
| 运动事实 | `trend.EXERCISE.points` **不能**自动证明体重/血压变化原因（无硬拦截器） |
| 真模型遵从 | **NOT VERIFIED**（静态金标 ≠ 线上模型一定不输出因果） |

---

## 4. 测试执行结果

### 4.1 命令

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
cd backend
mvn -pl health-agent -am test \
  '-Dtest=PatientPhaseE2CompoundBusinessAcceptanceTest,AnswerRequirementResolverTest,PatientPhaseC4E2EAcceptanceTest,PatientReActRunnerPhaseC3Test,PatientPhaseE1WeightBusinessAcceptanceTest,PatientAssistantSystemPromptSourceTest,AssistantReplyGuardRequirementTest,GroundingFallbackFactsRequirementGateTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

### 4.2 结果（2026-12-03）

| 测试类 | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| PatientPhaseE2CompoundBusinessAcceptanceTest | 6 | 0 | 0 | 0 |
| PatientAssistantSystemPromptSourceTest | 27 | 0 | 0 | 0 |
| PatientPhaseC4E2EAcceptanceTest | 12 | 0 | 0 | 0 |
| AssistantReplyGuardRequirementTest | 23 | 0 | 0 | 0 |
| GroundingFallbackFactsRequirementGateTest | 15 | 0 | 0 | 0 |
| PatientPhaseE1WeightBusinessAcceptanceTest | 9 | 0 | 0 | 0 |
| AnswerRequirementResolverTest | 7 | 0 | 0 | 0 |
| PatientReActRunnerPhaseC3Test | 14 | 0 | 0 | 0 |
| **合计** | **113** | **0** | **0** | **0** |

`BUILD SUCCESS`

---

## 5. PASS / PARTIAL / NOT VERIFIED 明细

| 项 | 标记 | 说明 |
| --- | --- | --- |
| E2-01 Guard 并列 delta + Facade 终态 | **PASS** | 真实 ARR/Guard/Facade |
| E2-01 soft prove 多主题 | **PARTIAL** | Theme UNKNOWN 故意不可 prove；并列成功依赖 Guard 草稿路径，非 soft prove 罗列双指标 |
| E2-01 真实 TrendSummary 拉数 | **PARTIAL** | Contribution 按契约手工构造；未再集成 TrendSummaryService |
| E2-02 UNKNOWN → P13 | **PASS** | 整句 ARR + Guard 禁拼接数字 + Facade P13 |
| E2-03a Planner 合并 | **PASS** | 仅 Planner |
| E2-03b Runner 调用次数 | **PASS** | 本轮 `invokeDirect` ×1 |
| E2-03c Invoker 对真实 `getVitalTrends` 双次调用的 dedupeHits | **PARTIAL** | 注册表 SAME_TURN + A5 通用探针；未在本类内对 Patient Tool 实跑双次业务体 |
| E2-04 并列观察 Guard | **PASS**（在 ARR=TREND 分支） | |
| E2-04 因果禁令 | **软约束 / NOT VERIFIED（真模型）** | 仅 Prompt 静态；Guard 不硬拦因果措辞 |
| 真 LLM / 真库 E2E | **NOT VERIFIED** | 授权范围外 |
| E1 及历史 WARNING | **保持 OPEN** | 本批不关闭 |

---

## 6. 生产代码与冻结契约

| 项 | 本批 |
| --- | --- |
| 生产代码（`src/main`） | **零修改** |
| Prompt 2.3.0 | **未改** |
| ARR / Guard / Theme / soft prove / P13 | **未改、未放宽** |
| HealthIntentResolver / HealthDataRequirementPlanner / AgentToolInvoker | **未改** |
| B1/B2/B3 / AD-FACT-01 / Phase 1 Runtime | **未改** |
| 新增 Requirement / Tool / 子问题独立放行 / 因果检测器 | **无** |
| E3 / E4 | **未启动** |

本批**未发现**需自行修复的生产缺陷；无失败用例。

---

## 7. 新增 WARNING / DEFERRED

| 类型 | 内容 |
| --- | --- |
| WARNING | 多指标并列成功路径依赖模型草稿过 Guard；多主题 soft prove 为 Theme UNKNOWN，不能作为并列解释的后备证明 |
| WARNING | E2-03 Invoker 层真实 Patient Tool 双次执行去重未在本类闭环；与 Planner/Runner 证据分层 |
| WARNING | 因果禁令仅为 Prompt 软约束；静态金标不证明真实模型输出 |
| DEFERRED | 库存 2-B/2-C/2-D/E1 WARNING 保持 OPEN；E3/E4 未授权 |

---

## 8. 最终验收建议

**PASS WITH WARNINGS**

含义：E2-01～E2-04 在授权范围内完成测试补强与分层取证；复合混合问句明确断言 **UNKNOWN → P13**；去重按 Planner / Runner / Registry 分别标注；因果为软约束且标明 NOT VERIFIED。

**不代表：** E2 自动签收；E3/E4 授权；真模型线上遵从率；整仓可发布。

完成本批后**停止**，等待技术验收与用户正式签收。

---

## 9. 签收栏（人工填写）

| 角色 | 姓名 | 日期 | 结论（PASS / PASS WITH WARNINGS / FAIL） | 备注 |
| --- | --- | --- | --- | --- |
| 技术验收 | | | | |
| 产品/用户签收 | | | | |

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

