# Healix Agent Phase 2-A：健康数据能力正式盘点

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY` |
| 阶段 | Phase 2-A |
| 版本 | v0.1 |
| 状态 | **SIGNED** |
| 落档日期 | 2026-12-03 |
| 签收日期 | 2026-12-03 |
| 性质 | 只读健康数据能力基线库存；Phase 2-B 及后续设计的正式数据能力基线 |
| 主要输入 | `docs/agent/HEALIX_AGENT_PHASE2_PRE_REVIEW_AND_CODE_INVENTORY.md` |
| 测试说明 | **本次为只读代码盘点，未执行自动化测试；测试覆盖情况仅根据已有测试代码识别，不代表测试通过。** |

**授权边界：** 本文档作为 Phase 2-A **健康数据能力库存**已正式签收。  
**不**批准 Phase 2 整体架构；**不**授权任何代码实现；**不**修改 Phase 1 冻结契约；**不**自动进入 Phase 2-B 设计或编码（须用户另行指令）。

---

## 1. 文档元信息与状态

### 1.1 状态定义

| 状态词 | 是否适用于本文 |
| --- | --- |
| `PHASE2A_INVENTORY_DRAFT` | 历史状态（签收前） |
| `SIGNED` | **是**（当前；2026-12-03 用户签收） |
| `ACCEPTED` / `APPROVED` | **不适用** — 本文件签收态使用 `SIGNED`，不另标 ACCEPTED/APPROVED |

### 1.2 前置基线文档（均已在仓库中确认存在）

| 文档 | 路径 | 用途 |
| --- | --- | --- |
| Phase 2 预审报告 | `docs/agent/HEALIX_AGENT_PHASE2_PRE_REVIEW_AND_CODE_INVENTORY.md` | 本库存主输入 |
| Phase 2 设计 v0.1 | `docs/agent/Healix Agent Phase 2：健康数据理解与解释能力详细设计.md` | 范围对照（PROPOSED） |
| Phase 1 Runtime 设计 | `docs/agent/Healix Agent Phase 1：Runtime 运行时架构详细设计.md` | V10 等冻结设计 |
| Runtime 冻结记录 | `docs/agent/HEALIX_AGENT_RUNTIME_ARCHITECTURE_FROZEN_RECORD.md` | 冻结范围 |
| AD-FACT-01 设计 | `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` | Requirement / Guard |
| AD-FACT-01 Round 2 签收 | `docs/agent/HEALIX_AGENT_AD_FACT_01_ROUND2_ACCEPTANCE_RECORD.md` | Round 2 闸门 |
| 1-B 产品决策 | `docs/agent/HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` | P11/U14/P12 |
| B1 签收 | `docs/agent/HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md` | 原始目标事实 |
| B2 架构决策 / 签收 | `…_B2_ARCHITECTURE_DECISIONS.md` / `…_B2_ACCEPTANCE_RECORD.md` | 体重进度 |
| B3 架构决策 / 签收 | `…_B3_ARCHITECTURE_DECISIONS.md` / `…_B3_ACCEPTANCE_RECORD.md` | 降级罗列 |
| B4 取消 | `docs/agent/HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md` | 不得拉回范围 |

**缺失文件：** 本轮核对上述清单，**未发现必读文件缺失**。  
说明：仓库内**无**独立 `AD-FACT-01 Round 1 ACCEPTANCE_RECORD` 文件（冻结记录与 Round 2 签收文已转记 Round 1 已签收），不以文件名臆造内容。

### 1.3 检索与复核范围

- 模块：`backend/health-app`、`backend/health-core`、`backend/health-agent`
- Schema：`backend/health-app/src/main/resources/schema.sql`
- 本轮对预审结论做了针对性代码复核（Tools / Guard / Selector / Calculator / schema 字段）
- 就诊人关联字段统一记为 **`people_id`**（JWT/`SecurityUtils` 侧常称 `patientId`，语义为当前就诊人）

---

## 2. 盘点目的与范围

### 2.1 目的

建立后续 Phase 2 设计可直接引用的健康数据能力基线，明确：

1. 仓库已具备的健康数据能力；
2. 已通过 Patient Agent Tool 暴露的能力；
3. 仅有业务 API/Service、尚未接入 Agent 的能力；
4. 体重垂直切片：已实现 / 缺口 / 明确不做；
5. Phase 1 冻结契约对 Phase 2 的硬约束；
6. Phase 2-B 可复用的现有实现。

### 2.2 范围外

- 不重新设计 Phase 2；
- 不批准开放 AD；
- 不修改任何代码、配置、SQL、测试或已签收文档；
- 不把 Staff Agent Tools 计为 Patient Agent 能力。

---

## 3. 现有健康数据能力总览

| 领域 | 业务数据 | C 端业务 API | Patient Agent 暴露 | 事实/接地 | 总评 |
| --- | --- | --- | --- | --- | --- |
| 身高 | 有 | 有 | 间接（BMI） | 趋势侧无独立 HEIGHT 卡为主路径 | 业务完整；Agent 弱 |
| 体重 | 有 | 有 | **有**（趋势+目标进度） | TREND / GOAL_* / CURRENT_VALUE(有条件) | **垂直切片主域** |
| BMI | 计算值 | 间接 | 经 `getVitalTrends` | `trend.BMI.*` | 无独立持久化 |
| 血压 | 有 | 有 | 经趋势 | `trend.bp.*` / `trend.BLOOD_PRESSURE.*` | 进度扩展 **P12 PENDING** |
| 血糖 | 体征+检验 | 有 | 体征经趋势 | `trend.BLOOD_GLUCOSE.*` | 检验血糖 Agent 未专暴露 |
| 血脂 | 检验 | 有 | **无** | 无 Patient contribution 路径 | Agent 缺口 |
| 饮食 | 有 | 有 | **无**（能力文案仅引导） | 无 | Agent 缺口 |
| 运动 | 有 | 有 | 经趋势卡 | `trend.EXERCISE.*` | 可摘要，非深度解释 |
| 睡眠 | 有（双路径） | 有 | 经趋势卡 | `trend.SLEEP.*` | sleep_log + SLEEP_HOURS |
| 健康目标 | 双层 | 方案/问卷 | **有**（`getPlanAndGoals`） | B1+B2 facts | 核心可复用 |
| 健康评估 | 有 | 有 | **无**专用 Tool | 无 | Agent 缺口 |
| 管理方案 | 有 | 有 | **有**（今日任务） | PLAN_TODAY | 可复用 |
| 管理报告 | 有 | 有 | **无** Patient Tool | 无 | Staff 有点评 Tools（不计 Patient） |

**图例：**「有」= 有代码证据；「无」= 在 Patient Agent 路径未发现实现。

---

## 4. 各健康领域详细库存

每个领域统一 12 维。证据不足处标 **未确认**。

### 4.1 身高

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `vital_record`，`metric_type=HEIGHT` | `schema.sql`；`MetricTypeEnum.HEIGHT` |
| 2 | 关键字段 | `value`,`unit`,`recorded_at`,`source`,`extra_json` | `vital_record` 表 |
| 3 | 就诊人 | `people_id`（+ `tenant_id`） | 同上 |
| 4 | 时间 | `recorded_at`（业务发生时间）；`gmt_*` 为行审计时间 | schema 注释 |
| 5 | 单位/来源 | 单位列可空；来源 `VitalSourceEnum`：SELF/DEVICE/STAFF/INTAKE | `VitalSourceEnum.java` |
| 6 | 有效性 | `VitalValueRules` HEIGHT 50–250 | `VitalValueRules` |
| 7 | 计算 | BMI、BMR/方案目标带等依赖身高 | `TrendSummaryService` BMI；其他计算器 |
| 8 | API/Service | C：`/api/c/v1/vitals`、`/api/c/v1/me/metrics*`；`MetricService`/`VitalService` | `CPortalController`/`CObservationController` |
| 9 | Patient Tool | **无独立 Tool**；经 BMI 计算间接使用 | `PatientAssistantTools` 仅 4 工具 |
| 10 | 事实/接地 | 无专用 `trend.HEIGHT.*` 主路径（未在趋势六卡中作为独立卡） | `TrendSummaryService` 卡片列表 |
| 11 | 已支持问句 | 未发现专用「现在身高多少」Requirement 映射 | Resolver 关键词以体重为主 |
| 12 | 缺口 | Agent 解释弱；无独立当前值接地 | — |

### 4.2 体重

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `vital_record`，`WEIGHT` | schema；`MetricTypeEnum` |
| 2 | 关键字段 | 同体征表；进度查询按 `recorded_at`,`pk_id` | `listWeightForGoalProgress` |
| 3 | 就诊人 | `people_id` | schema |
| 4 | 时间 | `recorded_at` | B2 AD-1 |
| 5 | 单位/来源 | 单位可空；进度侧 **拒绝** 空/`斤`/未知；接受 `kg`/`公斤` | `LatestValidWeightSelector.normalizeWeightUnit`；AD-5 |
| 6 | 有效性 | `VitalValueRules` 20–300；未来 >5 分钟跳过；14 天窗 | Selector；AD-1 |
| 7 | 计算 | 7 日趋势 delta；B2 目标进度 LOSE/GAIN/MAINTAIN | `TrendSummaryService`；`GoalProgressCalculator` |
| 8 | API/Service | vitals/metrics；`MetricService` | C controllers |
| 9 | Patient Tool | `getVitalTrends`；`getPlanAndGoals`（入组+合格目标时写进度） | `PatientAssistantTools` |
| 10 | 事实/接地 | `trend.WEIGHT.latest/delta/points/stale`；`goal.*.current/progressPct/remaining/reached/drift/...` | ContextBuilder；Guard |
| 11 | 已支持问句（有条件） | 趋势变化；目标完成/还差/达标；「现在体重」**依赖有合格体重 TARGET 目标** | Resolver + Guard |
| 12 | 缺口 | 无目标 CURRENT_VALUE；不可参数化时间窗；无完整历史序列 Fact | 见 §7 |

### 4.3 BMI

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | **无独立表**；由 HEIGHT+WEIGHT 计算 | `TrendSummaryService` |
| 2 | 字段 | 运行时 `latest`，单位 `kg/m²` | 同上 |
| 3 | 就诊人 | 继承身高/体重 people | — |
| 4 | 时间 | 以体重观测时间判断陈旧 | 代码注释 |
| 5 | 单位/来源 | 派生；无独立 source 列 | — |
| 6 | 有效性 | 依赖身高体重有效；参考 18.5–23.9 | `MetricReferenceRanges` |
| 7 | 计算 | `weight/(height_m²)` | `TrendSummaryService` |
| 8 | API | 无专用写入端点 | 检索未发现 BMI POST |
| 9 | Patient Tool | `getVitalTrends` BMI 卡 | Trend 六卡之一 |
| 10 | 事实 | `trend.BMI.*` | ContextBuilder `addTrends` |
| 11 | 问句 | 可出现在趋势摘要；无独立 Requirement | — |
| 12 | 缺口 | 不可当作独立录入指标；无 BMI 目标进度（P12 外） | — |

### 4.4 血压

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `vital_record` SYS/DIA；`group_id` 成对 | schema；MetricTypeEnum |
| 2 | 字段 | `extra_json.bpContext` 等 | `MetricService` |
| 3 | 就诊人 | `people_id` | — |
| 4 | 时间 | `recorded_at` | — |
| 5 | 单位/来源 | 注释 mmHg；source 同 vitals | VitalValueRules 注释 |
| 6 | 有效性 | SYS 60–260；DIA 30–160；`MetricPlausibility` | VitalValueRules |
| 7 | 计算 | 趋势卡；评估风险引擎（非 Agent 进度） | TrendSummary；assessment |
| 8 | API | vitals/metrics | CObservation/CPortal |
| 9 | Patient Tool | `getVitalTrends` | — |
| 10 | 事实 | `trend.bp.latest` 等 | ContextBuilder |
| 11 | 问句 | 趋势类可走 TREND（若有 delta） | Guard TREND=`*.delta` |
| 12 | 缺口 | **目标进度不扩展（P12 PENDING）**；无专用血压 Tool | 产品决策 |

### 4.5 血糖

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | 体征 `BLOOD_GLUCOSE`；检验 `FPG`/`HBA1C` | vitals + lab |
| 2 | 字段 | `extra_json.mealContext`；lab `value_num`/`unit` | schema；MetricService |
| 3 | 就诊人 | `people_id` | — |
| 4 | 时间 | vitals `recorded_at`；lab `sampled_at`/`reported_at` | schema |
| 5 | 单位/来源 | 体征约 mmol/L；lab 有换算能力 | `LabUnits.glucose`（评估侧） |
| 6 | 有效性 | 体征 1–35 | VitalValueRules |
| 7 | 计算 | 趋势卡（体征）；评估上下文 | TrendSummary |
| 8 | API | metrics + `/me/labs*` | CObservationController |
| 9 | Patient Tool | 体征经 `getVitalTrends`；**检验血糖无专用 Patient Tool** | Tools 清单 |
| 10 | 事实 | `trend.BLOOD_GLUCOSE.*` | — |
| 11 | 问句 | 趋势有条件支持 | — |
| 12 | 缺口 | 餐次精细解释、检验血糖 Agent 暴露、目标进度（P12） | — |

### 4.6 血脂

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `lab_report` + `lab_result_item` | schema |
| 2 | 字段 | `item_code`（TC/TG/LDL_C/HDL_C）、`value_num`,`unit`,`abnormal_flag` | schema；字典种子 |
| 3 | 就诊人 | `lab_report.people_id` | schema |
| 4 | 时间 | `sampled_at`/`reported_at` | schema |
| 5 | 单位/来源 | item unit；report `source` | schema |
| 6 | 有效性 | 参考上下限 + 评估规则阈值 | assessment / LabUnits |
| 7 | 计算 | 评估侧血脂异常等；**无** TrendSummary 血脂卡 | TrendSummary 无 lipids |
| 8 | API | C `/api/c/v1/me/labs*` | CObservationController |
| 9 | Patient Tool | **无** | PatientAssistantTools |
| 10 | 事实/接地 | **无** Patient contribution 路径 | — |
| 11 | 问句 | Agent 侧未确认可接地回答 | — |
| 12 | 缺口 | 整域 Agent 未接入 | W-P2-04 |

### 4.7 饮食

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `diet_meal`/`diet_meal_item`/`food_*`/`diet_goal` | schema |
| 2 | 字段 | `meal_date`,`eaten_at`,`source`,营养素快照等 | `diet_meal` |
| 3 | 就诊人 | `people_id` | — |
| 4 | 时间 | `meal_date`/`eaten_at` | — |
| 5 | 单位/来源 | 营养素 g/kcal；source MANUAL/PHOTO_AI/TEXT_AI/STAFF | schema |
| 6 | 有效性 | `DietRuleEngine` 等（业务侧） | diet 包 |
| 7 | 计算 | 能量目标、识别服务等 | `DietRecordService`/`EnergyTargetCalculator` |
| 8 | API | `/api/c/v1/me/diet/*` | `CDietController` |
| 9 | Patient Tool | **无查询 Tool**；`listCapabilities` 仅文案引导去记录页 | PatientAssistantTools L47–49 |
| 10 | 事实 | TrendSummary **无饮食卡**；无 contribution | TrendSummary |
| 11 | 问句 | Agent 不可靠回答饮食统计 | — |
| 12 | 缺口 | 业务完整、Agent 空白 | W-P2-04 |

### 4.8 运动

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `exercise_session` | schema |
| 2 | 字段 | `exercise_date`,`duration_min`,`type_code`,`intensity`,`energy_kcal`,`source` 等 | schema |
| 3 | 就诊人 | `people_id` | — |
| 4 | 时间 | `exercise_date`/`started_at` | — |
| 5 | 单位/来源 | 分钟/kcal；MANUAL/PLAN_QUICK/STAFF | schema |
| 6 | 有效性 | `ExerciseRuleEngine` 等 | exercise 包 |
| 7 | 计算 | MET×体重；趋势卡活跃分钟 | `ActivityCalculator`；TrendSummary |
| 8 | API | `/api/c/v1/me/exercise/*` | `CExerciseController` |
| 9 | Patient Tool | 经 `getVitalTrends` 运动卡 | Trend 六卡 |
| 10 | 事实 | `trend.EXERCISE.*` | ContextBuilder / Theme |
| 11 | 问句 | 近期运动摘要有条件；深度回顾弱 | — |
| 12 | 缺口 | 无专用运动查询 Tool；无参数化周期 | — |

### 4.9 睡眠

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | 主：`sleep_log`；并行：`vital_record.SLEEP_HOURS` | schema；MetricTypeEnum |
| 2 | 字段 | `biz_date`,`segment`,`duration_min`,`quality`,`bedtime`,`wake_time`；**无** `source`/`unit` 列 | schema |
| 3 | 就诊人 | `people_id` | — |
| 4 | 时间 | `biz_date` + bedtime/wake | — |
| 5 | 单位/来源 | 时长分钟；来源靠 `recorded_by_*` | schema |
| 6 | 有效性 | `SleepLogRules`（主睡/午睡时长、quality 枚举） | sleep 包 |
| 7 | 计算 | 趋势睡眠卡（窗上限相关常量） | TrendSummary `SLEEP_MAX_DAYS` |
| 8 | API | `/api/c/v1/me/sleep/*` | `CSleepController` |
| 9 | Patient Tool | 经 `getVitalTrends` | — |
| 10 | 事实 | `trend.SLEEP.*` | — |
| 11 | 问句 | 摘要级 | — |
| 12 | 缺口 | 双路径并存；Agent 无专用 sleep Tool | — |

### 4.10 健康目标

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | **双层**：表 `people_health_goal`；方案 `phase_goals_json` / 今日 `healthGoals` | schema；care plan |
| 2 | 字段 | 表：`goals_json`,`goal_mode`,`source`；方案：V9 `healthGoals.items` | B1；产品决策 |
| 3 | 就诊人 | `people_id` | — |
| 4 | 时间 | 目标项内时间字段依 JSON；事实 `observedAt=asOf` | ContextBuilder |
| 5 | 单位/来源 | 目标 unit 字段；B1 `sourceTable` 约定写 `people_health_goal` | `addGoalFact` |
| 6 | 有效性 | pendingDoctorConfirm 不写目标数值；B2 单位一致性 | B1/B2 |
| 7 | 计算 | **B1 不算进度**；**B2** 仅合格 WEIGHT TARGET | 签收契约 |
| 8 | API | 无独立 Goal Controller；经问卷/方案 API | 预审+检索 |
| 9 | Patient Tool | `getPlanAndGoals`（须 `inCare`） | Tools |
| 10 | 事实 | `goal.{key}.{field}`；贡献切片 GOALS | GroundingFallbackFacts |
| 11 | 问句 | GOAL_PROGRESS / REMAINING / STATUS /（有目标时）CURRENT_VALUE | Resolver+Guard |
| 12 | 缺口 | 未入组无方案目标；非 WEIGHT / RANGE / BEHAVIOR 不进 B2 | P12；isEligible |

### 4.11 健康评估

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `people_assessment_snapshot/latest/state` 等 | schema |
| 2–8 | 业务 | `AssessmentOrchestrator` 等；C `/api/c/v1/me/assessments*` | `CAssessmentController` |
| 9 | Patient Tool | **无**专用评估解释 Tool | Tools 清单 |
| 10–11 | 事实/问句 | 无 Patient AD-FACT 路径 | — |
| 12 | 缺口 | 业务有、Agent 未暴露 | W-P2-04 |

### 4.12 管理方案

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `care_plan`/`draft`/`version`/`task`/`checkin` | schema |
| 2 | 字段 | 阶段 JSON、任务、打卡 | care plan 域 |
| 3 | 就诊人 | `people_id` | — |
| 8 | API | `/api/c/v1/me/care-plan*` | `CCarePlanController` |
| 9 | Patient Tool | `getPlanAndGoals` → PLAN_TODAY / GOALS | Tools |
| 10 | 事实 | 今日任务相关 facts（contribution 允许 PLAN_TODAY） | allowedSliceCodes |
| 11 | 问句 | 今日任务/目标类 | — |
| 12 | 缺口 | 方案全文深度解释能力未确认专 Tool；Staff 生成 Tools **不计** Patient | — |

### 4.13 管理报告

| # | 维度 | 内容 | 证据 |
| --- | --- | --- | --- |
| 1 | 存储 | `health_report` | schema L761+ |
| 2 | 字段 | `period_type/start/end`,`status`,`content_json`,`published_at` | schema |
| 8 | API | `/api/c/v1/health-reports*` | `CHealthReportController` |
| 9 | Patient Tool | **无** | Tools |
| 10–12 | 缺口 | Staff 有点评 Tools，**不属于** Patient 接地链路 | I-P2-04 |

---

## 5. Patient Agent Tool 能力库存

### 5.1 注册与调用骨架

| 组件 | 路径 | 要点 |
| --- | --- | --- |
| `PatientAssistantTools` | `backend/health-agent/.../react/PatientAssistantTools.java` | 仅 4 个 `@Tool`，全零参 |
| `AgentToolRegistry` | `.../harness/AgentToolRegistry.java` | `PRODUCTION_TARGETS`；**V10** 校验零参+String |
| `AgentToolInvoker` | `.../harness/AgentToolInvoker.java` | 非空 arguments → 拒绝；`method.invoke(bean)` |
| `PatientAssistantTurnContext` | 同 react 包 | ThreadLocal：accountId/peopleId/tenantId/inCare |
| `AssistantContextBuilder` | `.../assistant/AssistantContextBuilder.java` | 按 `AssistantIntentEnum` 建 FactSheet |
| `TrendSummaryService` | `health-core/.../TrendSummaryService.java` | 近窗趋势六卡 |
| `GroundingFallbackFacts` | agent assistant 包 | contribution 构建 + Theme + soft prove |

### 5.2 工具明细

| toolCode | 返回内容 | 数据来源 | 事实贡献 | 说明 |
| --- | --- | --- | --- | --- |
| `listCapabilities` | 纯文案能力清单 | 无库 | **不登记** | 文案提及饮食等，**不代表已查询** |
| `getVitalTrends` | TREND/INSIGHT/PROFILE 摘要字符串 | Builder + `summarizeOwned` | 成功时登记；**允许切片仅 `TREND`** | Intent=`STATUS`；摘要可含 INSIGHT，但 contribution 白名单不含 INSIGHT |
| `getPlanAndGoals` | 未入组固定说明；入组 GOALS/PLAN_TODAY/PROFILE | Builder 方案今日 | 允许 `GOALS`,`PLAN_TODAY`；未入组早退**无贡献** | 含 B1+B2 |
| `getServiceMode` | 入组/称呼等 | Builder SERVICE/PROFILE | 允许 `SERVICE` | 非指标核心 |

### 5.3 事实进入接地的路径

```text
Tool 成功
  → tryBuildContribution(allowed slices)
  → registerFactContribution
  → AnswerRequirementResolver.resolve(userMessage)
  → AssistantReplyGuard（字段级数字）
  → [GROUNDING_FAIL] canProveRequirementMatch(collectFinalFacts)
       → 可证明：GroundingFallbackFacts.build（≤6 罗列）
       → 不可证明：跳过 build → P13
```

### 5.4 多工具组合

- **支持**同轮多次成功调用，按 `callId` 累加贡献。
- `SAME_TURN` 去重：二次调用不进方法体、无新贡献。
- Prefetch + Planner 均可触发（既有 Runtime）。

### 5.5 尚未进入 Patient Agent 的业务能力

饮食查询与统计、血脂解释、评估结果解释、管理报告解释、检验专项血糖、任意时间范围查询、原始记录全量罗列 Tool。

**Staff Tools 明确排除在本库存「已有 Patient 能力」之外。**

---

## 6. 健康事实与接地能力库存

### 6.1 结构

| 类型 | 路径 | 形状 |
| --- | --- | --- |
| `EvidenceFact` | `health-core/.../dto/EvidenceFact.java` | `factId,label,value,unit,observedAt,sourceTable,sourceId` |
| `ToolCallFactContribution` | agent assistant | call 级；仅 success；I1–I5 |
| `AnswerRequirement` | 封闭枚举 6 值 | 见 §9 |
| `AnswerRequirementResolver` | 确定性关键词 | 禁止 LLM；多命中 → UNKNOWN |
| `AssistantReplyGuard.isAllowedFactId` | Requirement→factId | 见下表 |
| `GroundingFallbackFacts` | Theme/≤6/soft prove | Round 2 签收 |

### 6.2 Guard 允许的 factId

| Requirement | 允许 factId |
| --- | --- |
| `GOAL_PROGRESS` | `goal.*.progressPct` |
| `GOAL_REMAINING` | `goal.*.remaining` |
| `STATUS` | `goal.*.reached` |
| `TREND` | `trend.*.delta` |
| `CURRENT_VALUE` | **仅** `goal.*.current`（**不允许** `trend.*.latest`） |
| `UNKNOWN` | 无 |

证据：`AssistantReplyGuard.java` Javadoc + `isAllowedFactId`。

### 6.3 表达能力边界

| 能力 | 现状 |
| --- | --- |
| 单点当前/最新 | 有（trend.latest / goal.current） |
| 趋势变化 | 有（delta，约 7 日窗且需 sufficient） |
| 目标进度 | 有（B2） |
| 缺失 | 有（missing/pending；切片 EMPTY） |
| 来源追溯 | 基本有（sourceTable/sourceId；派生 `derived:GoalProgressCalculator:v1`） |
| raw vs derived 一等字段 | **无**；约定级 |
| 完整历史序列 | **无**一等 Fact 表达 |
| 扩展 EvidenceFact record | **首期不必要**；且受 AD-FACT-01 禁新框架约束 |

---

## 7. 体重垂直切片专项库存

### 7.A 已实现且禁止重定义

> 规则以 B1/B2 签收为准；此处只索引，**不重新定义公式**。

| 契约项 | 实现位置 | 决策/签收 |
| --- | --- | --- |
| B1 只写原始目标事实，不算进度 | `AssistantContextBuilder.fillGoalsFacts` | B1 SIGNED；产品决策 |
| `healthGoals` 为 object + `items` | B1 解析 | B1；V9 审计 |
| 最新有效体重：14 天窗内倒序跳过无效 | `LatestValidWeightSelector`（`WINDOW_DAYS=14`） | B2 AD-1 |
| 排序 `recorded_at DESC, pk_id DESC`；候选不因 LIMIT 丢有效记录 | `MetricService.listWeightForGoalProgress` + Mapper | B2 AD-3 |
| 未来时间 >5 分钟跳过 | Selector `FUTURE_TOLERANCE_MINUTES=5` | AD-1 / v1.2 |
| 单位：`kg`/`公斤`→kg；**`斤`不换算**；空/未知不计算 | `normalizeWeightUnit` | AD-5 |
| 生理范围复用 VitalValueRules，不另写 | Selector | AD-1 实施 |
| LOSE/GAIN：`progressPct`+`remaining`+`reached` | `GoalProgressCalculator` | P11；AD-4 |
| MAINTAIN：仅 `drift=abs(current-target)`，无 progressPct | 同上 | P11；AD-4 |
| `direction` 仅 LOSE/GAIN/MAINTAIN | Calculator | 产品决策更正 |
| 派生 `sourceTable=derived:GoalProgressCalculator:v1` | Calculator 常量 | 代码 |
| 不覆盖 B1 factId | `addDerivedFact` duplicate skip | B2 |
| **趋势窗 7 天** vs **进度窗 14 天** | `TREND_WINDOW_DAYS` vs `WINDOW_DAYS` | 有意区分（I-P2-05） |
| 禁止用 summarizeOwned overall latest 作进度 current | B2 AD-1 第 8 条 | 决策文 |

**相关测试类（仅识别存在，未执行）：**  
`LatestValidWeightSelectorTest`、`GoalProgressCalculatorTest`、`AssistantPhaseB1GoalFactsTest`、`AssistantPhaseB2GoalProgressTest`、Contribution/Guard/B3 相关测试。

### 7.B 已有能力但 Agent 解释链路仍有缺口

| 缺口 | 现状 | 影响 |
| --- | --- | --- |
| 无目标时「现在体重多少」 | Resolver → `CURRENT_VALUE`；Guard 只要 `goal.*.current`；无合格目标则无该 fact | 即使 `trend.WEIGHT.latest` 存在，也可能 soft prove 失败 → P13 |
| CURRENT_VALUE 允许 factId | 仅 `goal.*.current` | 与「非目标当前值」产品问句缝隙（B-P2-02） |
| TREND 允许 factId | 仅 `trend.*.delta` | 无 sufficient delta 时不可答趋势 |
| 历史记录序列 | 无一等多点 Fact | HISTORY 类易 UNKNOWN |
| 趋势充分性对外解释 | points/sufficient/stale/missing 分散 | DATA_QUALITY 话术未产品化 |
| 事实与 Guard 衔接 | contribution → Theme≤6 → soft prove | 截断/Theme 错配会 P13（Round 2 已处理集合一致性） |
| 自定义时间范围 | V10 零参，无法传 period | 「最近一周」依赖默认窗 |

### 7.C 当前明确不做（本阶段库存约束）

| 不做项 | 原因 |
| --- | --- |
| 不扩展血压/血糖等目标进度 | P12 **PENDING**（I-P2-03） |
| 不重写 B1/B2 | 已签收；Phase 2 复用 |
| 不新增平行体重查询体系 | 避免双轨与重复计算 |
| 不默认创建「原始记录 Tool + 汇总 Tool」双工具体系 | 过早；与现网切片模式重复（W-P2-02） |
| 不实现任意时间范围参数化查询 | 触碰 V10（B-P2-01） |
| **不修改 V10** | 冻结；须另立 AD |
| 不把 Staff 报告/方案生成 Tools 算作 C 端解释能力 | I-P2-04 |

---

## 8. 权限与数据隔离链路

### 8.1 可信链路

```text
选卡 requireOwnedCard
  → JWT patientId(=peopleId)
  → CAssistantController 仅 SecurityUtils.requirePatientId()
  → AssistantSendCommand.peopleId（无客户端覆盖字段）
  → requireOwnedSession → assertOwned(account_patient)
  → AgentExecutionContext + PatientAssistantTurnContext
  → PatientAssistantTools 零参
  → Builder/Service（summarizeOwned / tenant+people 查询）
```

### 8.2 已验证安全机制（Agent 路径，代码证据）

| 机制 | 证据 |
| --- | --- |
| 模型不能传 peopleId | Tools 零参；Invoker 拒非空 arguments |
| 就诊人来自可信上下文 | Facade cmd → TurnContext |
| 绑卡实时校验 | `AssistantAccessGuard.assertOwned` |
| 会话绑定 account+people | `requireOwnedSession` |
| 趋势二次校验 | `TrendSummaryService.summarizeOwned` |
| 租户防串 | `ArchiveAccessService.requirePeopleInTenant` 等 |

**结论（保持预审口径）：模型无法通过构造工具参数读取未授权就诊人健康数据。**

### 8.3 已发现 WARNING

| ID | 说明 |
| --- | --- |
| W-P2-05 | 非助手 C API（如部分 metrics）可能仅信 JWT+tenant，不解绑后重验绑卡——**不是** Agent 工具注入漏洞，不得扩大表述 |

### 8.4 尚未验证事项

| 项 | 说明 |
| --- | --- |
| 本轮未做渗透/集成越权测试 | 仅静态代码盘点 |
| `AssistantContextBuilder.build` 入口未统一 assertOwned | 依赖上层/下游；纵深加固点，**未确认为可利用漏洞** |
| 自动化权限回归 | 未执行 |

---

## 9. Phase 1 冻结契约约束

### 9.1 Phase 2 后续设计必须遵守

| # | 约束 | 要点 | 主要证据 |
| --- | --- | --- | --- |
| 1 | **V10 工具零参** | public、非 static、返回 String、**参数个数 0**；违则启动失败 | Phase 1 设计；`AgentToolRegistry` |
| 2 | **Invoker 非空 arguments** | 视为无效，不执行，返回参数错误 | `AgentToolInvoker` |
| 3 | **AnswerRequirement 封闭枚举** | 仅 6 值；禁止 LLM 猜 Requirement | `AnswerRequirement.java`；AD-FACT-01 |
| 4 | **Guard factId 规则** | 见 §6.2；CURRENT_VALUE≠trend.latest | `AssistantReplyGuard` |
| 5 | **AD-FACT-01 R1/R2** | 字段级接地；contribution 证据；Round2 soft prove + 跳过 build→P13 | 设计文 + Round2 签收 |
| 6 | **EvidenceFact 结构** | 7 字段 record；禁止另起通用事实框架 | `EvidenceFact.java`；AD-FACT-01 禁止项 |
| 7 | **ToolCallFactContribution** | 仅成功调用；切片白名单；I1–I5 | GroundingFallbackFacts |
| 8 | **B1/B2 体重事实契约** | 原始 vs 派生分离；14 天；单位；三分量 | B1/B2 决策与签收 |
| 9 | **B3 GROUNDING_FAIL** | 确定性只罗列 ≤6；四路径/P13/SSE 语义 | B3 签收 |
| 10 | **Runtime 冻结范围** | 执行路径、Budget、Planner Guard、A6、SSE、harness.enforce 默认 false 等 | Frozen Record |

### 9.2 修改规则

- Phase 2 **不得绕过**上述冻结契约。
- 若确需修改：必须**单独形成架构决策（AD）**并经用户授权。
- **本次 Phase 2-A 不批准任何契约修改。**

---

## 10. 已发现缺口与开放问题

> 只登记，不决策、不改设计。

| ID | 问题 | 现状 | 证据 | 影响 | 后续建议（非批准） |
| --- | --- | --- | --- | --- | --- |
| **B-P2-01** | V10 零参 vs 参数化健康工具设想 | 现网强制零参 | Registry/Invoker；Phase 2 v0.1 §9 | 阻塞按原文做有参 Tool | 2-B 前立 AD：继续零参扩展 Builder，或正式修订 V10 |
| **B-P2-02** | 无体重目标时 CURRENT_VALUE | Guard 只要 goal.current | Guard；Resolver | 「现在体重多少」可能 P13 | 产品口径 + AD（扩展允许 factId 或降级文案） |
| **W-P2-01** | 问题理解层是否独立抽象 | 已有 Resolver + Intent | Phase 2 §4/§8 | 过早分层风险 | 2-C 再评；首期当逻辑能力 |
| **W-P2-02** | 原始+汇总双工具是否必要 | 现网汇总切片 | Phase 2 §9 | 重复与 Guard 面扩大 | 默认 DEFER 双轨 |
| **W-P2-03** | 新事实属性体系边界 | EvidenceFact 已够用首期 | AD-FACT-01 禁新框架；Phase 2 §5.2 | 滑向平行事实体系 | 用 factId/sourceTable 约定 |
| **W-P2-04** | 饮食/血脂/评估/报告 Agent 能力缺口 | 业务有、Tool 无 | §4.7/4.11/4.13 | 范围膨胀 | 体重切片后再排期 |
| **W-P2-05** | 非助手 C API JWT 粘性 | 部分 API 不每次 assertOwned | CObservation 等 | 解绑窗口读数（非 Agent 注入） | 单独安全债跟踪 |
| **W-P2-06** | Phase 2 基线文件名引用 | v0.1 仍写旧 DETAILED_DESIGN 名 | Phase 2 文首 | 评审找错文件 | 修订 v0.1 引用（另授权改文档） |
| **W-P2-07** | 本轮未执行自动化测试 | 本次为只读代码与文档盘点，未运行自动化测试 | 文首测试说明及本次盘点记录 | 无法据此确认当前实现的测试通过状态 | 后续阶段按独立授权的测试范围执行回归 |
| **I-P2-03** | P12 PENDING | 血压/血糖等进度不扩展 | 产品决策 | 防范围蔓延 | 体重切片严格遵守 |
| **I-P2-04** | Staff Tools ∉ Patient 接地 | Staff 无 contribution | StaffAgentTools | 误用风险 | 设计中显式排除 |
| **I-P2-05** | 趋势 7 天 ≠ 进度 14 天 | 两常量并存 | AssistantConstants；Selector | 解释时勿混用 | 文档钉死语义 |

---

## 11. Phase 2-B 可复用能力清单

> 前提：2-B 仍须另授权设计；下列为**可复用实现索引**，不是开工许可。

| 类别 | 可复用项 | 路径/符号 | 用法建议 |
| --- | --- | --- | --- |
| 体重有效性 | `LatestValidWeightSelector` | health-agent assistant | **直接复用**；禁止平行实现 |
| 进度计算 | `GoalProgressCalculator` | 同上 | **直接复用**；禁止改公式 |
| 目标事实 | `fillGoalsFacts` / `appendWeightGoalProgressFacts` | `AssistantContextBuilder` | 增量扩展 fact 约定，不覆盖 B1 |
| 趋势摘要 | `TrendSummaryService.summarizeOwned` | health-core | 继续经 `getVitalTrends` |
| 体征查询 | `MetricService`（含 `listWeightForGoalProgress`） | health-core | 保持 people/tenant 校验 |
| 生理范围 | `VitalValueRules` | vitals support | 勿另写阈值 |
| Tool 骨架 | `PatientAssistantTools` + Registry/Invoker | health-agent | 继续零参，除非 AD 改 V10 |
| 事实贡献 | `GroundingFallbackFacts.tryBuildContribution` | — | 保持 success-only |
| 接地 | Resolver / Guard / B3 Theme | — | 改规则须 AD |
| 权限 | `AssistantAccessGuard` / TurnContext | — | 新 Tool 必须同源身份 |
| 常量 | `TREND_WINDOW_DAYS` / `STALE_AFTER_DAYS` / `ZONE` | `AssistantConstants` | 解释时区分用途 |
| 测试资产 | B1/B2/Selector/Calculator/Guard 测试类 | test 树 | 回归基线（执行须另授权） |

**不宜在 2-B 重复建设：** 新体重 Provider、新进度公式、新通用 Fact 框架、平行权限体系、Staff Tool 复用到 C 端接地。

---

## 12. Phase 2-A 盘点结论与验收状态

### 12.1 结论摘要

1. Healix **业务侧**健康数据覆盖较全（体征、检验、饮食、运动、睡眠、目标、评估、方案、报告）。
2. **Patient Agent** 仅 4 个零参 Tool；健康解释主通道是 `getVitalTrends` + `getPlanAndGoals`。
3. **体重**是唯一同时具备趋势事实 + 已签收目标进度事实 + 较完整测试资产的垂直域。
4. 最大解释链路缝隙：无目标时的 **CURRENT_VALUE**；以及 **V10** 对参数化工具的硬限制。
5. Phase 2-B 应 **复用** B1/B2/Trend/Guard，而不是重做。

### 12.2 对照 Phase 2-A 建议验收条件

| 条件 | 签收后状态 |
| --- | --- |
| 每指标有数据来源与字段说明 | **已覆盖**（§4） |
| 数据权限路径明确 | **已覆盖**（§8） |
| 已有计算能力明确 | **已覆盖**（尤其体重 §7.A） |
| 缺失能力有记录 | **已覆盖**（§3/§4/§10） |
| 不根据猜测设计工具 | **遵守**（明确 Agent 未暴露项） |
| 用户正式签收 | **已完成** — 状态为 `SIGNED`（2026-12-03） |

### 12.3 与预审报告一致性

本轮针对性复核后：

- **未发现**与预审报告在关键结论上的实质性冲突。
- **补充澄清（非矛盾）：**
  - `getVitalTrends` 摘要切片含 TREND/INSIGHT/PROFILE，但 **contribution 白名单仅 TREND**。
  - `listCapabilities` 文案含饮食等，**不代表**已有饮食数据 Tool。
  - `VitalSourceEnum` 含 `INTAKE`；schema 注释举例未列全，以枚举代码为准。

### 12.4 验收状态声明

**本文档状态：`SIGNED`（2026-12-03 用户签收）。**

签收含义：

- Phase 2-A **健康数据能力库存**已正式签收，可作为后续 Phase 2 设计的数据能力基线。
- **不**表示 Phase 2 整体架构已批准。
- **不**自动授权 Phase 2-B 设计或编码（须用户另行指令）。
- **不批准** 对 V10、AnswerRequirement、Guard、B1/B2/B3、AD-FACT-01 的任何修改。
- **不批准** 修改 `EvidenceFact` 结构及其既有字段契约。
- 签收**不**改变「未执行自动化测试」的盘点说明（见文首；W-P2-07）。

---

## 附录 A：关键绝对路径速查

| 类别 | 路径 |
| --- | --- |
| Schema | `/Users/mac/healix/backend/health-app/src/main/resources/schema.sql` |
| Patient Tools | `.../health-agent/src/main/java/com/healix/agent/assistant/react/PatientAssistantTools.java` |
| ContextBuilder | `.../health-agent/src/main/java/com/healix/agent/assistant/AssistantContextBuilder.java` |
| Weight Selector | `.../health-agent/src/main/java/com/healix/agent/assistant/LatestValidWeightSelector.java` |
| Progress Calculator | `.../health-agent/src/main/java/com/healix/agent/assistant/GoalProgressCalculator.java` |
| Guard | `.../health-agent/src/main/java/com/healix/agent/assistant/AssistantReplyGuard.java` |
| Trend Service | `.../health-core/src/main/java/com/healix/core/assistant/service/TrendSummaryService.java` |
| EvidenceFact | `.../health-core/src/main/java/com/healix/core/assistant/dto/EvidenceFact.java` |

## 附录 B：本轮禁止事项遵守声明

- 未修改 Java / SQL / 配置 / 测试。
- 未修改 Phase 1、冻结记录、AD-FACT-01、B1/B2/B3、Phase 2 v0.1。
- 未新增 Tool/DTO/Service；未实施 Phase 2 功能；未起草或批准开放 AD。
- **唯一新增文件：** 本库存文档。
