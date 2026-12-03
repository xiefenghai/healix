# Healix Free 态体重查询失败专项排查报告（只读）

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_WEIGHT_QUERY_FAILURE_INVESTIGATION` |
| 性质 | **只读排查**；不实施修复 |
| 日期 | 2026-12-03 |
| 测试背景 | C 端 Patient Agent 人工测试（Free 态） |
| 用户确认数据 | 2026-11-25 体重 65 kg；2026-12-03 体重 66 kg（健康记录页可见） |
| 失败现象 | 「今天体重 / 最近变化 / 11月25日体重」均返回 **P13** |

---

## A. 结论摘要

**根因分类：G（多个环节共同导致），主因落在 E（Requirement / Guard 接地限制），并叠加趋势窗点数不足（能力边界，非写入失败）。**

> **DEBUG 核验更正（见 §I）：** 针对现场问句「我今天记录的体重是多少？」（traceId=`1f1daa41…`），运行时证据为 **`toolCalls=0`、未执行 `getVitalTrends`、持久化 intent=`CHITCHAT`、slices 为空**。  
> 前序 §B 所写「Tool 已查到 latest」是**能力路径假设**，**不能**当作该次请求的运行时事实。该次请求零 Tool 的直接原因是：**Resolver 将「今天+体重」识别为 `HealthIntentKind.UNKNOWN`（有主题无 CURRENT/TREND 面）→ Planner 预拉为空 → 模型 ReAct 亦未调用 Tool**；与「查到了但 Guard 挡下」是不同层问题。事实能力边界（Free 无 `goal.*.current`、缺 delta 等）仍独立成立，见 §D / §I.8。

| 分类 | 是否成立 | 说明 |
| --- | --- | --- |
| A 记录写入失败 | **否** | 健康页写入走 `POST /api/c/v1/vitals` → `vital_record`；用户已确认健康页显示 66 kg |
| B Tool 查询失败 | **基本否** | `getVitalTrends` → `TrendSummaryService` 可按 `tenant_id+people_id+WEIGHT+recorded_at` 查询；**今天 66 kg 落在近 7 日窗内**，理论上可形成 `trend.WEIGHT.latest` |
| C 事实构造失败 | **部分** | 近 7 日窗内仅有 **1 点**（11-25 在窗外）→ **无 `trend.WEIGHT.delta`**；有 latest 无 delta |
| D Contribution 丢失 | **否（主因）** | `getVitalTrends` 成功路径会对 TREND 切片建成功 Contribution；问题不在「丢贡献」 |
| **E Requirement / Guard 接地限制** | **是（主因）** | Free 态无 `goal.*.current`；`trend.WEIGHT.latest` **禁止**冒充当前体重；TREND 只认 `delta`；「今天/某日」问句 ARR=`UNKNOWN` → 数字一律不可过 |
| F Prompt / 模型行为 | **次要** | 模型可能看到摘要并起草数字，但终态由 Guard + soft prove 闸门落到 P13；**不是**默认根因 |
| H 证据不足 | **局部** | 本排查**未连生产库**验证该就诊人行级数据；写入存在性以健康页人工确认 + 代码路径为准 |

**一句话：**  
健康页能显示体重，是因为列表读 `vital_record`；Agent 在 Free 态即使用 Tool 看到「最近体重 66」，也**不能**按已签收 B-compat/ARR/Guard 契约把它当成「今天/当前体重」回答；「最近变化」又因 7 日窗内只有今天 1 个点而**没有 delta**，故三类问句最终都落到 P13。

**特别说明（`goal.WEIGHT.current`）：**  
系统**不是**「体征记录查询失败导致没有当前体重」。`goal.*.current` 仅在 **Care + 存在 WEIGHT TARGET 目标** 时由 B2 `appendWeightGoalProgressFacts` 从 14 天有效体重派生。Free 态 `addPlan` 直接 EMPTY，且 `getVitalTrends` 贡献白名单**只有 TREND**，**本身就没有**把体征 latest 提升为 CURRENT_VALUE 可接地字段的能力——这是已签收契约，不是 DB Bug。

---

## B. 实际调用链（类 / 方法 / 位置）

### B1. 健康记录页写入

```
BmiRecordView.vue (save)
  → POST /api/c/v1/vitals { metricType: WEIGHT, value, unit: kg, recordedAt }
  → CPortalController.recordVital
  → VitalService.record
  → VitalValueRules.assertPlausible(WEIGHT, value)  // 20–300
  → vital_record INSERT (tenant_id, people_id, metric_type, value, unit, recorded_at, is_deleted=0)
```

| 环节 | 路径 / 符号 |
| --- | --- |
| 前端 | `frontend-user/src/views/BmiRecordView.vue`（约 261–268 行）：`api('/api/c/v1/vitals', … WEIGHT …)` |
| Controller | `backend/health-app/.../CPortalController.java`：`recordVital` → `@PostMapping("/vitals")` |
| Service | `backend/health-core/.../VitalService.java`：`record(...)` |
| 校验 | `VitalValueRules.assertPlausible`（WEIGHT ∈ [20,300]） |
| 表 | `vital_record`（`VitalRecordMapper.xml` `insert` / `listByPeople`） |
| 身份 | `peopleId` ← `SecurityUtils.requirePatientId()`；`tenantId` ← `PeopleProfile.tenantId` |
| 时间 | `recorded_at`；空则用 `gmt_created` |
| 过滤 | 查询侧 `is_deleted = 0` |

健康页列表另有 `GET /api/c/v1/me/metrics?metricType=WEIGHT`（`HomeView` / `HealthDataHubView`），与 Agent 趋势共用观测层，但**列表不经 ARR/Guard**。

### B2. Patient Agent Tool 查询

```
PatientReActRunner / Agent 调 getVitalTrends
  → PatientAssistantTools.getVitalTrends
  → loadAndSummarize(..., STATUS, "TREND","INSIGHT","PROFILE")
  → AssistantContextBuilder.build(accountId, peopleId, STATUS)
       → addTrends → TrendSummaryService.summarizeOwned(..., TREND_WINDOW_DAYS=7)
            → MetricService.listForPatient(tenantId, peopleId, WEIGHT, from, to, 30)
            → VitalRecordMapper.listByPeople (... recorded_at 窗, is_deleted=0)
       → （STATUS 也会 needPlan）addPlan：Free → GOALS EMPTY，不写 goal.*.current
  → GroundingFallbackFacts.tryBuildContribution(..., allowed=["TREND"])
  → 成功则 registerFactContribution
```

| 环节 | 路径 / 符号 |
| --- | --- |
| Tool | `PatientAssistantTools.getVitalTrends`（`toolCode=getVitalTrends`） |
| 组装入口 | `PatientAssistantTools.loadAndSummarize` |
| Context | `AssistantContextBuilder.build` / `addTrends` / `addPlan` |
| 趋势 | `TrendSummaryService.summarize` / `fillWeight` / `fillScalar` |
| 窗 | `AssistantConstants.ZONE=Asia/Shanghai`；`TREND_WINDOW_DAYS=7`；`from=today-(7-1) 00:00`，`to=today+1日 00:00 -1s` |
| 贡献白名单 | `GroundingFallbackFacts.allowedSliceCodesForTool("getVitalTrends")` → **仅 `TREND`** |

### B3. 接地 → P13

```
PatientAssistantFacade.send
  → AnswerRequirementResolver.resolve(userMessage)
  → AssistantReplyGuard.validate(draft, sheet, requirement, factContributions)
  → GROUNDING_FAIL 时 applyGroundingDegrade
       → canProveRequirementMatch？否 → 跳过 soft prove build
       → 输出 AssistantConstants.P13_SAFE_REPLY
```

| 环节 | 路径 / 符号 |
| --- | --- |
| ARR | `AnswerRequirementResolver.resolve` |
| Guard | `AssistantReplyGuard.validate` / `isAllowedFactId` |
| 降级 | `PatientAssistantFacade.applyGroundingDegrade` |
| P13 文案 | `AssistantConstants.P13_SAFE_REPLY`（与人工测试一致） |

---

## C. 根因证据（按结论）

### C1. 写入路径存在且与健康页一致（排除 A）

- **证据：** `BmiRecordView.vue` POST `/api/c/v1/vitals`；`CPortalController.recordVital`；`VitalService.record` → `vital_record`。
- **行为：** 成功插入后健康页可通过 metrics/vitals 列表展示。
- **对应测试：** 用户确认健康页已显示 66 kg → **不是写入失败**。

### C2. 今天 66 kg 在近 7 日趋势窗内；11-25 不在窗内（解释「有 latest、无 delta」）

- **证据：** `TrendSummaryService.summarize`（约 66–69、88–99、240–273 行）：7 日窗；`fillScalar` 仅当 `pts.size() >= 2` 才设 `delta` / `sufficient`。
- **以测试日 2026-12-03 计：** 窗起点 = 2026-11-27 00:00（上海）。  
  - 2026-12-03 66 kg → **在窗内**  
  - 2026-11-25 65 kg → **窗外**  
  → 窗内点数 = **1** → **无 delta**。
- **`AssistantContextBuilder.addTrends`（约 144–155 行）：** 仅 `c.isSufficient() && c.getDelta() != null` 才写入 `trend.WEIGHT.delta`。
- **对应测试：** 「最近体重有什么变化？」→ ARR=`TREND` → 允许字段仅 `trend.*.delta` → 无 delta → Guard/soft prove 失败 → **P13**。

### C3. Free 态不会产生可接地的 `goal.*.current`（解释「为何 66 不能答今天/当前体重」）

- **证据：**  
  1. `AssistantContextBuilder.addPlan`（约 218–223 行）：`!inCare` → GOALS **EMPTY**，直接 return。  
  2. `appendWeightGoalProgressFacts`（约 284–296、364–376、440–455 行）：依赖 Care 计划中的 WEIGHT **TARGET**；写出 `goal.{key}.current`。  
  3. `GroundingFallbackFacts.allowedSliceCodesForTool("getVitalTrends")` → 仅 TREND；即使 Care 下同一次 `build(STATUS)` 里算过 GOALS，**也不会**进入 `getVitalTrends` 的 Contribution。  
  4. Free 下 `PatientAssistantTools.getPlanAndGoals`（约 87–90 行）早退字符串，**不**登记 GOALS 贡献。  
  5. `AssistantReplyGuard.isAllowedFactId`：`CURRENT_VALUE` **仅** `goal.*.current`；**禁止** `trend.*.latest`（B-compat，已签收）。
- **行为：** 今天 66 kg 最多成为 `trend.WEIGHT.latest`（摘要「最近体重」），**不会**成为 CURRENT_VALUE 所需的 `goal.*.current`。
- **对应测试：** 「今天/当前体重」类问题即使 Tool 看到了 66，Guard 也不能放行用 latest 回答。

### C4. 四类问句的 ARR 与终态

| 用户问题 | ARR（代码规则） | Guard / soft prove | 终态 |
| --- | --- | --- | --- |
| 「我今天记录的体重是多少？」 | **UNKNOWN**（无「现在/当前」；`looksCurrentValue` 不命中） | UNKNOWN 禁止业务数字；`canProve` 对 UNKNOWN 恒 false | **P13** |
| 「我现在体重是多少？」 | **CURRENT_VALUE** | 需 `goal.*.current`；Free 无此字段；latest 不可用 | **P13**（B-compat） |
| 「我最近体重有什么变化？」 | **TREND** | 需 `trend.*.delta`；窗内 1 点无 delta | **P13** |
| 「我在11月25日记录的体重是多少？」 | **UNKNOWN** | 无「按日体重」事实类型；数字不可过 | **P13** |

ARR 依据：`AnswerRequirementResolver.looksCurrentValue` / `looksTrend`（约 76–91 行）。  
P13 触发点：`PatientAssistantFacade` 中 `GROUNDING_FAIL` → `applyGroundingDegrade` → `P13_SAFE_REPLY`（约 367–378、549–577 行）。

### C5. Prompt 角色（次要）

- Prompt 2.3.0 明确：`trend.WEIGHT.latest` 不能替代 `goal.*.current`；引导工具问体征时用 `getVitalTrends`。
- **证据：** `PatientAssistantSystemPrompt` 规则 2、13.2。
- **结论：** Prompt 可能影响模型起草，但**终态由 Guard 硬闸门决定**；不得把 Prompt 当作默认根因。

---

## D. 事实能力矩阵

| 用户问题 | Requirement | 所需事实字段 | 当前是否能产生 | 当前是否能接地 |
| --- | --- | --- | --- | --- |
| 今天记录的体重 | **UNKNOWN** | 无对应「按日体重」事实；数字回答被禁 | 仅可能有 `trend.WEIGHT.latest`（非「今天」专用字段） | **否** → P13 |
| 当前体重 | **CURRENT_VALUE** | `goal.*.current` | Free：**否**（无 Care WEIGHT TARGET → B2 不写 current）；Care 且有目标时：是（14 天有效体重） | Free：**否**；Care 有目标时：**是** |
| 近期体重变化 | **TREND** | `trend.WEIGHT.delta` | 仅当近 7 日窗内 **≥2** 有效点 | 本测试数据：**否**（仅 12-03 在窗内）→ P13；若窗内 ≥2 点：**是** |
| 指定日期体重（11-25） | **UNKNOWN** | 无「按 recorded_at 日查询」Agent 事实 | Tool/趋势窗**不**提供按日取值事实 | **否** → P13 |

补充：`trend.WEIGHT.latest` 在本测试下**很可能可产生**（66 kg），但：

- 不能接地 CURRENT_VALUE；
- 不能单独满足 TREND（缺 delta）；
- 不能在 UNKNOWN 问句里带数字通过 Guard。

---

## E. 最小修复建议（仅建议，不实施）

| 建议方向 | 是否需要 | 说明 |
| --- | --- | --- |
| 新增 Tool | **视产品口径** | 若要支持「今天/某日记录的体重」，现网无 Requirement/事实模型；可能需只读「按日/最新体征」类 Tool 或扩展 `getVitalTrends` 输出并配套 ARR |
| 扩展现有 Tool | **可能** | 例如在贡献中增加可接地的「当日体重」字段——但必须同步 AD，否则会与 B-compat「latest≠current」冲突 |
| 新增事实字段 | **很可能** | Free 态「当前/今天体重」若要可答，需要**独立于 Care 目标**的可接地字段（不能继续假装用 `goal.*.current`），或明确产品只支持 Care |
| 改 Phase 1 Runtime 冻结契约 | **否**（本问题不需要） | |
| 改 Phase 2-B/2-C/2-D 已签收契约 | **若放行 latest 作当前值 → 是（禁止未经 AD）**；若新增独立字段/Requirement → 需 **新 AD** | |
| 新架构决策（AD） | **是（若产品要 Free 态答当前/今天体重或按日体重）** | 必须先定：Free 当前体重事实源、与 B-compat 关系、按日查询是否支持 |
| 局部 Bug 修复即可？ | **否（主因）** | 主因是**已签收能力边界 + 7 日窗点数**，不是写入/查询丢数据的简单 Bug。趋势问句若产品期望「跨窗两点」算变化，那是**窗口语义产品决策**，不是 silent fix |

**可考虑的最小、不碰冻结契约的验证动作（仍需另授权）：**

1. 在近 7 日内再记一条体重后重问「最近有什么变化？」——若出现 delta 且 Guard 放行，可实证「趋势失败 = 窗内点数不足」。  
2. 人工对照日志：同一次会话是否调用 `getVitalTrends`、贡献中是否含 `trend.WEIGHT.latest` / 是否缺 `delta`（只读观测）。

**明确不建议的「快修」：**

- 放宽 ARR/Guard 让 `trend.WEIGHT.latest` 回答当前体重（违反 Phase 2-B B-compat）。  
- 用 Prompt 绕过 Guard。  
- 擅自改 7 日窗或把窗外点并入 delta 而不开 AD。

---

## F. 未能验证的事项

1. **未连接生产/测试库**读取该就诊人 `vital_record` 行（遵守「不擅自连生产库」）。  
2. ~~未抓取该次人工会话的 SSE / 服务端日志~~ → 已有一条 DEBUG 现场（见 §I）；其余问句（最近变化 / 11-25）仍无同级日志。  
3. 未在本机复跑带真实 DB 的集成测试注入 11-25 / 12-03 两点。  
4. 用户是否 100% Free（未入组）以测试描述为准；DEBUG 已标明 `serviceMode=FREE` / `inCare=false`。  
5. 「今天」与 `recorded_at` 时区是否在前端 `toApiDateTime` 边界踩线——代码以 Asia/Shanghai 趋势窗为准，**未**用该次请求的 raw payload 核对。  
6. **Planner 模型原始响应正文**（仅有 `finishReason=STOP` / `tokenOut=61`）→ **NOT VERIFIED**（见 §I.4）。  
7. 该次请求是否**一定**进入了 `planAndPrefetch`（无专用 INFO 日志）→ 以代码静态路径 + `plannerRequests=1` / `TOOLS_PROVIDED` 旁证；运行时 Intent 对象本身 **NOT VERIFIED**（无日志落库）。

---

## G. 变更核查

| 项 | 只读排查轮（§A–§J） | 方向修复授权轮（§K） |
| --- | --- | --- |
| 生产代码 | 0 | ARR + Prompt 2.4.0（见 §K.1） |
| 测试代码 | 0 | ARR / Prompt / 方向验收用例 |
| Prompt | 0 | 已升级（2.4.0 + 13.18） |
| Guard / Runtime 冻结契约 | 0 | **0（未改）** |
| 数据库结构 | 0 | 0 |
| 交付 | 排查报告 | 代码 + 测试 + 报告 §K |

---

## H. 停止说明

本报告为只读排查结论与最小修复建议。**不进入修复阶段**；等待人工评审与单独授权后再决定是否开 AD / 改产品口径 / 补测试夹具。

---

## I. DEBUG 现场请求执行路径核验

| 项 | 内容 |
| --- | --- |
| 用户问句 | 「我今天记录的体重是多少？」 |
| traceId | `1f1daa4133a748d98425c88980588927` |
| executionId | `19567b0a-00ac-4182-9148-225d67640ad6` |
| serviceMode / inCare | FREE / false |
| 日志要点 | `TOOLS_PROVIDED count=4`；`MODEL_REQUEST/RESPONSE source=AGENT_PLANNER`；`EXECUTION_COMPLETED plannerRequests=1 toolCalls=0 … registrySize=0`；消息/审计 `intent=CHITCHAT`；上下文 `slices=[]`；**无**体征 SQL / **无** `getVitalTrends` 调用证据 |

### I.1 CHITCHAT 来源

| 问题 | 结论 | 证据 |
| --- | --- | --- |
| CHITCHAT 是谁产生的？ | **`PatientReActRunner.weakIntentFromTrace`**：toolTrace 为空且无 topic 芯片 → 返回 `AssistantIntentEnum.CHITCHAT` | `PatientReActRunner.java` **464–470**；`runPlanner` **104** 赋值 |
| 是否模型输出？ | **否（无证据）**。持久化 intent 来自 Runner 的 **weakIntent**，不是 `HealthIntentKind`，也不是 ARR | Facade **362**：`intent = react.weakIntent() == null ? CHITCHAT : react.weakIntent()` |
| 是否影响规则规划器？ | **不影响。** 规则规划在 `planAndPrefetch` 使用 `HealthIntentResolver` / `HealthDataRequirementPlanner`；weakIntent 在 ReAct **之后**才由 toolTrace 推导 | `planAndPrefetch` **198–212** 先于 `agent().handle` **99**；weakIntent **104** 在 handle 之后 |
| 是否存在业务误标 CHITCHAT 路径？ | **是（标签层）**：只要本轮未实际调用 Tool（预拉空 + 模型未调 Tool），审计 intent 就会落成 CHITCHAT，**即使**问句含「体重」 | weakIntentFromTrace 空 trace → CHITCHAT（**470**） |
| DB intent 与 HealthIntentResult 关系？ | **无直接关系。** `c_ai_message.intent` / `c_ai_turn_audit.intent` ← Facade 传入的 `AssistantIntentEnum`（weakIntent） | Facade `finishAssistant(..., intent.name(), ...)` **453–457**；`saveAudit` → `audit.setIntent` **643**；`AssistantConversationService.finishAssistant` 写消息 intent |

**结论：** 现场 `intent=CHITCHAT` = **「本轮无 Tool 轨迹」的弱标签**，**不是**「Resolver 判定为闲聊」。不得据此推断 Resolver 未执行或模型输出了 CHITCHAT 字符串。

### I.2 Resolver / Planner / 预拉：代码路径 vs 本问句静态语义

**代码路径（agent 可用时）：**

```
PatientReActRunner.run (82–83)
  → runPlanner (92)
      → planAndPrefetch (96 → 198)
          → HealthIntentResolver.resolve (200)
          → HealthDataRequirementPlanner.plan (202–203)
          → 若 prefetchTools 非空 → prefetchByPlan → invokeDirect (205–206, 227–236)
          → 若 UNKNOWN + topicHint → prefetchLegacy (210–211)
      → buildEnvelope + appendPlanningSummary (97, 391, 416+)
      → agent().handle (99)  // AGENT_PLANNER
```

**对本问句「我今天记录的体重是多少？」的静态规则推演（与 E1/ARR 词表一致）：**

| 检查 | 静态结果 | 依据 |
| --- | --- | --- |
| `detectVitalTopics` | 含 WEIGHT | `HealthIntentResolver` 「体重」 |
| `looksCurrent` | **false**（「今天」≠「现在/当前」） | `looksCurrent` **217–224** |
| `looksTrend` | **false** | 无「变化/趋势」等 |
| 有主题无语义面 | **`HealthIntentKind.UNKNOWN`** + `clarificationRequired=true` | **91–96** |
| Planner | `intentKind==UNKNOWN` → **prefetchTools=[]** | `HealthDataRequirementPlanner.plan` **40–48** |
| prefetchByPlan | **不调用任何 Tool** | `planAndPrefetch` **205–208** 短路 |
| prefetchLegacy | 无 topicHint 时 **不走** | **210–211** |
| 模型 ReAct | 可调 Tool，但本日志 **toolCalls=0** | 现场 DEBUG |

### I.3 本次请求各阶段执行情况表

| 检查点 | 结果 | 证据级别 |
| --- | --- | --- |
| Resolver 是否调用 | **很可能是**（`runPlanner` 固定先 `planAndPrefetch`；且有 AGENT_PLANNER） | 代码静态 + 旁证；**无 Resolver 专用日志 → 运行时值 NOT VERIFIED** |
| Intent 识别结果 | 静态推演 **`UNKNOWN`**；运行时对象 **NOT VERIFIED** | 规则代码；无日志字段 |
| Planner 是否调用 | **很可能是**（同上） | 代码静态 |
| Requirement Plan | 静态推演 **空 prefetch / 空 requiredTools** | Planner **40–48** |
| 是否产生 getVitalTrends 需求 | **否（静态）** | UNKNOWN → 不写 TREND 需求 |
| prefetchByPlan 是否调用 | **否有效预拉**（列表为空则不 `invokeDirect`） | **205–208 / 228–230** |
| invokeDirect 是否调用 | **否**（与 `toolCalls=0`、无 SQL 一致） | 现场 DEBUG |
| Tool 是否真正执行 | **否** | 现场 DEBUG |
| AGENT_PLANNER 是否运行 | **是** | `plannerRequests=1`；`MODEL_REQUEST source=AGENT_PLANNER`；`TOOLS_PROVIDED` |
| 持久化 intent | **CHITCHAT** | 消息 + Turn Audit |
| 事实 slices | **[]** | 上下文 JSON |

### I.4 模型是否「直接生成了 CHITCHAT」

- 日志仅有 `finishReason=STOP`、`tokenOut=61`，**没有**模型原始文本 / 结构化 Planner 结果落库证据。  
- 代码上 CHITCHAT 来自 **weakIntentFromTrace**，与模型输出字符串无关。  
- **不得**根据 tokenOut 认定模型输出了 CHITCHAT。  
- 模型是否在正文里编造体重数字：**NOT VERIFIED**（未见 draft 原文）；但 `slices=[]` + 无 Tool → 任何数字均无法来自本轮成功 Contribution。

### I.5 Tool 指标统计口径

| 字段 | 统计位置 | 含义 |
| --- | --- | --- |
| `toolCalls` | `AgentExecutionContext` 计数；`close` 写出 **235**；由 `AgentToolInvoker` 在真实执行路径 `incrementToolCalls` | **实际执行**（含 DIRECT/MODEL）的 Tool 次数；本请求 **0** = 未执行 |
| `rejectedCalls` | 同 Context；Invoker `recordToolRejected` | 被拒次数 |
| `dedupeHits` | 同 Context；`recordToolDeduped` | SAME_TURN 命中 |
| `toolRounds` | Context 工具轮次计数 | 模型工具轮 |
| **`registrySize`** | `close`：**先** `REGISTRY.remove(executionId)`（**242**），**再** `fields.put("registrySize", REGISTRY.size())`（**243**） | **关闭当下，全局仍登记的其它 execution 数量**；**不是** `AgentToolRegistry` 已注册工具数 |

### I.6 `TOOLS_PROVIDED=4` 与 `registrySize=0`

| 现象 | 解释 |
| --- | --- |
| `TOOLS_PROVIDED count=4` tools=`listCapabilities,getServiceMode,getPlanAndGoals,getVitalTrends` | `AgentRuntimeToolProvider.provideTools`（**58–84**）按 **本执行** `ctx.allowedTools()` 暴露模型可见工具；说明 Tool **已注册且对本执行授权**，且 AGENT_PLANNER 在拉工具规格 |
| `registrySize=0` | 本执行 `close` 时已从 `AgentExecutionContext.REGISTRY` 移除自身；若当时无其它并行 execution，则为 **0**。**与「有没有 Tool 定义」无关** |
| 二者不矛盾 | 一个是「模型可见工具列表」；一个是「收尾时还剩几个 live execution」 |

### I.7 与 Phase 2-C.3 签收契约的符合性

| 契约预期（C.3） | 本次行为 | 判定 |
| --- | --- | --- |
| 进入 ReAct 前走 Resolver → Planner → 按 plan 串行预拉 | 代码路径如此；本问句 Planner 结果为空则**不应**预拉 | **符合**空计划不预拉 |
| UNKNOWN 不发明取数 | 「今天」不入 `looksCurrent` → UNKNOWN → 空 plan | **符合**已签收确定性规则（体验上可能过严，属产品/AD 议题） |
| 预拉失败 A6 分类 | 无预拉，不适用 | — |
| 不得用部分事实进 ReAct 硬答 | 无 Tool 事实；slices=[] | **符合** |
| 审计 intent=CHITCHAT | weakIntent 标签，**不是** C.3 HealthIntent 语义 | **不违反** C.3 规划契约；但**易误导**排障 |

**结论：未发现「实现绕过 C.3 规划器」的证据。** 零 Tool 主因是 **本问句在已签收词表下 Intent=UNKNOWN → 空预拉**，叠加 **模型未主动调 Tool**；不是 Registry 未注册，也不是 B-compat/Guard 在本请求中「挡下了已查到的 66」。

### I.8 两类问题必须分开

| 类型 | 内容 | 本 DEBUG 关系 |
| --- | --- | --- |
| **A. 本次执行路径** | 为何没预拉 / toolCalls=0 / CHITCHAT | **已解释**：UNKNOWN 空 plan + 模型未调 Tool；CHITCHAT=弱标签 |
| **B. Free 事实能力边界** | 无 `goal.*.current`；缺 delta；无按日事实 | **独立保留**；本请求因未跑 Tool，**尚未进入** Guard 对 latest/delta 的裁决 |

前序报告把 B 写成「本次一定查到 latest 后被 Guard 拒绝」——对 **本条 DEBUG** 不成立；对「若强制预拉或模型调用 getVitalTrends 之后」的假设路径仍可能成立（需另一次带 Tool 的日志验证）。

### I.9 已确认 / 待确认 / 证据不足

| 状态 | 项 |
| --- | --- |
| **已确认** | toolCalls=0；无 getVitalTrends 执行证据；AGENT_PLANNER 跑过且 TOOLS_PROVIDED=4；intent 持久化为 weakIntent CHITCHAT；registrySize 口径≠工具注册表；「今天+体重」静态规则 → HealthIntent UNKNOWN → 空预拉 |
| **待确认** | 该次 envelope 是否含 `clarificationRequired=true`（无日志）；模型正文是否编数字 |
| **NOT VERIFIED** | 运行时 `HealthIntentResult` 对象字段；Planner 模型原始 completion 文本；其它两条人工问句的同级 DEBUG |

### I.10 是否实现缺陷 / 最小建议 / 是否需 AD

| 问题 | 结论 |
| --- | --- |
| 是否违反 Phase 2-C.3？ | **否**（按已签收「有主题无问法面 → UNKNOWN、不预拉」） |
| 是否实现缺陷（相对契约）？ | **未证实缺陷**；审计 intent=CHITCHAT **易误导**，属可观测性/标签语义问题，非 C.3 违约 |
| 是否需要修复？ | **产品若要求「今天体重」应预拉/可答** → 需改 Resolver 词表或新增事实/Requirement → **需 AD**，不得 silently 放宽 Guard/B-compat |
| 局部 Bug 即可？ | **否**（针对「今天」映射）；可另开可观测性改进（记录 HealthIntentKind / prefetchTools 到审计）——仍需授权 |
| 是否涉及 AD？ | **若要支持「今天/某日体重」可规划可接地 → 是** |

### I.11 最终结论格式（本 DEBUG）

| 项 | 答案 |
| --- | --- |
| 本次是否执行 Resolver | **很可能是**（代码必经）；运行时对象 **NOT VERIFIED** |
| 本次是否执行 Requirement Planner | **很可能是**；结果静态为**空预拉** |
| 是否生成预拉计划（非空 Tool 列表） | **否**（静态）；与 toolCalls=0 一致 |
| 是否执行 getVitalTrends | **否** |
| CHITCHAT 真实来源 | `weakIntentFromTrace` 空 toolTrace → Facade/审计持久化；**非**模型输出、**非** HealthIntentKind |
| registrySize=0 真实含义 | close 后全局 live execution 余量；**不是**工具未注册 |
| 是否违反 Phase 2-C.3 | **否** |
| 是否需要修复 | 相对契约：**非必须**；相对产品体验：「今天」UNKNOWN **可能要 AD** |
| 是否涉及架构决策 AD | **产品要答「今天/某日体重」时：是** |

---

## J. 体重趋势方向表达失败核查

| 项 | 内容 |
| --- | --- |
| 已确认数据 | 2026-12-02 = 65 kg；2026-12-03 = 66 kg（人工测试） |
| 可答问句 | 「我最近一周体重有什么变化？」→ 能报 delta=1kg / latest=66 / points=2 |
| 失败问句 | ①「最近一周我的体重是增加了还是减少了？」②「我的体重近7日变化是1kg，这代表体重增加了还是减少了？」→ 均 P13 |
| 期望方向 | 增加 1kg（末 − 首 = 66 − 65） |

### J.1 趋势计算（数据层）

| 检查项 | 结论 | 证据 |
| --- | --- | --- |
| 首末排序 | `series`：DB DESC → `Collections.reverse` 升序；`fillScalar` 取 `pts.get(0)` 为首、`pts.get(size-1)` 为末 | `TrendSummaryService.series` **321–327**；`fillScalar` **250–251** |
| delta 公式 | `last.value().subtract(first.value())`，再 `setScale` HALF_UP | `fillScalar` **268–269** |
| 对本样本静态值 | **+1 kg**（66−65）；运行时对象 **NOT VERIFIED**（未连库复算该次请求） | 与单测同构：`TrendSummaryServiceTest.weight_twoPointsIn7DayWindow_computesDelta` **105–119**（示例为 −1.5） |
| 正负号 | **保留**在 `BigDecimal delta`；`signum()>0` → `DIR_UP`，`<0` → `DIR_DOWN`，`0` → `DIR_FLAT` | **268–272**；常量 `AssistantConstants.DIR_*` **47–50** |
| 单位/精度 | 体重走 `fillWeight` → `fillScalar(..., scale)`；`plain` 去尾零 | `AssistantNumbers.plain` **17–25** |
| 是否把 +1 格式成无符号 1 | **是（正数无 `+` 前缀）**：`plain(+1)` → `"1"`；负数仍为 `"-1"`。另有 `plainAbs` 专供「方向已由文字表达」场景 | `plain` **17–25**；`plainAbs` **28–30** |

**数据层结论：** 两点足够时能正确算出带符号 delta，并在 DTO 上设置 `direction=UP/DOWN/FLAT`。本样本静态应为 **delta=+1、direction=UP**。不是计算错误。

### J.2 Tool 输出与 Contribution

| 检查项 | 结果 | 证据 |
| --- | --- | --- |
| `trend.WEIGHT.delta` 原始写入值 | `AssistantNumbers.plain(c.getDelta())` → 正数 **`"1"`**（无 `+`），负数带 `-` | `AssistantContextBuilder.addTrends` **144–154** |
| 是否保留正负号语义 | **数值符号保留**（正无前缀、负有 `-`）；**不是**丢掉符号再另存方向字段 | 同上；对比 `plainAbs` 仅 Insight 文案用 |
| 是否进入成功 Contribution | **是（当 Tool 成功且 TREND 切片 OK）**：`getVitalTrends` 仅允许 `TREND` 切片进贡献 | `PatientAssistantTools.loadAndSummarize` **115–132**；`GroundingFallbackFacts.allowedSliceCodesForTool` **445**；`tryBuildContribution` **453+** |
| Contribution 是否有方向字段 | **否**。ContextBuilder **不**写入 `trend.*.direction` / `up` / `down` 类 factId | `addTrends` **106–185** 仅 latest / delta / points / stale |
| Insight 方向文案 | Insight 可用 `direction` 写「上升/下降」，但需 **点数 ≥ 3**；本样本仅 2 点 → **不生成**该 Insight。且 Insight **不进** getVitalTrends 贡献白名单 | `InsightRuleService` **350–368**；贡献白名单仅 `TREND`（**445**） |

**不得混淆：** 模型可见的 Tool 摘要字符串 ≠ 成功 Contribution。摘要截断上限每切片 12 条事实（`summarizeSlices` **186–188**），对本体重卡（latest+delta+points）**不会**截掉 delta。

### J.3 ContextBuilder → 模型可见性

| 问题 | 结论 |
| --- | --- |
| delta 如何进 factsheet | `addTrends` 在 `sufficient && delta!=null` 时写入 `trend.{METRIC}.delta`，label「…近7日变化」，value=`plain(delta)`（**144–154**） |
| 是否只展示数值、不展示方向 | **是**：无 direction 事实；正数显示为 `1` 而非「增加」 |
| delta=1kg 能否被模型看到 | **能**（摘要 `· 体重近7日变化：1kg`）；与「有什么变化」可答一致 |
| 摘要截断导致方向不可见？ | **否**（本卡事实数远小于 12）；且方向本就未映射为事实 |

### J.4 Requirement Resolver 与 Guard

对失败问句的 **ARR 静态分类**（`AnswerRequirementResolver.looksTrend` **76–80**）：

| 问句 | `looksTrend` | 最终 Requirement | 原因 |
| --- | --- | --- | --- |
| 「我最近一周体重有什么变化？」 | **true** | **TREND** | 命中「有什么变化」 |
| ①「最近一周…增加了还是减少了？」 | **false** | **UNKNOWN** | 有「最近」，但词表只要「变化/趋势/上升/下降」，**不含「增加/减少」**；「一周」≠「这一周」单独也不够 |
| ②「…近7日变化是1kg…增加了还是减少了？」 | **false** | **UNKNOWN** | 有「变化」，但窗口词只要「近7天/近七天/…」，**「近7日」不匹配** |

> 运行时 Facade 实测 requirement 枚举 **NOT VERIFIED**（无专用日志）；以上为确定性词表对问句原文的静态结果。

**Guard 对 TREND 允许字段（白名单）：** 仅 `trend.*.delta`（`isAllowedFactId` **262**）。  
**明确不允许：** `trend.*.latest`、DTO `direction`、Insight 文案、自创 direction fact。

**是否允许从 delta 正负号推导方向？**

- Guard **不做**方向极性校验（对比 STATUS 对「达标/未达标」有 `statusClaimsSupported`，**159–196**）。
- TREND 数字路径**故意**把 delta **绝对值**加入白名单，注释写明：「回答『下降了2kg』只出现绝对值」（**228–231**，`addAbsIfNumeric` **237–246**）。
- 因此：若 Requirement=**TREND**，草稿「增加了1kg / 下降了1kg」在**数字接地**上可通过；Guard **不验证**「增加」是否与 delta 符号一致。
- 若 Requirement=**UNKNOWN**：`groundingOkForRequirement` → `!containsBusinessNumber(text)`（**142–143**）；文中出现 `1`/`66` 等业务数字即失败。随后 soft prove：`canProveRequirementMatch` 对 **UNKNOWN 永不证明**（**83–84**）→ 跳过事实罗列 → **P13**（Facade `applyGroundingDegrade` **549–577**）。

**为何同一条 delta 数值问「有什么变化」能过、问「增加还是减少」却 P13？**

1. 前者 ARR=**TREND** → 允许引用 `trend.WEIGHT.delta`（及 abs）→ 「1kg」可接地。  
2. 后者 ARR=**UNKNOWN** → 禁止业务数字；模型通常会复述 1kg / 引用变化幅度 → Guard FAIL → soft prove 永不成立 → P13。  
3. **不是** delta 算错或 Contribution 丢失 delta；是 **Requirement 词表未覆盖方向问法**，叠加 **UNKNOWN 禁数字 + soft prove 禁 UNKNOWN**。

旁证（规划层，非 Guard）：`HealthIntentResolver.looksTrend`（**210–214**）对问句②因「变化」+「体重」可为 true（可预拉）；对问句①仍可能 UNKNOWN。即 **规划词表与 ARR 词表不一致**，但本次 P13 的直接闸门在 **Facade ARR + Guard**，不在 Planner。

### J.5 Prompt（2.3.0）方向规则现状

真源：`PatientAssistantSystemPrompt.java`，`VERSION="2.3.0"`（**12**），`TEXT`（**27–62**）。

| 规则 | 是否存在 |
| --- | --- |
| delta>0 → 增加 | **无** |
| delta<0 → 减少 | **无** |
| delta=0 → 基本持平 | **无**（Insight 服务层有「基本持平」文案，**未**写入 Prompt） |
| 不得把变化方向解释为因果 | **有部分**：13.7 禁止因果（**51**）；非「方向←delta」释义 |
| 方向结论须基于本轮成功 Contribution | **有一般性** 13.2 / 8（**38–46**）；**无** direction/delta 符号专用条款 |

**结论：Prompt 缺少「用 delta 符号表达增减」的组织规则；即便补上，在 ARR=UNKNOWN 且回答含数字时仍会被 Guard/P13 挡住，故 Prompt 单独不够。**

### J.6 必须结论清单

| # | 问题 | 答案 |
| --- | --- | --- |
| 1 | 数据层是否算出 +1kg？ | **静态是**（66−65）；DTO 亦设 `DIR_UP`。运行时该次请求 **NOT VERIFIED** |
| 2 | Tool/事实 value 是否保留正负号？ | **数值符号保留**（正→`"1"`，负→`"-1"`）；无 `+` 前缀；**无**独立 direction 事实 |
| 3 | Contribution 是否含可接地 delta？ | **是**（Tool 成功时 `trend.WEIGHT.delta`）；**不含** direction 字段 |
| 4 | ContextBuilder 是否把符号传给模型？ | **传数值**（正数无 `+`）；模型可见 `1kg`，**不可见** `UP/增加` 事实 |
| 5 | Resolver 对「增加还是减少」如何分类？ | ARR 静态 → **UNKNOWN**（词表无「增加/减少」；「近7日」≠「近7天」） |
| 6 | Guard 是否允许按 delta 符号答方向？ | **无极性校验**；TREND 仅数字白名单（含 abs）。UNKNOWN **禁止**业务数字 → 典型方向答法触发 FAIL |
| 7 | 失败直接原因 | **ARR 将方向问句判为 UNKNOWN** → 含数字的方向回答 Guard FAIL → soft prove 对 UNKNOWN 永不成立 → **P13** |
| 8 | 问题归属 | **Requirement（ARR 词表）为主**；次要：**事实映射未暴露 direction**；**Prompt 缺方向释义**。**不是**数据计算错误 |
| 9 | 最小修复落点 | **优先 ARR `looksTrend` 词表**（覆盖「增加/减少」「近7日/一周」等），使问句进 **TREND**，复用既有 abs(delta) 数字闸；可选再补 `trend.*.direction` 事实 + 极性校验 / Prompt 符号释义。**均触及已签收 ARR/事实契约 → 需 AD 授权，本轮不改** |

### J.7 与「有 delta 就能答方向」的错觉

Guard 注释已假设 TREND 回答可写「下降了2kg」（**228**），说明**产品意图上**方向措辞在 TREND 下是被数字闸门容忍的。  
当前缺口是：**方向问法进不了 TREND Requirement**，不是 delta 丢失。

附带风险（若只扩 ARR 不补极性）：模型可在 delta=+1 时误写「减少了1kg」，Guard 仍可能放行（abs 匹配）。若产品要求方向必须与符号一致，需另开 **Guard 极性**（类似 STATUS），属更大 AD。

### J.8 最终交付摘要

| 项 | 内容 |
| --- | --- |
| 数据计算结果 | 静态 **delta=+1 kg，direction=UP** |
| delta 正负号传递链 | DTO 有符号 → fact value `plain`（正无`+`）→ Contribution/摘要可见数值 → **无 direction fact** |
| Requirement 识别 | 方向问句静态 **UNKNOWN**；对照「有什么变化」= **TREND** |
| Guard 允许范围 | TREND：仅 `trend.*.delta` 数字（+abs）；UNKNOWN：无业务数字；soft prove：UNKNOWN=永不 |
| Prompt 方向规则 | **缺失** delta 符号释义 |
| 直接根因 | ARR 词表未覆盖「增加/减少」方向问法 → UNKNOWN + 数字 → P13 |
| 最小修复建议 | 授权后扩展 ARR TREND 词表（及可选 direction 事实/极性/Prompt） |
| 是否需要 AD | **是**（改 ARR / 事实模型 / Guard 极性 / Prompt 均属已签收面） |
| 文件变更清单 | **仅** `docs/agent/HEALIX_WEIGHT_QUERY_FAILURE_INVESTIGATION.md`（新增 §J；§K 为后续授权修复） |
| 生产/测试/Prompt/契约修改数 | **均为 0**（§J 只读轮） |

---

## K. 体重趋势方向识别最小修复记录（已授权实施）

| 项 | 内容 |
| --- | --- |
| 授权范围 | ARR `looksTrend` 词表扩展 + Prompt 升级方向释义 + 测试；**未**改 Guard / soft prove / ContextBuilder / TrendSummary / Resolver·Planner·Runner |
| 修改原因 | 方向性趋势问句（增加/减少等）未被 ARR 识别为 TREND → UNKNOWN → 禁数字 → P13 |
| 修改前 | 「最近一周…增加了还是减少了？」等 → `AnswerRequirement.UNKNOWN` |
| 修改后 | 明确方向/增减问法（绑身体重等指标语境）→ `AnswerRequirement.TREND` |
| Guard | **未改**；TREND 仍仅 `trend.*.delta`（含 abs）数字接地 |
| 其它 Requirement | CURRENT_VALUE / GOAL_* / STATUS 语义保留；目标类含「减重」时 `looksTrend` 主动让路 |

### K.1 实际修改文件

| 文件 | 变更 |
| --- | --- |
| `AnswerRequirementResolver.java` | `looksTrend`：补近7日/一周窗口；方向二选一短语；变重/变轻/增重/减重（窗口或问法线索）；增加/减少/上升… + 体重等指标 |
| `PatientAssistantSystemPrompt.java` | `VERSION` **2.3.0 → 2.4.0**；新增 **13.18** 趋势方向（delta 符号释义、禁因果/诊断、无 delta 走既有 P13） |
| `AnswerRequirementResolverTest.java` | 方向问法 + 不误伤目标/当前值/泛增加 |
| `PatientAssistantSystemPromptSourceTest.java` | 版本 2.4.0、13.18 金标 |
| `WeightTrendDirectionAcceptanceTest.java` | **新增**：ARR→Guard→Facade（±1/0、无 delta→P13、未接地、UNKNOWN 仍拒数字） |
| `PatientPhaseE2CompoundBusinessAcceptanceTest.java` | Prompt 版本断言同步 2.4.0 |
| 本报告 | §K |

### K.2 测试结果

| 套件 | 结果 |
| --- | --- |
| `AnswerRequirementResolverTest` | 9 passed |
| `PatientAssistantSystemPromptSourceTest` | 28 passed（含新 13.18） |
| `WeightTrendDirectionAcceptanceTest` | 9 passed |
| `AssistantReplyGuardRequirementTest` | 23 passed |
| `PatientPhaseE1WeightBusinessAcceptanceTest` | 9 passed |
| `PatientPhaseE2CompoundBusinessAcceptanceTest` | 6 passed |
| **合计（本批相关）** | **84 passed / 0 failed** |
| BUILD | `mvn -pl health-agent -am test -Dtest=…` → **SUCCESS** |

### K.3 冻结契约核查

| 项 | 结果 |
| --- | --- |
| Phase 1 Runtime | **未改** |
| Guard / Theme / soft prove / P13 | **未改** |
| ContextBuilder / EvidenceFact / Contribution / TrendSummary / getVitalTrends | **未改** |
| HealthIntentResolver / Planner / Runner / Invoker | **未改** |
| B-compat / ARR 其它 Requirement 语义 | **未改**（仅扩展 TREND 词表） |
| Prompt Hash Scheme | 仍为 `SYSTEM_PROMPT_V1`，对 TEXT 全文 SHA-256 |
| 未新增 direction 事实字段 | **是** |

### K.4 WARNING / 未解决

1. Guard **仍不校验**「增加/减少」与 delta 符号极性一致性（delta=+1 误写「减少了1kg」数字闸仍可能放行）——本批禁止改 Guard；Prompt 13.18 为软约束。  
2. ~~HealthIntentResolver 词表与 ARR 不一致~~ → **已由模型统一理解重构消除**（见 §L）。  
3. 真实 LLM 是否稳定按 13.18 组织增减措辞：**未**用线上模型证明。  

---

## L. 模型驱动统一理解重构记录（用户授权直接实施）

| 项 | 内容 |
| --- | --- |
| 授权 | 删除旧关键词 ARR / Intent Resolver；不做双轨；Planner 与 ARR 共享同一 `HealthUnderstanding` |
| 旧链路 | `HealthIntentResolver`（关键词）→ Planner；Facade 另调 `AnswerRequirementResolver.resolve(String)`（关键词）→ 可分叉 |
| 新链路 | `HealthUnderstandingService`（本轮 1 次 LLM JSON）→ `turn.understanding` → Planner + `AnswerRequirementResolver.resolve(understanding)` → `RunResult.answerRequirement` → Facade Guard |
| 删除 | `HealthIntentResolver.java` 全文；ARR `looksTrend/looksCurrent/...` 关键词实现 |
| 新增 | `HealthUnderstanding*`、`HealthTimeRange`、`HealthFacet.DIRECTION/STATUS`、理解专用 Prompt `1.0.0` |
| Guard / Runtime / A6 / P13 / B-compat | **未改** |
| 模型调用 | 理解 1 次（`LlmClient` scene=`health-understanding`）+ 既有 ReAct Planner；失败 → UNKNOWN，**无**关键词回退 |
| 测试 | 理解 Parser/Service/Prompt + Planner/ARR/C3/E1/E2/E4/方向/Guard 相关 **161 passed**（指定套件） |
| WARNING | 真实模型遵从率 NOT VERIFIED；理解占用 nested LLM 软预算；复合问句 ARR 仍投影 UNKNOWN（保持数字不可交叉放行） |

---

## M. 近7日体重趋势「时效/文案自相矛盾」只读排查（适配模型统一理解架构）

| 项 | 内容 |
| --- | --- |
| 问句 | 「最近一周我的体重是增加了还是减少了？」 |
| 用户称记录 | 2026-11-25=66；2026-12-02=65；2026-12-03=66 |
| 用户见回答 | 近7天变化 **+1kg**，同时又说 **近7天没有新记录**、最近一次为 **11月25日** |
| 架构前提 | 已删除关键词 Intent/ARR；本轮以 `HealthUnderstanding` → Planner → Tool → Contribution → Guard 为准 |
| 本轮约束 | **只读**；未连生产库；无该次请求 runtime 日志 → 若干项 **NOT VERIFIED** |

### M.1 新架构真实调用链（代码）

```
PatientReActRunner.planAndPrefetch
  → HealthUnderstandingService.understand   // 本轮 1 次 LLM JSON
  → turn.setUnderstanding(u)
  → HealthDataRequirementPlanner.plan(u, inCare)
  → prefetchByPlan → AgentToolInvoker.invokeDirect("getVitalTrends")  // 若规划含之
PatientAssistantTools.getVitalTrends
  → contextBuilder.build(..., STATUS)  // 含 TREND + INSIGHT + PROFILE 等切片
  → tryBuildContribution(allowed=TREND only)
  → summarizeSlices(TREND, INSIGHT, PROFILE)  // 模型可见摘要含 INSIGHT
Facade
  → requirement = RunResult.answerRequirement  // 自同一 understanding 投影
  → AssistantReplyGuard.validate(..., requirement, contributions)
```

证据：`PatientReActRunner.planAndPrefetch` **213–224**；`PatientAssistantTools.getVitalTrends` **71–72**；`GroundingFallbackFacts.allowedSliceCodesForTool` **445**（仅 TREND）；`PatientAssistantFacade` 使用 `react.answerRequirement()`。

### M.2 HealthUnderstanding（本请求）

| 字段 | 结果 |
| --- | --- |
| 运行时对象 | **NOT VERIFIED**（无该次请求的 `HEALTH_UNDERSTANDING` 日志 / 审计落库） |
| 静态期望（问句语义） | topics⊇WEIGHT；facets⊇DIRECTION/TREND；answerRequirements=[TREND]；timeRange≈RECENT_7_DAYS；clarificationRequired=false |
| Prompt | `HealthUnderstandingPrompt.VERSION=1.0.0`；与回答 Prompt 分离 |

**不能**用旧关键词 ARR 解释本问题。若理解失败会落 UNKNOWN → 通常难输出已接地的 +1kg；本次已输出 +1kg，旁证更可能理解/规划走到了 TREND 取数。

### M.3 Planner / Tool 执行

| 检查 | 静态结论 | 证据级别 |
| --- | --- | --- |
| 是否消费同一 `HealthUnderstanding` | **是**（代码路径） | `planAndPrefetch` **215–221** |
| WEIGHT+TREND/DIRECTION → `getVitalTrends` | **是** | `HealthDataRequirementPlanner` TREND/DIRECTION 分支 |
| Free 不预拉 plan | **是**（与趋势无关） | Planner Free 剔除 `getPlanAndGoals` |
| 本请求是否实际 invoke getVitalTrends | **很可能是**（回答含 +1kg 且需 delta 接地） | 运行时 **NOT VERIFIED** |

### M.4 TrendSummaryService：窗口与计算（以「今天=2026-12-03 Asia/Shanghai」为例）

窗口（`summarize` **66–69**）：

- `from` = `today.minusDays(6).atStartOfDay()` → **2026-11-27 00:00:00**
- `to` = 当日末 → **2026-12-03 23:59:59**

| 用户称记录 | 是否落入窗 | 说明 |
| --- | --- | --- |
| 11-25 66kg | **否** | 早于 11-27 |
| 12-02 65kg | **是**（若 recorded_at 有效且归属正确） | |
| 12-03 66kg | **是** | |

`fillWeight`（**89–99**）：

1. `series(WEIGHT, from, to)` → 升序点列  
2. `fillScalar`：≥2 点 → `delta=last−first`，`latest=last`，`stale=isStale(last, now)`（**14 天**阈值，`AssistantConstants.STALE_AFTER_DAYS`）  
3. **仅当窗内 pts 为空** 才 `fillLatestOverall`（全量最近一条，可把 11-25 填进 latest，且 **无 delta**）

**若 12-02/12-03 均有效入窗：**

| 量 | 预期 |
| --- | --- |
| points | 2 |
| delta | **+1**（66−65） |
| latest / latestAt | **66 / 2026-12-03** |
| stale | **false**（距今 &lt;14 天） |
| 是否该说「近7天没有新记录」 | **否**（点数≥2；且 `addSparse` 在 pointCount&gt;1 时直接 return） |

三条记录是否真实存在于该 peopleId、recorded_at 时区是否踩窗：**未连库 → NOT VERIFIED**。

### M.5 「+1kg」与「11月25日 / 近7天没有新记录」如何能同时出现

**关键机制（代码可证）：**

1. **TREND 切片**（本轮计算）可正确给出 `trend.WEIGHT.delta=1` + `latest`（12-03）+ `points=2`。  
2. **INSIGHT 切片**来自 `insightQueryService.listInsights(..., "NEW,ACTIVE", 5)`（`AssistantContextBuilder.addInsights` **187–211**），读的是**已持久化**的 `c_ai_insight`，不是本轮 TrendCard 的即时文案。  
3. `InsightRuleService.addSparse`（**490–530**）在 **窗内点数≤1** 时生成：  
   `「近 7 天没有新的体重记录，上一次是 M月d日，…」`（`MD=M月d日`，**53**）。  
   窗空 + `fillLatestOverall(11-25)` 时，文案即为 **「…上一次是 11月25日」**。  
4. Sparse 的 `validUntil = now.plusHours(24)`（**522**）；`listInsights` 在有效期内仍返回 NEW/ACTIVE（`InsightQueryService` **52–58** + mapper `valid_until > now`）。  
5. **点数升到 ≥2 后，`addSparse` 不再产出候选**（**497**），但**不会主动作废**仍在有效期内的旧 sparse 洞察。  
6. `getVitalTrends` 摘要：`summarizeSlices(..., "TREND","INSIGHT","PROFILE")`（**72**）→ 模型**同时看到**新 TREND 事实与旧 INSIGHT 文案。  
7. Contribution **只收录 TREND**（**445**）→ Guard 只接地 `trend.*.delta` 等；**INSIGHT 文案不进 Contribution**，却仍在 Tool 返回字符串里。  
8. Guard 对「11月25日」中的数字走日期片段跳过（`isDateFragment` 认「月」「日」），**不会**因 11/25 拒答；`+1` 可由 delta 放行 → 矛盾回答可通过 Guard。

因此用户所见自相矛盾，**最吻合**的代码解释是：

| 说法 | 更可能来源 |
| --- | --- |
| 近7天 +1kg | 本轮 TREND `trend.WEIGHT.delta`（Contribution 可接地） |
| 近7天没有新记录 + 11月25日 | **过期前仍 ACTIVE 的 METRIC_SPARSE 洞察**（经 Tool 摘要 INSIGHT 注入模型） |
| 归类（模型输出来源） | **B/C 部分**：Contribution 不含洞察日期；**主要 D 不适用**（若 TREND latest 已是 12-03）；**H 次要**（recentHistory 未证）；**I**：模型未遵守「INSIGHT≠已接地事实」（Prompt 13.2）；综合 **J** |

单次请求的 Tool 原始 JSON / factsheet 快照 / understanding：**NOT VERIFIED**。

### M.6 Contribution / ContextBuilder / Guard

| 检查 | 结论 |
| --- | --- |
| `trend.WEIGHT.delta` | 来自本轮 TrendCard；可进 Contribution |
| `trend.WEIGHT.latest` + observedAt | ContextBuilder **135–176** 写入；进 TREND 贡献；摘要带 `toLocalDate()` |
| `trend.WEIGHT.points` | 写入 TREND；进贡献 |
| `stale` 事实 | 仅 `c.isStale()` 时写入（**167–176**）；12-03 latest 预期不 stale |
| latestAt 独立 factId | **无**；日期挂在 latest 的 `observedAt` |
| INSIGHT | 进 sheet / Tool 摘要；**不进** getVitalTrends Contribution |
| `answerRequirement` | 应来自同一 understanding 投影；运行时值 **NOT VERIFIED** |
| Guard 与 +1kg | 与「已输出 +1kg」一致：TREND + delta 贡献即可放行；**不是**本次矛盾的主因 |

### M.7 根因分类

**J（多环节）**，主因：

1. **G / 工具摘要组装**：`getVitalTrends` 把 **INSIGHT** 拼进模型可见摘要，而接地只认 TREND Contribution。  
2. **洞察生命周期**：`METRIC_SPARSE` 在数据变充足后**不失效**，有效期内继续污染回答。  
3. **I**：模型把洞察叙述当作近7日事实，与 TREND delta 并列输出。  

非主因（在「12-02/12-03 已入窗」假设下）：TrendSummary **delta 公式本身**；旧关键词 ARR（已删除）。  
数据库是否缺 12-02/12-03：**NOT VERIFIED**（若缺，则退化为窗空 + fillLatestOverall(11-25) **且通常无 delta**，与「已答 +1kg」更难同时成立，故优先采信「TREND 新、INSIGHT 旧」叙事）。

### M.8 最小修复建议（不实施，仅建议）

1. **优先**：`getVitalTrends` 的 `summarizeSlices` **不要注入 INSIGHT**（或仅注入与本轮 TREND 不冲突的洞察）；保持 Contribution 口径。  
2. 或：数据变充足时 **作废/替换** 同指标 `METRIC_SPARSE` 洞察（点数&gt;1 时 expire）。  
3. 加强回答 Prompt：禁止在已有 `trend.*.delta/points` 时复述「近7天没有新记录」类洞察。  
4. **不要**放宽 Guard；**不要**恢复关键词 ARR。

均需另开授权；本轮修改数=0。

### M.9 交付清单

| 项 | 结果 |
| --- | --- |
| 新架构调用链 | 见 M.1 |
| HealthUnderstanding 实测 | **NOT VERIFIED**（静态期望 TREND） |
| Planner | 静态应规划 getVitalTrends |
| Tool / DB 三条记录 | 计算规则见 M.4；落库核验 **NOT VERIFIED** |
| points/delta/latestAt/stale | 同卡一致规则见 M.4；矛盾来自 **跨切片 INSIGHT**（M.5） |
| Contribution vs 摘要 | TREND 接地 vs INSIGHT 仅摘要可见 |
| Guard | 允许矛盾答过闸；非根因 |
| 根因 | **J**（洞察污染 + 摘要含 INSIGHT + 模型混用） |
| 生产/测试/Prompt/契约修改 | **0** |
| 本轮交付 | 仅追加本报告 **§M** |

---

## N. §M 最终只读核验（数据库 + 运行时 audit + METRIC_SPARSE）

| 项 | 内容 |
| --- | --- |
| 核验时间 | 2026-12-03（本地 `healix` 库只读） |
| 就诊人 | `people_id=FHLLFWPBLKXY9KMCI80J1MVBW52S072N`（display_name=**王丽**） |
| 租户 | `tenant_id=SVKISVIUB8BSDZXTE7IDFQW30FESIB58` |
| 目标问句 | 「最近一周我的体重是增加了还是减少了？」 |
| 目标 audit | `c_ai_turn_audit.id=GRMKORLYWZOK0JJEFPS7QEZ3GKQLEG52`（`gmt_created=2026-12-03 18:23:31`） |
| 约束 | **只读**；未改生产代码 / ARR / Understanding / Planner / Guard / Prompt |

### N.1 数据库体重记录核验

查询：`vital_record`，`metric_type='WEIGHT'`，`people_id` 如上，含软删检查。

| recorded_at（库内） | value | unit | source | is_deleted | id | gmt_created |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-11-25 16:33:00 | **65.0000** | kg | SELF | 0 | `3CMEJER3J2LCA49OUC9G718ADZB3QK0L` | 2026-11-25 16:33:46 |
| 2026-12-02 17:34:00 | **65.0000** | kg | SELF | 0 | `V4MKNUILFYUHJ5JT08J4Z155P5HJJ9R6` | **2026-12-03 17:35:13**（补记/回填） |
| 2026-12-03 17:07:00 | **66.0000** | kg | SELF | 0 | `UNMKNBWISXHEFQ71G4PSMQZSLK1M194E` | 2026-12-03 17:08:03 |

对照用户口述（§M：11-25=66 / 12-02=65 / 12-03=66）：

| 日期 | 用户口述 | **库内实测** |
| --- | --- | --- |
| 11-25 | 66kg | **65kg**（不一致） |
| 12-02 | 65kg | **65kg**（一致） |
| 12-03 | 66kg | **66kg**（一致） |

过滤 / 排序（与趋势共用观测层）：

- `VitalRecordMapper` / `MetricService.listForPatient`：`is_deleted=0`；窗内 `recorded_at ∈ [from, to]`；默认 **DESC**，`TrendSummaryService.series` 再 **reverse → 升序**。
- 以 2026-12-03 Asia/Shanghai 计，7 日窗 = **[2026-11-27 00:00:00, 2026-12-03 23:59:59]**。
- **窗内原始结果（升序）：** 12-02 65 → 12-03 66（**2 点**）；11-25 **不在窗内**。
- **计算预期（与 audit TREND 一致）：** `points=2`，`delta=66−65=+1`，`latest=66`，`latestAt=2026-12-03T17:07:00`，`stale=false`（&lt;14 天）。

结论：**DB 侧 12-02/12-03 有效且入窗；TrendSummary 公式可解释 +1kg。11-25 不是「最近一次」体重。**

### N.2 本轮真实运行时数据链路（以 turn audit 为准）

| 环节 | 结果 | 证据级别 |
| --- | --- | --- |
| 用户消息 | 「最近一周我的体重是增加了还是减少了？」`c_ai_message` `5UMKORKZER27ZBY4VTX8ZN6N4G78SCML` @ 18:23:28 | **已证实** |
| 助手终答 | 含「+1kg…增加了」+「近7天没有新的体重记录…11月25日」；`safety_action=NONE`；`prompt_version=2.4.0`；`intent=STATUS` | **已证实**（audit `GRMKORLY…`） |
| `HealthUnderstanding` 对象字段 | **NOT VERIFIED**（仅 `AgentExecutionLog.info("HEALTH_UNDERSTANDING")`；本机无该次应用日志落库；`context_json` **无** understanding / plan 键） | NOT VERIFIED |
| Planner 计划对象 | **NOT VERIFIED**（同上）；旁证：本轮 `context_json` 已含 TREND 体重事实且 `intent=STATUS`（weakIntent 非空 Tool 轨迹口径）→ **极可能**已执行 `getVitalTrends` | 旁证 |
| Tool 原始返回字符串 | **NOT VERIFIED**（`agent_interaction_log` 该 people **0 行**；`agent_message` 无同期 `getVitalTrends` 行） | NOT VERIFIED |
| ContextBuilder → 模型可见 factsheet | **已证实**（见下表，来自 audit `context_json.slices`） | **已证实** |
| TREND Contribution 独立对象 | **NOT VERIFIED**（未持久化 contribution 表）；旁证：`safety_action=NONE` 且终答含数字 `1`/`+1` → Guard 必见到成功 TREND 贡献中的 `trend.WEIGHT.delta` | 旁证 |
| Guard | **未降级**（`NONE`）；draft≈final，矛盾文案**未被** Guard 挡下 | **已证实** |

#### N.2.1 该轮 `context_json` 中与体重相关的事实（已证实）

**TREND（正确、与 DB 一致）：**

| factId | value | observedAt / 备注 |
| --- | --- | --- |
| `trend.WEIGHT.latest` | `66` | `2026-12-03T17:07:00`；sourceId=`UNMKNBWISXHEFQ71G4PSMQZSLK1M194E` |
| `trend.WEIGHT.delta` | `1` | 无符号；模型写成 +1 / 增加 |
| `trend.WEIGHT.points` | `2` | |
| （无）`trend.WEIGHT.stale` | — | 本轮未写入 stale 事实（与非 stale 一致） |

**INSIGHT（过时 METRIC_SPARSE，与 TREND 矛盾）：**

| factId | label | value | sourceId |
| --- | --- | --- | --- |
| `insight.2` | 记录一下体重 | **「近 7 天没有新的体重记录，上一次是 11月25日，记一次就能继续看变化。」** | `7CMKN0DZFE38PCEU5OZAX8VP6X64RWGN` |

同时还有血压 sparse `insight.1`（无关本题）。

**归类（错误「11月25日 / 近7天无新记录」来源）：**

- **A** Tool 返回了 11-25 作为 TREND latest？ → **否**（TREND latest 为 12-03 66）。
- **B** Contribution 丢了 12-02/12-03？ → **否**（points=2、delta=1、latest=66 均在 sheet）。
- **C** ContextBuilder 覆盖新数据？ → **否**（TREND 正确）；**但是** ContextBuilder **同时注入了 INSIGHT**。
- **D** recentHistory？ → **NOT VERIFIED**（audit 未存 history）；非必需，因 INSIGHT 已足够解释。
- **E** 模型无依据自造？ → **否**；文案与 `insight.2` / `c_ai_insight.display_text` **逐字同源**。
- → **已证实：模型复述了仍 ACTIVE 的 METRIC_SPARSE，并与 TREND delta 并列输出。**

### N.3 METRIC_SPARSE 生命周期核验

| 检查点 | 结果 |
| --- | --- |
| 生成位置 | `InsightRuleService.addSparse`（约 **490–530**）；规则码 `METRIC_SPARSE` |
| 生成条件 | `pointCount <= 1` 才候选；`pointCount==0` 且有 overall latest → 「近 7 天没有新的…上一次是 M月d日…」 |
| `validUntil` | `now.plusHours(24)`（sparse **522**） |
| ACTIVE 判定 | 写入 `status=NEW/ACTIVE`；读取 `listInsights("NEW,ACTIVE")` → `listFeed`：`status IN (...)` **且** `valid_until > now`（`AiInsightMapper.xml` **27–38**）；到期由 `expireDue` 标 EXPIRED |
| 本条洞察 | id=`7CMKN0DZFE38PCEU5OZAX8VP6X64RWGN`；**gmt_created=2026-12-03 16:51:15**；文案含 11月25日；evidence `weight.count=0`，`observedAt=2026-11-25T16:33:00`；**valid_until=2026-12-04 16:51:15**；核验时仍 **ACTIVE + STILL_VALID** |
| 与新记录时序 | sparse **16:51** → 之后才写入 12-03 体重（17:08）与回填 12-02（17:35）→ 问句 **18:23** |
| 新记录后应否失效 | **产品期望：应失效**（点数已 ≥2）；**代码现实：不会**——`addSparse` 仅停止**新产**候选，**不** expire 同指标旧 sparse |
| 为何仍进模型上下文 | `AssistantContextBuilder.addInsights` 读 feed → sheet INSIGHT；`getVitalTrends` `summarizeSlices(..., TREND, INSIGHT, PROFILE)` 把洞察文本塞进 Tool 摘要；Contribution **只允许 TREND**，故 Guard 不校验洞察日期 |

### N.4 已证实根因

**J（多环节），主因已用 DB + audit 钉死：**

1. **TREND 计算正确**（窗内 65→66，delta=1，latest=12-03）。  
2. **METRIC_SPARSE 在数据变充足后未失效**，在 `validUntil` 内仍 ACTIVE。  
3. **ContextBuilder / getVitalTrends 将过时 INSIGHT 与正确 TREND 一并注入模型可见上下文。**  
4. **模型混用两切片**；Guard 因数字可被 TREND delta 接地且日期片段跳过，**放行矛盾回答**（非主因，但放大了体验事故）。

非根因（本轮已否）：DB 缺 12-02/12-03；TrendSummary delta 算错；Contribution 丢失新点；旧关键词 ARR。

### N.5 尚未证实事项（明确 NOT VERIFIED）

| 项 | 说明 |
| --- | --- |
| `HealthUnderstanding` 本轮 JSON 字段全集 | 无应用日志 / audit 未存 |
| `HealthDataRequirementPlanner` 本轮 `prefetchTools` 列表对象 | 同上；仅旁证 Tool 已执行 |
| `getVitalTrends` 原始摘要字符串 | 无 Tool 原文落库 |
| `ToolCallFactContribution` 序列化副本 | 未持久化 |
| `recentHistory` 是否另含 11-25 | audit 未存 |
| Understanding Prompt 解析校验中间态 | 仅有代码路径日志设计，无本机日志文件 |

### N.6 最小生产修复建议（不实施）

1. **优先（最小面）**：`PatientAssistantTools.getVitalTrends` 的 `summarizeSlices` **去掉 `INSIGHT`**（或与本轮 TREND 冲突的 sparse 不得进入摘要）。Contribution 已只认 TREND，摘要对齐即可消掉本事故主通道。  
2. **生命周期**：新体重使窗内 `pointCount>1` 时，**expire** 同 `people_id`+指标的 ACTIVE `METRIC_SPARSE`。  
3. （可选）回答 Prompt 禁止在已有 `trend.WEIGHT.points≥2` 时复述「近7天没有新记录」。  
4. **禁止**：放宽 Guard；恢复关键词 ARR；双轨理解。

### N.7 修改面与副作用核查

| 项 | 结果 |
| --- | --- |
| 本轮生产代码修改 | **0** |
| 测试 / Prompt / 契约 / DB 数据修改 | **0** |
| 仅更新文档 | `docs/agent/HEALIX_WEIGHT_QUERY_FAILURE_INVESTIGATION.md` 追加 **§N** |
| 副作用 | 无（只读查询） |

**验收结论：** §M 假设的「TREND 新 + INSIGHT 旧 sparse 污染」路径，已由 **vital_record + c_ai_insight + c_ai_turn_audit.context_json** 证实；Understanding/Planner/Tool 原文对象仍缺日志，但不阻塞根因判定。

---

## O. 生产最小修复（已实施）

| 项 | 内容 |
| --- | --- |
| 授权依据 | §N.6 + 人工确认实施 |
| 范围 | 仅体重时效矛盾主通道；不放宽 Guard；不恢复关键词 ARR |

### O.1 变更

1. `PatientAssistantTools.getVitalTrends`：`summarizeSlices` **去掉 `INSIGHT`**，仅 `TREND`+`PROFILE`（与 Contribution 白名单对齐）。  
2. `InsightRuleService.expireSupersededSparse`：窗内 `pointCount>1` 时 expire 同指标 ACTIVE/NEW `METRIC_SPARSE`；由 `InsightQueryService.listInsights` 在 feed 前调用。  
3. 单测：`PatientAssistantToolsContributionTest#getVitalTrends_summaryOmitsInsightSlice`；`InsightRuleServiceSparseExpireTest`。

### O.2 未改

ARR / HealthUnderstanding / Planner / Guard / Prompt / Runtime 冻结契约 / 数据库存量行（下次 listInsights 自动 expire）。

---

## P. Prompt 回答质量定向修复验收（2.5.0）

| 项 | 内容 |
| --- | --- |
| 授权 | 用户授权仅改 System Prompt + 对应测试 + 验收记录 |
| Prompt 版本 | **2.4.0 → 2.5.0** |
| HASH_SCHEME | 仍为 `SYSTEM_PROMPT_V1`；Hash 仅对 `PatientAssistantSystemPrompt.TEXT` |
| 真实模型遵从率 | **NOT VERIFIED**（静态金标 ≠ 真人会话验收） |

### P.1 规则增量（摘要）

| 点 | 规则落点 |
| --- | --- |
| 有 delta 必须说清增加/减少/持平，禁止只报绝对值 | 13.18 |
| 趋势 vs 当前值；窗口内 latest 不得称较早；无 stale 不得擅自过期话术 | 13.2、13.9 |
| 普通数据/趋势回答禁止机械用药/医疗免责套话；生活方式建议仍可标处方边界 | 规则 9、13.6 |
| 「那血压呢？」继续澄清指标与问法，不继承上轮 | 13.12 |

### P.2 修改文件

- `PatientAssistantSystemPrompt.java`
- `PatientAssistantSystemPromptSourceTest.java`（含 2.5.0 质量金标）
- `PatientPhaseE2CompoundBusinessAcceptanceTest.java`（版本断言）
- `WeightTrendDirectionAcceptanceTest.java`（mock promptVersion）
- 本报告 §P

### P.3 未改（禁区）

HealthUnderstanding / Planner / ARR / Guard / SafetyValidator / Tool / Contribution / ContextBuilder / METRIC_SPARSE 生命周期 / Runtime FROZEN / 关键词双轨。

### P.4 测试

本地已通过：

`mvn -pl health-agent -am test -Dtest=PatientAssistantSystemPromptSourceTest,WeightTrendDirectionAcceptanceTest,PatientPhaseE2CompoundBusinessAcceptanceTest`

（exit 0）

剩余限制：真实模型对 2.5.0 的遵从率 **NOT VERIFIED**，需人工复测签收。

---

## Q. TREND GROUNDING_FALLBACK 方向丢失修复（已实施）

| 项 | 内容 |
| --- | --- |
| 授权 | 用户定向生产修复；**不**放宽 Guard TREND 接地；**不**改 Prompt 2.5.0 |
| 根因 | draft 含 `latest` → TREND Guard 失败 → `GroundingFallbackFacts.format` 无符号罗列「变化：1kg」 |
| 验收结论 | 核心场景 **PASS** |
| 最终状态 | **SIGNED_WITH_WARNINGS** |
| WARNING | 其他真实模型场景的遵从率尚未全面验证（**NOT VERIFIED**） |

### Q.1 修改文件与原因

| 文件 | 原因 |
| --- | --- |
| `AssistantNumbers.java` | 新增 `plainSigned`：正数 `+1`、负数 `-1`、零 `0` |
| `AssistantContextBuilder.java` | delta 事实 value 改用 `plainSigned`，Tool 摘要可见 `+1kg` |
| `GroundingFallbackFacts.java` | `build(..., requirement)`：TREND 仅输出允许的 `trend.*.delta`，按数值正负写「增加/减少/持平」 |
| `PatientAssistantFacade.java` | degrade 调用传入 `requirement` |
| `GroundingFallbackFactsTrendFallbackTest.java` | 金标：±1/0、无 latest/INSIGHT、多指标、无 delta→null、非 TREND 仍子弹罗列、Guard 白名单不变 |
| `WeightTrendDirectionAcceptanceTest.java` | Facade 终态：draft 带 66 → FALLBACK「增加了1kg」且无 66 |
| `AssistantNumbersSignedTest.java` | plainSigned 符号 |

### Q.2 方向数据来源

- **唯一依据**：本轮成功 Contribution 中 `trend.*.delta` 的 **value 数值正负**（`BigDecimal` / `signum`）。
- **不**用关键词、不猜自然语言、不用 `TrendCardDto.direction` 字段（未写入 Fact）。

### Q.3 Fallback 边界

- 仅 `AnswerRequirement.TREND` 走方向句；其它 Requirement 仍 Theme 子弹罗列。
- 只保留 `AssistantReplyGuard.isAllowedFactId(TREND, factId)` 为真的事实（即 `trend.*.delta`）。
- 无有效 delta → `build` 返回 null → 既有 P13/SAFE 路径。
- soft prove / canProve / Theme 收集规则未改。

### Q.4 Guard / 冻结契约

- **未改** `AssistantReplyGuard`、ARR、P13、B3 soft prove 语义、Runtime FROZEN、Prompt 2.5.0。
- 测试断言：`latest` / `points` / `insight.*` 仍非 TREND 允许 factId。

### Q.5 测试结果

相关单元测试通过；Facade 终态路径测试通过。本地通过：

`GroundingFallbackFactsTrendFallbackTest`、`WeightTrendDirectionAcceptanceTest`、`GroundingFallbackFactsTest`、`GroundingFallbackFactsRequirementGateTest`、`AssistantPhaseB3GroundingDegradeTest`、`AssistantPhaseB3RequirementGateTest`、`AssistantReplyGuardRequirementTest`、`AssistantNumbersSignedTest`

### Q.6 部署核验

| 项 | 内容 |
| --- | --- |
| 结果 | **通过** |
| 新运行进程 PID | `97450` |
| 新 JAR SHA-256 | `c9c1f6dd9423231941050b8798be2f7ccc5f7e7128f3c2d235b7558990833a05` |

### Q.7 真人会话复测

| 项 | 内容 |
| --- | --- |
| 结果 | **通过** |
| 用户问题 | 「最近7天我的体重是增加了还是减少了？」 |
| 实际回答 | 「根据你的记录，近7天体重增加了1kg。」 |

### Q.8 正式验收归档

| 项 | 内容 |
| --- | --- |
| 核心场景 | **PASS** |
| 最终状态 | **SIGNED_WITH_WARNINGS** |
| WARNING | 其他真实模型场景的遵从率尚未全面验证（**NOT VERIFIED**） |
