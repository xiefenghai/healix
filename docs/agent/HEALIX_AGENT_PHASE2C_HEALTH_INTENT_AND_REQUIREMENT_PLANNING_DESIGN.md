# Healix Agent Phase 2-C：健康问题理解与数据需求规划架构设计

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2C_HEALTH_INTENT_AND_REQUIREMENT_PLANNING_DESIGN` |
| 阶段 | Phase 2-C |
| 版本 | **v0.1** |
| 状态 | **DESIGN_DRAFT / PENDING_USER_REVIEW** |
| 性质 | 健康问题理解与数据需求规划架构设计提案 |
| 落档日期 | 2026-12-03 |
| 编码授权 | **无** |
| Phase 2-C 实施授权 | **无**（本稿仅为设计草案） |

**授权边界：** 本文档仅为架构设计草案。  
**不**批准编码；**不**修改 Phase 1 冻结契约；**不**自动进入 2-C.1 实现；**不**关闭 Phase 2-B WARNING / DEFERRED；**不**将本稿视为 SIGNED / ACCEPTED / APPROVED / READY_FOR_IMPLEMENTATION。

### 修订记录

| 版本 | 日期 | 摘要 |
| --- | --- | --- |
| **v0.1** | 2026-12-03 | 初稿 DESIGN_DRAFT：基于代码盘点提出 Intent Resolver / Requirement Planner / Prompt 真源 / Free·Care 边界与分期；仅文档。 |

### 引用基线（仓库实际路径）

| 基线 | 路径 | 状态 |
| --- | --- | --- |
| Phase 1 Runtime 冻结 | `docs/agent/HEALIX_AGENT_RUNTIME_ARCHITECTURE_FROZEN_RECORD.md` | 冻结 |
| Phase 1 Runtime 详细设计 | `docs/agent/Healix Agent Phase 1：Runtime 运行时架构详细设计.md` | v1.2 |
| Phase 2-A 库存 | `docs/agent/HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md` | SIGNED |
| Phase 2-B 事实处理 | `docs/agent/HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN.md` | SIGNED v0.2 |
| Phase 2-B Batch 1～4 验收 | `docs/agent/HEALIX_AGENT_PHASE2B_BATCH1_4_ACCEPTANCE_RECORD.md` | SIGNED_WITH_WARNINGS |
| AD-FACT-01 | `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` + Round2 验收 | 已签收 |
| 前置盘点（对话产出，非签收文） | Phase 2-C 设计前置盘点报告（Cursor 会话） | 只读依据 |

---

## 1. 文档元信息与状态

见文首表。本稿完成后须经用户评审；**不得**因落档而视为签收或编码授权。

---

## 2. 背景与现状

### 2.1 产品定位（不可削弱）

Healix C 端健管助手：陪伴理解健康记录；解释评估/方案/报告与执行；**不做**医学诊断；**不替代**健管师；**不擅自改**方案；无证据时说明不足，不猜测。

### 2.2 现网事实（代码依据）

主路径（摘要）：

```text
CAssistantController
  → PatientAssistantFacade.send
  → AgentExecutionContext + AgentToolPolicy
  → PatientReActRunner.run
       → prefetch(弱意图/topic，至多一个 Tool)
       → buildEnvelope → PatientAssistantAgent.handle（AiServices ReAct）
       → PatientAssistantTools（零参）→ AssistantContextBuilder → Contribution
  → AnswerRequirementResolver.resolve(userMessage)   // 仅接地需求
  → AssistantReplyGuard + soft prove / P13
```

关键实现位置：

| 能力 | 位置 |
| --- | --- |
| 运行时 System Prompt | `PatientAssistantAgent` `@SystemMessage`（`…/react/PatientAssistantAgent.java`） |
| 审计 Prompt / SHA | `AssistantPromptComposer.composeSystem(SKILL.md + 事实表 JSON)`；Facade 写 `promptSha256` |
| 弱意图 prefetch | `PatientReActRunner.prefetch` / `weakIntentFromMessage` |
| Patient Tools | `listCapabilities` / `getVitalTrends` / `getPlanAndGoals` / `getServiceMode`（Registry 仅此四） |
| 接地 | AD-FACT-01：`AnswerRequirementResolver` + Guard + `GroundingFallbackFacts` |
| 体重事实 | Phase 2-B 已签收（B-compat：无 `goal.*.current` 时 latest 不可 CURRENT_VALUE） |

### 2.3 核心问题

1. **问题理解偏弱**：无结构化健康意图；复合问题 prefetch 只选 **一个** Tool。  
2. **数据需求未规划**：依赖 LLM 选 Tool + Prompt 粗规则；无法确定性断言「体重趋势 + 计划」双拉。  
3. **Prompt 双源**：运行时 `@SystemMessage` ≠ 审计用 `SKILL.md`；`promptSha256` 哈希的是 SKILL+sheet，**不是**真实 system。  
4. **能力边界**：评估/报告/饮食等业务 API 有，Patient Agent **无**对应 Tool（Phase 2-A）。  
5. Phase 2-B 六项 WARNING 与 DEFERRED **保持 OPEN**（本稿不关闭）。

---

## 3. 设计目标与非目标

### 3.1 目标

1. 增加轻量、可测试的 **Health Intent Resolver**（问题理解）。  
2. 增加轻量 **Health Data Requirement Planner**（数据需求 → 现有 Tool 映射）。  
3. 支持复合问题的确定性规划与（在现有 Runtime 内）多 Tool 获取。  
4. 设计 **Prompt 单一真源**，使运行时与审计可证明一致。  
5. 厘清 Free/Care 工具边界选项，默认不触碰冻结契约。  
6. 保持与 AD-FACT-01 / Phase 2-B / V10 零参 / LangChain4j 0.35.0 兼容。

### 3.2 非目标（本阶段明确不做）

| 非目标 | 说明 |
| --- | --- |
| 编码实现 | 本稿不改 Java / Prompt 文件 / 配置 |
| 重写 ReAct / 换框架 | 不替换 AiServices；不引入新 Orchestrator/Harness |
| 改冻结 Runtime | Invoker / Policy / Budget / A6 / SSE 等 |
| 改造 AnswerRequirementResolver 为意图模块 | 接地职责不变 |
| 放宽 CURRENT_VALUE / 用 latest 绕 Guard | Phase 2-B B-compat 不变 |
| 参数化 Patient Tool | 须另 AD（V10） |
| 关闭 2-B WARNING/DEFERRED | 禁止 |
| 评估/报告/饮食完整产品化 | 最多进后期子阶段，本稿不定实施 |
| 医学诊断 / 改方案 | 禁止 |

---

## 4. 现有链路与问题分析

### 4.1 已验证问题

| 问题 | 证据 | 影响 |
| --- | --- | --- |
| Prefetch 单工具 | `PatientReActRunner.prefetch` switch 一次 `invokeDirect` | 复合问题首拉不全 |
| 弱意图关键词 | `weakIntentFromMessage`（体重/目标/能力…） | 粗粒度；复合含多关键词仍只映射一个 intent |
| Requirement 仅接地 | `AnswerRequirementResolver.resolve(String)`；多线索 → UNKNOWN | 不负责规划 Tool |
| Prompt 审计漂移 | `composeSystem` = SKILL+JSON；ReAct system = 注解 | Hash 不能证明真实 system |
| Free 仍可见计划 Tool | Policy `careModeOnly=false`；方法内早退 | 模型可反复调用无数据工具 |

### 4.2 证据不足（不得写成已验证）

见 §16：多 Tool 同轮顺序/并行、失败后是否继续、复合 E2E 成功率、完整 ChatMessage 序列等。

---

## 5. 总体架构

### 5.1 原则

- **薄层加在 ReAct 之前**：规划结果影响 prefetch / envelope；**不**另建调度 Runtime。  
- **Tool 执行仍只走** `AgentToolInvoker`（DIRECT prefetch 与 MODEL 调用）。  
- **接地仍只走** Requirement + Guard + soft prove / P13。  
- **事实真实 ≠ 可回答**：规划成功 ≠ 接地成功。

### 5.2 建议插入点（推荐）

```text
PatientReActRunner.run
  → TurnContext.open
  → HealthIntentResolver.resolve(userMessage, topicHint)      // 新：确定性优先
  → HealthDataRequirementPlanner.plan(intentResult)           // 新：结构化需求
  → prefetchByPlan(plan)   // 替换/增强现有单工具 prefetch；仍 invokeDirect
  → buildEnvelope(..., planSummary)  // 可选：把 requiredTools/unsupported 写入 envelope 供模型
  → AiServices.handle（既有）
  → … Facade：AnswerRequirementResolver + Guard（不变）
```

**不**在 ToolProvider 内嵌第二套 Planner；**不**让 LLM 绕过 Invoker。

### 5.3 架构示意

```mermaid
flowchart LR
  U[userMessage] --> IR[HealthIntentResolver]
  IR --> RP[HealthDataRequirementPlanner]
  RP --> PF[prefetch via AgentToolInvoker.DIRECT]
  RP --> ENV[buildEnvelope 含 plan 摘要]
  ENV --> RE[AiServices ReAct]
  RE --> INV[AgentToolInvoker.MODEL]
  INV --> TOOLS[PatientAssistantTools]
  TOOLS --> CONT[Contribution]
  CONT --> ARR[AnswerRequirementResolver]
  ARR --> GRD[AssistantReplyGuard / soft prove / P13]
```

---

## 6. Health Intent Resolver 设计

### 6.1 职责

- 识别本轮 **业务意图类别**（非接地 Requirement）。  
- 识别 **主题**（体重/血压/血糖/运动/饮食/睡眠/目标/计划执行/能力/服务态…）。  
- 识别 **时间/语义面**（当前值、趋势、进度、计划执行、模糊综合）。  
- 识别 **单一 vs 复合**；复合时产出有序 `subQuestions`。  
- 不确定 → `UNKNOWN` 或 `clarificationRequired`。  
- **不**查库、**不**算事实、**不**做接地、**不**执行 Tool。

### 6.2 建议意图枚举（设计层；≠ AnswerRequirement）

| IntentKind（示例） | 含义 | 与 AnswerRequirement 关系 |
| --- | --- | --- |
| CAPABILITY | 能看什么 | 常 UNKNOWN 接地 |
| VITALS_STATUS / VITALS_TREND | 体征近况/变化 | 可能 CURRENT_VALUE / TREND |
| GOAL_PROGRESS / PLAN_EXECUTION | 目标进度/计划执行 | GOAL_* / 或 UNKNOWN |
| SERVICE_MODE | 在管与否 | 常 UNKNOWN |
| ASSESSMENT / REPORT | 评估/报告解释 | 现网无 Tool → unsupported |
| COMPOSITE | 多子问 | 子问各自映射 |
| CHITCHAT / UNKNOWN | 闲聊/不明 | 保守 |

**禁止**把 `AnswerRequirement` 枚举扩成意图平台。

### 6.3 规则 vs LLM vs 混合

| 类型 | 策略 |
| --- | --- |
| 封闭问句（「现在体重多少」「达标了吗」「近7天变化」） | **确定性规则优先**（可复用/对齐现有关键词，但输出 Intent 结构，不是 Requirement） |
| 复合并列问句（问号/「同时」「以及」+ 多主题） | 规则拆分 + 主题标注 |
| 模糊综合（「身体怎么样」「状态不好」） | 规则标 `VITALS_STATUS` 或 `UNKNOWN`+澄清；**不**深挖诊断 |
| 开放长尾 | **首期不做 LLM Intent**（避免双模型预算与不可测）；若未来启用须另 AD：仅辅助、低置信时回退规则 |

**冲突处理（首期）：** 仅规则。若未来 LLM 辅助：规则命中封闭类时 **规则胜**；LLM 仅填充规则 UNKNOWN。

### 6.4 复合拆分规则（防过度拆分）

1. 仅当检测到 **≥2 个不同主题或语义面** 才拆。  
2. 同一主题的修饰不拆（「最近体重变化趋势」→ 单 TREND）。  
3. 上限：建议 **最多 3 个子问**；超出则标 clarification 或保留最高优先主题。  
4. 子问保持用户原意片段，**不**发明用户未问的指标。  
5. 与接地冲突时：子问规划可成功，但最终数字仍受 Guard 约束（例：无目标问现在体重 → 仍可拉 trends，但 CURRENT_VALUE 走 B-compat P13）。

### 6.5 可测试性

- 纯函数：`(message, topicHint) → IntentResult`。  
- 金标语料表（中文问句 → 期望 Intent/主题/是否复合）。  
- **不**依赖真实 LLM（首期）。

---

## 7. Health Data Requirement Planner 设计

### 7.1 职责

- 输入：`IntentResult`。  
- 输出：结构化 **数据需求** 与 **Tool 需求**（映射到现有四工具）。  
- 标注 `unsupportedRequirements`（评估/报告/饮食明细等）。  
- **不**执行 Tool；**不**写 EvidenceFact；**不**替代 Guard。

### 7.2 四类需求必须分离

| 概念 | 定义 | 现网归属 |
| --- | --- | --- |
| 用户问题意图 | IntentResult | **新** Resolver |
| 健康数据需求 | requiredFacts（逻辑需求） | **新** Planner |
| Tool 调用需求 | requiredTools | Planner → prefetch/ReAct |
| 回答接地需求 | AnswerRequirement | **既有** Resolver（事后、仅消息） |

Planner **不得**写入或改写 `AnswerRequirement`。

### 7.3 映射示例（现网工具）

| 数据需求（逻辑） | 首选 Tool | Contribution 切片 | 备注 |
| --- | --- | --- | --- |
| 体重/血压/血糖趋势、latest 展示 | `getVitalTrends` | TREND | latest ≠ CURRENT_VALUE |
| 目标进度 / 今日任务 | `getPlanAndGoals` | GOALS, PLAN_TODAY | Free：unsupported 或固定说明 |
| 能力清单 | `listCapabilities` | 无贡献 | |
| 在管状态 | `getServiceMode` | SERVICE | |
| 评估/报告/饮食明细 | — | — | `unsupportedRequirements` |

### 7.4 规划原则

1. **最小工具集**：同一 Tool 满足多逻辑需求时合并为一次。  
2. **复合**：并集 Tools；prefetch 可按优先级串行 DIRECT 预拉（受 Patient `maxToolCalls=4` 约束）。  
3. **不支持**：写入 unsupported，envelope 可提示模型「勿编造，引导 App」。  
4. **与接地脱钩**：规划拉了 trends 不等于能回答「现在体重多少」。

---

## 8. 复合问题与多 Tool 流程

示例用户问：

> 「我最近体重变化怎么样？我的健康管理计划执行得如何？」

### 8.1 单一问题

Intent → Plan（单 Tool）→ prefetch 0～1 → ReAct → Contribution → Requirement/Guard。

### 8.2 复合拆分

- SubQ1：体重趋势 → 需要 `trend.*.delta`（及展示用 latest）→ Tool `getVitalTrends`  
- SubQ2：计划执行 → GOALS/PLAN_TODAY → Tool `getPlanAndGoals`（Care）

### 8.3 多 Tool 需求规划

`requiredTools = [getVitalTrends, getPlanAndGoals]`（去重、保序）。

### 8.4 执行与汇总（推荐）

1. **prefetchByPlan**：按序 `invokeDirect`（SAME_TURN 去重；预算计数）。  
2. ReAct：envelope 已含 prefetch 摘要；模型可补调未拉工具。  
3. 成功 Contribution **累加**于 TurnContext（现网已支持）。  
4. 最终草稿经 Guard；数字须来自成功 contribution。

### 8.5 部分成功

- 一成功一失败：失败无贡献；成功切片可 prove 对应子问。  
- 用户可见：成功部分可解释；失败部分说明暂时取不到（Prompt + ERROR 文案）；**禁止**用成功侧数字填失败侧。  
- 若 Requirement 为复合导致 UNKNOWN：可能整体偏 P13——见 §17 AD 讨论「复合接地」；**首期**可接受偏保守，或产品确认「按子问分别 prove」（须设计，可能触及 soft prove 用法，慎改契约）。

### 8.6 全部失败

走既有错误/空事实/P13/兜底文案；**不**新异常 Kind。

### 8.7 规划与返回不一致

- 规划要 A、实际只贡献 B：按 **实际 contribution** 接地；envelope 可记录 gap。  
- 摘要有数字、无贡献：不得接地（Phase 2-B 已锁）。

### 8.8 三层事实

| 层 | 用途 | 可否数字接地 |
| --- | --- | --- |
| Tool 摘要 String | 模型阅读 | **否**单独作为白名单 |
| 成功 Contribution | Theme/soft prove | **是**（字段级） |
| 最终有效事实集 | collectFinalFacts | **是**（≤6 等 B3 规则） |

---

## 9. 与 ReAct / Runtime 的集成方式

| 问题 | 建议 |
| --- | --- |
| 放置位置 | `PatientReActRunner.runPlanner` 内：**prefetch 前**完成 Intent+Plan；用 Plan 驱动 prefetch；`buildEnvelope` 可附 plan 摘要 |
| 复用 Invoker | 是；仅 DIRECT/MODEL 既有路径 |
| 改 PatientAssistantTools？ | **首期尽量不改**行为；最多后续加描述文案（另授权） |
| 改 PatientReActRunner？ | **是**（最小：prefetch 改为按 Plan；注入 Resolver/Planner）——属 2-C 实现，**不**改 harness 冻结语义 |
| 新增类？ | 建议：`HealthIntentResolver`、`HealthDataRequirementPlanner`、结果 record；可选 `HealthPlanPrefetcher` |
| 独立 Planner 服务？ | **否**（避免第二 Runtime） |
| 两套调度？ | **禁止**；模型侧仍只通过 AiServices→Invoker |

### 9.1 若需改冻结契约

仅当：动态按 inCare 从 Policy **隐藏** Tool、改 V10、改 Guard 允许集、改 soft prove 复合语义等 → **必须另立 AD**（见 §17），不得写入默认实施路径。

---

## 10. Prompt 单一真源设计

### 10.1 现状（VERIFIED）

| 项 | 事实 |
| --- | --- |
| 实际 ReAct system | `PatientAssistantAgent` `@SystemMessage` |
| SKILL.md | `AssistantPromptComposer` 加载；**不**注入 AiServices system |
| composeSystem | `skillBody + 本轮事实表 JSON` |
| promptSha256 | `sha256(composeSystem(sheet))`（Facade 审计字段） |
| 一致性 | **审计 Hash ≠ 真实 system** → 审计误导风险 |

### 10.2 推荐方案（A）：运行时注解为真源 + 审计对齐

1. **单一权威**：以「打包进 ReAct 的 system 文本」为真源（可继续用 `@SystemMessage`，或改为 Composer 输出同一字符串再注入——实现选型另议）。  
2. **SKILL.md**：降级为源文件 **生成/同步** 真源的输入，或删除重复条款，避免双写。  
3. **promptSha256**：改为对 **真实 system 文本**（可另附 version）哈希；**事实表 JSON 不进 system Hash**（事实已在 contribution/sheet 审计字段，避免把每轮动态 JSON 当作 Prompt 版本）。  
4. **promptVersion**：与真源 front-matter / 常量一致。  
5. 保留安全规则：禁诊断、禁编造、禁改方案、ERROR 如实、短句；补齐「一般性信息非个人处方」（现 SKILL 有、注解缺）。  
6. 明确分层：System / envelope（用户上下文）/ history（嵌入或未来 memory）/ Tool `@Tool` 描述。  
7. 审计：**禁止**把完整敏感 sheet JSON 无必要地写入可外泄日志；Hash 与版本足够。

**备选 B：** Composer 生成 system，AiServices 改为使用该字符串（需确认 LC4j 0.35 注入方式）——可能多动装配，收益是「一处生成」。  
**备选 C：** 仅文档约定人工同步——**不推荐**（已证实漂移）。

### 10.3 迁移风险

- 改 Hash 语义后历史审计不可比 → 记录 `promptHashScheme=v2`。  
- System 变更影响模型行为 → 需语料回归（另授权）。  
- **建议 Prompt 真源在 2-C.1 编码前完成设计签收，并作为 2-C.1 的并行或前置小切片**（见 §14）。

---

## 11. Free / Care 工具边界

### 11.1 现状

- 四工具对 Free/Care **Policy 可见性相同**。  
- `getPlanAndGoals`：Free 方法内早退固定文案，**不**建贡献。  
- envelope `inCare=yes|no`。

### 11.2 选项

| 方案 | 做法 | 触碰冻结？ | 评价 |
| --- | --- | --- | --- |
| **F1（推荐默认）** | 保持注册可见；内部早退；Planner 对 Free **不**把 plan 列入 requiredTools（或列入但标 soft） | 否 | 最小侵入；靠 Planner 减少无效调用 |
| F2 | ToolProvider/Policy 按 inCare **动态移除** `getPlanAndGoals` | **可能是** → 须 **AD** | 更干净；要证与冻结 Policy 语义兼容 |
| F3 | 仅 Prompt 禁止 Free 调计划 | 否 | 弱；LLM 仍可能调 |

**推荐：** 实施默认 **F1**；若产品坚持「模型不可见」，单独立 **P2C-AD-CARE-TOOL-FILTER** 评估 F2。

### 11.3 测试边界

- Free 问计划：Intent=PLAN；Plan.unsupported 或 Tool 早退；无 GOALS 贡献；不编造方案。  
- Care 问计划：可贡献；Guard 按 Requirement。

---

## 12. 核心数据结构（设计提案）

### 12.1 IntentResult

| 字段 | 职责 |
| --- | --- |
| `primaryKind` | 主意图 |
| `subQuestions` | 复合子问列表（原文片段 + kind + topics） |
| `healthTopics` | 主题集合 |
| `temporalFacets` | CURRENT / TREND / PROGRESS / PLAN_EXEC / … |
| `composite` | 是否复合 |
| `confidence` | 规则置信（HIGH/LOW） |
| `clarificationRequired` | 是否需澄清 |
| `notes` | 可解释理由（测试/日志用，非用户文案） |

### 12.2 DataRequirementPlan

| 字段 | 职责 |
| --- | --- |
| `intent` | 回溯 IntentResult |
| `requiredFacts` | 逻辑事实需求（如 WEIGHT_TREND_DELTA、GOAL_PROGRESS、PLAN_TODAY） |
| `requiredTools` | 有序 ToolCode 列表（现网四选） |
| `unsupportedRequirements` | 现网无法满足的需求 |
| `prefetchTools` | 允许 DIRECT 预拉的子集 |
| `confidence` | 规划置信 |
| `clarificationRequired` | 继承/加强 |
| `freeCareHints` | 如 FREE_SKIP_PLAN |

### 12.3 与 AnswerRequirement

**正交。** Facade 仍：`AnswerRequirementResolver.resolve(userMessage)`。  
测试须覆盖：Intent=COMPOSITE 而 Requirement=UNKNOWN 等组合。

---

## 13. 职责矩阵

| 层 | 职责 | 不负责 |
| --- | --- | --- |
| Health Intent Resolver | 意图/主题/复合拆分 | 查库、计算、接地、执行 Tool |
| Health Data Requirement Planner | 逻辑事实需求→Tool 映射 | 执行 Tool、改 Requirement、改 Guard |
| PatientReActRunner | 编排 prefetch/envelope/ReAct/回落 | 第二套 Invoker、改预算语义 |
| AgentToolInvoker | 执行与去重/预算闸 | 理解用户问题 |
| PatientAssistantTools | 零参取数/摘要/登记贡献 | 意图识别 |
| AssistantContextBuilder | 查询→有效性→事实 | 问题理解 |
| EvidenceFact / Contribution | 可追溯事实与本轮成功贡献 | 意图 |
| AnswerRequirementResolver | 消息→接地 Requirement | 健康主题规划、选 Tool |
| AssistantReplyGuard / soft prove | 字段级数字与可证明性 | 推断意图 |
| LLM | 在事实约束内组织回答、补选白名单 Tool | 数值计算、真实性终审、绕过 Guard |

---

## 14. 分阶段实施路线

> 顺序经评估：**Prompt 真源宜与 2-C.1 并行或略前置**，避免带着漂移 Prompt 做复合规划验收。

| 阶段 | 目标 | 输入/输出 | 模块 | 触碰冻结？ | 风险 | 验收要点 | 独立 AD？ | 前置 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **2-C.0** | 本稿评审签收 | 设计 SIGNED | 文档 | 否 | 范围蔓延 | 职责/边界确认 | 按 §17 | 2-B SIGNED |
| **2-C.1a Prompt 真源** | 运行时与审计一致 | Prompt 方案落地（另授权编码） | Composer / Agent 装配 / 审计字段 | 通常否 | 行为漂移 | Hash=真实 system；版本语义 | 若改装配方式视情况 | 2-C.0 |
| **2-C.1b 理解+规划** | Intent+Planner+prefetchByPlan | 金标语料；复合双 Tool 规划单测 | Resolver/Planner/ReActRunner | 否（默认） | 过度拆分 | §15 场景 1–9 确定性测 | 复合接地策略可选 AD | 2-C.0；建议 1a 同步 |
| **2-C.2** | 评估/报告只读扩展（可选） | 新 Tool 设计 | Tools+贡献+Guard | V10/零参内可；有参须 AD | 范围大 | 独立验收 | 可能 | 2-C.1 |
| **2-C.3** | 端到端业务场景 | E2E 矩阵 | Facade | 否 | 模型噪声 | 确定性桩 + 有限模型测 | 否 | 2-C.1 |

**本稿对应 2-C.0。** 不自动进入 2-C.1。

---

## 15. 测试与验收矩阵（设计）

原则：**不得**以「LLM 能选对工具」为唯一验收；关键路径用确定性桩（mock Invoker / 注入 Plan）。

| # | 场景 | 输入（例） | 预期 Intent | 预期 Requirement（接地） | 预期 Tool | 预期 Contribution | 预期 Guard | 用户可见 | 层级 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 单趋势 | 最近体重有什么变化 | TREND 主题 | TREND | getVitalTrends | trend.*.delta | 有 delta 可 prove | 解释变化 | 单+门控 |
| 2 | 单计划 | 计划执行得怎么样 | PLAN_EXEC | 常 UNKNOWN/视文案 | getPlanAndGoals | PLAN/GOALS | 数字须贡献 | 执行说明 | 单+集成 |
| 3 | 复合趋势+计划 | 体重变化+计划执行 | COMPOSITE | 或 UNKNOWN | 两 Tool | 两侧成功贡献 | 分字段 | 两侧都有则都说；缺则声明 | 规划单测+E2E 桩 |
| 4 | 复合趋势+进度 | 变化+完成多少 | COMPOSITE | GOAL_PROGRESS 或 UNKNOWN | trends+plan | delta+progressPct | 按 Req | 同上 | 同 |
| 5 | 一 Tool 失败 | 同上，plan ERROR | COMPOSITE | — | 两 Tool | 仅 trends | 仅趋势可数字 | 计划侧说明失败 | 集成 |
| 6 | 全失败 | 两 Tool ERROR | — | — | — | 空 | P13/兜底 | 取不到 | 集成 |
| 7 | 超能力 | 解释我的评估报告 | ASSESSMENT | — | 无 | unsupported | — | 说明暂不支持+引导 | 单测 |
| 8 | Intent 不确定 | 最近怎么样 | UNKNOWN/澄清 | UNKNOWN | 保守或不预拉 | — | 易 P13 | 澄清或能力引导 | 单测 |
| 9 | Intent≠Requirement | 无目标「现在体重多少」 | 可规划 trends | CURRENT_VALUE | trends | latest 有、current 无 | **不可 prove→P13** | B-compat | 门控（2-B 已有） |
| 10 | Free 问计划 | 未入组+计划 | PLAN | — | 不预拉或早退 | 无 GOALS | — | 未入组说明 | 单+集成 |
| 11 | Care 问计划 | 在管+计划 | PLAN | — | getPlanAndGoals | 有 | 视数字 | 方案/任务 | 集成 |
| 12 | 摘要有、无贡献 | 模拟 | — | — | — | 空 | 数字失败 | 不靠摘要过 | 门控 |
| 13 | 成功但不足 | 单点无 delta | TREND | TREND | trends | 无 delta | P13 | 不足说明 | 2-B+规划 |
| 14 | Prompt Hash | 装配后 | — | — | — | — | — | audit.sha==真实 system | 单测 |

---

## 16. 风险、未验证项与 WARNING

### 16.1 VERIFIED / NOT VERIFIED / INSUFFICIENT

| 项 | 标记 |
| --- | --- |
| 实际 ReAct system = `@SystemMessage` | **VERIFIED** |
| SKILL/Composer 不进 ReAct system | **VERIFIED** |
| promptSha256 = sha(SKILL+sheet JSON) | **VERIFIED** |
| Prefetch 单 Tool | **VERIFIED** |
| Patient 仅四工具；零参 | **VERIFIED** |
| Contribution 成功累加 / 失败不贡献 | **VERIFIED**（既有测） |
| LC4j 0.35 多 Tool 同轮行为/顺序/并行 | **NOT VERIFIED** |
| 一 Tool 失败后 AiServices 是否继续其他 | **NOT VERIFIED** |
| 多 Tool contribution 进最终接地 | **INSUFFICIENT**（组件有、复合 E2E 弱） |
| 完整 ChatMessage 序列 | **NOT VERIFIED** |
| Free/Care 可见性一致、执行授权靠方法内 | **VERIFIED** |
| 复合问题端到端成功率 | **INSUFFICIENT / NOT VERIFIED** |

### 16.2 Phase 2-B WARNING（保持 OPEN，本稿不关闭）

1. 无完整 JWT+Security+Facade 隔离 E2E  
2. requireOwnedSession/解绑时序未自动化  
3. Mapper ORDER BY 无独立 SQL 契约测  
4. 未整仓全量重跑  
5. SendBody topic 弱断言  
6. 工作区无关脏文件  

### 16.3 Phase 2-B DEFERRED（保持原状）

参数化 Tool；Guard 放行 latest；EvidenceFact 扩展；结构化 missing；drift Requirement；其它指标完整实现等。

---

## 17. 架构决策清单（待确认）

| ID | 问题 | 本稿倾向 | 是否阻断 2-C.0 签收 |
| --- | --- | --- | --- |
| P2C-AD-01 | Intent 是否引入 LLM 辅助 | 首期 **纯规则** | 否 |
| P2C-AD-02 | 复合问 Requirement=UNKNOWN 时用户体验 | 偏保守 P13；或子问分别 prove（更大） | 需产品表态 |
| P2C-AD-03 | Free 是否 Policy 隐藏 getPlanAndGoals | 默认 **否**（F1）；隐藏须 AD | 否 |
| P2C-AD-04 | Prompt Hash 是否剥离事实 JSON | **是**（scheme v2） | 否 |
| P2C-AD-05 | Prompt 真源落地形态（注解 vs Composer 注入） | 推荐对齐真实 system；形态实现时定 | 否 |
| P2C-AD-06 | 是否改冻结 Policy/ToolProvider 动态过滤 | **默认不改** | 若选 F2 则是 |
| B-P2-01/02 等 | 继承 2-B 开放项 | 不在此关闭 | — |

**若默认方案被否决并要求改 Invoker/V10/Guard/Policy 冻结语义 → 停止实施，先签 AD。**

---

## 18. 结论与待用户确认事项

### 18.1 结论

Phase 2-C 应在 **不重写 Runtime** 的前提下，增加 **确定性 Intent Resolver + Data Requirement Planner**，用其增强 prefetch/envelope，并 **单独治理 Prompt 真源与审计 Hash**。复合健康问题的可靠性应靠 **规划 + 既有多调用预算 + 接地** 证明，而不是假设 LLM 总会选对工具。

### 18.2 待确认

1. 是否认可「Runner 前薄层规划、不新建 Orchestrator」？  
2. Intent 首期是否接受 **纯规则**（不做 LLM Intent）？  
3. 复合接地体验选保守还是子问分别 prove（P2C-AD-02）？  
4. Free/Care 是否接受 F1（Planner 少调 + 方法内早退）？  
5. Prompt 真源是否同意在 2-C.1 编码前/并行落地？  
6. 2-C.2 评估/报告是否列入本阶段路线还是更后？  

### 18.3 状态

**DESIGN_DRAFT / PENDING_USER_REVIEW**

本稿完成 **不**等于设计签收，**不**等于获得编码授权。

---

## 附录：关键代码锚点速查

| 主题 | 路径 |
| --- | --- |
| Facade send / Guard / 审计 Hash | `…/PatientAssistantFacade.java` |
| ReAct / prefetch / envelope | `…/react/PatientReActRunner.java` |
| SystemMessage | `…/react/PatientAssistantAgent.java` |
| Tools | `…/react/PatientAssistantTools.java` |
| Composer / SHA | `…/AssistantPromptComposer.java` |
| AiServices 装配 | `…/react/StaffCockpitAgentConfig.java` |
| Requirement | `…/AnswerRequirementResolver.java` |
| Guard | `…/AssistantReplyGuard.java` |
| Budget Patient | `…/harness/AgentExecutionBudget.java` `forPatient` → (3,4,4,120s,…) |

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

