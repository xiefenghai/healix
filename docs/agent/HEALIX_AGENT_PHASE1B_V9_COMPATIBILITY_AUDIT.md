# Healix Agent Phase 1-B · P11/U14 落档与 V9 目标体系兼容性核查

| 项 | 内容 |
| --- | --- |
| 日期 | 2026-12-02 |
| 性质 | 只读核查 + **仅设计/决策文档**更新 |
| 冻结设计 | `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2**（正文未改） |
| 决策落档 | `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` |
| 代码 | **未修改**；**未启动** B1～B4 |
| 结论摘要 | P11/U14 产品阻塞已解除；V9 统一模型与四方案兼容；B1 可读路径需修；B2 取数不可盲信 `summarizeOwned` 的 7 天窗 + overall 回退 |

---

## 1. 文件修改清单

| 文件 | 操作 |
| --- | --- |
| `docs/agent/HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` | 更新：P11/U14 CONFIRMED、P12 PENDING、变更记录、边界与 B1～B4 约束 |
| `docs/agent/HEALIX_AGENT_PHASE1B_V9_COMPATIBILITY_AUDIT.md` | **新建**：本核查报告 |
| `docs/agent/HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2 | **未修改**（冻结） |
| 任意 Java / Vue / TS / SQL / API / Prompt / Maven | **未修改** |

若架构评审要求把确认项写回主设计：建议另发 **v1.2.1 附录**，勿静默改写 v1.2 历史 PENDING 段落。

---

## 2. P11 / U14 决策落档结果

| ID | 最终口径 | 状态 |
| --- | --- | --- |
| **P11-1** | 体重 TARGET 减重/增重：同时输出当前值、基线、目标值、`progressPct`、`remaining`(kg，非负)、`direction`、`reached`；服务端确定性计算；附录 D 公式 | **CONFIRMED** 2026-12-02 |
| **P11-2** | 体重 TARGET 维持：当前值、目标值、偏差；**不**输出 `progressPct`；偏差不作医学正常/异常判断 | **CONFIRMED** |
| **P11-3** | 仅体重；不自动扩到其他指标 | **CONFIRMED** |
| **U14** | 最新有效体重；7～14 天内有效须可用；>14 天不计算；禁止 overall latest 绕过有效期；未来>5 分钟无效；单位不换算；过期仍可用于趋势展示 | **CONFIRMED** |
| **P12** | RANGE / BP / 血糖 / HbA1c / 腰围 / BEHAVIOR / 单位换算：暂不进度派生 | **PENDING** |

相对 v1.2 §10.3 / §14 U2：P11 阻塞 **解除**。相对 U14 TODO：语义 **已确认**。

---

## 3. V9 目标体系兼容性核查

### 3.1 Schema 与权威实现位置

| 主题 | 证据位置 |
| --- | --- |
| V9 常量 / OUTCOME·BEHAVIOR 类目 | `CarePlanHealthGoalsSupport`（`SCHEMA_V9=9`，`TYPE_OUTCOME`/`TYPE_BEHAVIOR`，`OUTCOME_CATEGORIES`，`BEHAVIOR_CATEGORIES`） |
| 规范化 / ingest / Staff / 发布冻结基线 | 同文件：`normalizeV9`、`ingestFromLlm`、`applyStaffEdits`、`freezeBaselinesAtPublish`、`stripForPatient` |
| goalId / goalMatchKey / taskCode | `CarePlanHealthGoalsIdSupport`（`newGoalId`→`G…`；`goalMatchKey`；`derivedV8GoalId`；`resolveTaskCode`） |
| 方案类型枚举 | `CarePlanTemplateKeyEnum`：`OBESITY`/`DIABETES`/`HYPERTENSION`/`COMPREHENSIVE`/`WELLNESS`（+ 旧键兼容） |
| Resolver 按方案填默认项 | `CarePlanPhaseGoalsResolver.resolve` |
| 生成落库优先 LLM | `CarePlanService.resolveGeneratedHealthGoals`；LLM 挂载 `CarePlanLlmGenerator` → `llmHealthGoals` |
| C 端今日视图 | `CarePlanCheckinService.getPatientToday` → `toV9View` + `stripForPatient` → `healthGoals`/`phaseGoals` |
| 库列 | `phase_goals_json`；DTO 双别名 `healthGoals` / `phaseGoals` |

**顶层形状（读路径）**：`{ schema, items[], primaryGoalId?, primaryMetric?, horizonDays?, … }`，**不是**顶层数组。

### 3.2 关键字段（仓库真实）

| 字段 | 权威来源 / 说明 |
| --- | --- |
| `goalId` | 服务端生成；LLM strip 后忽略传入；V8 已发布只读派生 `v8-{versionId}-{metric}` |
| `goalType` | `OUTCOME` / `BEHAVIOR` |
| `goalCategory` | 如 WEIGHT、BLOOD_PRESSURE、BLOOD_GLUCOSE、HBA1C、WAIST、\*\_HABIT 等 |
| `goalName` | 展示名 |
| `display` | 常与 `metricSpec.display` 镜像：`TARGET` / `RANGE`（**枚举，非数值文案**） |
| `baseline` / `target` / `min` / `max` / `unit` | flat + `metricSpec` 镜像；发布可 `freezeBaselinesAtPublish` |
| `metricSpec` / `behaviorSpec` | OUTCOME vs BEHAVIOR 互斥侧 |
| `matchKey` | item 上缓存的 `goalMatchKey` 结果 |
| `uiStatus` / `valueStatus` | 发布/患者 strip：`NEEDS_DATA`→C 端 `NEEDS_BASELINE`；医确待定→`PENDING_DOCTOR` |
| `pendingDoctorConfirm` | `doctorConfirm.required && status≠CONFIRMED`；患者视图清靶值 |
| `primaryGoalId` / `primaryMetric` | 包级；后者为旧 C 兼容 |
| `linkedTaskCodes` / taskMatchKey | 任务关联；`taskMatchKey` 为 IdSupport 函数，非 item 必填展示字段 |

### 3.3 四种管理方案（+ WELLNESS）与统一模型

| 方案 | Resolver 典型主指标 | V9 是否统一 | 本期 B2 |
| --- | --- | --- | --- |
| 减重 `OBESITY` | WEIGHT TARGET | 是 | 体重 TARGET 可算进度 |
| 糖尿病 `DIABETES` | FPG / HBA1C（可并存） | 是 | 血糖类 **只读不派生进度**（P12） |
| 高血压 `HYPERTENSION` | BP | 是 | 血压 **只读不派生进度** |
| 综合 `COMPREHENSIVE` | 按疾病标签组合 WEIGHT/BP/血糖等 | 是 | 仅其中体重 TARGET 可算 |
| 健康管理 `WELLNESS`（产品口述四类外的代码第五类） | 体重维持带或习惯 | 是 | 体重 TARGET/维持按 P11；习惯 BEHAVIOR 不派生 |

**结论**：方案类型与目标类型已在代码层解耦；计算器应按 `goalType` + `goalCategory` + `display` 分支，**禁止**按 `CarePlanTemplateKeyEnum` 分叉实现。

特殊/缺失注意：

- BP 常用 `sysMax`/`diaMax`，不一定有标量 `target`。  
- 血糖可有 `glucoseSlot`。  
- WELLNESS 可能出体重 **RANGE 维持带**（`addWeightMaintainBand`）→ 属 RANGE，本期不派生进度。  
- `pendingDoctorConfirm` 患者侧靶值已清空 → 不得当正式靶值。

### 3.4 哪些可 B1 读、哪些不可 B2 算

| 类型 | B1 读取 | B2 进度 |
| --- | --- | --- |
| 体重 TARGET LOSE/GAIN | 是（修读路径后） | **是** |
| 体重 TARGET MAINTAIN | 是 | 偏差事实，无 pct |
| 体重 RANGE | 是（min/max/name） | 否 |
| 血糖/HbA1c/血压/腰围 | 是（目标名与已有数值字段） | 否（P12） |
| BEHAVIOR | 是（名称等） | 否 |
| pending 医确 | 状态事实，无正式靶值 | 否 |

---

## 4. B1 / B2 最小实施建议（不写代码）

### 4.1 B1 — `AssistantContextBuilder.addPlan`

**现状缺陷（VERIFIED）**：

```220:259:backend/health-agent/src/main/java/com/healix/agent/assistant/AssistantContextBuilder.java
// hg 实际为 V9 object；!hg.isArray() 恒真 → 几乎总走 goals.summary
// 即便改读 items，val=text(g,"display",label) 会把 TARGET/RANGE 当 value
// factId 现为 goal.{序号}，违反 v1.2 goal.{goalId}.{field}
```

**最小修改范围（建议）**：

1. 入口改为 `hg.path("items")`（array）；空 items 再回退 `goalSummary`（G27）。  
2. factId：`goal.{goalId}.{field}`；无 `goalId` 用 `matchKey`/`goalMatchKey`；皆无则跳过+WARN（G25/G26）。  
3. 按 `goalType` / `display` 写 **原始**字段：`baseline`/`target`/`min`/`max`/`unit`/`goalName` 等；**B1 不算进度**。  
4. `pendingDoctorConfirm`：不写正式靶值数值。  
5. 不引入新 FactSet 类型；不改切片 code（`GOALS`/`PLAN_TODAY`）。

### 4.2 B2 — `GoalProgressCalculator` + U14 取数

**新建**纯 Java 确定性组件（设计已列名）；只处理体重 TARGET。

| 数据 | 建议 |
| --- | --- |
| 目标 B/T/单位/状态 | 来自已发布 `healthGoals.items`（经 B1 事实或同轮结构化读取） |
| 当前体重 | **不要**把 `summarizeOwned(..., 7)` 的 `latest` 直接当「有效当前值」完成 U14 |

**`summarizeOwned` 行为（VERIFIED）**：

- 窗内序列：`today-(windowDays-1)`～今日（助手默认 **7 天**）。  
- 窗内无点：`fillLatestOverall` → `MetricService.listForPatient(..., null,null,1)` **无年龄过滤**。  
- 故：**10 天前**体重可通过 overall 回退拿到（满足「勿因 7 天空窗丢掉 7～14 天」的**取数可能性**）。  
- 但 **20 天前**同样会回退拿到，仅标 `stale`——**若计算器不二次校验 14 天，会违反 U14「禁止绕过有效期」**。

**最小调整建议（实施时，非本轮）**：

- 优先：`MetricService.listForPatient(tenant, people, WEIGHT, null, null, 1)`（或等价 latest）取候选，再在 Calculator 内做：未来>5 分钟无效、`now-14d` 以前 → missing/过期、单位与目标一致。  
- 或：扩展/旁路专用「进度用最新有效体征」查询；**不强制改** `summarizeOwned` 的趋势语义（趋势仍可展示过期点）。  
- 前端 `planProgress.ts` / `HomeView` 仍算 pct、无 14 天规则 → **服务端为最终口径**；差异用 G16/G18/G19 单测钉死，不必本轮改前端。

派生事实：`sourceTable=derived:GoalProgressCalculator:v1`，`sourceId=goal:{goalId}|vital:{latestSourceId}`。

---

## 5. B3 / B4 实施边界（相对 A6）

| 边界 | 结论 |
| --- | --- |
| A6 异常分类 / ABORT 优先级 / 日志脱敏 / B 端 StaffReplyStatusRule | **不得改** |
| 当前 GROUNDING_FAIL | Facade：`FAILED` + `error` + SSE `error`（无 B3 残留） |
| B3 | 仅 Guard 后体验降级；相关工具切片 OK 事实；无事实→COMPLETED+固定安全文案；再 `validate`；SSE `replace→done` |
| B4 | 旧历史 FAILED+`GROUNDING_FAIL` 保持通用文案；新 COMPLETED 降级不回写旧失败语义 |
| Phase 1-A Harness 契约 | 无必然冲突 |

---

## 6. v1.2 兼容性结论

| 主题 | 判定 | 理由 |
| --- | --- | --- |
| P11-1 与 G1～G5、G9～G11 | **完全兼容** | 减重/增重同时要 pct + remaining；与附录 D 及产品示例一致 |
| P11-2 与 G6～G8 | **完全兼容** | G6 已写「不输出 pct」；±0.05 方向阈值保留 |
| 维持「偏差」定义 | **已由产品确认** | `drift=abs(current−target)`（B2）；`direction` 仍为 LOSE/GAIN/MAINTAIN，禁止 ABOVE/BELOW/AT_TARGET |
| U14 与 G15～G20 | **完全兼容** | 缺值/14 天/未来/单位与确认口径一致；G17 正好 14 天可算 |
| U14 与「summarizeOwned 作唯一源」 | **需要补充说明** | 取 10 天前可行，但须 Calculator 内强制 14 天，禁止裸用 overall latest |
| P12 / G21～G24 | **完全兼容** | 确认前不派生；与 PENDING P12 一致 |
| G25～G27 / B1 | **完全兼容** | 稳定 ID、matchKey、summary 回退仍适用；当前实现未达标，属实施债 |
| B1→B2→B3→B4 | **完全兼容** | 顺序不变 |
| A6 ↔ B3 | **完全兼容** | 边界清晰；无残留误装 |
| B4 历史 | **完全兼容** | 旧 FAILED 映射已存在 |
| Phase 1-A Runtime | **完全兼容** | 1-B 不改 Harness 语义 |
| 把确认写回 v1.2 正文 | **需要正式变更**（可选） | 若要主文 CONFIRMED，应 **v1.2.1 附录**，非静默改冻结稿 |

**与附录 D「期望」无静默冲突需改公式的项**：无。  
**表述层需钉死的项**：维持 `drift` 用 C−T 还是 C−B（见上）。

---

## 7. 遗留问题

1. **P12 PENDING**：RANGE / 非体重结局指标 / 单位换算仍未产品确认。  
2. **维持 drift 字段语义**：C−T vs C−B（建议实施评审一句话确认）。  
3. **B2 取数落地方式**：旁路 `MetricService` vs 改/包一层趋势服务——产品语义已清，**技术选型待 B2 开干时最小方案**。  
4. **前端进度卡**仍无 14 天/单位校验：接受「助手服务端为准」或另排前端对齐（非 1-B 阻塞）。  
5. **WELLNESS** 与口述「四种方案」并存：实施时按枚举全覆盖，避免漏模板。  
6. **v1.2 主文 PENDING 字面**：是否发 v1.2.1 —— 交架构评审，本轮未改。

---

## 8. 最终建议

| 问题 | 回答 |
| --- | --- |
| P11/U14 是否已解除阻塞？ | **是**（产品口径 CONFIRMED；已落档）。 |
| 是否可以批准 B1 开始实施？ | **产品与 V9 兼容性具备**；建议架构评审批准后启动 **仅 B1**（读 items + 稳定原始事实）。 |
| B2 是否还有未解决阻塞？ | **无产品阻塞**；余 **技术选型**（合法最新有效体重如何取）与 **drift 用 C−T/C−B** 一句确认。不阻塞 B1。 |
| 是否需要先做额外小范围核查？ | 建议 B2 开工前对 `MetricService.listForPatient` / `latestForPatient` 与时区（`AssistantConstants.ZONE`）做一次用例级核对；**不必**再阻塞 P11 决策。 |

---

**本轮结束。未修改业务代码，未启动 B1～B4。等待架构评审批准。**
