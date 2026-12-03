# Healix Agent Phase 2 预审与代码能力盘点（只读）

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2_PRE_REVIEW_AND_CODE_INVENTORY` |
| 审查对象 | 《Healix Agent Phase 2：健康数据理解与解释能力详细设计》**v0.1**（`PROPOSED`） |
| 审查性质 | **只读架构预审 + 现有代码能力盘点**；≠ Phase 2 批准；≠ 编码授权；≠ Phase 2-A 正式签收 |
| 审查日期 | 2026-12-03 |
| 前置基线 | Phase 1 Runtime **FROZEN**；AD-FACT-01 Round1/2 已签收；B1/B2/B3 已签收；B4 CANCELLED |
| 本轮改动范围 | **仅新增本文件**；未改 Java / SQL / 配置 / 测试 / Phase 1 文档 / 已签收决策 |
| 测试执行 | **未执行**自动化测试；下文测试相关结论均为代码审查，不得读作「测试通过」 |

---

## A. 总体结论

| 判断项 | 结论 |
| --- | --- |
| Phase 2 v0.1 是否基本符合现有架构方向 | **基本符合**。原则正确：复用 Phase 1 Runtime、复用 AD-FACT-01、计算后端化、先盘点再垂直切片（体重）。 |
| 是否存在 BLOCKER（阻塞进入 **Phase 2-A 盘点**） | **无**。2-A 本身定义为只读盘点，可立即进入。 |
| 是否存在 BLOCKER（阻塞按 v0.1 原文直接进入 **2-B/2-D 编码**） | **有设计级 BLOCKER 候选项**（见 §I）：尤其是 **V10 零参工具契约** 与参数化健康工具设想冲突；以及 **CURRENT_VALUE 仅绑定 `goal.*.current`** 与「无目标时问当前体重」产品问句冲突。二者必须在编码前形成独立 AD，**不能**在未授权下改 Phase 1 契约。 |
| 是否存在重要设计缺陷 | **有**（见 §G）：问题理解层过早独立抽象、双工具体系过早铺开、有效性正交维度有「新事实框架」风险、2-B 与已签收 B1/B2 职责重叠表述不清。 |
| 与 Phase 1 冻结契约是否冲突 | **方向上声明兼容，细节有潜在冲突**。v0.1 §16 正确要求不破坏 Runtime / AD-FACT-01；但 §9 工具命名/参数化设想、§5.2 事实属性提案、§8.2 意图扩枚举，若落地不当会触碰 V10、AD-FACT-01「禁止新通用事实语义框架」、AnswerRequirement 封闭枚举。 |
| 当前是否适合进入 Phase 2-A | **建议进入 Phase 2-A**（只读盘点/正式库存文档）。**不**建议批准 v0.1 全文为可编码架构；**不**建议跳过 2-A 直接做 2-B/2-D。 |

**一句话：** Phase 2 方向正确且与 Phase 1 精神一致，但 v0.1 在工具形态、当前值接地、意图分层上仍偏提案态；先做 2-A 正式库存，再针对 BLOCKER 候选项做 AD，再谈体重垂直切片编码。

---

## B. 现有能力盘点表

检索范围：`backend/health-app`、`backend/health-core`、`backend/health-agent`，主 schema `backend/health-app/src/main/resources/schema.sql`。患者关联字段统一为 **`people_id`**（JWT/`SecurityUtils` 侧常称 `patientId`，语义为当前就诊人 people）。

### B.1 总览

| 领域 | 状态 | 主存储 | C 端业务 API | Agent Tool 暴露 | 说明 |
| --- | --- | --- | --- | --- | --- |
| 身高 | **已实现** | `vital_record` (`HEIGHT`) | vitals/metrics | 经 `getVitalTrends`（BMI 依赖）间接 | 无独立身高 Tool |
| 体重 | **已实现** | `vital_record` (`WEIGHT`) | vitals/metrics | `getVitalTrends` + `getPlanAndGoals`（进度） | B2 14 天有效体重已签收 |
| BMI | **部分实现** | 无独立表；运行时计算 | 趋势卡/评估间接 | `getVitalTrends` 含 BMI 卡 | 无 `MetricTypeEnum.BMI` 写入 |
| 血压 | **已实现** | `vital_record` SYS/DIA | vitals/metrics | `getVitalTrends` | P12 进度扩展仍 PENDING |
| 血糖 | **已实现** | vitals + lab `FPG`/`HBA1C` | metrics + labs | `getVitalTrends`（体征血糖） | 餐次 `mealContext` |
| 血脂 | **部分实现** | `lab_report` + `lab_result_item` | labs | **无** Patient 专用血脂 Tool | TC/TG/LDL_C/HDL_C |
| 饮食 | **已实现（业务）/ Agent 弱** | `diet_*` / `food_*` | `/me/diet/*` | **无** Patient 饮食查询 Tool | 趋势摘要**不含**饮食 |
| 运动 | **已实现** | `exercise_session` | `/me/exercise/*` | 经 `getVitalTrends` 运动卡 | 有 `ExerciseRecordService` |
| 睡眠 | **已实现** | `sleep_log`（另有 `SLEEP_HOURS` vital） | `/me/sleep/*` | 经 `getVitalTrends` 睡眠卡 | `sleep_log` 无独立 `source`/`unit` 列 |
| 健康目标 | **已实现（双层）** | `people_health_goal` + 方案 `phase_goals_json` | 方案/问卷路径 | `getPlanAndGoals` | B1 原始事实；无独立 Goal Controller |
| 健康评估 | **已实现（业务）/ Agent 弱** | `people_assessment_*` | C/B assessments | **无**专用评估解释 Tool | Staff 侧引导为主 |
| 健康管理方案 | **已实现** | `care_plan*` | `/me/care-plan*` | `getPlanAndGoals`（今日任务） | Staff 有生成/修订 Tools |
| 健康管理报告 | **已实现（业务）/ Agent 弱** | `health_report` | health-reports | **无** Patient 报告解释 Tool | Staff 有点评 Tools |

### B.2 分域证据（结论 / 路径 / 类·方法·字段 / 说明）

| 结论 | 文件路径 | 类/方法/字段 | 证据说明 |
| --- | --- | --- | --- |
| 体征统一表存在 | `backend/health-app/src/main/resources/schema.sql` | `vital_record` | `people_id`,`metric_type`,`value`,`unit`,`recorded_at`,`source` |
| 体征类型枚举 | `backend/health-core/.../vitals/enums/MetricTypeEnum.java` | `HEIGHT/WEIGHT/BLOOD_PRESSURE_*/BLOOD_GLUCOSE/SLEEP_HOURS/...` | 无独立 BMI 枚举值 |
| 生理范围校验 | `backend/health-core/.../vitals/support/VitalValueRules.java` | `isPlausible` | WEIGHT 20–300；HEIGHT 50–250 等 |
| 趋势含体重/血压/血糖/BMI/睡眠/运动 | `backend/health-core/.../TrendSummaryService.java` | `summarize` / 各 `fill*` | 注释与实现明确六类卡；**无饮食卡** |
| 趋势窗 7 天、陈旧 14 天 | `backend/health-core/.../AssistantConstants.java` | `TREND_WINDOW_DAYS=7`,`STALE_AFTER_DAYS=14`,`ZONE=Asia/Shanghai` | 与 B2 进度窗同数不同语义 |
| 饮食业务完整 | `backend/health-core/.../diet/` | `DietRecordService` 等 | C `CDietController`；Agent Patient Tools **未**暴露 |
| 运动业务完整 | `backend/health-core/.../exercise/` | `ExerciseRecordService` | 趋势卡可读近窗运动分钟 |
| 睡眠业务完整 | `backend/health-core/.../sleep/` | `SleepLogService` | 另有 vital `SLEEP_HOURS` 并行路径 |
| 方案目标 JSON | care plan 域 | `phase_goals_json` / `CarePlanHealthGoalsSupport` | B1 读取 `healthGoals.items` |
| 入组目标表 | `people_health_goal` | `PeopleHealthGoalMapper` | 问卷写入为主；无独立 REST Goal Service 控制器 |
| 评估引擎 | assessment 域 | `AssessmentOrchestrator` 等 | C/B API 存在；Patient Agent 无专用 Tool |
| 管理报告 | `health_report` | `HealthReportService` | C/B API；Patient Agent 无专用 Tool |
| 血脂走检验 | lab 域 | `lab_report`/`lab_result_item` + `LabItemCodeMapper` | 无独立血脂 vital 趋势 |

### B.3 「尚未发现 / 缺口」标注规则

下列为**相对 Phase 2 解释能力**的缺口，不是「业务域整域不存在」：

| 缺口 | 检索结论 |
| --- | --- |
| Patient Agent 饮食/评估/报告/血脂专用 Tool | 在 `PatientAssistantTools` 仅见 4 个零参方法；未发现对应 Tool |
| 参数化时间范围健康查询 Tool | V10 强制零参；Invoker 拒非空 `arguments` |
| 独立 BMI 持久化表 / `MetricTypeEnum.BMI` | 未发现；BMI 为计算值 |
| 独立血脂 REST（非 lab-reports） | 未发现 |
| `sleep_log.source` / `sleep_log.unit` 列 | 未发现 |
| 独立 `HealthGoalController` / `HealthGoalService` | 未发现（目标经问卷 + 方案 JSON + Mapper） |

---

## C. Agent Tool 盘点表

### C.1 注册与执行契约（Phase 1 冻结相关）

| 结论 | 文件路径 | 类/方法/字段 | 证据说明 |
| --- | --- | --- | --- |
| 生产扫描目标含 Patient/Staff | `backend/health-agent/.../AgentToolRegistry.java` | `PRODUCTION_TARGETS` | 含 `PatientAssistantTools`、`StaffAgentTools` |
| **V10：工具必须零参 + 返回 String** | 同上 + Phase 1 设计 § | Registry 校验 `V10`；设计文明确「将来带参须单独改 V10」 | **冻结契约** |
| 非空参数拒绝执行 | `AgentToolInvoker.java` | `argumentsAreEmpty` → `ERROR: 参数无效` | 模型无法传 `peopleId`/时间范围 |
| 策略过滤 | `AgentToolPolicy.java` | agentType/roles/requiresPatient 等 | Patient 工具靠 Facade+TurnContext，非 Meta `requiresPatient` |
| SAME_TURN 去重 | Invoker + `@AgentToolMeta` | `SAME_TURN` | 二次调用缓存，不进方法体、无新事实贡献 |

### C.2 C 端 Patient 工具

实现类：`backend/health-agent/src/main/java/com/healix/agent/assistant/react/PatientAssistantTools.java`

| 工具 | 参数 | 返回 | 权限机制 | 事实贡献 | 可复用程度 |
| --- | --- | --- | --- | --- | --- |
| `listCapabilities` | 无 | 能力清单纯文本 | `PatientAssistantTurnContext`；按 `inCare` 调文案 | **不登记** contribution | 可复用为能力说明；非健康数据源 |
| `getVitalTrends` | 无 | 趋势/洞察/档案摘要字符串 | TurnContext → `AssistantContextBuilder` → `TrendSummaryService.summarizeOwned`（内 `assertOwned`） | 成功才 `registerFactContribution`；允许切片 `TREND` 等 | **高**：体重/血压/血糖/BMI/睡眠/运动趋势主入口 |
| `getPlanAndGoals` | 无 | 未入组固定文案；入组 GOALS/PLAN_TODAY/PROFILE | `turn.inCare()` 门闩 + Builder | 允许 `GOALS`/`PLAN_TODAY`；含 B1+B2 体重进度事实 | **高**：目标与进度主入口 |
| `getServiceMode` | 无 | 服务模式摘要 | TurnContext | 允许 `SERVICE` | 中：服务态，非指标解释核心 |

**多工具组合：** 可以；同轮多成功调用按 `callId` 累加贡献。Prefetch + Planner 均可触发。

### C.3 Staff 工具（简要）

`StaffAgentTools`：建档、OCR、方案生成/修订、报告点评、`patientContext` 等。  
**无** `ToolCallFactContribution` / AD-FACT-01 接地链路。Phase 2 C 端解释能力**不应**误用 Staff 工具。

### C.4 相对 Phase 2 §9 的工具缺口

| Phase 2 逻辑工具设想 | 现状 | 判断 |
| --- | --- | --- |
| `get_weight_records` / `get_weight_summary` | 无独立命名；能力散落在 `getVitalTrends` + B2 进度 | 需 **MODIFY** 设计：优先扩展现有零参工具/Builder，而非先造一批有参表语义工具 |
| 血压/血糖/运动/饮食/睡眠专用 Tool | 部分经趋势卡；饮食/评估/报告缺失 | 按域分期；饮食当前**无**趋势卡 |
| 原始记录 + 汇总双工具 | 现网以 **汇总切片 + factId** 为主 | 双工具 **DEFER**；避免模型读原始表 |

---

## D. 健康事实能力盘点

### D.1 现有结构

| 类型 | 路径 | 形状/职责 |
| --- | --- | --- |
| `EvidenceFact` | `backend/health-core/.../dto/EvidenceFact.java` | `factId,label,value,unit,observedAt,sourceTable,sourceId` |
| `ToolCallFactContribution` | `backend/health-agent/.../ToolCallFactContribution.java` | call 级贡献；I1–I5 同长同序；仅 success |
| `AnswerRequirement` | `backend/health-agent/.../AnswerRequirement.java` | `CURRENT_VALUE/TREND/GOAL_PROGRESS/GOAL_REMAINING/STATUS/UNKNOWN` |
| `AnswerRequirementResolver` | 同目录 | 确定性关键词；复合歧义 → `UNKNOWN`；**禁止 LLM** |
| `AssistantReplyGuard` | 同目录 | Requirement → 允许 `factId` 字段级数字接地 |
| `GroundingFallbackFacts` | 同目录 | Theme → 排序 → ≤6；`canProveRequirementMatch` soft prove |
| Theme 最终集 | `collectFinalFacts` | Round 2 已签收 |

### D.2 能否满足 Phase 2（对照问题）

| # | 问题 | 结论 | 证据 |
| --- | --- | --- | --- |
| 1 | 表达原始健康记录？ | **部分** | 单点 `trend.*.latest` + `sourceTable/sourceId`；**不能**在一次贡献中铺开完整时序原始库 |
| 2 | 表达当前值？ | **能（有条件）** | B2：`goal.*.current`；趋势：`trend.*.latest`。但 Guard：`CURRENT_VALUE` **仅**允许 `goal.*.current`（见下） |
| 3 | 表达趋势计算？ | **能** | `trend.*.delta`（近 7 日，且需 sufficient）；`.points`/`.stale` |
| 4 | 表达目标进度？ | **能** | `progressPct`/`remaining`/`reached`/`drift`/`direction`/`missing`（B1/B2） |
| 5 | 表达缺失/不足？ | **能** | `goal.*.missing`/`pending`（B3 罗列排除）；切片 EMPTY；无 delta 则 TREND 不可答 |
| 6 | 追溯原始来源？ | **基本能** | `sourceTable`+`sourceId`；派生用 `derived:GoalProgressCalculator:v1` |
| 7 | 区分原始 vs 派生？ | **约定级，无一等字段** | 靠 `sourceTable` 前缀/约定，无 `derivation` 枚举 |
| 8 | 是否必须扩展 `EvidenceFact` record？ | **首期不必** | 继续用 factId 约定 + sourceTable；与 AD-FACT-01「禁止新通用事实框架」一致 |
| 9 | 能否不改 Phase 1 契约、仅新增业务建事实？ | **大体可以** | 体重 B1/B2 已示范；但若改 Requirement 枚举、`isAllowedFactId`、V10 签名 → **必须独立 AD** |

### D.3 关键接地缺口（体重垂直切片相关）

| 结论 | 文件路径 | 类/方法/字段 | 证据说明 |
| --- | --- | --- | --- |
| CURRENT_VALUE 仅 `goal.*.current` | `AssistantReplyGuard.java` | `isAllowedFactId` + Javadoc | **不允许** `trend.*.latest` |
| TREND 仅 `trend.*.delta` | 同上 | `endsWith(".delta")` | 仅 latest 不能声称变化 |
| 问「现在体重多少」映射 CURRENT_VALUE | `AnswerRequirementResolver` + AD-FACT-01 §5 | 封闭问句约定 | 无体重 TARGET 目标时，可能**无** `goal.*.current` → soft prove 失败 → P13 |

**含义：** Phase 2 §14.1 第一问「我现在体重是多少？」在**无正式体重目标**场景下，现网接地链路可能无法证明，即使 `getVitalTrends` 已有 `trend.WEIGHT.latest`。这是产品/契约缝隙，不是「缺体重表」。

---

## E. 体重垂直切片评估

### E.1 已具备链路（对齐 B1/B2，未重新定义）

| 能力 | 状态 | 证据 |
| --- | --- | --- |
| 体重原始记录查询 | **有** | `MetricService` / `VitalRecordMapper`；进度专用 `listWeightForGoalProgress` |
| 最新有效体重 | **有** | `LatestValidWeightSelector`：14 天窗、跳过无效、未来 >5 分钟跳过 |
| 排序规则 | **有** | `recorded_at DESC, pk_id DESC`；候选无固定 LIMIT 截断（AD-3） |
| 单位 | **有** | `kg`/`公斤`→kg；**`斤` 不自动换算**；空/未知不计算（AD-5） |
| 健康目标查询 | **有** | B1 `fillGoalsFacts`：`healthGoals.items`；pending 不写目标数值 |
| 减重/增重/维持计算 | **有** | `GoalProgressCalculator`：`progressPct`+`remaining`+`reached`；维持仅 `drift` |
| 进度事实构建 | **有** | `appendWeightGoalProgressFacts` / `writeProgressFacts`；不覆盖 B1 |
| 趋势（7 日 delta） | **有** | `TrendSummaryService` + `getVitalTrends` |
| 测试覆盖（代码存在） | **有（未执行）** | 见下表；**本轮未跑测** |

### E.2 相关测试类（审查清单，未验证执行结果）

| 测试类 | 覆盖要点 |
| --- | --- |
| `LatestValidWeightSelectorTest` | 14 天边界、未来 5 分钟、单位、VitalValueRules、排序、候选完整性 |
| `GoalProgressCalculatorTest` | LOSE/GAIN/MAINTAIN、remaining 非负、pct clamp |
| `AssistantPhaseB1GoalFactsTest` | V9 object.items、pending、RANGE/BEHAVIOR |
| `AssistantPhaseB2GoalProgressTest` | 追加进度、单位斤 missing、不覆盖 B1、duplicate factId |
| `PatientAssistantToolsContributionTest` | 成功才登记贡献、callId |
| `AnswerRequirementResolverTest` / `AssistantReplyGuardRequirementTest` | Requirement 与字段接地 |
| `GroundingFallbackFacts*` / `AssistantPhaseB3*` | Theme、闸门、降级 |

### E.3 体重切片仍缺能力（相对 Phase 2 §14）

| 问句/能力 | 现状 | 缺口 |
| --- | --- | --- |
| 我现在体重是多少？ | 有 latest / 有 goal.current | **无目标时 CURRENT_VALUE 接地可能失败** |
| 最近体重有什么变化？ | 有 7 日 delta | 用户自定义时间范围**不能**经工具参数传入（V10） |
| 最近一周变化了多少？ | 默认窗≈7 日 | 与「最近」产品默认需文档钉死；不可动态改窗 |
| 目标体重/还差多少/完成多少 | B1/B2 已闭环 | 需保持不重定义 |
| 为什么没有计算进度？ | 有 `missing` 事实 | 解释话术/Requirement 映射需产品化，未必已覆盖 DATA_QUALITY 意图 |
| 数据是否足够支持趋势？ | points/sufficient/无 delta→P13 | 「充分性」规则分散；缺统一对外状态事实产品口径 |
| 完整历史记录罗列 | 无一等原始序列 Fact | HISTORY 类问句易 UNKNOWN/P13 |

### E.4 与 B1/B2 对照

对照 `HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md` AD-1～AD-5：**实现与签收规则一致，未发现重新定义。**  
注意：趋势 7 天 vs 进度 14 天是**不同用途常量**，不是分歧。

---

## F. 数据权限与隔离评估

### F.1 关键结论

**在现有 C 端 Agent 实现下，模型不能通过构造工具参数访问未授权就诊人的健康数据。**

### F.2 证据链

| 结论 | 文件路径 | 类/方法/字段 | 证据说明 |
| --- | --- | --- | --- |
| HTTP 禁止 body 指定他人 | `CAssistantController.java` | 类注释；`peopleId()`→`SecurityUtils.requirePatientId()` | SendBody 无 patient 字段 |
| 选卡签发 JWT | `CPortalController.selectPatientCard` | `requireOwnedCard` → `createPatientToken` | 就诊人进入 token |
| 发消息实时验绑卡 | `AssistantAccessGuard.assertOwned` | `account_patient` 查询 | 解绑后旧 JWT 在助手路径失效 |
| 会话三方绑定 | `AssistantConversationService.requireOwnedSession` | account+people+session | 防串会话 |
| 工具零参 + 拒参 | `PatientAssistantTools` + `AgentToolInvoker` | `method.invoke(bean)` | 无模型可控 peopleId |
| TurnContext 来自 Facade cmd | `PatientReActRunner.open(...)` | accountId/peopleId/tenantId | 可信上下文 |
| 趋势二次 assertOwned | `TrendSummaryService.summarizeOwned` | `accessGuard.assertOwned` | 纵深 |
| 租户防串 | `ArchiveAccessService.requirePeopleInTenant` | tenant 不匹配 → 403 | 域读隔离 |

### F.3 风险点（非模型注入主路径）

| 级别 | 风险 | 说明 |
| --- | --- | --- |
| WARNING | 非助手 C API JWT 粘性 | 如 `CObservationController` 多信 JWT `patientId` + tenant，**不**每次 `assertOwned`；解绑后过期前可能仍读（非 Agent 工具注入） |
| INFO | `AssistantContextBuilder.build` 入口未统一 `assertOwned` | 依赖上层 Facade 与下游 `summarizeOwned`；属纵深加固，非已证实越权 |
| INFO | C 端主边界是账号↔就诊人，不是 Staff org 授权模型 | 与产品一致；Tenant 由 home tenant 解析 |

---

## G. Phase 2 v0.1 设计修订建议

### KEEP（建议保留）

| 项 | 原因 |
| --- | --- |
| 数据事实优先、计算后端化、非诊断边界 | 与现网 B1/B2/AD-FACT-01 一致 |
| 复用 EvidenceFact / Contribution / Guard，不另建平行事实体系 | 符合冻结记录与 AD-FACT-01 禁令 |
| 先盘点（2-A）再垂直切片 | 避免空想工具 |
| 体重作为第一垂直切片 | B1/B2 已具备进度闭环，ROI 最高 |
| 区分「用户意图 / 数据需求 / AnswerRequirement」三个概念 | 概念正确；现码 Requirement 已封闭 |
| §16 禁止擅自改 Runtime / A6 / SSE / Budget / Guard | 与冻结记录一致 |
| P2-AD-01～10 列为待决策而非已批准契约 | 状态诚实 |

### MODIFY（需要修改）

| 项 | 原因 |
| --- | --- |
| **§9 工具设计：隐含可参数化业务工具** | 与冻结 **V10 零参**冲突。应改为：默认继续零参工具 + TurnContext/Intent/Builder 内定时间窗；若必须带参，先立 **AD 修订 V10**，不得 silently 违反。 |
| **§14.1「我现在体重是多少」与 CURRENT_VALUE 映射** | 现 Guard 只认 `goal.*.current`。设计须明确：无体重目标时如何回答（扩展允许 factId / 新 Requirement 语义 / 或产品降级文案）——**须 AD，不可在 2-D 临时改 Guard**。 |
| **§4.1「问题理解层」画成独立运行时分层** | 易被实现成第二套 Planner。建议改述为：**逻辑能力**，首期落在 Resolver 扩展 / Prefetch Intent / Prompt 约束，而不是新 Runtime 层。 |
| **§5.2 逻辑属性清单（domain/validity/derivation/...）** | 易滑向「新通用事实框架」。应明确：**优先 factId + sourceTable 约定**；属性是盘点维度，不是必须改 `EvidenceFact` record。 |
| **§7.2 / 趋势口径** | 现网固定约 7 日窗与 `delta` 充分性；设计应引用现码，避免另起一套未评审趋势统计。 |
| **§13 2-B「目标进度计算」表述** | B2 已签收实现。2-B 应写清：**复用** `LatestValidWeightSelector`/`GoalProgressCalculator`，禁止重定义 14 天/单位/三分量。 |
| **文档基线文件名** | v0.1 引用 `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` / `HEALIX_AGENT_PHASE1_RUNTIME_ARCHITECTURE.md`；仓库主文已重命名为 `Healix Agent Phase 1：Runtime 运行时架构详细设计.md`。应修正引用，避免评审找错基线。 |
| **饮食作为 Phase 2 示例能力** | 业务有饮食域，但 Patient Agent/Trend **未暴露**；示例应降级为「后续扩展」，避免读者以为已有 Tool。 |

### REMOVE（建议删除或从 v0.1 主路径拿掉）

| 项 | 原因 |
| --- | --- |
| 过早的「每指标原始查询 Tool + 汇总 Tool」双轨作为默认架构 | 与现网汇总切片模式重复；增加 Guard/贡献面；V10 下参数化难落地 |
| 将 Presence/Freshness/Derivation/Provenance 作为近期必建枚举体系 | 与 AD-FACT-01「禁止新通用事实语义框架」风险重叠；首期用 missing/stale/sourceTable 足够 |
| 把 HISTORY/COMPARISON/MULTI_METRIC/DATA_QUALITY/BUSINESS_EXPLANATION 一次性扩进 AnswerRequirement | 破坏已签收封闭枚举；v0.1 已说「不要求全部加入」，应在主流程图中更强硬地隔离 |

### DEFER（建议后置）

| 项 | 原因 |
| --- | --- |
| 独立 Intent 模型（P2-AD-06） | 2-A/体重切片先用现有 `AssistantIntentEnum` + `AnswerRequirementResolver`；2-C 再评 |
| 多指标联合解释（P2-AD-07） | 因果禁令正确，但首期工作量大且 Theme/Guard 复杂 |
| 血脂/评估/报告 Agent 解释 | 业务有数据，但 Tool/Fact 链路未建；放体重切片之后 |
| 用户自定义任意时间范围 Tool 参数 | 依赖 V10 AD；可用产品默认窗先交付 |
| 原始记录全量 Fact 序列化 | Fact ≤6 / Theme 截断下收益低 |

### ADD（需要补充）

| 项 | 原因 |
| --- | --- |
| **与 V10 / Tool Invoker 的显式兼容条款** | 否则实现者会直接设计有参 Tool |
| **CURRENT_VALUE 无目标场景的正式产品口径 + AD 草案入口** | 否则 §14.1 第一问不可验收 |
| **现有可复用清单**（本报告 §B/C/E）纳入 2-A 正式库存 | 避免 2-B 重复造 Selector/Calculator |
| **P12 PENDING 边界** | 血压/血糖/腰围进度等不得在 Phase 2 体重切片中顺手扩展 |
| **本预审与 2-A 交付物关系** | 见 §H：2-A 可基于本报告精炼为 `HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md`，而非从零重写 |

---

## H. Phase 2-A 实施建议

### H.1 最小范围（只读）

1. 将本预审中的健康数据域盘点**按指标模板正式化**（表、字段、单位、时间、来源、有效性、计算、API、Agent 暴露、缺口）。  
2. 明确每个指标「已支持的问句类型」vs「仅有业务数据、Agent 未暴露」。  
3. 固化权限路径图（JWT → Facade → TurnContext → Tool → Service）。  
4. 列出体重垂直切片的**已实现 / 待 AD / 不做**三栏。  
5. **不**改代码；**不**批准工具清单终态；**不**进入 2-B 编码。

### H.2 需要盘点的数据领域（2-A 必含）

优先级：

1. **体重 / 身高 / BMI**（垂直切片核心）  
2. 血压、血糖（趋势已有；进度 P12 PENDING）  
3. 运动、睡眠（趋势卡已有）  
4. 健康目标、方案今日任务（`getPlanAndGoals`）  
5. 饮食、血脂、评估、报告（标记 Agent 缺口即可，不做假实现）

### H.3 应形成的文档

| 文档 | 说明 |
| --- | --- |
| `docs/agent/HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md` | Phase 2-A **正式**交付物（本预审可作输入，但需独立签收结构） |
| （建议，非本轮创建）`HEALIX_AGENT_PHASE2_OPEN_ADS.md` 或在库存文附录 | 收录 V10 工具形态、CURRENT_VALUE 无目标场景等待批 AD |

**说明：** 本文件 `HEALIX_AGENT_PHASE2_PRE_REVIEW_AND_CODE_INVENTORY.md` **不等于** 2-A 签收完成；2-A 仍需按验收条件整理并经用户确认。

### H.4 验收标准（建议）

- 每个目标指标有：存储、关键字段、people 关联、时间/单位/来源、校验、计算、API、Agent 暴露、缺口。  
- 权限路径有代码证据，明确「模型不可传 peopleId」。  
- 体重：对照 B1/B2 条文列出「已实现且禁止重定义」清单。  
- 明确列出与 Phase 1 冻结契约的交叉风险（V10、AD-FACT-01、Requirement）。  
- 无「根据命名臆测已实现」条目。

### H.5 是否需要进入后续架构设计

- **2-A 完成后**：先做 **开放 AD 评审**（至少 V10 工具策略、CURRENT_VALUE 无目标、2-B 是否只做体重事实扩展），再授权 2-B 设计文档。  
- **不建议** 2-A 一结束就直接写大批新 Tool 代码。

---

## I. 风险清单

### BLOCKER（阻塞按 v0.1 原文直接编码 2-B/2-D；**不**阻塞 2-A）

| ID | 描述 | 依据 |
| --- | --- | --- |
| **B-P2-01** | 参数化健康 Tool 设想 vs **V10 零参**冻结契约 | Phase 1 设计 V10；`AgentToolRegistry`；`AgentToolInvoker.argumentsAreEmpty`；Phase 2 §9 |
| **B-P2-02** | 「当前体重」问句 vs **CURRENT_VALUE 仅 `goal.*.current`** | `AssistantReplyGuard.isAllowedFactId`；AD-FACT-01 §5；Phase 2 §14.1 |

> 处置：立 AD；在未批准前，禁止以实现 Phase 2 为由修改 V10 / Guard / AnswerRequirement。

### WARNING

| ID | 描述 |
| --- | --- |
| **W-P2-01** | 问题理解「独立层」过早产品化，可能重复/旁路现有 Resolver + Intent |
| **W-P2-02** | 双工具（原始+汇总）与 Fact≤6/Theme 机制叠加，易过度设计 |
| **W-P2-03** | §5.2/§6.4 有效性正交维度有滑向「新事实框架」风险（AD-FACT-01 禁止项） |
| **W-P2-04** | 饮食/评估/报告在示例中出现，但 Patient Agent 暴露不足，易造成范围膨胀 |
| **W-P2-05** | 非助手 C API 的 JWT 粘性解绑窗口（非 Agent 注入，但属健康数据隔离债） |
| **W-P2-06** | Phase 2 文档基线文件名与仓库重命名不一致 |
| **W-P2-07** | 本轮**未执行**回归测试；B1/B2/AD-FACT 结论来自代码与已签收文档，不等于本轮复测通过 |

### INFO

| ID | 描述 |
| --- | --- |
| **I-P2-01** | Phase 2 仓库文档已存在且状态为 `PROPOSED`（路径见文末） |
| **I-P2-02** | B4 CANCELLED；不得把 B4 拉回 Phase 2 范围 |
| **I-P2-03** | P12 仍 PENDING：血压/血糖等目标进度扩展不在体重切片 |
| **I-P2-04** | Staff Tools 无 AD-FACT 接地；C 端 Phase 2 勿混用 |
| **I-P2-05** | 趋势 7 天 vs 进度 14 天为有意区分 |

---

## J. 下一阶段建议（最小可执行，不实施）

1. **用户授权后进入 Phase 2-A**：产出 `HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md`（可吸收本报告，按指标模板精炼）。  
2. **并行（仍只文档）**：对 **B-P2-01 / B-P2-02** 起草 AD 选项（不改代码）。  
3. **2-A 签收后**：修订 Phase 2 v0.1 → v0.2（落实 §G 的 MODIFY/REMOVE/DEFER），再评是否授权 2-B **设计**（体重事实处理，复用 B1/B2）。  
4. **在 v0.2 + 关键 AD 批准前**：不创建新 Tool、不改 Guard/V10、不扩展 AnswerRequirement。

---

## 附录 1：本轮阅读的基线文档

| 文档 | 角色 |
| --- | --- |
| `docs/agent/Healix Agent Phase 1：Runtime 运行时架构详细设计.md` | Phase 1 设计主文（原 `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` 重命名） |
| `docs/agent/HEALIX_AGENT_RUNTIME_ARCHITECTURE_FROZEN_RECORD.md` | Runtime 冻结记录 |
| `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` | AD-FACT-01 设计 |
| `docs/agent/HEALIX_AGENT_AD_FACT_01_ROUND2_ACCEPTANCE_RECORD.md` | Round 2 签收 |
| `docs/agent/HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` | P11/U14/P12 等产品口径 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md` | B1 签收 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md` / `..._B2_ACCEPTANCE_RECORD.md` | B2 决策与签收 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B3_ARCHITECTURE_DECISIONS.md` / `..._B3_ACCEPTANCE_RECORD.md` | B3 决策与签收 |
| `docs/agent/Healix Agent Phase 2：健康数据理解与解释能力详细设计.md` | **审查对象 v0.1 PROPOSED** |

## 附录 2：本轮禁止事项遵守声明

- 未修改任何 Java / SQL / 配置 / 测试。  
- 未修改 Phase 1 设计、冻结记录、AD-FACT-01、B1/B2/B3 已签收文档。  
- 未创建任何业务类、DTO、Tool、Service。  
- 未实施 Phase 2 功能。  
- 未将 Phase 2 设计升级为已批准架构。  
- **唯一新增文件：** 本报告。

## 附录 3：Phase 2 文档存在性

Phase 2 v0.1 **已写入仓库**：

`docs/agent/Healix Agent Phase 2：健康数据理解与解释能力详细设计.md`

状态仍为 **PROPOSED（待架构评审）**，本预审**不**改变其授权状态。
