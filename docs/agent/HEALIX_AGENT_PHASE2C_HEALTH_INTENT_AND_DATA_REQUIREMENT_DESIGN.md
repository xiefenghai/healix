# Healix Agent Phase 2-C：健康问题理解与数据需求规划架构设计

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2C_HEALTH_INTENT_AND_DATA_REQUIREMENT_DESIGN` |
| 阶段 | Phase 2-C |
| 版本 | **v0.2** |
| 状态 | **SIGNED** |
| 性质 | 健康问题理解与数据需求规划架构设计（已签收基线） |
| 落档日期 | 2026-12-03 |
| 签收日期 | 2026-12-03 |
| 编码授权 | **无** |
| 实施授权 | **无** |

**授权边界：** 本文档作为 Phase 2-C **健康问题理解与数据需求规划设计**已正式签收（状态词使用 `SIGNED`，**不**另标 `ACCEPTED` / `APPROVED` / `READY_FOR_IMPLEMENTATION`）。  
**签收 ≠ 编码授权。** **不**批准编码实现；**不**修改 Phase 1 冻结契约；**不**自动进入 Phase 2-C 实施切片或 Phase 2-D（须用户另行指令）；**不**关闭 Phase 2-B WARNING / DEFERRED。

> 前序草案（非正式授权文件名）：`docs/agent/HEALIX_AGENT_PHASE2C_HEALTH_INTENT_AND_REQUIREMENT_PLANNING_DESIGN.md`（DESIGN_DRAFT）。**以本文档 ID 与路径为准**作为 Phase 2-C 已签收设计基线。

### 修订记录

| 版本 | 日期 | 摘要 |
| --- | --- | --- |
| **v0.1** | 2026-12-03 | 正式授权下的 PROPOSED 提案：问题理解、数据需求规划、复合问题、Prompt 真源、Free/Care、兼容性与分期；仅文档。 |
| **v0.2** | 2026-12-03 | 签收前收敛：复合接地边界、多 Tool 预拉 Runtime 边界、体重事实映射（2-B）、Prompt Hash 定义；Intent 最小金标；不扩产品范围、不新建 AD。 |
| 签收 | 2026-12-03 | 用户正式签收 v0.2；状态 → **SIGNED**。编码授权 / 实施授权仍为 **无**。 |
| **架构调整记录** | 2026-12-03 | **用户授权直接重构**：废弃关键词 `HealthIntentResolver` / 关键词 ARR；改为本轮一次模型驱动 `HealthUnderstanding`，Planner 与 ARR **共享同一份结果**。历史 v0.2 SIGNED 文本保留不改写；以本行与代码实现为准。Guard / Runtime / A6 / P13 **不变**。 |

### 引用基线（仓库实际路径）

| 基线 | 路径 | 约束状态 |
| --- | --- | --- |
| Phase 1 Runtime 冻结 | `docs/agent/HEALIX_AGENT_RUNTIME_ARCHITECTURE_FROZEN_RECORD.md` | **FROZEN** |
| Phase 1 Runtime 详细设计 | `docs/agent/Healix Agent Phase 1：Runtime 运行时架构详细设计.md` | v1.2 |
| Phase 2-A 库存 | `docs/agent/HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md` | **SIGNED** |
| Phase 2-B 事实处理 | `docs/agent/HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN.md` | **SIGNED** v0.2 |
| Phase 2-B Batch 1～4 | `docs/agent/HEALIX_AGENT_PHASE2B_BATCH1_4_ACCEPTANCE_RECORD.md` | **SIGNED_WITH_WARNINGS** |
| AD-FACT-01 | `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` + Round 2 验收 | 已签收 |
| B1 / B2 / B3 | Phase 1-B 决策与验收记录 | 已签收，不变 |

---

## 1. 文档元信息与授权边界

见文首。本稿已于 **2026-12-03** 正式签收（`SIGNED`）。**签收不等于编码授权**；未获另文实施授权前**不得编码**。

---

## 2. Phase 2-C 目标与非目标

### 2.1 目标

在 Phase 1 冻结 Runtime 与 Phase 2-B 已签收事实/接地能力之上，设计一层**轻量、可测试、可维护**的：

1. **健康问题理解**（Health Intent Resolver 职责）；  
2. **数据需求规划**（Health Data Requirement Planner 职责）；  
3. **复合问题**拆解与多 Tool **需求**编排（执行仍走现有 Invoker / ReAct）；  
4. **Prompt 单一真源**与可证明审计一致性；  
5. **Free / Care** 工具边界策略（默认不改冻结 Policy）。

逻辑职责链路（**≠**必须新增多个独立 Agent / Orchestrator）：

```text
用户问题
  → 健康问题理解
  → 复合问题拆解
  → 数据需求规划
  → 现有 Patient Agent / Tool Runtime
  → Phase 2-B 健康事实处理
  → AD-FACT-01 接地校验
  → LLM 组织回答
```

### 2.2 非目标

| 非目标 | 说明 |
| --- | --- |
| 重构 Phase 1 Runtime | Invoker / Policy / Budget / A6 / SSE / 去重等冻结 |
| 重写或替换 ReAct / AiServices | LangChain4j **0.35.0** 保持 |
| 新建庞大通用 Orchestrator / 第二套调度 | 禁止 |
| 新建平行事实框架 | 禁止与 AD-FACT-01 平行 |
| 合并或改造 AnswerRequirementResolver 为业务意图模块 | 禁止 |
| 放宽 B-compat / legacy 数字绕行 | 禁止 |
| 模型提供 peopleId | 禁止 |
| 本阶段新增评估/报告/饮食等 Patient Tool | 禁止（仅缺口分析） |
| 关闭 2-B WARNING / DEFERRED | 禁止 |
| 自动进入 2-D | 禁止 |

### 2.3 设计原则

1. 不重构 Phase 1 Runtime。  
2. 不重复建设 ReAct。  
3. 不建立庞大通用 Orchestrator。  
4. 不新建与 AD-FACT-01 平行的事实框架。  
5. 后端负责查询、计算、有效性、权限。  
6. LLM 负责开放语义与自然语言表达。  
7. 确定性规则负责安全边界与接地校验。  
8. 复合问题在**规划与验收**上可对照各子问的数据需求；**接地放行仍走整句 ARR + 既有 Guard**，首期**不**增加子问题独立放行。  
9. Free/Care 权限以后端可信上下文为准。  
10. 优先简单、可测试、可维护。

---

## 3. 当前架构和真实调用链

### 3.1 调用链（代码事实）

```text
CAssistantController
  → PatientAssistantFacade.send
       → consent / prepareTurn / AgentExecutionContext.open(PATIENT budget)
       → AgentToolPolicy.resolve(..., inCare)
       → AssistantInputGuard
       → PatientReActRunner.run
            → PatientAssistantTurnContext.open(可信 accountId/peopleId/inCare)
            → prefetch(topic|weakIntent)  // 至多一个 invokeDirect
            → buildEnvelope → PatientAssistantAgent.handle (AiServices)
                 → PlannerChatModelGuard + AgentRuntimeToolProvider
                 → AgentToolInvoker → PatientAssistantTools
                 → AssistantContextBuilder → tryBuildContribution → register
            → [planner 不可用] runFallback
       → AnswerRequirementResolver.resolve(userMessage)   // 仅接地
       → AssistantReplyGuard.validate(..., requirement, contributions)
       → GROUNDING_FAIL → soft prove / B3 罗列或 P13
       → finishAssistant；审计 promptVersion / promptSha256
```

| 节点 | 类 / 方法 | 路径 |
| --- | --- | --- |
| HTTP | `CAssistantController` | `backend/health-app/.../CAssistantController.java` |
| 编排 | `PatientAssistantFacade.send` | `backend/health-agent/.../PatientAssistantFacade.java` |
| ReAct | `PatientReActRunner.run` / `prefetch` / `buildEnvelope` | `.../react/PatientReActRunner.java` |
| System | `PatientAssistantAgent` `@SystemMessage` | `.../react/PatientAssistantAgent.java` |
| Tools | `PatientAssistantTools` 四零参 | `.../react/PatientAssistantTools.java` |
| 装配 | `StaffCockpitAgentConfig.patientAssistantAgent` | `.../react/StaffCockpitAgentConfig.java` |
| 审计 Prompt | `AssistantPromptComposer.composeSystem` / `sha256` | `.../AssistantPromptComposer.java` |
| 接地 | `AnswerRequirementResolver` / `AssistantReplyGuard` / `GroundingFallbackFacts` | `.../assistant/` |

### 3.2 Patient Tools（Registry 实测）

生产扫描仅 `PatientAssistantTools` + `StaffAgentTools`。C 端可见且 Policy 放行：**四个**零参只读工具——`listCapabilities`、`getVitalTrends`、`getPlanAndGoals`、`getServiceMode`。Staff 工具不进入 Patient。

### 3.3 预算（Patient）

`AgentExecutionBudget.forPatient`：`maxToolRounds=3`，`maxPlannerRequests=4`，`maxToolCalls=4`，`deadlineMs=120s`（enforce 默认可为观测模式，以配置为准）。

---

## 4. 当前问题理解能力缺口

| 缺口 | 证据 | 影响 |
| --- | --- | --- |
| 无结构化业务意图层 | 仅 `@SystemMessage` 规则 + `weakIntentFromMessage` | 复合/模糊不可测、不稳定 |
| Prefetch 单工具 | `PatientReActRunner.prefetch` 一次 `invokeDirect` | 「趋势+计划」首拉不全 |
| Requirement ≠ 意图 | `AnswerRequirementResolver` 只服务接地；复合多线索 → UNKNOWN | 不能当 Planner |
| Prompt 双源 | 运行时注解 vs `SKILL.md`；Hash 用 SKILL+sheet | 审计≠真实 system |
| 评估/报告/饮食无 Patient Tool | Phase 2-A；`PatientBizTools` 未进 Registry | 能力文案易夸大 |
| 多 Tool 同轮行为 | 依赖 LC4j 0.35.0 内部 | **未用本仓契约充分证明** |
| Free 可见计划 Tool | Policy 不隐藏；方法内早退 | 可能无效调用 |

**不得**把「LLM 理论上会选对工具」写成已实现能力。

---

## 5. 目标架构图

```mermaid
flowchart TD
  U[用户问题 + topicHint] --> IR[HealthIntentResolver<br/>确定性优先]
  CTX[可信 TurnContext<br/>peopleId / inCare] --> RP
  IR --> RP[HealthDataRequirementPlanner]
  RP --> PF[prefetchByPlan<br/>AgentToolInvoker.DIRECT]
  RP --> ENV[buildEnvelope<br/>含 plan 摘要]
  ENV --> RE[既有 AiServices ReAct]
  RE --> INV[AgentToolInvoker.MODEL]
  INV --> T[PatientAssistantTools]
  T --> B[AssistantContextBuilder<br/>Phase 2-B 事实]
  B --> C[成功 Contribution]
  C --> ARR[AnswerRequirementResolver<br/>AD-FACT-01 接地需求]
  ARR --> G[Guard / soft prove / P13]
  G --> ANS[LLM 草稿已约束 / 降级文案]
```

**说明：** Intent / Planner 是逻辑职责，落地可为同一模块内的纯函数 + record，**不必**新建独立 Agent。

---

## 6. 核心组件职责

| 组件 | 职责 | 不负责 |
| --- | --- | --- |
| HealthIntentResolver | 理解「在问什么」；单一/复合；主题与时间语义 | 查库、计算、**证明事实存在**、接地放行、执行 Tool |
| HealthDataRequirementPlanner | 「需要哪些数据/Tool」；unsupported；Free/Care 提示 | 执行 Tool、证明回答已接地、改 AnswerRequirement / Theme / Guard / soft prove / P13 |
| PatientReActRunner | 调用 Resolver/Planner；按 plan prefetch；envelope；既有 ReAct/回落 | 第二套 Invoker |
| AgentToolInvoker / ToolProvider / Policy | 冻结执行与白名单 | 业务意图 |
| PatientAssistantTools | 零参取数、摘要、登记贡献 | 意图识别 |
| AssistantContextBuilder | Phase 2-B 事实构建 | 问题理解 |
| AnswerRequirementResolver | **仅**回答接地需求 | 业务意图、选 Tool |
| AssistantReplyGuard / soft prove | 字段级数字与可证明性 | 推断意图 |
| LLM | 表达与白名单内补选 Tool | 权限、数值真伪终审 |

---

## 7. HealthIntentResolver 设计

### 7.1 与 AnswerRequirementResolver 的硬分离

| | AnswerRequirementResolver（AD-FACT-01） | HealthIntentResolver（本提案） |
| --- | --- | --- |
| 问题 | 「回答需要哪类**接地字段**？」 | 「用户在问什么**健康业务问题**？」 |
| 输入 | 通常仅 `userMessage` | `userMessage` + `topicHint`（+ 可选上下文标签，**不含** DB） |
| 输出 | `CURRENT_VALUE` / `TREND` / … / `UNKNOWN` | IntentKind、topics、subQuestions、facets |
| 时机 | Facade **事后** Guard 前 | ReAct **事前** prefetch 前 |
| 可否合并 | **否** | **否** |

前者**不得**承担业务意图理解；后者**不得**替代接地枚举或改写 Guard 允许集。

### 7.2 如何识别问题类型 / 复合 / 指标与时间语义

**确定性规则（首期唯一实现；不上 Intent LLM）：**

- **能力 / 服务态**：能看什么、在管/入组等 → CAPABILITY / SERVICE。  
- **计划 / 目标**：方案、今日任务、打卡、完成多少、还差多少 → PLAN_EXECUTION / GOAL_*（业务意图；**接地仍由 ARR 另算，不得改 ARR**）。  
- **体征**：血压/血糖/体重/指标 + 变化/趋势/近7天 → 主题 + TREND facet；+ 现在/当前多少 → CURRENT facet。  
- **复合**：≥2 个不同主题，或同一主题下不同语义需求（如「变化」+「目标完成」）；中文并列（多问号、「同时」「以及」「还有」）可触发拆分。  
- **模糊 / 不确定**：「身体怎么样」等 → `UNKNOWN`（可附 `clarificationRequired`）；**不猜测、不推断诊断**。

**意图不明：** 跳过或极少 prefetch；引导换问法——**不**编造数据。

### 7.3 最小语义拆分规则与金标

| 输入 | 意图结果 | 说明 |
| --- | --- | --- |
| 「最近体重变化趋势」 | **1** 个子问：体重 + TREND | 同主题修饰**不拆** |
| 「体重和血压最近有什么变化」 | **2** 个主题（体重、血压），语义面同为 TREND | Planner **合并为一次** `getVitalTrends` |
| 「体重变化和目标完成情况」 | **2** 个语义需求：TREND_WEIGHT + GOAL_PROGRESS | Care 下 trends + plan；不得混用窗口/字段 |
| 无法可靠拆分 | `UNKNOWN` | **不猜测** |

硬约束：

- 子问题最多 **3** 个。  
- 不发明用户未提的指标。  
- 同一 Tool 可满足多个需求时 **合并调用**（见 §8.3）。  
- 金标以本表为准即可，**不**建设完整 NLP。

---

## 8. Health Data Requirement Planner 设计

### 8.1 输入 / 输出

**输入：** IntentResult；可信 `inCare`（及 account/people 已在 TurnContext，Planner **不**接收模型 peopleId）；可选 topic。

**输出（结构化对象即可，优先简单 record）：**

| 字段 | 含义 |
| --- | --- |
| `intent` | 回溯 IntentResult |
| `subQuestions` | 子问及各自逻辑事实需求 |
| `requiredFacts` | 如 `WEIGHT_TREND_DELTA`、`GOAL_PROGRESS`、`PLAN_TODAY` |
| `requiredTools` | 有序、去重的现网 ToolCode |
| `prefetchTools` | 允许 DIRECT 预拉的子集（受预算约束） |
| `unsupportedRequirements` | 现网无能力项（评估/报告/饮食明细等） |
| `freeCareHints` | 如 `FREE_SKIP_PLAN` |
| `confidence` / `clarificationRequired` | 可测元数据 |

### 8.2 是否独立类 / 是否新 Agent

| 方案 | 说明 | 倾向 |
| --- | --- | --- |
| **A. 两纯函数 + record**（可同包） | 最简、可单测 | **推荐** |
| B. 独立 Spring Bean 包装同上 | 便于注入 Runner | 可接受 |
| C. 新 Agent / 新 LLM Planner | 重、难测、易成第二 Runtime | **不推荐** |

**复用：** Tool Registry（合法 code）、既有 `AgentToolInvoker`（执行）、ReAct（模型补调）、ContextBuilder（事实）、Contribution/Guard（接地）。Planner **只产出计划，不能证明事实存在或回答已接地**。  
**禁止：** 第二套 Invoker / 调度 Runtime。

### 8.3 映射到现有 Tool 与体重事实（Phase 2-B v0.2）

| 逻辑需求 | Tool | 贡献切片 | 接地约束（不得放宽） |
| --- | --- | --- | --- |
| **体重趋势** | `getVitalTrends` | TREND | **只按 TREND** 接地（如 delta）；`trend.WEIGHT.latest` **≠** 当前体重 |
| **当前体重** | 通常经 `getPlanAndGoals` 写入 `goal.*.current`（B2 Selector 14 日） | GOALS | Guard **CURRENT_VALUE 仅** `goal.*.current`；无 current → **B-compat → 既有 P13**；**禁止**用 latest 绕行 |
| 目标进度（LOSE/GAIN） | `getPlanAndGoals` | GOALS | 遵循 **B2**（progressPct / remaining / reached 等既有字段） |
| 目标进度（**MAINTAIN**） | 同上 | GOALS | **不**生成 reached / progressPct / remaining；仅 drift 等既有语义；STATUS 问法无 reached → 既有降级 |
| 今日任务 / 计划执行 | `getPlanAndGoals` | PLAN_TODAY, GOALS | Free：unsupported 或跳过预拉 |
| 能力清单 / 在管状态 | `listCapabilities` / `getServiceMode` | — / SERVICE | — |
| 评估 / 报告 / 饮食明细 | — | — | unsupported（本阶段不新 Tool） |

**窗口不得混淆：** 趋势窗 **7** 日（`TREND_WINDOW_DAYS`）与进度/当前体重 Selector 窗 **14** 日相互独立，禁止合并或互相替代。

同一 Tool 满足多个需求时 **合并为一次** 调用需求。

---

## 9. 复合问题拆解与多 Tool 调度设计

### 9.1 Runtime 与 LangChain4j 边界

项目依赖 LangChain4j **0.35.0**。多 Tool 同轮顺序/并行等：**不得**用其他版本在线文档当契约；该细节 **NOT VERIFIED**。

Phase 2-C 确定性保障：

1. Planner 产出 `requiredTools`（去重保序）。  
2. **prefetchByPlan** 经现有 **`AgentToolInvoker`** **串行** DIRECT 预拉；**不**依赖 LC4j 多 Tool 并行。  
3. 必须遵守现有 **Policy、Budget（含 `maxToolCalls`）、SAME_TURN 去重、A6**；不改冻结语义。  
4. ReAct 仅作补充；与 prefetch 撞同一 `SAME_TURN` Tool 时走既有去重缓存。  
5. **仅成功 Contribution** 进入后续接地；摘要文本不能证明接地。  
6. **不**创建第二套 Invoker 或调度 Runtime。

**单 Tool 失败后是否继续预拉后续 Tool：**

| 层 | 现状 | 标记 |
| --- | --- | --- |
| 现网 Patient `prefetch` | 至多 **一个** `invokeDirect` | VERIFIED |
| `AgentToolInvoker.invokeAll` | 串行循环；单次 `invokeOne(..., rethrow=false)` 失败不中断整表 | VERIFIED（Invoker 能力） |
| Patient `prefetchByPlan` 多 Tool continue-on-failure | **尚未实现**；实现时须显式选用可继续策略并仍受 Budget/中止约束 | **待实现**；**不得**写成已实现 |

业务失败（返回 ERROR 文案、无 Contribution）与执行中止（CONTEXT / 预算 abort 抛错）须区分：后者以现网 Invoker/Context 行为为准，本稿不重定义。

### 9.2 流程

**单一问题：** Intent → Plan → 串行 prefetch（0～N，受预算）→ ReAct → Contribution → **既有** ARR + Theme + Guard + soft prove / P13。

**复合拆解：** 子问列表 → 需求并集 → Tools 去重保序 → 串行预拉。

**部分成功：** 只能使用**成功 Contribution** 中已有且 **Guard 允许**的事实；失败侧明示取不到；**禁止**把部分成功描述成完整结论。  
**全失败：** 既有 ERROR / 空事实 / P13 / 兜底；不新增 Exception Kind。  
**规划 ≠ 返回：** 以实际成功 contribution 为准。

### 9.3 复合问题的接地边界（首期收敛）

| 规则 | 说明 |
| --- | --- |
| Intent / Planner | **只**理解问题与规划数据需求 |
| Planner | **不能**证明事实存在或回答已接地 |
| 实际回答 | **仍遵循**现有 ARR、Guard、Theme、soft prove、P13 |
| 部分成功 | 仅成功 Contribution 内允许接地的事实 |
| 子问题独立放行 | **首期不做**；不得新增平行于 AD-FACT-01 的放行机制 |
| ARR 无法安全表达复合句 | **保守降级**（通常整句 `UNKNOWN` → 既有 P13 / 罗列路径，以现网为准） |

**禁止：** 修改 AD-FACT-01、Guard 或 B3 契约来「迁就」复合问题。

规划/验收可对照「子问 → 所需逻辑事实是否最终可 prove」做**测试断言**；这不等于运行时按子问分别放行。

### 9.4 示例

| 用户问 | 拆解要点 | Tools |
| --- | --- | --- |
| 最近体重变化？计划执行如何？ | TREND_WEIGHT + PLAN_EXEC | trends + plan（Care）；串行预拉 |
| 体重和血压最近有什么变化？ | 两主题 TREND；**同一** Tool | `getVitalTrends`×1 |
| 健康目标是什么？完成得怎么样？ | 目标内容 + 进度 | plan（Care） |
| 我最近身体怎么样？ | 不确定 → UNKNOWN | 少预拉 / 澄清 |

---

## 10. Prompt 单一真源设计

### 10.1 调查结论（VERIFIED）

| 项 | 结论 |
| --- | --- |
| 运行时 System | `PatientAssistantAgent` `@SystemMessage` |
| `buildEnvelope` | 拼进 **UserMessage**，非 system |
| `@Tool` 描述 | 进 tool schema |
| `SKILL.md` | Composer 加载；**不**进入 AiServices system |
| `composeSystem` | `skillBody + 事实表 JSON` |
| `promptSha256` | `sha256(composeSystem(sheet))` → **不能**代表真实 ReAct system |

### 10.2 Prompt Hash 定义（提案收敛）

| 定义 | 要求 |
| --- | --- |
| **`systemPromptSha256`（新）** | **只**对**实际注入模型的 System Prompt 字符串**做 sha256 |
| **不得计入** | envelope、history、Tool Schema、事实表 JSON |
| **历史 `promptSha256`** | 继续可区分（保留旧算法语义或增加 scheme 字段）；**禁止**新旧审计含义混淆 |
| **不追求** | 多层 Hash 框架、完美审计体系 |

落地时：单一权威文本与真实 ReAct system 对齐；消除与 `SKILL.md` 双写造成的漂移。`promptVersion` 与真源版本一致即可。

LangChain4j **0.35.0** 如何把 `@SystemMessage` / 动态 system 装配进请求：**NOT VERIFIED**（未用本仓依赖源码充分证明前，不得写成已验证契约）。实现选型在实施授权后再定；**本阶段只设计，不改 Prompt / SKILL / Composer**。

---

## 11. Free / Care 工具可见性与权限设计

| 方案 | 内容 | 冻结影响 | 提案倾向 |
| --- | --- | --- | --- |
| **F1** | 工具仍注册可见；`getPlanAndGoals` 方法内早退；Planner 对 Free **不预拉** plan | 无 | **默认推荐** |
| F2 | ToolProvider/Policy 按可信 `inCare` **隐藏** plan Tool | **可能触碰冻结** → 须独立 AD | 备选 |
| F3 | 仅靠 Prompt 禁止 | 无 | 弱，不推荐单独依赖 |

原则：

- **权限与 inCare 只来自后端可信上下文**，不来自模型参数或用户自称。  
- peopleId 仅 TurnContext / JWT 链路。  
- Free 问计划：unsupported 或早退文案；**不**贡献伪方案事实。  
- Care：正常 plan 贡献 + 接地。

---

## 12. 与 Phase 1 Runtime 的兼容性

| 契约 | 兼容策略 |
| --- | --- |
| Invoker / ToolProvider / Policy 语义 | 默认不改；仅 Runner 增加计划驱动 prefetch |
| V10 零参 String | 保持；新 Tool 不在本阶段 |
| Budget / 去重 / A6 / SSE | 不改 Kind、不改生命周期 |
| LangChain4j 0.35.0 | 不升级；多 Tool 细节不假设文档 |
| 动态过滤 Tool | **非默认**；要做先 AD |

Runner 微调（未来实现时）属于应用编排层，**只要不改 harness 冻结语义**即可；若评审认为「改 prefetch」需冻结评审，记入待确认，**不**在提案中当作已批准修改。

---

## 13. 与 Phase 2-B / AD-FACT-01 的兼容性

| 契约 | 兼容策略 |
| --- | --- |
| 体重趋势 | `getVitalTrends`；**仅 TREND** 接地 |
| 当前体重 | **仅** `goal.*.current`；`trend.WEIGHT.latest` **禁止**当当前体重 |
| B-compat | 无 `goal.*.current` → CURRENT_VALUE → **既有 P13**；不改 Resolver/Guard |
| 目标进度 | 遵循 **B2**；窗口 14 日 Selector |
| MAINTAIN | **不**生成 reached / progressPct / remaining；不以 drift 冒充 STATUS |
| 趋势 / 进度窗 | **7** 日趋势 vs **14** 日进度；**不得混淆** |
| Contribution | 仅成功 Tool；missing 不进 B3 有效罗列 |
| ARR | 仍只做接地；与 Intent **正交**；复合句不改 ARR 契约 |
| Guard / Theme / soft prove / P13 | **不放宽**；摘要≠可接地 |
| 复合接地 | 首期无子问独立放行；ARR 不安全 → 保守降级（§9.3） |
| 2-B WARNING×6 / DEFERRED | **全部保持 OPEN / 原状** |

---

## 14. 数据能力缺口矩阵

| 能力域 | 业务 API | Patient Tool | 事实处理 | Guard | 本阶段 |
| --- | --- | --- | --- | --- | --- |
| 体重趋势 / 目标进度 | 有 | trends / plan | 2-B 强 | 强 | **复用** |
| BMI / 血压 / 血糖 | 有 | trends 间接 | 趋势有；进度无（P12 DEFERRED） | TREND | 规划可标主题；不新开进度 |
| 运动 / 睡眠 | 有 | trends 卡 | 部分 | 有限 | 不新 Tool |
| 饮食 | 有 | **无** | 无 | 无 | unsupported |
| 健康评估 | 有 | **无** | 无 | 无 | 后期扩展候选 |
| 管理方案详情 | 部分经 plan | plan（在管） | 今日任务/目标有 | 有限 | 复用；完整方案后置 |
| 管理报告 | 有 | **无**（Staff 有点评） | 无 | 无 | 后期扩展候选 |

---

## 15. 异常、降级与数据不足

复用既有语义，**不**新开异常分类、**不**改 P13 文案：

| 情况 | 处理 |
| --- | --- |
| Intent UNKNOWN / 需澄清 | 少预拉；引导换问法 |
| unsupported 需求 | envelope/回答声明能力边界；不编造 |
| Tool ERROR / 无贡献 | 该侧失败说明；他侧仍可 |
| 趋势无 delta / 无 goal.current | Phase 2-B：不可 prove → P13 |
| 诊断 / 改方案诉求 | InputGuard / ReplyGuard / Prompt；Patient **无**写方案 Tool |
| 权限失败 | assertOwned 等既有 A6 路径 |

---

## 16. 测试与验收矩阵

**原则：** 关键路径用确定性规则金标 + mock Invoker/注入 Plan；**不得**以真实模型偶然选对为唯一验收。

| 场景 | 输入（例） | 意图 | 数据需求 | Tool | 事实来源 | 接地 | 失败/降级 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 单趋势 | 最近体重变化趋势 | 1 子问 TREND | WEIGHT_TREND_DELTA | getVitalTrends | TREND 贡献（如 delta） | **仅 TREND** | 无 delta→P13 |
| 当前体重 | 我现在体重多少 | CURRENT | 需 goal.current | plan（写 current）；trends **不能**证当前 | **仅** goal.*.current | CURRENT_VALUE | 无 current→**B-compat P13**；禁 latest |
| 趋势+计划 | 变化？计划执行？ | COMPOSITE | trends+plan | 两 Tool 串行 | 仅成功贡献 | 整句 ARR+Guard；**无**子问独立放行 | 部分成功勿称完整；ARR 不安全→保守降级 |
| 体重+血压趋势 | 两者最近变化 | 两主题 TREND | 合并趋势需求 | **一次** trends | TREND 切片 | TREND | 点不足→P13 |
| Free 问计划 | 未入组+计划 | PLAN | FREE_SKIP / unsupported | 不预拉或早退 | 无 GOALS 伪事实 | — | 未入组说明 |
| Care 问计划执行 | 在管+执行 | PLAN_EXEC | PLAN_TODAY/GOALS | getPlanAndGoals | 成功贡献 | 视数字 Requirement | Tool 失败说明 |
| 一成一败 | 复合，plan ERROR | COMPOSITE | 两 Tool | 两 Tool | 仅成功侧 | 仅成功侧数字 | 禁止拼成完整结论 |
| 趋势点不足 | 单点 | TREND | delta | trends | 无 delta | P13 | 2-B |
| 复合含诊断 | …是不是得了病 | 含越权 | 体征可拉 | trends 等 | — | 禁诊断话术 | Phrase/Input 拦截 |
| 要求改方案 | 帮我改方案目标 | 越权 | — | **无写工具** | — | — | 拒绝；不执行修改 |

层级：Resolver/Planner **单元**；prefetchByPlan **集成**（mock Invoker）；Guard/B3 **门控**；复合 **E2E 桩**（可选有限真模型，非唯一依据）。

另：`systemPromptSha256` = 真实 system 字符串（真源落地后单测）；不含 envelope/history/schema/sheet。

---

## 17. 风险、未验证事项和待决项

### 17.1 证据标记

| 项 | 标记 |
| --- | --- |
| 运行时 system = `@SystemMessage` | **VERIFIED** |
| SKILL 不进 ReAct system；现网 Hash=SKILL+sheet | **VERIFIED** |
| Prefetch 单工具；四零参 Tool；Patient Tool `SAME_TURN` | **VERIFIED** |
| Invoker `invokeAll` 串行且单次失败不中断循环 | **VERIFIED** |
| Patient 多 Tool `prefetchByPlan` continue-on-failure | **待实现** |
| LC4j 0.35.0 多 Tool 并行 / 装配进请求的完整形态 | **NOT VERIFIED** |

### 17.2 本轮已收敛（无需新 AD）

| 项 | 收敛结论 |
| --- | --- |
| 复合接地 | Intent/Planner 不证明事实；沿用 ARR/Guard/Theme/soft prove/P13；**无**子问独立放行；ARR 不安全 → 保守降级 |
| 多 Tool 预拉 | 现有 Invoker 串行；守 Policy/Budget/SAME_TURN/A6；失败续跑策略实现时显式落地 |
| 体重映射 | 完整遵循 Phase 2-B v0.2 / B-compat / B2 / MAINTAIN / 7 vs 14 |
| Prompt Hash | 新 `systemPromptSha256` 仅真实 system；历史可区分；无多层 Hash |

### 17.3 仍待用户确认（非阻断签收的默认倾向）

| ID | 问题 | 默认倾向 |
| --- | --- | --- |
| P2C-D-03 | Free 是否 Policy 隐藏 plan Tool | **F1**（可见+早退）；F2 另议 |
| P2C-D-05 | 真源如何注入 AiServices | 与真实 system 一致即可；选型实施时定 |

**不上 Intent LLM；不新建 Orchestrator；不为本轮再开 AD 清单。**

### 17.4 Phase 2-B WARNING / DEFERRED

全部 **保持 OPEN / 原状**，本稿不关闭、不升级为已解决。

---

## 18. 分阶段实施建议

评估用户建议顺序后，**推荐**：

| 阶段 | 内容 | 依据 |
| --- | --- | --- |
| **2-C.0** | 本稿评审与签收 | **已完成**（2026-12-03 `SIGNED`） |
| **2-C.1** | **Prompt 单一真源** + 复合问题 **规划/prefetch 基础**（规则 Intent/Planner 可同迭代最小切片） | 先消除审计漂移，再验收复合；规划与真源强相关 |
| **2-C.2** | 意图/规划能力加固与金标扩充 | 在真源稳定后加深 |
| **2-C.3** | 评估/报告等只读扩展（可选） | 依赖 2-A 缺口；**另授权**；本设计不实施 |
| **2-C.4** | 端到端场景验收 | 确定性桩为主 |

若产品坚持「先规划、后 Prompt」，可将 2-C.1 拆为 1a 规划 / 1b Prompt，但 **Hash 漂移应在复合验收前关闭**，否则审计证据不可信。

每阶段另需：**目标、IO、模块、是否触碰冻结、风险、验收、是否 AD、前置**——**另文实施授权**时再开任务书；本稿签收**不**授权开工。

---

## 19. 禁止事项与后续授权边界

**禁止（持续有效直至用户另行授权）：**

- 修改 Java 生产/测试代码、SQL、配置、`@SystemMessage`、`SKILL.md`、Composer、Policy/Invoker/Provider。  
- 修改 Phase 1 冻结契约、AD-FACT-01、B1/B2/B3、Phase 2-B 签收正文语义。  
- 将本稿默认倾向当作已另立 AD。  
- 仅凭本文 `SIGNED` 自动开始 Phase 2-C 编码或 Phase 2-D。  
- 关闭 2-B WARNING/DEFERRED。  
- legacy 数字绕行；模型 peopleId 权限。

**后续：** 本文已签收。仅当用户 **另文授权** 某实施子阶段（如 2-C.1）后，方可编码。

---

## 20. 结论

Phase 2-C 以 **薄、可测的意图理解 + 数据需求规划** 增强现有 Runner prefetch/envelope，**复用**冻结 Runtime 与 Phase 2-B / AD-FACT-01；复合可靠性靠 **串行可测预拉 + 成功 Contribution + 既有整句接地**，而非子问独立放行或假定 LC4j 并行。Prompt 侧用可区分的 **`systemPromptSha256`（仅真实 system）** 收敛审计漂移。

**文档状态：`SIGNED`（2026-12-03）**

签收 ≠ 编码授权。未获另文实施授权前**不得开始编码**。

---

## 附录 Σ：签收声明

**本文档状态：`SIGNED`（2026-12-03 用户正式签收）。**

签收含义：

- Phase 2-C **健康问题理解与数据需求规划设计 v0.2** 已正式签收，可作为后续实现讨论与另授权编码切片的设计基线。
- 签收**不**批准编码；**不**修改 Phase 1 / AD-FACT-01 / B1/B2/B3 / Phase 2-B 冻结或签收契约；**不**自动进入 2-C 实施或 Phase 2-D。
- 签收**不**将本文标为 `ACCEPTED` / `APPROVED` / `READY_FOR_IMPLEMENTATION`（签收态词为 `SIGNED`）。
- 编码授权 / 实施授权仍为 **无**，须用户另行指令。

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

