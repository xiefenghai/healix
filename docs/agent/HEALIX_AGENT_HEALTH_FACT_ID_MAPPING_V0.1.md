# Healix Agent 健康事实 factId 映射表 v0.1

| 项 | 内容 |
| --- | --- |
| 状态 | **SIGNED_WITH_WARNINGS**（人工最终签收；五项核验 PASS） |
| 签收含义 | 可作为后续 **P0 实施方案依据**；**不等于** P0 编码授权；不解除 PENDING_MAPPING / PROPOSED |
| 上位 | [`HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md) §11 |
| 源码依据 | 见 §8（方法/字段级锚点） |
| 范围 | 首期候选：体重 / 血压 / 血糖 / BMI / 趋势 / 目标 / 方案执行 |
| 实施 | **未授权编码**；签收 ≠ 启动 P0 |

**强制（v0.2）：** 未入本表且证据状态非可授权的 factId，不得因出现在 `sheet` 中自动获得回答授权。

### 修订记录

| 批次 | 内容 |
| --- | --- |
| v0.1 初稿 | 初建 requiredFact→factId 映射 |
| v0.1 定向修订 | 修复 WEIGHT_CURRENT 条件分支；收紧 BP_TREND；补全血糖/BMI 单位与来源；补全 GOAL 语义提案；区分 PLAN 问句；严格 factId 匹配测试；增强源码锚点与 VERIFIED/INFERRED/PENDING |
| **人工签收** | 五项核验 PASS → **SIGNED_WITH_WARNINGS**；PROPOSED / PENDING_MAPPING 保持未授权；不改 v0.2；不授权生产代码 |

本轮处理结果摘要见 §9。签收边界见 §10。

---

## 0. 证据状态约定

| 状态 | 含义 | 可否作为首期 EvidenceSet **已签收授权** |
| --- | --- | --- |
| **VERIFIED** | 源码有明确实现证据 | 可（仍须本附件整体签收） |
| **INFERRED** | 由实现推导，契约未完整直书 | 慎用；默认不单独扩权 |
| **PENDING** | 无法确认或业务语义未钉死 | **否** |
| **PROPOSED** | 建议扩展（如 factSemantic），**未**改 v0.2 | **否**；需同步修订上位设计后方可签收 |
| **PENDING_MAPPING** | 映射关系本身未批准 | **否** |

不得将 PENDING / PROPOSED / PENDING_MAPPING 静默写成已授权。

---

## 1. 约定

### 1.1 两级标识

| 层级 | 示例 | 来源 |
| --- | --- | --- |
| `requiredFact` | `WEIGHT_TREND_DELTA`、`WEIGHT_CURRENT` | `HealthDataRequirementPlanner` → `HealthDataRequirementPlan.requiredFacts` |
| `factId` | `trend.WEIGHT.delta`、`goal.{key}.current` | `AssistantContextBuilder` → `EvidenceFact.factId` |

### 1.2 period

- 趋势窗：`AssistantConstants.TREND_WINDOW_DAYS = 7` → `last_7_days`（**VERIFIED**）。
- `CURRENT_VALUE`：`period=as_of_observation`（`EvidenceFact.observedAt` / TrendCard `latestAt`）。

### 1.3 direction 推导（与 v0.2 §2.4 一致）

仅 `factSemantic=DELTA` 且 value 为有符号数值时可推导 INCREASE/DECREASE/STABLE。  
`CURRENT_VALUE` **禁止**由正负号推导趋势。  
**禁止**仅凭 metric 名称推导方向。  
`goal.{key}.direction`（LOSE/GAIN/MAINTAIN）**禁止**映射为体征 INCREASE/DECREASE。

### 1.4 R / O 与条件分支（修订重点）

- **R/O 不得默认「全部 R 行全局 AND」。**
- 对带**条件分支**的 `requiredFact`（如 `WEIGHT_CURRENT`）：先选定**唯一有效分支**，再检查该分支的必需事实（§5）。
- **O**：可选；缺失不单独导致 `sufficientForAnswer=false`，须标注。

### 1.5 factId 严格匹配（强制）

- 匹配必须**字面相等**（区分大小写）。
- **禁止**模糊匹配、大小写折叠、自动别名归一化。
- 例：`trend.bp.latest` ≠ `trend.BLOOD_PRESSURE.latest`。

---

## 2. requiredFact → factId 主映射

### 2.1 趋势 / 方向（Planner：TREND / DIRECTION）

#### 2.1.1 体重（可授权候选）

| requiredFact | factId | metric | factSemantic | unit | period | direction | sourceTable / sourceId | R/O | 证据 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `WEIGHT_TREND_DELTA` | `trend.WEIGHT.delta` | weight | **DELTA** | `kg`（TrendCard.unit） | last_7_days | 由 value 符号 | `vital_record` / **常为 null**（Builder 传入 null） | **R** | VERIFIED 写入；sourceId 空为 VERIFIED 行为 |
| `WEIGHT_TREND_DELTA` | `trend.WEIGHT.latest` | weight | CURRENT_VALUE | kg | as_of_observation | N/A | vital_record / latestSourceId | O | VERIFIED |
| `WEIGHT_TREND_DELTA` | `trend.WEIGHT.points` | weight | other | — | last_7_days | N/A | — / null | O | VERIFIED |
| `WEIGHT_TREND_DELTA` | `trend.WEIGHT.stale` | weight | other | — | as_of_observation | N/A | — | O（存在则须遵守时效话术） | VERIFIED |

`delta` 计算：**VERIFIED** — `TrendSummaryService.fillScalar`：窗内首尾 `last.value − first.value`（点数≥2 且 sufficient）。

#### 2.1.2 血压（整体方向 = PENDING_MAPPING）

**源码事实（VERIFIED）：**

- `TrendSummaryService.fillBloodPressure`：点的 `value`=收缩压，`value2`=舒张压；`fillScalar` 得到的 `delta` = **收缩压**首尾差。
- 另设 `TrendCardDto.diastolicDelta` = 舒张压首尾差；**AssistantContextBuilder.addTrends 当前不写入**任何 `*diastolic*` EvidenceFact。
- 写入 sheet 的 `trend.BLOOD_PRESSURE.delta` 来自 `c.getDelta()`，故语义为**收缩压窗口变化量**，不是「整体血压」单一方向。
- `InsightRuleService.addDelta` 对血压文案明确写「收缩压」上升/下降（旁证：产品侧亦不把该 delta 当整体血压）。

| requiredFact | factId | 说明 | 首期授权 | 证据 |
| --- | --- | --- | --- | --- |
| `BP_TREND` | `trend.BLOOD_PRESSURE.delta` | 存在写入；**语义=收缩压 delta** | **PENDING_MAPPING**：不得作为「整体血压升高/降低」的 **R**；不得从单侧推导整体血压方向 | VERIFIED 存在；业务整体方向 **PENDING** |
| `BP_TREND` | （候选）收缩压方向专用 | 若未来授权「收缩压趋势」须另开映射行并签收 | **PROPOSED / 未扩权** | — |
| `BP_TREND` | `diastolicDelta` | DTO 有字段，**无**对应 EvidenceFact | **PENDING**（未物化） | VERIFIED DTO；写入 **PENDING** |
| `BP_TREND` | `trend.bp.latest` | `sys/dia` 对，`CURRENT_VALUE`，unit mmHg | 作**当前值**相关可选/见 CURRENT；**不是 DELTA** | VERIFIED |

**结论：** 在整体血压趋势方向未签收前，`BP_TREND` 作为「增减方向」问句 → `sufficientForAnswer=false`（或澄清），**禁止**模型用未定义整体方向作答。  
不得因收缩压或舒张压单侧变化授权「血压升高/降低」。

#### 2.1.3 血糖

| requiredFact | factId | metric | factSemantic | unit | period | direction | source | R/O | 证据 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `GLUCOSE_TREND` | `trend.BLOOD_GLUCOSE.delta` | bloodGlucose | DELTA | **`mmol/L`**（`emptyCard` 固定） | last_7_days | 由符号（**仅同餐次序列**） | vital_record / delta 的 sourceId 常 null | **R**（仅当 sheet 确有该 fact） | unit **VERIFIED**；同餐次 delta **VERIFIED**（`fillGlucose`） |
| `GLUCOSE_TREND` | `trend.BLOOD_GLUCOSE.latest` | bloodGlucose | CURRENT_VALUE | mmol/L | as_of_observation | N/A | vital_record / latestSourceId | O | VERIFIED |

说明：

- 单位来自 `TrendSummaryService.emptyCard(..., "mmol/L", ...)`，**不是**运行时从 DB 行动态读取；Metric 行可能另有 unit，但写入 EvidenceFact 的是 TrendCard.unit（**VERIFIED** 卡级单位）。
- **不得**在本附件假定 mg/dL 别名；别名未入表则 UNIT_MISMATCH。
- 不同餐次点不可比方向：**VERIFIED** 注释于 `fillGlucose`。

#### 2.1.4 BMI

| requiredFact | factId | metric | factSemantic | unit | period | direction | source | R/O | 证据 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `BMI_TREND` | `trend.BMI.delta` | bmi | DELTA | — | — | — | — | **不适用** | **PENDING / 通常不产生**：`fillBmi` **不设置** `delta`；Builder 条件 `isSufficient && getDelta()!=null` 故一般**无**此 fact |
| `BMI_TREND` | `trend.BMI.latest` | bmi | CURRENT_VALUE | **`kg/m²`** | as_of_observation（`max(weightAt,heightAt)`） | N/A | sourceTable=`vital_record`；**latestSourceId 未在 fillBmi 设置 → 常 null** | 见下 | 计算 **VERIFIED**；provenance **INFERRED/弱** |

BMI **VERIFIED** 为：用全量最近体重 + 最近身高**计算**（非独立 BMI 时序）。  
`BMI_TREND` 作为「近7日 BMI 增减」→ **PENDING_MAPPING**（无窗口 delta 实现）。  
若仅问「当前 BMI」应走 CURRENT 类 requiredFact / `trend.BMI.latest`，且须接受 sourceId 可能为 null：**首期是否授权「可证明来源」的 BMI 当前值 = PENDING 产品决策**（计算过程 VERIFIED，溯源 id 弱）。

#### 2.1.5 其他

| requiredFact | 说明 | 证据 |
| --- | --- | --- |
| `VITALS_TREND` | 规划占位；首期**不授权**具体健康数字 | VERIFIED 生成于 Planner |

---

### 2.2 当前值（Planner：CURRENT）— `WEIGHT_CURRENT` 条件分支（阻断修复）

#### 2.2.1 WEIGHT_CURRENT：互斥分支（不得全局 AND）

设「有效 `goal.{goalKey}.current`」=：Care（`inCare=true`）且 sheet 存在对应 fact、value 非空、所属 GOALS slice 非 ERROR。  
（「有效性」细规则若需对齐 stale/missing：**PENDING** 产品细则；下列 stale 规则适用于 trend 分支。）

| 分支 | 进入条件 | 本分支唯一必需（R） | 附加 | 满足判定 |
| --- | --- | --- | --- | --- |
| **A · Care 目标口径** | Care **且**存在有效 `goal.{goalKey}.current` | `goal.{goalKey}.current` | `currentAt` 为 O | 命中即满足 `WEIGHT_CURRENT`；**不得**因缺少 `trend.WEIGHT.latest` 否定 |
| **B · 趋势最近记录** | Free；**或** Care 但**无**有效 goal.current | `trend.WEIGHT.latest` | **必须**检查：若存在 `trend.WEIGHT.stale` 或 Trend 语义 stale → **不满足** | 命中非 stale latest 即满足；**不得**因 sheet 另有 goal 数据就改走 A |

规则：

1. **先选唯一分支，再检查该分支 R**（§5）。
2. 不得要求 A+B 的 R 同时满足。
3. Free：**禁止**改用 Care 分支（即使误有 goal 残片——Free 路径 plan slice 为 SKIPPED，正常无 goal.current；若异常出现，仍以 Free→B 为准，**不切换 A**）。
4. Care 有有效 goal.current：**禁止**因无 trend.latest 判失败。

| 其他 CURRENT | factId | 备注 | 证据 |
| --- | --- | --- | --- |
| `BP_CURRENT` | `trend.bp.latest` **字面** | mmHg，`sys/dia`；CURRENT_VALUE；非 DELTA | VERIFIED |
| `GLUCOSE_CURRENT` | `trend.BLOOD_GLUCOSE.latest` | mmol/L | VERIFIED |
| `VITAL_CURRENT` | — | 首期不展开 | — |

**禁止：** delta 回答「现在体重」；goal.current 回答「近7天增减」且无 delta。

---

### 2.3 目标（GOAL_*）与 factSemantic

`{goalKey}` = `goalId` | `matchKey`（`resolveStableGoalKey`）— **VERIFIED**。

#### 2.3.1 与 v0.2 枚举关系

v0.2 已列：`CURRENT_VALUE | DELTA | TREND | GOAL_PROGRESS | …`  
**本附件不静默新增已授权枚举。** 下列为 **PROPOSED**（需同步改 v0.2 EvidenceSet/Validator 后方可升格）：

| PROPOSED factSemantic | 拟承载 | 现状写法 |
| --- | --- | --- |
| `GOAL_TARGET` | `goal.{key}.target` 目标值 | 暂标 `other` + 识别条件：field=`target` |
| `GOAL_REMAINING` | `goal.{key}.remaining` 距目标剩余 | 暂不得与 `progressPct` 混为同一校验键 |

在 PROPOSED 签收前，Validator **须按 factId 后缀**区分，不得把 target/remaining/progressPct 互换：

| factId 后缀 | 含义 | 暂用 factSemantic 标注 | 不得冒充 |
| --- | --- | --- | --- |
| `.current` | 目标进度口径下当前有效体重等 | CURRENT_VALUE | target / delta |
| `.target` | 目标值 | other（**PROPOSED→GOAL_TARGET**） | current |
| `.progressPct` | 进度百分比 | GOAL_PROGRESS | remaining |
| `.remaining` | 距目标剩余（体重目标为 kg） | GOAL_PROGRESS 字段共用名但**语义不同**（**PROPOSED→GOAL_REMAINING**） | progressPct |
| `.reached` | 是否达标 true/false | GOAL_PROGRESS（状态） | — |
| `.direction` | LOSE/GAIN/MAINTAIN | other | 体征 DELTA direction |
| `.missing` | 进度缺失原因 | other | 有则该目标通常 INSUFFICIENT |

| requiredFact | 必需 | 证据 |
| --- | --- | --- |
| `GOAL_PROGRESS` | R=`goal.{key}.progressPct` | VERIFIED `writeProgressFacts` |
| `GOAL_REMAINING` | R=`goal.{key}.remaining` | VERIFIED |
| `GOAL_STATUS` | R=`goal.{key}.reached` | VERIFIED |

Free：`GOAL_*` 常不可满足（无 plan tool）→ `sufficientForAnswer=false`；**不得**用趋势 delta 冒充。

单位：体重相关 current/target/remaining 为 **kg**（`writeProgressFacts`）— **VERIFIED**；progressPct 为 **%** — **VERIFIED**。

---

### 2.4 方案执行（PLAN_TODAY / PLAN_EXECUTION）— 按问句类型区分

**源码（VERIFIED）`AssistantContextBuilder.addGoalsAndPlan`：**

| factId | value | sourceTable | sourceId | 备注 |
| --- | --- | --- | --- | --- |
| `plan.done` | `today.getDoneTasks()` 整型字符串 | `care_plan_task_checkin` | **null** | 今日完成数 |
| `plan.total` | `today.getTotalTasks()` | `care_plan_task` | **null** | 今日总数；`total<=0` → slice EMPTY |
| `plan.task.{n}` | **未完成**任务的 **title**（跳过 DONE） | `care_plan_task` | `t.getId()` | n=1..最多5，仅为未完成列表下标，**非**稳定业务 task 序号；**无完成状态字段** |

统计日：`LocalDate.now(AssistantConstants.ZONE)` 的「今日」— **VERIFIED**。

#### 2.4.1 整体执行概况类（`PLAN_TODAY` / `PLAN_EXECUTION` 概况）

| 最小事实集 | R/O | 说明 |
| --- | --- | --- |
| `plan.done` + `plan.total` | **R（概况）** | 可陈述「今日完成 done/total」；**禁止**在无证据时编造执行率百分比（若回答百分比须另有授权公式—**PENDING** 是否允许 done/total 推导比率） |
| `plan.task.*` | O | 仅未完成标题列表，不可当「全部任务清单」 |

边界：

- `total=0` / EMPTY → 概况 **不满足**确定性「执行良好」类断言 → INSUFFICIENT。
- sourceId 均为 null：**INFERRED** 弱溯源；仍允许概况计数（值来自 DTO）但审计侧须知。

#### 2.4.2 具体任务状态类

| 需求 | 现状 | 结论 |
| --- | --- | --- |
| 「某任务是否完成」 | 无 DONE 任务的 fact；`plan.task.n` 只有未完成 title | **PENDING_MAPPING** |
| 稳定 task 键 | factId 用未完成列表下标 n，非持久业务序 | **PENDING** 稳定寻址 |
| 完成状态 value 格式 | **未写入** | **PENDING** |

**禁止：** 因存在 `plan.done`/`total` 授权具体任务状态；因存在某一 `plan.task.n` 授权整体执行率。

`PLAN_TODAY` 与 `PLAN_EXECUTION` 在 Planner 均 `needsPlanTool`；**问句类型区分在 EvidenceSet 投影层完成**，不得共用「视问句宽松 R/O」一行糊弄。

---

### 2.5 非健康闸门

| requiredFact | 说明 |
| --- | --- |
| `CAPABILITIES` / `SERVICE` | `requiresHealthFactGate=false`；本表不映射健康数字 |

---

## 3. 明确不授权（即使 sheet 中存在）

| factId / 模式 | 原因 |
| --- | --- |
| `insight.*` | 非授权断言来源 |
| `goals.summary` | 不得代替 progressPct/remaining |
| `trend.BLOOD_PRESSURE.delta` 用于**整体血压方向** | PENDING_MAPPING（实为收缩压差） |
| `trend.BMI.delta` | 通常不产生 |
| 未登记 factId / 大小写变体 / 别名 | 严格匹配失败 |
| 用户自报数字、`dedupeCache` 字符串 | 永不授权 |

---

## 4. 单位（修订：删除「卡单位」）

| metric | 主单位（源码） | 别名 | 证据 |
| --- | --- | --- | --- |
| weight | `kg` | 首期不接受「斤」 | VERIFIED emptyCard / goal facts |
| bloodPressure | `mmHg`；latest 为 `sys/dia` 对 | 无 | VERIFIED |
| bloodGlucose | `mmol/L`（TrendCard 固定） | 首期不接受未登记别名 | VERIFIED |
| bmi | `kg/m²` | 无 | VERIFIED |
| progressPct | `%` | 口语「百分之 N」解析为另议 | VERIFIED 写入 |

---

## 5. sufficientForAnswer（条件分支版）

对启用健康闸门的问句：

1. 取出本轮 `requiredFacts`。
2. **对每个 requiredFact：**
   - 若定义了**条件分支**（§2.2.1）：按 inCare + 有效事实选定**唯一分支**，只检查该分支 R（及分支附加约束如非 stale）。
   - 若为 **PENDING_MAPPING**（如整体 `BP_TREND` 方向、具体任务状态、BMI 窗口趋势）：该 requiredFact **不满足**（或走澄清），不得放行进模型编造。
   - 否则：检查该 requiredFact 的 R 集合（同一 requiredFact 内 R 为 AND；**不同分支不跨分支 AND**）。
3. 任一 requiredFact 不满足 → `sufficientForAnswer=false`。
4. 阻断性查询失败 → `QUERY_FAILED`，false。
5. 仅 O 缺失 → 可为 MIXED，true，并标注。

**禁止**把映射表所有标 R 的行先展开成全局 AND。

---

## 6. 测试用例（映射层）

### 6.1 体重分支与方向

| ID | 输入 | 期望 |
| --- | --- | --- |
| T-W-DELTA-SIGN | delta=+1 | DELTA → INCREASE |
| T-W-CUR-NO-DIR | latest=71 | CURRENT_VALUE；不得 INCREASE |
| T-WC-A1 | Care + 有效 goal.current，无 trend.latest | **满足** WEIGHT_CURRENT |
| T-WC-B1 | Care + 无有效 goal.current + 非 stale trend.latest | **满足** |
| T-WC-B2 | Care + 无有效 goal.current + stale latest | **不满足** |
| T-WC-F1 | Free + trend.latest（非 stale） | **满足** |
| T-WC-F2 | Free + 仅 goal.current | **不满足**（不走 A） |
| T-WC-NO-AND | Care + goal.current；不得因无 latest 失败 | 同 T-WC-A1 |

### 6.2 血压 / 严格匹配

| ID | 输入 | 期望 |
| --- | --- | --- |
| T-BP-LIT | `trend.bp.latest` | 命中 CURRENT |
| T-BP-NEG1 | `trend.BLOOD_PRESSURE.latest` | **不得**替代 bp.latest |
| T-BP-NEG2 | `Trend.bp.latest` / 大小写变体 | **不得**命中 |
| T-BP-NEG3 | 相似前缀后缀 | **不得**命中 |
| T-BP-DIR | 仅有 `trend.BLOOD_PRESSURE.delta` 回答「血压升高」 | **不授权**整体方向（PENDING_MAPPING） |
| T-BP-SIDE | 仅收缩压 delta | **不得**推导整体血压方向 |

### 6.3 目标语义

| ID | 期望 |
| --- | --- |
| T-G-TGT | target **不能**冒充 current |
| T-G-REM | remaining **不能**冒充 progressPct |
| T-G-PCT | progressPct **不能**冒充 remaining |
| T-G-DIR | goal.direction=LOSE **不能**冒充 DELTA DECREASE |

### 6.4 Plan

| ID | 期望 |
| --- | --- |
| T-P-OV | done+total 可支撑概况计数；无公式前不授权「完成率 XX%」若未签收 |
| T-P-TASK | 仅有 plan.task.n（标题）**不能**回答「任务是否完成」 |

### 6.5 未映射

| ID | 期望 |
| --- | --- |
| T-UNMAPPED | 未登记 factId **不得**授权 |

---

## 7. 源码锚点（方法 / 字段级）

| 主题 | 类 | 方法 / 字段 | 实际 factId / 值结构 | sourceTable / sourceId | 证据 |
| --- | --- | --- | --- | --- | --- |
| requiredFacts | `HealthDataRequirementPlanner` | `plan(...)` switch；`trendFact`；`currentFact` | `WEIGHT_TREND_DELTA` 等字符串 | n/a | VERIFIED |
| 趋势写入 | `AssistantContextBuilder` | `addTrends` | `trend.{metric}.latest\|delta\|points\|stale`；BP latest=`trend.bp.latest` value=`sys/dia` | `sourceTable(metric)`→vital_record；latest 用 `latestSourceId`；delta sourceId=**null** | VERIFIED |
| 趋势计算 | `TrendSummaryService` | `summarizeOwned`；`fillWeight`；`fillBloodPressure`；`fillGlucose`；`fillBmi`；`fillScalar` | BP `delta`=收缩压差；`diastolicDelta` 仅 DTO；血糖同餐次；BMI 计算无 delta | — | VERIFIED |
| TrendCard 单位 | `TrendSummaryService` | `emptyCard` | WEIGHT kg；BP mmHg；GLUCOSE **mmol/L**；BMI **kg/m²** | — | VERIFIED |
| 窗口 | `AssistantConstants` | `TREND_WINDOW_DAYS=7`；`STALE_AFTER_DAYS` | period / stale | — | VERIFIED |
| 目标进度 | `AssistantContextBuilder` | `writeProgressFacts`；`addDerivedFact`；`addGoalFact`；`resolveStableGoalKey` | `goal.{key}.current\|target\|progressPct\|remaining\|reached\|direction\|…` | `GoalProgressCalculator.SOURCE_TABLE` 或 `people_health_goal`；current 的 sourceId 含 goal\|vital | VERIFIED |
| Plan | `AssistantContextBuilder` | `addGoalsAndPlan` | `plan.done` / `plan.total` / `plan.task.{n}`（未完成 title） | checkin / care_plan_task；task sourceId=`t.getId()`；done/total sourceId null | VERIFIED |
| Prompt 语义 | `PatientAssistantSystemPrompt` | 规则 13.2 / 13.18 等 | latest vs goal.current vs delta | — | VERIFIED |
| Insight 旁证 | `InsightRuleService` | `addDelta` | 血压文案含「收缩压」 | — | VERIFIED（旁证，非 Patient sheet 写入） |

---

## 8. 与 v0.2 一致性自检

| # | 检查项 | 结果 |
| --- | --- | --- |
| 1 | CURRENT_VALUE 不推 direction | 通过（§1.3 / §2） |
| 2 | 仅明确 DELTA 推 direction | 通过；BP 整体方向未授权 |
| 3 | 只授权表内可授权事实 | 通过；PENDING 不授权 |
| 4 | sheet 有 ≠ 授权 | 通过 §3 |
| 5 | 未映射拒绝 | 通过 §1.5 / §6.2 |
| 6 | requiredFact 条件分支 | 通过 §2.2.1 / §5 |
| 7 | optional 缺失不误杀 | 通过 §5.5 |
| 8 | 必需缺失不进模型补齐 | 通过 §5 |
| 9 | 不静默扩 v0.2 factSemantic | 通过 PROPOSED |
| 10–12 | 不改 SSE/modelUsed/Staff/Phase 契约 | 本文件未触及 |

---

## 9. 本轮五项阻断 + 两项补充：处理结果

| # | 问题 | 结果 |
| --- | --- | --- |
| 1 | WEIGHT_CURRENT R 冲突 | **已修**：互斥分支 A/B + §5 先选分支；补测试 T-WC-* |
| 2 | BP_TREND delta | **已收紧**：整体方向 **PENDING_MAPPING**；源码证实为收缩压差；禁止单侧推整体 |
| 3 | 血糖/BMI 单位来源 | **已补**：mmol/L、kg/m² VERIFIED；删「卡单位」；BMI 计算 VERIFIED、delta 通常无、sourceId 弱 |
| 4 | GOAL target/remaining | **已分**：按 factId 后缀区分；PROPOSED `GOAL_TARGET`/`GOAL_REMAINING`；不改 v0.2 枚举 |
| 5 | PLAN 问句 | **已分**：概况 R=done+total；具体任务 **PENDING_MAPPING** |
| 6 | 严格匹配 | **已补**反向测试 T-BP-NEG* |
| 7 | 源码锚点 | **已增强** §7 方法/字段级 |

### 仍为 PENDING / PENDING_MAPPING（不得作已签收授权）

- 整体血压趋势方向；舒张压 delta 物化。
- BMI 窗口趋势；BMI 在 sourceId=null 下的「强 provenance」产品是否放行。
- GOAL_TARGET / GOAL_REMAINING 枚举升格（须改 v0.2）。
- 具体任务完成状态映射；执行率百分比是否可由 done/total 推导。
- WEIGHT_CURRENT「有效 goal.current」与 stale 的完整产品细则（趋势分支 stale 已要求）。

---

## 10. 签收结论（SIGNED_WITH_WARNINGS）

**人工最终签收：** 五项核验全部 PASS。

签收范围：

- 原定五项核验全部通过。
- 映射规则可作为后续 **P0 实施方案依据**。
- `GOAL_TARGET`、`GOAL_REMAINING` 等 **PROPOSED** 仍不是 v0.2 正式契约。
- 血压整体趋势、舒张压趋势、计划任务完成状态等 **PENDING_MAPPING** 继续未授权，不得推断或擅自补齐。

签收边界：

1. 不修改已签收的 v0.2 架构基线。
2. 不解除现有 PENDING_MAPPING / PROPOSED 限制。
3. **不代表** P0 已获编码授权。
4. **不授权**修改生产代码。

下一步：P0 **实施方案评审**（先出方案，编码须另授权）。
