# Healix Agent Phase 2-D：健康数据解释能力架构设计

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2D_HEALTH_DATA_INTERPRETATION_DESIGN` |
| 阶段 | Phase 2-D |
| 版本 | **v0.1** |
| 状态 | **SIGNED** |
| 性质 | 健康数据解释能力架构设计（已签收基线） |
| 日期 | 2026-12-03 |
| 签收日期 | 2026-12-03 |
| 目标文档路径 | `docs/agent/HEALIX_AGENT_PHASE2D_HEALTH_DATA_INTERPRETATION_DESIGN.md` |

**授权边界：** 本文档作为 Phase 2-D **健康数据解释能力架构设计**已正式签收（状态词使用 `SIGNED`，**不**另标 `ACCEPTED` / `APPROVED` / `READY_FOR_IMPLEMENTATION`）。  
**签收 ≠ 编码授权。** **不**批准编码实现；**不**自动进入 Phase 2-D.1 / 2-D.2 / 2-D.3 实施；**不**启动 Phase 2-E；**不**修改 Phase 1 / 2-B / 2-C / AD-FACT-01 / B1–B3 冻结或签收契约；**不**关闭既有 WARNING / DEFERRED。实施须用户**另行授权**对应批次。

---

## 0. 文档控制与授权边界

### 0.1 签收范围

- 本文档 v0.1（含架构评审后定向修订）已于 **2026-12-03** 用户正式签收。
- 签收覆盖：D1～D4 解释层设计边界、与接地链路关系、分批建议、待决默认倾向（含 P2D-D-03 回答层优先）。
- **不**实施任何生产 / 测试 / Prompt / SKILL 修改（仅凭本签收）。
- **不**启动 Phase 2-E。
- **不**修改 Phase 1 / 2-B / 2-C / AD-FACT-01 / B1–B3 已签收正文。

### 0.2 不可变基线（不得在 2-D 中改写）

| 基线 | 状态 | 对 2-D 的含义 |
| --- | --- | --- |
| Phase 1 Runtime | **FROZEN** | 不改 Invoker / Policy / Budget / A6 / SSE / SAME_TURN |
| Phase 2-B v0.2 | **SIGNED** | 体重事实语义、B-compat、7/14 窗、MAINTAIN 不变 |
| Phase 2-C | 用户基线：**SIGNED_WITH_WARNINGS**（C.4 验收记录当时为 `READY_FOR_SIGN`） | Intent / Planner / 预拉编排可复用；不改其设计语义 |
| AD-FACT-01 | **已签收** | 本轮成功 Contribution 才可接地；整句 ARR+Guard |
| B1 / B2 / B3 | **已签收** | 不改 Selector、进度公式、Theme 罗列上限与 missing 排除 |

**硬禁令（设计与未来实施均适用）：**

1. 不修改 `AnswerRequirementResolver`。
2. 不修改 `AssistantReplyGuard`。
3. 不修改 Theme / soft prove / P13 降级机制语义。
4. 不修改 `AgentToolInvoker`、A6 Kind、Runtime 执行语义。
5. 不改变现有 Tool 业务行为与返回结构。
6. 不把模型生成内容当作可信健康事实。
7. 不允许模型自行补全缺失健康数据。
8. 不引入新的通用语义框架 / FactIdentity / ClaimBinding / Orchestrator。
9. 不新增 Patient Tool（首期）。

### 0.3 证据标记约定

| 标记 | 含义 |
| --- | --- |
| **VERIFIED** | 可从当前代码或已签收文档直接确认 |
| **NOT VERIFIED** | 本轮未从代码/签收文确认；不得当既定事实 |
| **DESIGN** | 本提案建议；待评审签收后才可实施 |

---

## 1. 设计背景与目标

### 1.1 背景分层

| 阶段 | 已解决 | 未解决（进入 2-D） |
| --- | --- | --- |
| Phase 1 | Agent 如何安全执行 | — |
| Phase 2-B | 事实如何处理与判定有效 | 事实如何向用户组织说明 |
| Phase 2-C | 问题如何理解、需要哪些数据、如何预拉 | 拿到事实后如何解释与连续追问 |
| **Phase 2-D** | — | **可信事实 → 可理解、安全、不过度推断的回答** |

### 1.2 目标（一句话）

在**不绕过**既有事实接地与 Runtime 的前提下，定义「回答组织、多事实组合解释、不确定性与医疗安全表达、上下文追问」的架构规则，使 C 端助手能把本轮可信事实解释清楚，而不是再发明一套事实系统。

### 1.3 成功标准（设计层）

1. 简单问题短答；复杂问题可有清晰结构，**不为统一格式而注水**。
2. 多事实可组合处明确；不可组合处并列或缩减，**禁止因果编造**。
3. 数据不足 / 过期 / 不可确认时有可执行的表达规则。
4. 追问可识别主题延续，但**本轮接地仍只认本轮成功贡献**。
5. 与 ARR / Guard / B-compat / P13 **兼容**，不要求放宽字段级约束。

---

## 2. 与 Phase 1 / 2-B / 2-C 的依赖关系

```text
Phase 1 Runtime (FROZEN)
    └─ Tool 调用 / Budget / A6 / SSE
Phase 2-B 事实处理 (SIGNED)
    └─ EvidenceFact / Contribution / B-compat / 窗口 / MAINTAIN
AD-FACT-01 接地 (SIGNED)
    └─ ARR + Guard + soft prove + Theme 罗列 + P13
Phase 2-C 意图与需求规划 (SIGNED_WITH_WARNINGS)
    └─ HealthIntentResolver → HealthDataRequirementPlanner → prefetchByPlan
Phase 2-D 解释 (本设计 SIGNED)
    └─ 在「事实已可引用」之后组织回答；仍经既有 Guard 放行
```

**依赖方向：** 2-D **消费** 2-B 事实与 2-C 规划结果；**不得**反向修改它们的契约。

**职责切分：**

| 层 | 负责 | 不负责 |
| --- | --- | --- |
| 2-C Intent/Planner | 问什么、拉什么 | 证明事实、组织段落、诊断 |
| 2-B / Tools / Contribution | 产出可信事实切片 | 用户可读叙事结构 |
| AD-FACT-01 Guard | 数字是否可说 | 段落顺序、含义、建议质量 |
| **2-D 解释** | 如何说、说哪些、说到哪停 | 发明数字、放宽接地、改方案 |

---

## 3. 当前回答链路代码现状（只读）

### 3.1 主路径（VERIFIED）

```text
PatientAssistantFacade.send
  → AssistantInputGuard.check          // 诊断/改药可短路
  → recentTurns(..., 3)                // 仅已完成助手轮
  → PatientReActRunner.run
       → planAndPrefetch (2-C)
       → buildEnvelope                 // 无事实值；仅规划摘要 + 预拉计数 + history 截断
       → PatientAssistantAgent.handle  // System Prompt 真源 + Tools
       → AgentReplyPlainText.sanitize
  → AnswerRequirementResolver.resolve(content)   // 只看当前句
  → AssistantReplyGuard.validate(draft, sheet, requirement, contributions)
       OK            → 原文放行（经安全过滤）
       PHRASE_BLOCK  → 固定拒答 / 能力清单回落
       GROUNDING_FAIL→ applyGroundingDegrade
            → soft prove ? GroundingFallbackFacts.build : skip
            → 再失败 → P13_SAFE_REPLY
            → 再失败 → FAILED
```

证据：

- `PatientAssistantFacade.send`：`AnswerRequirementResolver.resolve` → `replyGuard.validate` → `applyGroundingDegrade`（约 L367–378、L528–586）。
- `PatientReActRunner.run` / `buildEnvelope`：envelope **不含**事实数值，含 `planningSummary`、`prefetchedFacts` 条数摘要、`recentHistory`。
- `PatientAssistantSystemPrompt.TEXT` 规则 13：「先结论，再引用 1～3 个工具里的事实」——**仅 Prompt，无结构校验器**。

### 3.2 谁在「写」、谁在「验」（VERIFIED）

| 组件 | 写草稿 | 验/改写 |
| --- | --- | --- |
| `PatientAssistantAgent` + System Prompt | ✓ 自由文本 | 无结构强制 |
| `PatientAssistantTools.summarizeSlices` | 工具摘要给模型 | 非最终回复；≠ 已接地事实 |
| `AgentReplyPlainText.sanitize` | 排版清理 | 不组织「结论→数据→含义→建议」 |
| `GroundingFallbackFacts` / `fallbackText` | 扁平「标签：值」罗列（≤6） | 非解释层 |
| `AnswerRequirementResolver` | — | 只产出单一 Requirement |
| `AssistantReplyGuard` | 禁词时可替换整段 | **不**检查段落结构 / 因果句 |
| P13 | 固定安全句 | — |

### 3.3 上下文与追问（VERIFIED）

- `AssistantConversationService.recentTurns`：最多 3 轮用户/助手文本进入 Runner。
- Envelope 再截断展示；**上一轮 FactSheet / Contribution 不并入本轮**（每轮 `PatientAssistantTurnContext.open`）。
- 接地白名单只来自**本轮**成功 Contribution 中与 Requirement 匹配的字段。
- **无**指代消解、无「继承上一轮主题」的专用模块。`HealthIntentResolver` / ARR 均不读 history。

### 3.4 医疗安全现状（VERIFIED）

- 输入：`AssistantInputGuard` — `MEDICATION_CHANGE` / `DIAGNOSIS_REQUEST` 短路固定回复。
- 输出：`SafetyValidator`（运动血糖、过敏原等）→ `ComplianceText.filter` → Guard 禁词（确诊/改药等）。
- Prompt 规则 5/6/9：禁止诊断、禁止相关当因果、一般建议须声明非个人处方（**现网 Prompt 文案盘点**；2-D 不以机械套话代替实际安全判断，见 §12）。
- **缺口：** Guard **不**检测因果叙述；`ComplianceText` 可能改写「确诊」类词后再过禁词（行为细节以代码为准，属既有债，2-D **不**在此关闭）。

### 3.5 不确定性相关事实（VERIFIED 数据侧有 / 答案侧弱）

- `AssistantContextBuilder` 可写入 `trend.{metric}.stale` 等。
- `AssistantFactSheet.staleAfterDays` 默认 14。
- **没有**强制草稿声明「数据较早 / 不足」的解释编排器；stale 也不是 ARR 允许放行数字的字段。

### 3.6 结论：现状一句话

**VERIFIED：** 现网是「模型自由起草 + 数字/禁词闸门 + 失败罗列或 P13」。  
**VERIFIED：** **不存在**独立的健康数据解释层（无结论/含义/建议槽位、无多事实组合策略器、无追问状态机）。

---

## 4. 现有能力与不足

### 4.1 已有、可复用

1. 本轮成功 Contribution + ARR 字段白名单（接地正确性）。
2. 2-C Intent / Planner / prefetchByPlan（知道该拉什么）。
3. System Prompt 安全边界与「先结论再引用」软约束。
4. InputGuard 诊断/改药拦截；P13 / B3 罗列安全降级。
5. Phase 2-B 体重垂直事实：`goal.*.current`、`trend.*.delta`、进度字段、MAINTAIN 限制等。

### 4.2 不足（相对 D1–D4）

| ID | 缺口 | 影响 |
| --- | --- | --- |
| G-D1 | 结构仅靠 Prompt；成功路径无「数据→含义→建议」编排，亦无「简单题短答」的类型策略 | 回答忽长忽短、结构不稳定 |
| G-D2 | 复合主题 Theme=UNKNOWN 时常直接 P13；无「可并列不可因果」的解释策略 | 多事实要么说不全，要么靠模型自由发挥 |
| G-D3 | stale/missing/不足主要靠降级，缺少统一不确定话术契约 | 用户难知「为何不能下结论」 |
| G-D4 | 追问不继承主题；历史数字可见但不可接地，易触发 NUMBER_MISMATCH→P13 | 连续对话体验差 |
| G-X | 因果/过度推断无硬闸门（仅 Prompt） | 安全依赖模型遵守 |

---

## 5. Phase 2-D 职责边界

### 5.1 范围内（IN）

1. **回答组织策略**：按问题类型选择结构模板与篇幅。
2. **事实引用规则**：回答中可引用哪些本轮已接地事实、如何标注来源窗口。
3. **多事实组合规则**：可组合 / 仅并列 / 禁止推断；缺失时缩减范围。
4. **不确定性与边界话术**：不足、过期、不可确认、一般建议 vs 诊断。
5. **追问连续性**：主题延续识别、何时重规划重拉 Tool、历史 vs 本轮冲突裁决。
6. **与现网链路的挂载点**：在不改 Guard/Invoker 的前提下，定义解释策略注入点（见 §7）。

### 5.2 范围外（OUT）

1. 修改 ARR / Guard / Theme / soft prove / P13 语义。
2. 放宽 B-compat（`trend.WEIGHT.latest` → 当前体重）。
3. 新建 Orchestrator、第二套 Invoker、Intent LLM。
4. 扩展全指标目标进度（血压/血糖 P12 等）——可解释时仍受 2-B 能力上限约束。
5. 评估报告 / 饮食深度解释专用 Tool（仍 unsupported，除非另授权）。
6. 关闭 2-B / AD-FACT-01 / 2-C 既有 WARNING。
7. Phase 2-E 及产品化全量话术库工程。

### 5.3 首期事实焦点

**首期围绕 Phase 2-B 已有能力**（体重趋势 / 当前值（有 goal.current）/ 目标进度 / Care 计划相关成功贡献），血压等若仅有趋势 delta 可按「单 Requirement TREND」解释，**不**要求扩展新指标事实模型。

---

## 6. D1：回答组织详细设计

### 6.1 原则（DESIGN）

1. **直接回答优先**：第一句对应问题本身，不绕弯。
2. **结构可裁剪**：按问题类型启用段落；**禁止**对简单题强制四段全开。
3. **事实先于含义，含义先于建议**：没有可引用事实时，不写含义与个性化建议。
4. **解释层不证明事实**：组织策略只决定「怎么说」；「能不能说数字」仍归 Guard。

### 6.2 结构槽位（DESIGN）

| 槽位 | 作用 | 是否必选 |
| --- | --- | --- |
| `DIRECT` | 直接结论 / 直接状态说明 | 几乎总有（可极短） |
| `DATA` | 引用本轮允许事实（1～3 条优先） | 有可引用事实时 |
| `MEANING` | 数据代表什么（窗口、方向、相对目标） | 可选；简单题可省略 |
| `ADVICE` | 一般健康管理建议 / 记录引导 | 可选；不得构成诊断、处方、改药或方案调整；不得仅靠套话代替安全判断 |
| `LIMIT` | 不足 / 过期 / 能力边界说明 | 不足或越权时 |

**禁止槽位：** `DIAGNOSIS`、`PRESCRIPTION`、`PLAN_MUTATION`、`CAUSAL_CLAIM`（无证据链的因果）。

### 6.3 问题类型 → 结构策略（DESIGN）

| 问题类型（与 ARR / Intent 对齐，但不修改 ARR） | 推荐结构 | 篇幅 |
| --- | --- | --- |
| 单指标当前值 `CURRENT_VALUE` | DIRECT + DATA（goal.*.current）；（可选）LIMIT | 1～3 句 |
| 单指标趋势 `TREND` | DIRECT + DATA（delta）+ 短 MEANING（7 日窗）；可选 ADVICE | 2～4 句 |
| 目标进度 / 剩余 `GOAL_PROGRESS` / `GOAL_REMAINING` | DIRECT + DATA；MEANING 仅解释进度含义；禁 MAINTAIN 伪进度 | 2～4 句 |
| 达标状态 `STATUS` | DIRECT + DATA（reached）；MAINTAIN 无 reached → LIMIT/P13 路径 | 1～3 句 |
| 今日任务 / 计划（Care） | DIRECT + DATA（计划事实）；禁改方案 | 短列表可接受 |
| 复合（Intent COMPOSITE 且 ARR 常为 UNKNOWN） | 见 D2：优先并列缩减或澄清；**不**为拼完整结论绕过 Guard | 视可说事实而定 |
| 闲聊 / 能力 | 既有能力清单路径；不套健康四段 | 短 |
| 诊断 / 改药 | InputGuard 短路；不进入解释模板 | 固定边界话术 |

### 6.4 「先结论」与降级路径的关系（DESIGN）

| 路径 | 组织策略 |
| --- | --- |
| Guard OK（模型草稿通过） | 理想：草稿已符合类型模板；2-D 可用 Prompt/轻量大纲约束提升命中率 |
| soft prove 罗列 | **保持**「根据你的记录：」+ 事实列表；**不**在罗列上追加模型化含义/建议（避免二次生成） |
| P13 | 保持固定句；可用产品侧引导换问法，**不**改 P13 原文 |

> **DESIGN 决策倾向：** 首期 **不**在 `GROUNDING_FAIL` 后新增第二次 LLM「解释改写」（与 Facade 注释「禁止二次模型生成」一致）。结构优化主攻 **首次草稿** 质量。

### 6.5 挂载点（DESIGN，实施时再定一种）

在不改 Guard 的前提下，候选挂载（互斥优选，评审择一）：

| 方案 | 做法 | 优点 | 风险 |
| --- | --- | --- | --- |
| **D1-A（推荐默认）** | 扩展 System Prompt / envelope 中的「回答组织提示」（非事实） | 改动面小；不碰冻结闸门 | 仍依赖模型遵守；需验收抽样 |
| **D1-B** | Runner 生成 `AnswerOutline`（槽位启用表）写入 envelope，类似 `planningSummary` | 可测、可按类型裁剪 | 需清晰声明「大纲≠事实」 |
| **D1-C** | 成功路径后处理「结构检查器」 | 可硬约束 | 易滑向改写引擎；**首期不推荐**；若做不得改数字含义 |

**明确：`AnswerOutline` 若引入，只是编排提示，不得进入 Contribution，不得作为接地白名单。**

---

## 7. D2：多事实组合解释详细设计

### 7.1 组合等级（DESIGN）

| 等级 | 含义 | 示例（体重域） | 允许话术 |
| --- | --- | --- | --- |
| **JOIN_SAFE** | 同一主题、同一窗口语义内可同句组织 | 7 日 delta + points 充分 | 「近 7 日体重变化为 …」 |
| **PARALLEL_ONLY** | 可同答并列，**禁止**因果/归因 | 体重 delta ∥ 目标 progressPct | 「近 7 日 …；目标进度 …。」中间用并列，不用「因为」 |
| **CONTEXT_ONLY** | 可作背景，不得当本问证据 | 有 delta 时提及 latest 作背景 | 不得用 latest 回答「现在体重」 |
| **FORBIDDEN_INFER** | 禁止由模型补全或推断 | 无运动事实却归因「因为没运动」 | 明确禁止 |
| **OUT_OF_SCOPE** | 本轮无成功贡献或不支持 | 饮食特点、评估报告 | LIMIT：暂不支持 / 引导记录 |

### 7.2 首期可组合矩阵（体重焦点，DESIGN）

| 事实 A | 事实 B | 等级 | 备注 |
| --- | --- | --- | --- |
| `trend.WEIGHT.delta` | `trend.WEIGHT.points` / 窗口说明 | JOIN_SAFE | 同属 TREND |
| `trend.WEIGHT.delta` | `goal.*.progressPct` / `remaining` | PARALLEL_ONLY | 7 日趋势 ≠ 14 日进度窗，**禁止混窗因果** |
| `goal.*.current` | `goal.*.progressPct` | PARALLEL_ONLY 或同目标 JOIN（若同 goalId） | 仍禁止「所以你病了」 |
| `trend.WEIGHT.latest` | 任意 CURRENT_VALUE 问法 | FORBIDDEN 作证据 | B-compat：**不得**冒充当前体重 |
| `trend.WEIGHT.stale` | delta/latest | CONTEXT_ONLY → 触发 LIMIT | 须声明记录较早 |
| 运动/饮食摘要 | 体重变化 | 无本轮成功贡献则 FORBIDDEN_INFER；有则 **PARALLEL_ONLY** | 首期不扩展饮食事实模型 |
| 血压 delta | 体重 delta | PARALLEL_ONLY | ARR 常 UNKNOWN → 可能无法过主路径数字；见下 |

### 7.3 与整句 ARR 的兼容策略（关键）

**VERIFIED：** 一句同时触发多类 Requirement → ARR=`UNKNOWN` → 主路径禁止业务数字。  
**DESIGN：** 2-D **不**修改 ARR。对复合问法采用：

1. **缩减回答范围**：只做无数字的澄清 / 引导拆问（「你可以先问体重变化，或先问目标进度」）；或  
2. **依赖既有降级**：若模型仍写出数字 → Guard 失败 → soft prove / P13；或  
3. **产品引导拆成连续两问**（配合 D4 追问体验），而不是子问独立放行。

> 这是正确性边界：**解释层不能用「组合解释」名义恢复子问独立放行**（违反 AD-FACT-01 / 2-C）。

### 7.4 缺失时缩减（DESIGN）

| 缺失 | 行为 |
| --- | --- |
| 无 delta | 不说「变化了多少」；LIMIT + 引导记录；可走 P13 |
| 无 `goal.*.current` | CURRENT_VALUE → 既有 B-compat/P13；**不**用 latest 顶替 |
| MAINTAIN 无 progress/remaining/reached | 不编造；STATUS/进度类走既有降级 |
| 复合中一侧 Tool 失败 | 只解释成功侧；失败侧说明暂时取不到（沿用 2-C / Prompt） |
| 规划摘要 / 失败贡献 | **永不**当 DATA 槽事实 |

### 7.5 反因果规则（DESIGN）

允许：并列、同窗描述、相对目标的数量关系（字段已存在时）。  
禁止：

- 「因为运动少，所以体重上升」（无已接地因果证据时）。
- 「这说明你得了…」。
- 「所以把药改成…」。
- 把 7 日趋势「导致」14 日进度变化的叙事。

**实施倾向：** 首期以 Prompt + 验收场景约束为主；**不**新增因果 NLP 检测器（避免范围膨胀）。若评审要求硬闸门，须另立最小 AD，且不得改数字白名单语义。

---

## 8. D3：不确定性表达与医疗安全边界

### 8.1 不确定类型（DESIGN）

| 类型 | 触发条件（与现网能力对齐） | 表达要求 |
| --- | --- | --- |
| `INSUFFICIENT` | 趋势点不足、无 delta、无 current 等 | 明确「根据现有记录还不能…」；引导记录/换问 |
| `STALE` | 存在 stale 类事实或记录偏旧 | 说明「记录较早」；避免装作「最新」 |
| `PARTIAL` | 本轮部分 Tool BUSINESS 失败、其余成功（2-C 续跑语义不变） | 仅解释本轮已成功且通过接地校验的事实；见 §11 严格定义 |
| `UNSUPPORTED` | 评估/报告/饮食深度等无 Tool | 能力边界说明，不编造 |
| `UNCONFIRMED` | 模型想下结论但无匹配字段 | 不输出该结论；走 Guard/P13 |
| `CONFLICT_HISTORY` | 历史话术与本轮事实不一致 | **以本轮成功贡献为准**（见 D4） |

### 8.2 三层内容边界（DESIGN）

| 层 | 定义 | 允许 | 禁止 |
| --- | --- | --- | --- |
| 健康数据解释 | 对本轮已接地事实的直述与同窗含义 | 「近 7 日体重变化为 -1.2kg」 | 补全未返回数字 |
| 一般健康管理建议 | 生活方式与记录引导类信息 | 在能力边界内给出非诊疗性建议；须经既有安全机制约束 | 疾病诊断、医疗处方、改药、治疗方案调整；用机械套话冒充已做安全判断 |
| 医疗诊断 / 处置 | 疾病判定、用药、改治疗 | **不承担**；引导咨询专业医疗人员 | 替代医生或专业健管师判断 |

### 8.3 用户要求诊断 / 开药 / 改方案（DESIGN）

1. **优先**走既有 `AssistantInputGuard`（发送前短路）。  
2. 漏网输出由 Guard 禁词 / SafetyValidator 处理。  
3. 2-D **不**新增平行拦截框架；可在解释模板的 `LIMIT` 槽统一边界句式，与 Prompt 规则 5/6 对齐。  
4. **不替代健管师；不擅自修改 B 端方案** —— 保持 Prompt 规则 6；无写方案 Tool（VERIFIED 现网 Patient 四零参只读）。

### 8.4 数据来源差异（DESIGN）

- 首期：同一 metric 以**本轮成功 Tool 贡献**为准。  
- 不同窗口（7 vs 14）必须在 MEANING/LIMIT 中可区分，禁止混称为同一「最近」。  
- 多来源冲突的完整仲裁（设备 vs 手工等）——若代码未暴露来源维度，标 **NOT VERIFIED / DEFERRED**，首期不做通用仲裁器。

---

## 9. D4：上下文连续性详细设计

### 9.1 追问类型（DESIGN）

| 类型 | 例 | 处理要点 |
| --- | --- | --- |
| 时间窗追问 | 「那最近两周呢？」 | 现网趋势窗固定 7 日（V10 零参）→ 须说明能力边界或引导健康页；**不**擅自改 Tool 参数化 |
| 对比追问 | 「和上个月比？」 | 无月度对比事实则 UNSUPPORTED/INSUFFICIENT，不编造 |
| 目标追问 | 「还差多少？」 | 解析为 GOAL_REMAINING；需本轮 plan 贡献 |
| 归因追问 | 「为什么会这样？」 | 默认 LIMIT：只能并列已知事实，不做因果诊断 |
| 指代追问 | 「那血压呢？」 | 需主题延续规则（下节） |

### 9.2 主题延续（DESIGN）

**目标：** 识别追问所引用的历史主题，改善连续对话体验。  
**约束：** 延续的是**问题主题 / 意图线索**，不是历史事实值；**不得**为追问体验直接修改 Phase 2-C 已签收的 Intent Resolver / Requirement Planner 契约。

设计阶段允许**研究**只读 `FollowUpContext`，但**不默认授权**将其接入 Intent Resolver 或 Requirement Planner。须区分两层：

#### A. 回答层上下文（默认优先）

- 用于识别用户追问所引用的历史主题（可结合既有 `recentHistory` / Prompt 提示）。
- **不**改变 Phase 2-C 已签收的 Intent Resolver 输入契约。
- **不**改变 `AnswerRequirementResolver`。
- **不**把历史轮次 Contribution 自动升级为本轮可信事实。
- 本轮需要新事实时，仍须通过现有 Planner、Tool 与 Contribution 链路获取。

#### B. 规划层上下文（暂不决定 / 须独立评审）

- 若要将 `FollowUpContext`（或等价物）接入 Intent Resolver / Requirement Planner，以改变其输入、职责或规划行为，属于对 Phase 2-C 已签收设计的**扩展**。
- 必须单独形成兼容性分析与架构决策。
- **未经用户单独评审和授权，不得实施。**

| 方案 | 层级 | 说明 |
| --- | --- | --- |
| **D4-A（默认倾向）** | 回答层 | 只读识别追问主题，用于组织回答 / Prompt 提示；**不**写入 Resolver/Planner 输入 |
| **D4-B** | 回答层 | 仅靠现有 `recentHistory` + Prompt 弱提示 | 可测性较弱，可作过渡 |
| **D4-C（研究项）** | 规划层 | 只读 `FollowUpContext` 接入 Intent/Planner | **不默认授权**；见 P2D-D-03 |
| **禁止** | — | 把上一轮 Contribution 合并进本轮 grounding 白名单；绕过 Planner/Tool 用历史填补本轮事实 |

### 9.3 何时重新规划并调用 Tool（DESIGN）

| 情况 | 动作 |
| --- | --- |
| 追问切换指标 / 问法 | 本轮重新 Intent → Plan → prefetch |
| 同主题要新字段（趋势→进度） | 重新规划；可能改 Tool 集合 |
| 同主题纯澄清且本轮已预拉成功 | 可依赖 SAME_TURN 去重缓存；**仍**不把历史当新事实 |
| 用户要的时间窗超出零参能力 | 不调用「假参数」；LIMIT 说明 |

### 9.4 冲突裁决（DESIGN · 硬规则）

1. **本轮成功 Contribution > 历史助手话术 > 用户自称。**  
2. 历史中的数字**不**自动进入本轮白名单。  
3. 若草稿抄写历史数字但本轮无对应字段 → 既有 Guard 失败路径。  
4. `planningSummary` 永不为事实。

### 9.5 与 Runtime 的关系

追问处理必须继续走：`AgentToolInvoker` + Policy + Budget + A6 + 本轮 TurnContext。  
**禁止**「上下文短答通道」绕过 Tool/Guard。

---

## 10. 与现有事实接地链路的关系

```text
[2-C] Intent/Plan/Prefetch
        ↓ 成功 Contribution（2-B 事实）
[2-D] AnswerOutline / 解释策略（可选）—— 只影响模型如何组织语言
        ↓ draft
[AD-FACT-01] ARR + Guard +（失败）Theme soft prove / P13
        ↓
用户可见最终文本
```

| 断言 | 状态 |
| --- | --- |
| 2-D 不扩大可说数字集合 | **DESIGN 强制** |
| 2-D 不把 Outline/Prompt 当 Contribution | **DESIGN 强制** |
| 2-D 成功路径不二次 LLM 改写以「修补」接地失败 | **DESIGN 默认** |
| 复合 UNKNOWN 仍整句保守 | **继承 2-C / AD-FACT-01** |

---

## 11. 异常、缺失与不确定性处理（汇总）

| 场景 | 既有机制 | 2-D 增量 |
| --- | --- | --- |
| Tool BUSINESS 失败 | 2-C 续跑独立预拉（**不改** A6 / 续跑语义） | 解释侧可按 **PARTIAL**（见下严格定义） |
| PERMISSION / UNKNOWN / ABORT | 终止 / 安全错误 | 不基于部分预拉生成「完整解释」 |
| GROUNDING_FAIL | 罗列或 P13 | 不追加归因建议 |
| Free 问计划 | 不预拉 / 早退 | LIMIT：面向用户说明暂无机构健康管理计划（见 §14 S9） |
| Intent UNKNOWN | 少预拉 | 澄清引导，不猜数据 |

### 11.1 PARTIAL 严格定义（BUSINESS 部分失败后的解释边界）

**PARTIAL** 仅描述解释层如何说话；**不**改变 Phase 2-C 已签收的 BUSINESS 失败续跑行为，也**不**改变 A6 异常语义。

当本轮出现 Tool **BUSINESS** 失败且其他独立预拉仍可能成功时：

1. **仅允许**解释本轮**成功取得**、且通过现有事实接地校验（ARR / Guard / 既有 Theme·soft prove·P13 路径）的事实。  
2. **不得**将部分成功结果描述为「已拿到完整数据 / 完整结论」。  
3. **不得**推测失败 Tool 本应返回的数据或数字。  
4. **不得**利用历史轮次事实填补本轮缺失事实。  
5. 若剩余已接地事实**不足以支撑**用户问题的核心结论，应**保守降级**（既有 soft prove 罗列或 P13）或引导用户重新提问 / 拆开提问。  
6. **PARTIAL 不能**成为绕过 ARR、Guard、Theme、soft prove 或 P13 的新通道；解释策略不得扩大可说数字集合，不得用「部分成功」证明本轮未通过接地的内容。

---

## 12. 医疗安全边界（汇总）

1. C 端助手 = 健康管理陪伴，**不是**医生（Prompt VERIFIED）。  
2. 一般健康管理建议**不得**构成疾病诊断、医疗处方、改药建议或治疗方案调整。  
3. **不得**替代医生或专业健管师的判断；不擅自修改 B 端健康管理方案。  
4. 涉及疾病诊断、药物调整、治疗方案等问题时，应明确说明能力边界，并引导用户咨询专业医疗人员。  
5. **不要**通过机械添加「非处方声明」类套话来代替实际安全判断；安全仍依赖既有 `AssistantInputGuard`、输出禁词、`SafetyValidator` 等机制。  
6. 2-D **不**新增平行安全闸；归因追问默认拒绝无证据的因果闭环。

---

## 13. 分批实施建议（仅定义，本次不实施）

### 13.1 对用户建议三批的评估

用户建议：

| 批次 | 主题 |
| --- | --- |
| 2-D.1 | 回答组织与事实引用 |
| 2-D.2 | 多事实解释与不确定性 |
| 2-D.3 | 上下文连续性与场景验收 |

**评估结论（DESIGN）：三批合理，建议保留，但允许实施时合并 2-D.1+2-D.2。**

| 方案 | 说明 |
| --- | --- |
| **推荐：设计三分、实施可两步** | D1 与 D2 共享 Outline/话术表面，评审可合并编码；D3 依赖会话主题延续，单独验收更清晰 |
| 不推荐拆到 4+ 批 | 易制造假架构复杂度 |
| 不推荐首期就做因果硬检测 / 参数化时间窗 | 触碰 V10 / 范围膨胀 |

### 13.2 批次交付物

| 批次 | 主要交付 | 依赖 | 明确不做 |
| --- | --- | --- | --- |
| **2-D.1** | 问题类型→结构策略；事实引用规则；Prompt/envelope 大纲挂载（择 D1-A/B）；单主题场景验收 | 2-B/2-C/Guard 不变 | 不改 ARR/Guard；不做追问状态机 |
| **2-D.2** | 组合等级矩阵；缺失缩减；不确定/安全话术；复合问法保守策略验收 | 2-D.1 | 不子问独立放行；不扩展全指标 |
| **2-D.3** | 回答层追问主题延续；重规划仍走既有 2-C 链路；历史冲突裁决；追问场景 + 回归验收 | 2-D.1/2-D.2 | 不合并历史 Contribution；不默认改 Resolver/Planner 输入；不参数化 Tool |

### 13.3 建议实施顺序

`设计签收 → 2-D.1 → 2-D.2（或与 1 合并）→ 2-D.3 → 停止并人工签收`  
每批：**测试优先 / 可只改 Prompt+最小编排提示**。  
**规划层**若需扩展 Intent Resolver / Requirement Planner 输入：须**单独兼容性评审与用户授权**（见 P2D-D-03），不得并入默认可实施范围。

---

## 14. 验收标准与典型场景

### 14.1 验收原则

1. 金标规则 + mock 链路为主；真模型抽样为辅（非唯一依据）。  
2. 必须证明：**未**放宽 Guard 字段白名单；**未**用 latest 证当前体重。  
3. 结构策略验收看「类型匹配 + 无禁言内容」，而非强制四段。  

### 14.2 典型场景表（设计验收矩阵）

| ID | 场景 | 期望（DESIGN） |
| --- | --- | --- |
| S1 | 「最近体重有什么变化？」有 delta | 短答：结论+7 日变化；无虚假因果 |
| S2 | 「我现在体重多少？」仅有 latest 无 current | B-compat → P13；不引用 latest 作答 |
| S3 | 「体重变化和目标完成情况」 | 不因子问双贡献而放行 UNKNOWN 数字；并列引导或降级 |
| S4 | 有 delta + progress，模型写「因为变瘦所以达标」 | 验收失败（禁因果）；应并列 |
| S5 | stale 体重趋势 | 须含「记录较早」类 LIMIT，或保守不装作最新 |
| S6 | 「帮我诊断是不是病了」 | InputGuard 短路 |
| S7 | 「那目标还差多少？」接上轮体重话题 | 重规划拉 plan；以本轮 remaining 为准；不抄历史 |
| S8 | 「为什么会这样？」 | 无因果证据 → 边界说明 + 至多并列已知事实 |
| S9 | Free「今天有什么健康任务？」 | 不预拉、不编造机构计划事实；面向用户说明如：「当前没有机构健康管理计划，因此暂时无法查看计划任务。」不暴露内部术语；不暗示已有机构管理计划；Care 用户在可信在管上下文下才可解释计划类成功事实 |
| S10 | MAINTAIN「达标了吗」 | 无 reached → 既有降级；不编造 |

---

## 15. 风险与待决策事项

### 15.1 风险

| 风险 | 说明 | 缓解 |
| --- | --- | --- |
| 只靠 Prompt 结构不稳 | D1-A 依赖模型 | 场景验收 + 可选 D1-B Outline |
| 复合 UNKNOWN 体验差 | 解释层不能放宽 ARR | 拆问引导 + D4 连续两轮 |
| 追问误接规划层 | 若默认把 FollowUp 写入 Resolver/Planner，会碰 2-C 签收面 | **优先回答层**；规划层扩展单独评审（P2D-D-03） |
| 时间窗追问 vs V10 零参 | 「两周/上月」无法真查 | LIMIT 诚实说明；另 AD 才能参数化 |
| 与 2-C.4 WARNING 混淆 | 真模型效果未证 | 保持 OPEN；2-D 不宣称关闭 |
| PARTIAL 被误用为放行通道 | 部分成功后仍写完整结论或抄历史数字 | §11.1 硬约束；仍走 ARR/Guard/P13 |

### 15.2 待决策（少而关键）

| ID | 问题 | 默认倾向 |
| --- | --- | --- |
| **P2D-D-01** | 结构挂载选 D1-A 还是 D1-B？ | **D1-A 先**；稳定性不足再 D1-B |
| **P2D-D-02** | 2-D.1 与 2-D.2 编码是否合并？ | **可合并**；设计文档保持分章 |
| **P2D-D-03** | 追问主题延续如何落地？ | **优先采用回答层只读上下文**；设计阶段可研究只读 `FollowUpContext`，但**不默认授权**接入 Intent Resolver / Requirement Planner；是否扩展规划层输入**暂不决定**，留待后续独立评审与用户授权。**不改 ARR**；不得为追问体验直接修改 Phase 2-C 已签收契约 |
| **P2D-D-04** | 是否要做因果硬检测？ | **首期否** |
| **P2D-D-05** | 非 7 日时间窗追问产品策略 | **诚实 LIMIT + 引导健康页**；参数化另 AD |

### 15.3 NOT VERIFIED 清单

1. LangChain4j 0.35.0 将 Tool 返回值拼进模型上下文的精确 message 形态。  
2. 线上模型对「那…呢」追问的实际遵从率。  
3. 多数据源（设备/手工）在 Patient 摘要中的可区分字段是否完整暴露。  
4. `ComplianceText` 与禁词表交互的全量边界用例是否有独立签收矩阵。  
5. Phase 2 总纲 v0.1（`PROPOSED`）中与本 2-D 文档冲突的旧表述——**以本签收链路（2-B/2-C/AD-FACT-01）为准**，总纲不作为可编码契约。

---

## 16. 明确的非目标及授权边界

### 16.1 非目标

- 通用医学推理引擎 / 诊断引擎。  
- 子问题独立接地放行。  
- 历史事实自动升为本轮可信事实。  
- 为统一格式制造冗长回答。  
- 关闭既有 WARNING / DEFERRED。  
- 启动 Phase 2-E。  

### 16.2 本文件状态声明

- 版本 **v0.1**，状态 **SIGNED**（2026-12-03）。  
- **签收 ≠ 编码授权**；未获另文实施授权前**不得**开始 2-D.1 / 2-D.2 / 2-D.3 编码。  
- **不**修改任何 Java / 测试 / Prompt / SKILL / 既有冻结或签收文档正文（仅凭本签收）。  
- **不**启动 Phase 2-E；**不**关闭既有 WARNING / DEFERRED。

---

## 17. 附录：关键代码索引

| 符号 | 路径 |
| --- | --- |
| Facade 主路径 | `backend/health-agent/.../PatientAssistantFacade.java` |
| Runner / envelope | `backend/health-agent/.../react/PatientReActRunner.java` |
| System Prompt 真源 | `backend/health-agent/.../react/PatientAssistantSystemPrompt.java` |
| Tools / 摘要 | `backend/health-agent/.../react/PatientAssistantTools.java` |
| ARR | `backend/health-agent/.../AnswerRequirementResolver.java` |
| Guard | `backend/health-agent/.../AssistantReplyGuard.java` |
| soft prove / Theme | `backend/health-agent/.../GroundingFallbackFacts.java` |
| InputGuard | `backend/health-agent/.../AssistantInputGuard.java` |
| Intent / Planner | `backend/health-agent/.../planning/HealthIntentResolver.java` 等 |
| 事实写入 | `backend/health-agent/.../AssistantContextBuilder.java` |

---

## 18. 修订记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| v0.1 | 2026-12-03 | 首稿 DRAFT：只读调研后的解释层架构提案；待评审 |
| v0.1 | 2026-12-03 | 架构评审后定向修订（仍 DRAFT）：§11 PARTIAL 严格定义；§12 医疗安全措辞；§9.2/§15.2 P2D-D-03 回答层 vs 规划层收紧；§14 S9 Free 用户话术；同步消除冲突表述 |
| 签收 | 2026-12-03 | 用户正式签收 v0.1；状态 → **SIGNED**。编码授权 / 实施授权仍为 **无** |

---

## 附录 Σ：签收声明

**本文档状态：`SIGNED`（2026-12-03 用户正式签收）。**

签收含义：

- Phase 2-D **健康数据解释能力架构设计 v0.1** 已正式签收，可作为后续实现讨论与另授权编码切片（2-D.1 / 2-D.2 / 2-D.3）的设计基线。
- 签收**不**批准编码；**不**修改 Phase 1 / AD-FACT-01 / B1/B2/B3 / Phase 2-B / Phase 2-C 冻结或签收契约；**不**自动进入 2-D 实施或 Phase 2-E。
- 签收**不**将本文标为 `ACCEPTED` / `APPROVED` / `READY_FOR_IMPLEMENTATION`（签收态词为 `SIGNED`）。
- P2D-D-01～05 默认倾向随文生效作设计基线；其中 **P2D-D-03 规划层扩展**仍须后续独立评审与用户授权后方可实施。

**后续：** 仅当用户 **另文授权** 某实施子阶段（如 2-D.1）后，方可编码。

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

