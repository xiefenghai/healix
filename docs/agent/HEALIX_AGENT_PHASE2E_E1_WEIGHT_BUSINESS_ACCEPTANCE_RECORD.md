# Healix Agent Phase 2-E / E1：体重业务闭环测试补强验收记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2E_E1_WEIGHT_BUSINESS_ACCEPTANCE_RECORD` |
| 阶段 | Phase 2-E / E1 |
| 范围 | 体重业务场景 1～7、9 测试补强 |
| 版本 | **v1.0** |
| 状态 | **READY_FOR_SIGN** |
| 验收结论建议 | **PASS WITH WARNINGS** |
| 执行日期 | 2026-12-03 |
| 库存依据 | `HEALIX_AGENT_PHASE2E_BUSINESS_ACCEPTANCE_INVENTORY.md` v0.1 |
| Prompt | `PatientAssistantSystemPrompt` **2.3.0**（本批**未改**） |
| 生产代码修改 | **零** |
| E2/E3/E4 授权 | **无** |

---

## 1. 修改文件清单

| 文件 | 动作 |
| --- | --- |
| `backend/health-agent/src/test/java/com/healix/agent/assistant/PatientPhaseE1WeightBusinessAcceptanceTest.java` | **新增**（9 用例） |
| `docs/agent/HEALIX_AGENT_PHASE2E_E1_WEIGHT_BUSINESS_ACCEPTANCE_RECORD.md` | **新增**（本记录） |

生产代码、Prompt、已签收设计正文：**零修改**。

---

## 2. 场景 ↔ 测试 ↔ 验证内容

| 场景 | 测试方法 | 自然语言问题 | 测试事实 | 预期 | 用户可见 |
| --- | --- | --- | --- | --- | --- |
| E1-01 | `e1_01_goalProgress_withValidWeight_answersWithProgressPct_notLatest` | 「我的减重目标完成了多少？」 | B2：基线80/目标75/当前78 → progressPct=40、remaining=3 | ARR=`GOAL_PROGRESS`；Guard 放行仅含 40% 的草稿；latest 冒充失败；Facade 完成非 P13 | **是**（Facade `finishAssistant` 正文） |
| E1-02a | `e1_02a_currentWeight_noGoal_latestCannotGround_goesP13` | 「我现在体重多少？」 | 仅 `trend.WEIGHT.latest=72.5` | B-compat：不可 prove；Guard 失败；Facade → **P13** | **是**（P13） |
| E1-02b | `e1_02b_weightTrend_withDelta_canAnswer_withoutInventingGoalProgress` | 「最近体重有什么变化？」 | `delta=-1.2` + latest | ARR=`TREND`；可答变化；夹带「完成40%」失败；Facade 完成 | **是** |
| E1-03 | `e1_03_goalRemaining_noValidCurrent_noFakeZero_goesP13` | 「距离目标还差多少？」 | B2：无 reading → missing；无 remaining/pct | 禁 0/0%；不可 prove；Facade → **P13** | **是**（P13） |
| E1-04 | `e1_04_expiredBeyond14Days_notValidCurrent_latestCannotAnswerNow_goesP13` | 「我现在体重多少？」 | Selector：15 天前记录不入选；贡献仅旧 latest+stale | 不得作当前值；Facade → **P13** | **是**（P13） |
| E1-05 | `e1_05_jinUnit_noProgressFields_progressQuestion_goesP13` | 「我的减重目标完成了多少？」 | 目标单位斤 → missing=单位不一致；无 pct/remaining/reached | 不换算；Facade → **P13** | **是**（P13） |
| E1-06 | `e1_06_outOfRangeVitals_skipped_noProgress_fakeNumberFails` | 「为什么没有计算体重进度？」 | 超范围 10/400kg → Selector 空；B2 无 pct | 伪造「进度40%」Guard 失败；无数字说明可过（若 ARR=UNKNOWN） | **部分**（Guard 层；未走 Facade 全文路径） |
| E1-07 | `e1_07_trendInsufficient_noDelta_cannotInventChange_goesP13` | 「最近一周体重变化了多少？」 | 仅 latest+points=1，无 delta | 不可 prove；编造变化失败；Facade → **P13** | **是**（P13）；delta 缺失由贡献构造，**未**再调 TrendSummaryService |
| E1-08 | `e1_08_maintain_noPctRemainingReached_statusGoesP13` | 「维持目标达标了吗？」 | B2 MAINTAIN：drift/current；无 pct/remaining/reached | STATUS 不可 prove；「达标/100%」失败；Facade → **P13** | **是**（P13） |

---

## 3. 正常回答 vs P13 判定

| 判定 | 场景 |
| --- | --- |
| **可正常回答**（Guard OK + Facade 非 P13） | E1-01（进度%）；E1-02b（有 delta 的趋势） |
| **必须 P13** | E1-02a、E1-03、E1-04、E1-05、E1-07、E1-08 |
| **可解释不足但不可给数字** | E1-06（无数字说明 OK；带进度数字 FAIL） |

---

## 4. 测试执行

### 4.1 命令

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
cd backend
mvn -pl health-agent -am test \
  '-Dtest=PatientPhaseE1WeightBusinessAcceptanceTest,AssistantPhaseB2GoalProgressTest,LatestValidWeightSelectorTest,GoalProgressCalculatorTest,AssistantReplyGuardRequirementTest,AssistantPhaseB3RequirementGateTest,GroundingFallbackFactsRequirementGateTest,AnswerRequirementResolverTest,PatientPhaseC4E2EAcceptanceTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

### 4.2 结果（2026-12-03）

| 测试类 | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| PatientPhaseE1WeightBusinessAcceptanceTest | 9 | 0 | 0 | 0 |
| AssistantPhaseB2GoalProgressTest | 15 | 0 | 0 | 0 |
| LatestValidWeightSelectorTest | 15 | 0 | 0 | 0 |
| GoalProgressCalculatorTest | 13 | 0 | 0 | 0 |
| AssistantReplyGuardRequirementTest | 23 | 0 | 0 | 0 |
| AssistantPhaseB3RequirementGateTest | 8 | 0 | 0 | 0 |
| GroundingFallbackFactsRequirementGateTest | 15 | 0 | 0 | 0 |
| AnswerRequirementResolverTest | 7 | 0 | 0 | 0 |
| PatientPhaseC4E2EAcceptanceTest | 12 | 0 | 0 | 0 |
| **合计** | **117** | **0** | **0** | **0** |

`BUILD SUCCESS`

---

## 5. 是否真实覆盖用户可见行为

| 覆盖层次 | 说明 |
| --- | --- |
| **已覆盖** | 真实 `AnswerRequirementResolver` + 真实 `AssistantReplyGuard` + Facade `finishAssistant` 正文（P13 或放行草稿）；B2 / Selector 事实计算 |
| **Mock 边界** | `PatientReActRunner` 返回草稿与 Contribution（不跑真实 LLM / 不跑真实 Tool HTTP）；`SafetyValidator` 透传；会话/consent 桩 |
| **未覆盖** | 真实模型是否遵守 Prompt（无因果、stale 话术）；完整 DB→TrendSummary→Tools→ReAct 真链 |

因此：E1 验证的是**既有契约下的业务闭环（问句→事实→接地→可见终态）**，不是真模型 E2E。

---

## 6. PARTIAL / NOT VERIFIED

| 项 | 标记 | 原因 |
| --- | --- | --- |
| E1-06 Facade 全文路径 | **PARTIAL** | 以 Guard + 事实层为主；未再 stub 一整条 Facade P13（问句 ARR 常为 UNKNOWN） |
| E1-07 TrendSummaryService 直接调用 | **PARTIAL** | 用「无 delta 贡献」表达点不足；点数不足生成逻辑复用既有 Trend 单测，本类未重复拉起 MetricService |
| 无依据因果 NLP | **NOT VERIFIED** | 设计 LIMITATION；本批不新增检测器；E1-01 仅验证 latest 冒充失败，非因果句拦截 |
| stale 必须出现在最终用户话术 | **NOT VERIFIED** | Prompt 软约束；E1-04 验证不得用过期值作当前值 → P13 |
| 真 LLM / 真库 | **NOT VERIFIED** | 库存已列；本批不做 |
| 既有 2-B/2-C WARNING | **保持 OPEN** | 本批不关闭 |

---

## 7. 生产代码与冻结契约

| 项 | 本批 |
| --- | --- |
| 生产代码（`src/main`） | **零修改** |
| Prompt 2.3.0 | **未改** |
| ARR / Guard / Theme / soft prove / P13 | **未改** |
| B1/B2/B3 / AD-FACT-01 | **未改** |
| Runtime / A6 / SSE | **未改** |

未发现需暂停 E1 的生产缺陷；无失败用例需保留缺陷证据。

---

## 8. 新增 WARNING / DEFERRED

| 类型 | 内容 |
| --- | --- |
| WARNING | E1 闭环依赖 mock Runner 草稿；正式产品体验仍依赖模型遵从 Prompt |
| WARNING | E1-07 未在本类内重复 TrendSummaryService 集成拉数 |
| DEFERRED | 库存所列 2-B/2-C/2-D 项保持 OPEN；E2～E4 未授权 |

---

## 9. 最终结论建议

**PASS WITH WARNINGS**

含义：场景 1～7、9 在「问句 → 事实计算/贡献 → ARR → 真实 Guard → Facade 可见终态（或 Guard 层不足说明）」上达到本批授权的测试补强目标；WARNING 如上，**不**自动转整改任务。

**不代表：** E1 自动签收；E2/E3/E4 授权；整仓可发布；真模型线上效果。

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

