# Healix Agent Phase 2-B：健康事实处理能力设计

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN` |
| 阶段 | Phase 2-B |
| 版本 | **v0.2** |
| 状态 | **SIGNED** |
| 性质 | 健康事实处理能力架构设计（已签收基线） |
| 基线 | Phase 2-A **SIGNED**（`HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md`） |
| 设计参考 | Phase 2 v0.1（PROPOSED，非已批准架构契约） |
| 定向复核 | `HEALIX_AGENT_PHASE2B_TARGETED_ARCHITECTURE_REVIEW.md` |
| 编码授权 | **无** |
| 落档日期 | 2026-12-03 |
| 修订日期 | 2026-12-03 |
| 签收日期 | 2026-12-03 |

**授权边界：** 本文档作为 Phase 2-B **健康事实处理能力设计**已正式签收（状态词使用 `SIGNED`，**不**另标 `ACCEPTED` / `APPROVED` / `READY_FOR_IMPLEMENTATION`）。  
**不**批准编码实现；**不**修改 Phase 1 冻结契约；**不**自动进入 Phase 2-C / 2-D（须用户另行指令）；**不**关闭须另立 AD 才能突破的开放决策（见 §9.11）。

### 修订记录

| 版本 | 日期 | 摘要 |
| --- | --- | --- |
| v0.1 | 2026-12-03 | 初稿 PROPOSED |
| **v0.2** | 2026-12-03 | 依据定向架构复核报告修订：修正 Resolver 与 Requirement 识别职责边界；明确 B-P2-02 **B-compat**；补充 MAINTAIN × STATUS/drift 能力边界；删除 legacy 数字绕行方案；明确无事实证明时使用既有 P13；明确 missing / 趋势 latest 边界。终审去重：清除 §9.4.2 后重复拼接的正文。**仅文档修订，无代码和测试变更。** |
| 签收 | 2026-12-03 | 用户正式签收 v0.2；状态 → **SIGNED**。编码授权仍为无。 |
| **架构调整记录** | 2026-12-03 | Requirement 识别入口改为消费模型理解结果投影（`AnswerRequirementResolver.resolve(HealthUnderstanding)`）；**不再**用关键词自然语言分类。B1/B2/B3 事实计算、Guard 字段白名单、P13、B-compat **不变**。历史 v0.2 正文不改写。 |

---

## 9.1 设计目标与非目标

### 目标

建立可复用、可测试、与 AD-FACT-01 兼容的**健康事实处理**设计，使后端能将授权就诊人的健康数据转换为：

1. 准确；
2. 有效（经既有业务规则筛选）；
3. 可追溯（`sourceTable` / `sourceId` / factId 约定）；
4. 可进入本轮成功 Tool contribution；
5. 能被现有 Guard / Theme / soft prove 正确消费（在契约允许范围内）。

首期垂直切片：**体重**（当前值、趋势、目标进度、数据不足表达）。

### 非目标（本阶段明确不做）

| 非目标 | 说明 |
| --- | --- |
| 编码实现 | 不改 Java / SQL / 配置 / 测试 |
| Runtime 重构 | 不改执行路径、Budget、Planner Guard、A6、SSE |
| 修改冻结契约 | 不改 V10、AnswerRequirement、EvidenceFact、Guard、B1/B2/B3、AD-FACT-01 |
| 全指标齐开 | BMI/血压/血糖等仅适配分析，不设计完整 Tool/Fact 实现包 |
| 参数化有参 Tool | 不引入；见 §9.8 / B-P2-01 |
| 医学诊断 / 因果推断 | 禁止 |
| 新建通用事实框架 | 禁止与 AD-FACT-01 平行的属性体系 |
| Phase 2-C 问题理解完整产品化 | 仅在事实侧预留接口说明 |
| **legacy 数字绕行** | **禁止**用 `validate(sheet)`（无 Requirement）、普通文本或 `trend.WEIGHT.latest` 绕过字段级 CURRENT_VALUE 约束 |
| **改 Resolver 查目标** | **禁止**让 Resolver 根据有无目标改写 Requirement（见 §9.7 B-compat） |
| **为 MAINTAIN 补写 reached** | **禁止**重定义 B2 |

**原则钉死：** **事实真实 ≠ 事实可以回答当前问题。**

---

## 9.2 当前架构与能力复用

### 9.2.1 直接复用（禁止重定义）

| 能力 | 类/方法 | 契约来源 |
| --- | --- | --- |
| 最新有效体重选择 | `LatestValidWeightSelector`（14 天、单位、未来 5 分钟、VitalValueRules） | B2 AD-1/AD-5 |
| 进度纯计算 | `GoalProgressCalculator`（LOSE/GAIN/MAINTAIN） | B2；P11 |
| B1 原始目标事实 | `AssistantContextBuilder.fillGoalsFacts` | B1 SIGNED |
| B2 进度事实追加 | `appendWeightGoalProgressFacts` / `writeProgressFacts` | B2 SIGNED |
| 体重候选查询 | `MetricService.listWeightForGoalProgress` | B2 AD-3 |
| 趋势摘要 | `TrendSummaryService.summarizeOwned` | 现网 |
| 趋势事实写入 | `AssistantContextBuilder.addTrends` | 现网 + AD-FACT-01 |
| 零参 Tool | `PatientAssistantTools.getVitalTrends` / `getPlanAndGoals` | V10 |
| 贡献构建 | `GroundingFallbackFacts.tryBuildContribution` | B3 / AD-FACT-01 |
| Requirement | `AnswerRequirement` + `AnswerRequirementResolver`（**仅** `userMessage`） | AD-FACT-01 Round 1 |
| Guard | `AssistantReplyGuard.isAllowedFactId` | Round 1 |
| Theme / soft prove | `GroundingFallbackFacts.collectFinalFacts` / `canProveRequirementMatch` | Round 2 |
| 权限 | `PatientAssistantTurnContext` + `AssistantAccessGuard` | Phase 1 + 2-A §8 |
| 生理范围 | `VitalValueRules` | 现网 |
| 常量 | `TREND_WINDOW_DAYS=7`；`STALE_AFTER_DAYS=14`；`ZONE=Asia/Shanghai` | `AssistantConstants` |

### 9.2.2 增量扩展（设计层；编码须另授权）

| 扩展点 | 意图 | 约束 |
| --- | --- | --- |
| B-P2-02 **B-compat** 产品口径与场景测 | 无 `goal.*.current` 时走既有 P13；不改 Guard/Resolver | **不改代码契约即可作为 Phase 2-B 兼容方案**；无目标数字回答须另 AD |
| 趋势不足 / missing 用户侧结构化解释 | 改善 DATA_QUALITY 表达 | **现网不能**靠 missing 进 B3 罗列；要结构化须另 AD |
| Builder 内文档化事实处理步骤 | 统一「查询→有效性→计算→事实」 | 不新增 Runtime 层 |
| 测试补齐 | 无目标 CURRENT_VALUE→P13、TREND 无 delta、MAINTAIN×STATUS | 另授权加测 |

### 9.2.3 暂不处理

- 用户任意时间范围参数化查询。
- 饮食 / 血脂 / 评估 / 报告的 Patient 事实链路。
- 血压 / 血糖目标进度（P12 PENDING）。
- 独立 Intent 模型产品化（属 2-C）。
- Staff Tools 接入 AD-FACT-01。
- `drift` 数字问句的 Requirement 绑定（须另 AD）。

### 9.2.4 需要独立 AD（见 §9.11）

| ID | 主题 |
| --- | --- |
| B-P2-01 | V10 零参 vs 参数化工具 |
| B-P2-02 | 无目标时仍要**数字**回答当前体重（若否决 B-compat / 产品口径）→ 方案 A/C |
| P2B-AD-01 | 是否扩展 EvidenceFact（本设计**推荐不扩展**） |
| P2B-AD-02 | 充分性/缺失是否允许进用户可见罗列或新 factId |
| P2B-AD-03 | overall latest 与「当前体重」话术区分（overall ≠ B2 current） |
| P2B-AD-04 | 是否为 `drift` 增加 Requirement / Guard 绑定 |

---

## 9.3 健康事实处理链路

```text
JWT peopleId
  → Facade assertOwned / requireOwnedSession
  → TurnContext（可信 accountId/peopleId/tenantId/inCare）
  → 零参 Patient Tool（getVitalTrends / getPlanAndGoals）
  → AssistantContextBuilder.build(intent)
        ├─ TrendSummaryService.summarizeOwned（7 日趋势窗）
        │     → addTrends → trend.*.{latest,delta,points,stale}
        └─（入组）fillGoalsFacts（B1）
              → LatestValidWeightSelector（14 日进度窗）
              → GoalProgressCalculator
              → appendWeightGoalProgressFacts（B2）
  → mergeSheet（展示/摘要用；**不得**单独作为 CURRENT_VALUE 数字白名单绕行）
  → tryBuildContribution（仅 success；切片白名单）
  → registerFactContribution
  → AnswerRequirementResolver.resolve(userMessage)   ← 只读消息，不查目标
  → AssistantReplyGuard（Requirement + contribution 字段级数字）
  → [GROUNDING_FAIL] canProveRequirementMatch(collectFinalFacts)
        → 可证明：Theme 罗列 ≤6（二次校验走既有 B3 路径）
        → 不可证明：跳过 build → P13
```

**职责切分（冻结兼容）：**

| 阶段 | 负责方 | 不负责 |
| --- | --- | --- |
| 查询 / 有效性 / 单位 / 计算 | 后端 Service / Selector / Calculator | LLM |
| 事实构建 / contribution | Builder + GroundingFallbackFacts | 模型编造数字 |
| Requirement 识别 | Resolver（**仅**用户文本关键词） | **查询目标状态**；LLM 猜 Requirement |
| 事实可用性 / 能否回答 | Guard + Round2 soft prove（本轮成功 contribution） | Resolver |
| 自然语言解释 | LLM（在事实约束内） | 改写计算结果；绕过 Guard |

---

## 9.4 体重事实处理模型

### 9.4.1 原始体征数据（复用，不重定义）

| 规则 | 现网契约 | 证据 |
| --- | --- | --- |
| 存储 | `vital_record`，`metric_type=WEIGHT` | Phase 2-A §4.2 |
| 排序 | `recorded_at DESC, pk_id DESC` | B2 AD-3 |
| 进度窗 | 最近 **14** 天（闭区间下界） | `LatestValidWeightSelector.WINDOW_DAYS` |
| 未来时间 | `recorded_at > asOf+5min` 跳过 | AD-1 |
| 单位 | `kg`/`公斤`→kg；**斤/空/未知不换算、不采用** | AD-5 |
| 生理范围 | `VitalValueRules` WEIGHT 20–300 | Selector |
| 进度禁止 | 不得用 `summarizeOwned` overall latest 作进度 current | B2 AD-1 §8 |

### 9.4.2 当前体重事实：场景矩阵

> **关键分离：**「后端能否得到当前值 / 能否写 EvidenceFact」≠「Guard 是否允许 CURRENT_VALUE 回答」。  
> **事实真实 ≠ 可以回答当前问题。**

| 场景 | 后端当前值 | EvidenceFact | Contribution | Guard CURRENT_VALUE | Phase 2-B 兼容处理（B-compat） | 是否需 AD |
| --- | --- | --- | --- | --- | --- | --- |
| **A** 有合格体重 TARGET + 14 日内有效体重 | 有（Selector） | `goal.{key}.current`（B2）；可另有 `trend.WEIGHT.latest` | GOALS 与/或 TREND | **可通过**（仅认 goal.current） | 可数字回答「现在体重」 | 否 |
| **B** 有合格目标 + 无有效体重 | 无 | `goal.*.missing`（B3 finalFacts **排除** missing） | GOALS 可含 missing | **不可 soft prove** | **P13**（不得用 missing 罗列冒充已解释） | 否 |
| **C** 无体重目标 + 有可见体重 | 趋势可有 latest（含 overall） | 可有 `trend.WEIGHT.latest` | TREND 可贡献 latest | **不可**（不放行 latest） | Resolver 仍为 CURRENT_VALUE；**P13**；不放行 latest 数字 | 无目标仍要数字→**另 AD** |
| **D** 无目标 + 无体重记录 | 无 | 可能 EMPTY | 可能空 | 不可 | **P13** / 引导 | 否 |
| **E** 仅窗外记录 | Selector 空；或有 stale latest | missing / stale | 同上 | 无 goal.current → 不可 | **P13**；话术区分「近期无有效」≠「从未有」 | 否 |
| **F** 单位空/未知/斤 | Selector 跳过 | missing 或无 current | 有 | 不可 | 不换算；**P13** 或无数字结论 | 否 |

**设计强制条款：**

1. 不得因 `trend.WEIGHT.latest` 存在，认定可用于 CURRENT_VALUE 接地。
2. 场景 C 的 **Phase 2-B 兼容方案**见 §9.7 **B-compat**（不改 Resolver/Guard）。
3. B2 进度 current 与趋势 latest **允许数值相同但语义不同**。
4. **禁止** legacy `validate(sheet)` / 无 Requirement 路径放行「现在体重」数字。

### 9.4.3 体重趋势事实（边界钉死）

| 符号 / 能力 | 实际语义 | 趋势展示？ | CURRENT_VALUE / B2 当前有效体重？ |
| --- | --- | --- | --- |
| 7 日窗末点 | 窗内 series 末点 → latest | **是** | **否** |
| `fillLatestOverall` | 窗空时回填**全量最近一条** | **是**（可配合 stale） | **否**；B2 AD-1 **禁止**作进度 current |
| `trend.WEIGHT.latest` | 上述 latest 的 Fact | **是** | **否**；Guard CURRENT_VALUE 不认 |
| `trend.WEIGHT.delta` | 窗内首→末差；需 `pts.size()>=2` | **是**；**TREND 接地核心** | 不适用 |
| `trend.WEIGHT.points` | 点数 | **是**（元数据） | **否**；**不能代替 delta** |
| `trend.WEIGHT.stale` | latestAt &lt; now−14d | **是**（时效） | **否** |
| 窗口独立性 | `TREND_WINDOW_DAYS=7` vs Selector `WINDOW_DAYS=14` | 必须保持独立 | 不得合并 |

**不足时：** 无 delta → TREND 无法 soft prove → **P13**。Tool 摘要中的不足提示 **≠** 用户侧已完成接地。

**禁止：** 将 7 日趋势窗与 14 日进度窗合并或互相替代。

### 9.4.4 目标进度事实（复用 B1/B2）

| 方向 | 派生事实 | 不输出 |
| --- | --- | --- |
| LOSE / GAIN | `progressPct`、`remaining`(kg)、`reached`、`current`、`currentAt`、`direction` | — |
| MAINTAIN | `drift=abs(current-target)`、`current`、`currentAt`、`direction=MAINTAIN` | **progressPct** / **remaining** / **reached** |

| 项 | 规则 |
| --- | --- |
| 合格目标 | OUTCOME + TARGET + WEIGHT + 非 pendingDoctorConfirm |
| B1 | 只写原始目标；不算进度 |
| B2 | 追加派生；`sourceTable=derived:GoalProgressCalculator:v1`；不覆盖 B1 |
| 缺失 | `goal.*.missing`；**可进 contribution，不进 B3 finalFacts 有效罗列** |
| Guard | PROGRESS→progressPct；REMAINING→remaining；STATUS→**仅** reached |

**禁止重新定义公式与字段契约；禁止为 MAINTAIN 补写 `reached`。**

### 9.4.5 MAINTAIN × STATUS / drift 场景矩阵

| 用户问法 | Requirement（现网 Resolver） | LOSE/GAIN | MAINTAIN | Phase 2-B 处理 |
| --- | --- | --- | --- | --- |
| 达标了吗？ / 是否达标？ | STATUS | 有 `reached` → 可按 Guard 极性规则 | **无 `reached`** → 无法 soft prove | **既有降级（P13 等）**；不支持 STATUS 接地 |
| 现在体重多少？ | CURRENT_VALUE | 有 `goal.*.current` 则可 | 有 `goal.*.current` 则可 | 按现有 Guard；无 current → P13 |
| 当前偏差多少？ | 通常 UNKNOWN（无 drift 关键词绑定） | 不适用 | 有 `drift` Fact，但**无 Requirement 绑定** | **不允许**直接输出未经现网字段级接地的偏差数字 → 易 P13 |
| 维持目标完成百分比？ | 或 GOAL_PROGRESS / UNKNOWN | LOSE/GAIN 有 progressPct | **不生成 progressPct** | **不支持**该语义；**不得虚构百分比** |
| 减重完成多少？ | GOAL_PROGRESS | 可 | 无 progressPct → 不可 prove | P13 |

**明确禁止：** 为解决上表而修改 B2 MAINTAIN 公式或补充 `reached`。  
**未来**若需 `drift` 数字回答 → **P2B-AD-04**（另立）。

---

## 9.5 有效性与新鲜度规则

### 9.5.1 正交概念（设计语言；非新 Fact 枚举框架）

| 概念 | 含义 | 体重首期落点 |
| --- | --- | --- |
| 存在性 | 库中是否有记录 | series 空 / overall 空 |
| 有效性 | 是否通过单位、范围、未来时间等规则 | Selector 跳过逻辑 |
| 新鲜度 | 相对 asOf 是否过旧 | 进度：窗外；趋势：stale（14 天） |
| 来源 | SELF/DEVICE/STAFF/INTAKE 等 | `vital_record.source`；Fact 用 sourceTable/sourceId |
| 派生性 | 是否计算得出 | sourceTable 约定 `derived:…` vs `vital_record` |
| 充分性 | 是否够支撑某类回答 | 趋势：≥2 点才有 delta；进度：需合格目标+有效 current |

**不**新增 Presence/Freshness/Derivation 通用枚举体系写入 AD-FACT-01。

### 9.5.2 体重六态（处理归属）

| 状态 | 主要由谁判断 | 接地阶段角色 |
| --- | --- | --- |
| 不存在 | Service / Trend EMPTY | 无数字可证 → **P13** 或无贡献 |
| 存在但无效 | Selector / 单位规则 | 不产生 current；可 missing（用户侧不靠 B3 罗列 missing） |
| 有效但进度过期（>14 天） | Selector 窗外 | 进度 missing；趋势或有 stale latest（**不可**当 CURRENT_VALUE） |
| 有效且新鲜（进度窗内） | Selector 选中 | 可写 goal.current（若有目标） |
| 不足以计算趋势 | sufficient=false / 无 delta | TREND 不可 soft prove → **P13** |
| 不足以计算进度 | 无目标 / missing 分支 | GOAL_* / 无 current 的 CURRENT_VALUE → **P13** |

### 9.5.3 missing 与数据不足的用户表达边界

| 规则 | 说明 |
| --- | --- |
| missing 可进 contribution | `tryBuildContribution` 不按 `.missing` 过滤 |
| missing **不进** B3 finalFacts | `isValidFact` 排除 `*.missing` / `*.pending` |
| **不能**靠 missing 让 B3 自动罗列缺失原因 | 与「用户看到不足原因」不等价 |
| TREND 无 delta | 不能 soft prove → **P13** |
| CURRENT_VALUE 无 `goal.*.current` | 不能 soft prove → **P13** |
| STATUS 无 `reached` | 不能 soft prove → **P13** |
| Tool 摘要不足提示 | **≠** 用户侧已完成接地 |
| 未来要结构化不足原因 | **必须另立 AD**（P2B-AD-02） |

prove 成功时，B3 确定性罗列仍是已签收路径；**不能 prove** 时使用既有 **P13**（及 Facade 既有 FAILED 兜底）。不得把 P13 说成「唯一路径」而否定 prove 成功时的 B3 罗列。

---

## 9.6 EvidenceFact 与 contribution 设计

### 9.6.1 结论：首期**不修改** EvidenceFact record

现有字段：`factId, label, value, unit, observedAt, sourceTable, sourceId`

| 需求 | 表达方式 |
| --- | --- |
| 原始 vs 派生 | `sourceTable` + factId 前缀 |
| 指标与类型 | `trend.WEIGHT.*` / `goal.{key}.*` |
| 时间 | `observedAt`（派生进度写入常用 asOf；**勿**当作测量时刻误读） |
| 追溯 | `sourceId`（如 vital id；派生 `goal:key|vital:id`） |
| 缺失 | `*.missing` / `*.pending`（见 §9.5.3） |

### 9.6.2 仅作后端内部状态、不必写入 Fact

Selector 跳过明细、TrendCard 全量 points 数组、未舍入中间值。

### 9.6.3 不可直接暴露给 LLM / 不可作 grounding 捷径

内部异常、他就诊人数据、未进成功 contribution 的 sheet 数字、**无 Requirement 的 legacy sheet 白名单路径用于 CURRENT_VALUE**。

### 9.6.4 保证 Guard 证据来自本轮成功 contribution

沿用：成功才登记；Round2 仅 success；soft prove / 字段匹配基于最终事实集；missing/pending 不进有效罗列。Phase 2-B **不**改该管道。

### 9.6.5 EvidenceFact 扩展

须 **P2B-AD-01**。**本提案推荐：不修改。**

---

## 9.7 CURRENT_VALUE 缺口分析（B-P2-02）

### 问题陈述

用户问「我现在体重多少？」→ Resolver（只读消息）→ `CURRENT_VALUE`。  
Guard **仅**允许 `goal.*.current`。  
无合格体重目标时，即便存在 `trend.WEIGHT.latest`，仍无法 soft prove → 既有 **P13**。

### 方案 A：扩展 Guard，允许特定 latest 进入 CURRENT_VALUE（须 AD）

| 维度 | 评估 |
| --- | --- |
| 契约变更 | **修改** `isAllowedFactId` |
| 范围若做 | 仅 WEIGHT + 须定义与 14 日有效规则关系 |
| 风险 | overall/stale latest 冒充「当前有效」 |
| 状态 | **备选**；不得在未立 AD 时实施 |

### 方案 B-compat：保留 Guard / Resolver 契约 + 既有降级（**Phase 2-B 当前兼容方案**）

> **已删除** v0.1 中不可实现的「B1：无目标时 Resolver 不映射为 CURRENT_VALUE」。  
> **已废弃** v0.1「B2：非 Requirement 数字说明 / legacy validate(sheet)」绕行。

**B-compat 规则（不改 Resolver、不改 Guard）：**

1. Resolver **仍然只根据** `userMessage` 识别 Requirement。
2. 「我现在体重是多少」**仍识别为** `CURRENT_VALUE`。
3. Resolver **不查询**目标状态，**不承担**业务事实可用性判断。
4. 有 `goal.*.current` 时，按现有 Guard / Theme / soft prove 判断能否数字回答。
5. 无 `goal.*.current` 时，**不放行** `trend.WEIGHT.latest`。
6. 无法通过现有接地校验时，走既有 **P13**（及 Facade 既有降级顺序）。
7. **不**通过 legacy `validate(sheet)`、无 Requirement 路径或普通文本绕过字段级约束。

**产品口径 B3（兼容方案组成部分，非永久产品限制）：**

> 当前有效体重的**数字回答**依赖现有正式体重目标事实（`goal.*.current`）；无对应事实时，助手**不提供**未经现有接地机制证明的当前体重数字。

若未来产品需要无目标用户也能询问当前体重数字，必须**单独建立 AD**，评估 Guard 允许集或新 factId（方案 A / 方案 C）。

| 维度 | 评估 |
| --- | --- |
| 契约变更 | **无** |
| 安全性 | **高** |
| 兼容性 | **高** |
| 体验 | 无目标问「现在体重」→ P13 / 引导；可换问 TREND（需 delta）或健康页 |
| 测试成本 | 中：场景锁定 P13，勿误用 latest |

### 方案 C：新 factId（如 currentValid）+ AD 扩展 CURRENT_VALUE 允许集

仍属契约变更；备选。

### 推荐（待用户确认；**不得自动改 Guard/Resolver**）

**推荐采用 B-compat + 产品口径 B3** 作为 Phase 2-B 当前兼容方案。  
方案 A/C 仅在产品否决「有目标才数字回答」时启动 AD。

**状态：** B-P2-02 — 兼容方案已在设计层钉死；若需突破无目标数字回答 → 仍待用户决策是否立 AD。

---

## 9.8 V10 零参约束处理（B-P2-01）

| 问题 | 结论 |
| --- | --- |
| 首期可否继续零参 Tool | **可以，且推荐** |
| 默认窗口 | TurnContext + `TREND_WINDOW_DAYS` / Selector `WINDOW_DAYS` + `ZONE` |
| 用户指定时间范围是否必须进入 2-B | **否** |
| 参数化是否触碰 V10 | **是** → 须 AD |
| 本阶段禁止 | 改 V10 / Registry / Invoker；有参 Patient Tool；模型 peopleId 做权限 |

**状态：** 建议 2-B 不参数化；待用户确认关闭 B-P2-01。

---

## 9.9 异常与降级处理

复用 Phase 1 A6 / B3 / BusinessException×SSE，**不重新定义**：

| 情况 | 处理归属 | 既有语义 |
| --- | --- | --- |
| 数据缺失 | Builder missing / EMPTY | 无数字；用户侧常见 **P13**（missing 不进 B3 罗列） |
| 数据无效 | Selector 跳过 | 不写 current |
| 数据过期 | 进度窗外 / stale | missing 或 stale 元数据；进度不计算 |
| 数据不足（趋势） | 无 delta | 不可 soft prove → **P13** |
| 单位未知 | AD-5 / missing | 不换算 |
| 查询失败 | Tool ERROR；不登记贡献 | A6 |
| 权限失败 | assertOwned | A6 PERMISSION |
| 接地失败 | Guard / soft prove | prove 成功可 B3 罗列；否则 **P13**；Grounding ≠ Exception Kind |
| MAINTAIN + STATUS | 无 reached | **P13** 等既有降级 |
| CURRENT_VALUE 无 goal.current | — | **P13**；不放行 latest |

---

## 9.10 测试设计（只提案，不执行）

> 不执行自动化测试；不得将「存在测试类」表述为通过。

### 可复用现有测试资产

`LatestValidWeightSelectorTest`、`GoalProgressCalculatorTest`、`AssistantPhaseB1GoalFactsTest`、`AssistantPhaseB2GoalProgressTest`、`PatientAssistantToolsContributionTest`、`AnswerRequirementResolverTest`、`AssistantReplyGuardRequirementTest`、`GroundingFallbackFacts*`、`AssistantPhaseB3*`。

### 建议新增（编码阶段另授权）

| 场景 | 目的 |
| --- | --- |
| 无目标 + 有 latest + 「现在体重多少」 | **B-compat**：仍 CURRENT_VALUE；最终 **P13**；草稿不得靠 latest 过主路径 |
| MAINTAIN + 「达标了吗」 | STATUS → 无 reached → 降级 / P13 |
| MAINTAIN + 「偏差多少」 | 无 Requirement 绑定 → 不放行未接地数字 |
| 仅 1 个窗内点 | TREND → P13 |
| 斤/空单位 | 无 current |
| 15 天前唯一记录 | 进度 missing；趋势 stale；不得当 B2 current |
| 贡献失败不登记 / 跨 people | 回归 |

---

## 9.11 开放架构决策清单

| ID | 决策问题 | 本设计倾向 | 状态 |
| --- | --- | --- | --- |
| **B-P2-01** | 2-B 是否引入有参健康 Tool | **否**，继续零参 | 待用户确认 |
| **B-P2-02** | 无目标是否仍要数字当前体重 | **默认 B-compat + 产品口径**（P13）；突破须 A/C + AD | 兼容方案已钉死；突破路径待确认 |
| **P2B-AD-01** | 是否修改 EvidenceFact | **否** | 待用户确认 |
| **P2B-AD-02** | 是否结构化输出不足/missing 原因 | 首期否；靠 P13 | 待用户确认 |
| **P2B-AD-03** | overall latest 话术 | overall ≠ B2 current | 待产品确认话术 |
| **P2B-AD-04** | drift 数字 Requirement | 首期不做 | 待确认 |
| P12 | 血压/血糖进度 | PENDING | 已有产品决策 |

---

## 9.12 分阶段实施建议（不编码）

1. 用户确认 §9.11（至少 B-P2-01；B-P2-02 是否接受 B-compat）— **B-compat 已随本文签收钉死为默认兼容方案**；其余开放项仍见表内状态。
2. 架构评审签收本设计 — **已完成**（2026-12-03，状态 `SIGNED`）。
3. **另授权** 后最小编码切片：无契约变更的文档化步骤；B-compat 场景测；趋势不足 / MAINTAIN×STATUS 测；回归 B1/B2/Guard/B3。
4. 若否决 B-compat 而要无目标数字回答 → **先 AD** 再编码。
5. **不**自动进入 Phase 2-C / 2-D 编码。

---

## 附录 X：其他指标扩展适配（仅分析）

| 指标 | 适配要点 | 本轮不做 |
| --- | --- | --- |
| BMI | 派生；`trend.BMI.*` | 不单独立进度 |
| 血压 | 成对；`trend.bp.latest` | 不扩展目标进度（P12） |
| 血糖 | 体征 vs lab；餐次 | 不接检验专用 Tool |
| 血脂 / 饮食 / 评估 / 报告 | 业务与 Agent 缺口见 2-A | 本轮不建事实链路 |
| 运动 / 睡眠 | 摘要可复用；睡眠双路径 | 不做深度统一实现 |
| 方案 | GOALS / PLAN_TODAY | — |

---

## 附录 Y：设计原则符合性声明

1. 后端负责查询、有效性、单位、计算 — **遵守**。
2. LLM 不编造健康事实 — **遵守**。
3. 不把相关当因果 — **遵守**。
4. 不医学诊断 — **遵守**。
5. 不擅自改 B 端方案 — **遵守**。
6. 不以模型 peopleId 做权限 — **遵守**。
7. 模型不直连 DB — **遵守**。
8. 不新增平行事实框架 — **遵守**。
9. 不修改 Phase 1 冻结契约 — **B-compat 不修改；方案 A/C 须另 AD**。
10. 不重定义 B1/B2/B3 — **遵守**（含禁止 MAINTAIN 补 reached）。
11. 设计签收 ≠ 编码授权 — 状态 **SIGNED**；编码授权仍为 **无**。
12. 不自动授权 2-C — **遵守**。
13. **事实真实 ≠ 可回答当前问题** — **遵守**。
14. **禁止 legacy 数字绕行** — **遵守**。

---

## 附录 Z：基线核验

| 基线 | 核验 |
| --- | --- |
| Phase 2-A inventory | **SIGNED**（2026-12-03） |
| 定向复核报告 | 已吸收 P0-1 / P0-2 / P1-1..3 修订要求 |
| Phase 1 Runtime + Frozen Record | 引用约束 |
| AD-FACT-01 + Round2 | Guard / soft prove / P13 |
| B1/B2/B3 签收文 | 体重与 MAINTAIN 规则以签收为准 |

**未确认：** 本设计未重新跑自动化测试（W-P2-07）。

---

## 附录 Σ：签收声明

**本文档状态：`SIGNED`（2026-12-03 用户正式签收）。**

签收含义：

- Phase 2-B **健康事实处理能力设计 v0.2** 已正式签收，可作为后续实现讨论与另授权编码切片的设计基线。
- **B-compat** 为无目标场景的默认兼容方案；突破无目标数字回答须另立 AD。
- 签收**不**批准编码；**不**修改 Phase 1 / AD-FACT-01 / B1/B2/B3 冻结契约；**不**自动进入 Phase 2-C / 2-D。
- 签收**不**将本文标为 `ACCEPTED` / `APPROVED` / `READY_FOR_IMPLEMENTATION`（签收态词为 `SIGNED`）。
- 签收**不**改变「未执行本轮自动化测试」说明（W-P2-07）。

---

## 附录 Τ：实施验收索引（不改变本文签收状态）

| 项 | 内容 |
| --- | --- |
| Batch 1～4 测试补强验收 | `docs/agent/HEALIX_AGENT_PHASE2B_BATCH1_4_ACCEPTANCE_RECORD.md` |
| 验收结论 | **PASS WITH WARNINGS**（`SIGNED_WITH_WARNINGS`，2026-12-03） |
| 说明 | 仅归档测试补强技术验收；**不**覆盖本文 **SIGNED**；**不**关闭设计文开放事项；**不**授权 Phase 2-C 或生产编码。 |

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

