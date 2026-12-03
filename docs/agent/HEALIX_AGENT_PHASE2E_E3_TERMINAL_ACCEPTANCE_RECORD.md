# Healix Agent Phase 2-E / E3：异常终态业务验收记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2E_E3_TERMINAL_ACCEPTANCE_RECORD` |
| 阶段 | Phase 2-E / E3 |
| 范围 | A6 四态（ABORT / PERMISSION / UNKNOWN / BUSINESS）+ SSE 终态 |
| 版本 | **v1.0** |
| 状态 | **READY_FOR_SIGN** |
| 验收结论建议 | **PASS WITH WARNINGS** |
| 执行日期 | 2026-12-03 |
| 库存依据 | `HEALIX_AGENT_PHASE2E_BUSINESS_ACCEPTANCE_INVENTORY.md`（场景 12） |
| E1/E2 基线 | E1 / E2 验收记录（SIGNED_WITH_WARNINGS） |
| Prompt | `PatientAssistantSystemPrompt` **2.3.0**（本批**未改**） |
| 生产代码修改 | **零**（本批新增文件仅测试与本文档） |
| E4 授权 | **无** |

---

## 1. 修改文件清单

| 文件 | 动作 |
| --- | --- |
| `backend/health-agent/src/test/java/com/healix/agent/assistant/PatientPhaseE3TerminalAcceptanceTest.java` | **新增**（10 用例） |
| `docs/agent/HEALIX_AGENT_PHASE2E_E3_TERMINAL_ACCEPTANCE_RECORD.md` | **新增**（本记录） |

生产代码、Prompt、ARR/Guard/Theme/P13、异常分类、SSE 协议、Facade 终态逻辑：**零修改**。

---

## 2. 第一步只读盘点（既有覆盖 → 缺口 → 本批补充）

| 场景 | 既有测试 | 缺口 | 本批补充 |
| --- | --- | --- | --- |
| E3-01 ABORT | C3：`hardContextAbort_stopsPrefetchAndRethrows`、`budgetAbort_*`；A6/A7/A8 harness | **ABORT 经 Facade SSE** 用户可见终态不完整（库存 GAP） | `e3_01_runner_*` + **`e3_01_facade_abort_sse_*`** |
| E3-02 PERMISSION | C3：`permissionFailure_stopsPrefetchAndRethrows`；C4：`facade_permissionFromRunner_syncRethrows`；Tools：`buildThrowsPermission_*` | PERMISSION **SSE** 单次 error / 文案消毒 / 不重抛 | `e3_02_runner_*` + **`e3_02_facade_permission_sse_*`** |
| E3-03 UNKNOWN | C3：`unknownFailure_stopsPrefetchAndDoesNotEnterReAct`；C4：`facade_unknownFromRunner_failsSafe_*`（未钉死 message） | 精确 **`PATIENT_UNAVAILABLE`** + 不泄露 `ex.getMessage()` | `e3_03_runner_*` + **`e3_03_facade_unknown_*`** |
| E3-04 BUSINESS | C3：续跑 + 无失败贡献；C4：`runner_businessContinues*`、`guard_failedToolContribution*`；Tools；SseTest 422 | Facade 冒泡 BUSINESS **不得升格 LLM_ERROR** 命名锁 | `e3_04_runner_*` + `e3_04_failedContribution*` + **`e3_04_facade_businessSse_*`** |
| E3-05 SSE | `PatientAssistantFacadeBusinessExceptionSseTest`（422 / 不安全文案） | 横切：终态后无业务事件 / 无重复 error（含 UNKNOWN） | **`e3_05_sse_afterTerminalError_*`** |

避免重复建设：不重写 A6 分类学全文；不重开 SSE 协议设计。

---

## 3. E3 场景覆盖表

| 场景 | 测试方法 | 预期行为 | 实际结果 | 判定 |
| --- | --- | --- | --- | --- |
| E3-01 Runner | `e3_01_runner_hardAbort_stopsPrefetch_noReAct` | ABORT 停预拉、不进 ReAct、不续 Tool | 抛 `AgentExecutionAbortedException`；未调下一 Tool / agent | **PASS** |
| E3-01 Facade | `e3_01_facade_abort_sse_failed_emptyFinal_singleError_noDone_noReplace` | FAILED；`finalText=""`；单次 `error`；code=`CONTEXT_ERROR`；message=`PATIENT_UNAVAILABLE`；无 done/replace | 与预期一致；不泄露 `CONTEXT_MISSING` | **PASS** |
| E3-02 Runner | `e3_02_runner_permission_stops_notTreatedAsBusinessContinue` | 403 停；不按 BUSINESS 续跑 | 停；未调 `getPlanAndGoals` / agent | **PASS** |
| E3-02 Facade SSE | `e3_02_facade_permission_sse_singleError_sanitized_noDone_noRethrow` | FAILED；code=`403`；message=`没有权限执行这个操作。`；无 done/replace；流式不重抛 | 与预期一致；不回传「无权访问该就诊人」 | **PASS** |
| E3-03 Runner | `e3_03_runner_unknown_stopsEntireTurn_noReAct` | 整轮停；不进 ReAct | 抛 `IllegalStateException`；未续预拉 | **PASS** |
| E3-03 Facade | `e3_03_facade_unknown_failed_llmError_patientUnavailable_emptyFinal_draftNullPath` | **FAILED → LLM_ERROR → PATIENT_UNAVAILABLE → finalText=""**（draft 路径置 null） | 与 2-C.3 已签收行为一致；不泄露内部异常串 | **PASS** |
| E3-04 Runner | `e3_04_runner_business_continuesNextPrefetch_notUpgradedToUnknown` | BUSINESS 续下一独立预拉；进 ReAct | 顺序：trends fail → plan ok → agent | **PASS** |
| E3-04 Guard | `e3_04_failedContributionCannotGround_successFactsStillSubjectToGuard` | 失败贡献不可接地；成功贡献仍守 Guard | FAIL / OK / 夹带进度 FAIL | **PASS** |
| E3-04 Facade | `e3_04_facade_businessSse_notUpgradedToLlmError` | 冒泡 BUSINESS → code=`422` 非 `LLM_ERROR` | 与预期一致 | **PASS** |
| E3-05 SSE | `e3_05_sse_afterTerminalError_noBusinessContent_andNoDuplicateError_unknown` | 单次 error；其后无 replace/delta/done/error；无内部 message | 与预期一致 | **PASS** |

---

## 4. 测试执行结果

### 4.1 命令（指定范围，**非**整仓）

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
cd backend
mvn -pl health-agent -am test \
  '-Dtest=PatientPhaseE3TerminalAcceptanceTest,PatientReActRunnerPhaseC3Test,PatientPhaseC4E2EAcceptanceTest,PatientAssistantFacadeBusinessExceptionSseTest,PatientAssistantFacadeBusinessExceptionSyncTest,AgentErrorsA6TaxonomyRegressionTest,PatientAssistantToolsContributionTest,PatientPhaseE1WeightBusinessAcceptanceTest,PatientPhaseE2CompoundBusinessAcceptanceTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

### 4.2 结果（2026-12-03）

| 测试类 | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| **PatientPhaseE3TerminalAcceptanceTest（新增）** | **10** | **0** | **0** | **0** |
| PatientPhaseC4E2EAcceptanceTest | 12 | 0 | 0 | 0 |
| PatientAssistantFacadeBusinessExceptionSseTest | 2 | 0 | 0 | 0 |
| PatientAssistantFacadeBusinessExceptionSyncTest | 2 | 0 | 0 | 0 |
| PatientPhaseE2CompoundBusinessAcceptanceTest | 6 | 0 | 0 | 0 |
| PatientPhaseE1WeightBusinessAcceptanceTest | 9 | 0 | 0 | 0 |
| PatientAssistantToolsContributionTest | 9 | 0 | 0 | 0 |
| PatientReActRunnerPhaseC3Test | 14 | 0 | 0 | 0 |
| AgentErrorsA6TaxonomyRegressionTest | 8 | 0 | 0 | 0 |
| **合计（本命令）** | **72** | **0** | **0** | **0** |

构建：`health-agent` 模块及相关依赖 **BUILD SUCCESS**。

**声明：** 以上为指定测试子集通过，**不得**表述为整仓测试通过。

---

## 5. 生产代码与冻结契约核查

| 项 | 本批 |
| --- | --- |
| 生产代码（`src/main`） | **本批零修改** |
| System Prompt 2.3.0 | **未改** |
| Phase 1 Runtime / A6 分类 / SSE 协议 | **未改** |
| ARR / Guard / Theme / P13 | **未改** |
| 异常分类与 Facade 终态行为 | **未改**（仅测试断言既有行为） |
| E4 | **未启动** |

说明：工作区可能仍有历史未提交的 `src/main` 差异（来自先前批次），**不属于本批 E3 变更**；E3 交付物仅为上表两个新增文件。

---

## 6. WARNING / DEFERRED / 未覆盖限制

| 类型 | 内容 |
| --- | --- |
| WARNING | Facade 层异常终态测试仍 mock Runner 抛错；真实 Tool→Runner→Facade 一体链未在本类重复拉起 |
| WARNING | PERMISSION **同步**重抛契约复用 C4/SyncTest；本批主补 **SSE** 路径 |
| WARNING | JWT / peopleId 端到端隔离仍属历史 DEFERRED，本批不关闭 |
| WARNING | Controller / 真实 Spring MVC SSE 推流未集成（与既有 SseTest 同层限制） |
| DEFERRED | 库存 2-B/2-C.4：真 LLM/真库、跨会话污染、F2 隐藏 plan 等保持 OPEN |
| DEFERRED | E4（方案执行 / 指代追问 / InputGuard 短语）未授权 |
| NOT VERIFIED | 真实浏览器/客户端消费 SSE 事件序；非本批范围 |
| LIMITATION | `budgetAbort`（TOOL_CALLS）Runner 可回落无模型结果——沿用 C3，本批未再扩写 |

未发现需本批记录为阻断的生产缺陷；无失败用例。

---

## 7. 最终验收建议

**PASS WITH WARNINGS**

含义：E3-01～E3-05 在授权范围内完成异常终态行为验收；UNKNOWN 精确锁定 2-C.3 契约；ABORT/PERMISSION Facade SSE 缺口已补测；BUSINESS 不升格 UNKNOWN/LLM_ERROR；SSE 终态不变量成立。WARNING 如上，**不**自动转整改，**不**自行宣布用户签收。

完成本批后**停止**。等待正式验收与签收；**不启动 E4**。

---

## 8. 签收栏（人工填写）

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

