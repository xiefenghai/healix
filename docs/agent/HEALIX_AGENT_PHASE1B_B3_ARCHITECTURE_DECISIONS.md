# Healix Agent Phase 1-B · B3 架构决策记录

| 项 | 内容 |
| --- | --- |
| 所属 | Healix C 端健管助手 · Phase 1-B |
| 主题 | `GROUNDING_FAIL` 确定性体验降级（B3） |
| 依据 | 冻结 `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2** §10.4 / P13；产品补充；B2 签收；B3 前置审计；本轮架构评审修订 |
| 落档 / 修订日期 | 2026-12-02 |
| 决策状态 | **已冻结约束：BASELINE**；**AD-B3-01～03：CONFIRMED**；贡献表 / 匹配表 / 技术白名单：**CONFIRMED** |
| 代码状态 | **B3 正式签收（CONDITIONAL PASS）** |
| 验收记录 | `HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md` |
| v1.2 主文 | **不修改** |

> B3 已正式签收（CONDITIONAL PASS，无 BLOCKER）。非阻塞技术债见验收记录 §4。**B4 已 CANCELLED**（见 `HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md`）。
---

## 0. 变更记录

| 日期 | 项 | 状态 | 摘要 |
| --- | --- | --- | --- |
| 2026-12-02 | 初稿 | BASELINE + PROPOSED | 设计决策整理 |
| 2026-12-02 | 架构评审修订 | **修订** | 三维语义；safetyAction 场景 A–D；ALWAYS_OK 风险用例；**本轮成功工具→相关切片**硬约束；真实映射核查；关联缺口与最小改造建议；测试补充 |
| 2026-12-02 | 小范围设计修订 | **修订** | 贡献记录改为**调用级具体事实**；明确**技术切片 ≠ 业务相关**（纠正「凡 TREND 即相关」） |
| 2026-12-02 | 最后一轮设计收敛 | **修订** | 业务相关匹配表（真实字段）；`ToolCallFactContribution` 完整契约；调用/DEDUPED/冲突测试矩阵 |
| 2026-12-02 | 小修订 | **修订** | HBA1C/WAIST 专用 theme；factIds↔快照不变量；GOALS stableKey 解析；有效性复用 B1/B2 |
| 2026-12-02 | 用户确认 | **CONFIRMED** | AD-B3-01～03、技术白名单、业务匹配表、`ToolCallFactContribution` 契约确认；编码仍未批 |
| 2026-12-02 | B3 编码 | **IMPLEMENTED** | 贡献登记 + GroundingFallbackFacts + Facade 降级 + 单测 |
| 2026-12-02 | B3.1 修复 | **FIXED** | 复合未建模主题；register I1–I5；登记时机；二次 Guard→P13 测 |
| 2026-12-02 | B3 正式签收 | **ACCEPTED** | CONDITIONAL PASS；无 BLOCKER；债见验收记录 |
| 2026-12-02 | B4 取消 | **CANCELLED** | 无兼容刚需；D10 由现有 FAILED 展示覆盖；见 B4 取消记录 |

---

## 1. 背景与当前状态

| 阶段 | 状态 |
| --- | --- |
| Phase 1-A / B1 / B2 | 正式签收 |
| Phase 1-B / B3 | **正式签收（CONDITIONAL PASS）** |
| Phase 1-B / B4 | **CANCELLED（不实施）** |

**现状：** Guard `GROUNDING_FAIL` → Facade B3 降级（相关事实说明 / P13 / FAILED）；二次 Guard；成功路径 `replace`+`done`。已签收。

---

## 2. 依据文档

| 文档 | 用途 |
| --- | --- |
| v1.2 §10.4 / P13 / 附录 D | 冻结状态机与文案 |
| `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` | 产品索引；P13 已确认 |
| B2 决策 / 签收记录 | 不得重开 |
| 本文件 | B3 实施基线与待确认项 |

---

## 3. 已冻结设计约束（BASELINE）

### 3.1 状态机（v1.2 §10.4）

沿用 Draft → validate / PHRASE_BLOCK / GROUNDING_FAIL 分支；GROUNDING 下「有相关 OK 事实 → 事实说明 →（失败则）P13 →（再失败）FAILED」。  
**禁止**模型二次生成或 Planner 重试。

### 3.2 事实说明（已确认 + 本轮强化）

- 只罗列原文；最多 6 条；稳定排序；不做解释/推导/健康建议。  
- 排除 `missing`、ERROR、空值、异常描述。  
- **禁止**跨主题拿事实。  
- **禁止**把 Runner `fallbackText`（全表 OK 罗列）直接当 B3 事实说明。

### 3.3 P13 安全文案（已确认，不改字）

```text
这个问题我暂时没法结合你的记录准确回答，可以换个问法，或到健康页查看具体数据。
```

二次 `AssistantReplyGuard.validate` 通过后 → `COMPLETED`；仍失败 → `FAILED`（不得绕过 Guard）。

### 3.4 审计字段语义（v1.2）

`draftReply` = 原稿；`finalReply` = 最终可见文本；`safetyAction` = 最终安全动作（命名见 AD-B3-02）。

### 3.5 SSE（降级成功）

`progress* → replace → done`；不得用 `error` 表示正常降级成功；遵循 A7。

### 3.6 兼容

不破坏 A5/A6/A7、B1/B2、权限与归属；不把业务 missing / 工具失败 / Planner·预算中断改写成 GROUNDING_FAIL。

---

## 4. AD-B3-01：空 draft 语义（CONFIRMED）

### 4.1 推荐方案

- **保留** `AssistantReplyGuard.Outcome.GROUNDING_FAIL`。  
- **不新增** `EMPTY_DRAFT` Outcome。  
- 空 draft 与数字未接地 **共用** B3 的 GROUNDING_FAIL 降级入口。  
- **不改** A6 Outcome 契约。

### 4.2 必须区分的三个维度

| 维度 | 示例 | 含义 |
| --- | --- | --- |
| **触发原因** | `EMPTY_DRAFT` / `NUMBER_MISMATCH` | 为什么进入降级 |
| **最终动作** | `GROUNDING_FALLBACK` / `GROUNDING_SAFE_REPLY`（候选） | 最终交付了什么 |
| **最终状态** | `COMPLETED` / `FAILED` | 本轮执行状态 |

- **不得**把 `EMPTY_DRAFT` 写入 `safetyAction`。  
- **不得**把空 draft 等同于业务 missing 或「用户没有健康记录」。

### 4.3 推荐诊断字段

建议内部诊断名：`groundingTrigger`（取值 `EMPTY_DRAFT` | `NUMBER_MISMATCH`）。

**现有审计表 `c_ai_turn_audit`（只读核查）：**

| 列 | 说明 |
| --- | --- |
| `draft_reply` / `final_reply` / `safety_action` | 已有 |
| `context_json` | 可存 FactSheet JSON |
| **无** `grounding_trigger` 列 | — |

**建议（不实施）：**

1. **首选（无 DDL）：** 将 `groundingTrigger` 写入结构化日志（`AgentExecutionLog` / Facade 诊断字段），和/或写入 `context_json` 旁路扩展对象（若编码阶段确认不破坏 FactSheet 消费者）。  
2. **可选（需 DDL，本轮只记录）：** 新增 `c_ai_turn_audit.grounding_trigger VARCHAR(32) NULL` —— **未批准，不实施**。

### 4.4 推荐理由 / 影响 / 状态

| 项 | 内容 |
| --- | --- |
| 理由 | 对齐 v1.2 单一 Grounding 入口；避免改 A6 Outcome；用触发原因与动作分离诊断 |
| 影响 | Facade 降级入口；审计/日志；**默认不改** ReplyGuard Outcome |
| 状态 | **CONFIRMED** |

---

## 5. AD-B3-02：safetyAction 命名（CONFIRMED）

### 5.1 推荐采纳的候选名（v1.2；仍待确认）

| safetyAction | 语义 |
| --- | --- |
| `GROUNDING_FALLBACK` | 本轮相关 OK 事实说明成功 |
| `GROUNDING_SAFE_REPLY` | P13 安全文案成功 |
| `CAPABILITY_FALLBACK` | 能力类 PHRASE 兜底命名建议（**不强制** B3 顺带重构全部既有能力路径） |

现有常量：`NONE` / `INPUT_BLOCK` / `OUTPUT_REPLACE` / `GROUNDING_FAIL`。与上表无同名冲突。列宽 `VARCHAR(32)` 足够。

### 5.2 最终动作记录规则（必须写入基线）

| 场景 | finalReply | safetyAction（候选） | status |
| --- | --- | --- | --- |
| **A** 有相关事实，事实说明二次 Guard 通过 | 事实说明 | `GROUNDING_FALLBACK` | COMPLETED |
| **B** 无相关事实，P13 二次 Guard 通过 | P13 | `GROUNDING_SAFE_REPLY` | COMPLETED |
| **C** 事实说明二次失败 → P13 通过 | P13 | `GROUNDING_SAFE_REPLY` | COMPLETED |
| **D** P13 二次仍失败 | （空或不可见正文，沿现网 FAILED 约定） | **建议保持现有** `GROUNDING_FAIL`（失败语义；**不擅自新增**枚举） | FAILED |

场景 D 说明：在用户确认 P14 前，失败态继续用已存在的 `GROUNDING_FAIL`，避免无批准的新枚举；若确认后需要「降级尝试失败」专用名，另批。

### 5.3 推荐理由 / 影响 / 状态

| 项 | 内容 |
| --- | --- |
| 理由 | 与 v1.2 / 附录 D 一致；区分事实说明 vs 安全文案 |
| 影响 | `AssistantConstants` 追加候选常量（编码阶段）；Facade `saveAudit`；注释列举更新 |
| 状态 | **CONFIRMED**（P14 在 v1.2 仍 PENDING；失败态保持现有 `GROUNDING_FAIL`） |

---

## 6. AD-B3-03：ALWAYS_OK（CONFIRMED）

### 6.1 推荐方案

**B3 首版不修改** `AssistantReplyGuard.ALWAYS_OK`。  
当前行为记为 **已知安全债**，**不得**描述为已解决。

完整白名单（现状）：`7,14,30,90,24,60,100,0,1,2,3,4,5,6,8,9,10,12`。

### 6.2 重点风险（未修复）

无 FactSheet 进度依据时，仍可能靠白名单通过：`0%` / `100%` / `0 公斤` / 「目标已完成」类话术中的结构数字。

### 6.3 必须列入设计测试的风险用例（只设计，本轮不跑）

1. 无 `progressPct` 事实，回答 `0%` —— **记录实际 Guard 行为**；不得为「全绿」而把无事实数字预期为「应安全通过」。若现状放行 → **记已知风险**。  
2. 无 `progressPct`，回答 `100%` —— 同上。  
3. 无 `remaining`，回答 `0 公斤` —— 同上。  
4. 有真实进度事实时，合法数字应通过 —— 回归正常能力。

后续收紧 ALWAYS_OK → **另开架构决策**，评估 A6 回归。

### 6.4 状态

**CONFIRMED**（首版不改 ALWAYS_OK 白名单；已知安全债另开决策）。

---

## 7. 本轮相关事实来源硬约束（重点补充）

### 7.1 硬约束（B3 实现必须遵守）

1. 仅允许 **本轮实际执行成功** 的工具**调用**所贡献的事实作为来源。  
2. 技术切片（如 `TREND`）只是容器：**进入事实说明前，还必须满足对该用户问题的业务相关性**（见 §8.5）。  
3. 仅允许切片 `status=OK` 且有效的事实条目；贡献记录须落到 **具体 factId / 事实条目**，不能停在「某工具 → 某 sliceCode」一层。  
4. 不允许其他工具、其他主题或 **历史残留 / 同名旁路切片** 补充。  
5. 不允许 `missing`、ERROR、空值、异常描述当有效事实。  
6. 最多 6 条；稳定排序；只罗列不解释。  
7. **不能**仅因 `toolTrace` 出现工具名，就把 FactSheet 中同名切片全部视为「本轮该工具成功产物」。  
8. **不能**仅因事实落在允许的技术切片内，就视为「与本问相关」。

### 7.2 现状关联机制（只读核查结论）

| 机制 | 证据 | 能力 |
| --- | --- | --- |
| `toolTrace` | `PatientAssistantTurnContext.trace`：仅 `List<String>` 追加工具名 | **不能**区分开始/成功/失败 |
| 轨迹时机 | `PatientAssistantTools.loadAndSummarize`：**先** `trace`，再 `build`/`mergeSheet`；异常时返回 `ERROR:` **且不** `mergeSheet` | 失败工具仍可能出现在 trace，但无新切片 |
| 未入组计划 | `getPlanAndGoals` 未入组：`trace` 后直接返回说明，**无** merge | trace 有名、无业务切片 |
| FactSheet 合并 | `mergeSheet`：**追加** slices，无 toolCode、无 generation、无覆盖 | 多工具/重复调用易堆积同名切片 |
| ContextBuilder 旁路 | `build(STATUS)`：`needPlan(STATUS)=true` → **顺带**写入 `GOALS`/`PLAN_TODAY`；`build(PLAN)`：`needMetrics` → **顺带**写入 `TREND` | 切片集合 **≠** 工具声明的 summarize 范围 |
| Harness 工具状态 | `AgentToolInvoker.ToolCallResult` / execution span 有 OK/ERROR/DEDUPED | **未**回写到 `PatientAssistantTurnContext` 或 Slice |
| Prefetch vs 模型调用 | 均走 `invokeDirect` / `@Tool` → 同一 `trace`+`mergeSheet` 路径 | 记录机制相同，仍无成功贡献表 |
| 审计 | `c_ai_turn_audit.context_json` 存整表；无 per-call 事实贡献 | 事后难精确归因 |

**结论：** 仅靠现有 `toolTrace` + 最终 `sheet` +「按 sliceCode 过滤」**不足以可靠**满足「仅本轮成功**调用**贡献的、且**业务相关**的具体事实」。存在残留同名切片、旁路写入、失败仍入 trace、以及「同切片不同业务主题」等风险。

### 7.3 `ToolCallFactContribution` 完整契约（已实施）

#### 7.3.1 数据结构（推荐）

```text
ToolCallFactContribution {
  callId,              // 单次 Agent execution / Turn 内唯一
  toolCode,            // 如 getVitalTrends
  allowedSliceCodes,   // 技术白名单快照（登记时固化）
  factIds[],           // 本次调用实际生成并成功 merge 的事实 ID（有序，资格集合）
  contributedFacts[],  // 最小调整：同批 EvidenceFact 只读快照（取值用）；与 factIds 一一对应
  success              // 仅成功贡献为 true；失败不入表或 success=false 且不入选择器
}
```

**为何需要 `contributedFacts[]`（相对仅 `factIds[]` 的最小调整）：**  
现状 `mergeSheet` **追加** Slice，不按 factId 去重；同 turn 多次成功调用后，累计 sheet 可出现同名 `factId`。若选择器仅凭最终 sheet 按 factId 查找取值，会与「调用级归属」冲突。因此：

- `factIds[]`：资格与归属（本 call 贡献了哪些 id）。  
- `contributedFacts[]`：在 **merge 成功当下** 从本次 `built` 拷贝的只读快照，供拼装取值。  
- **禁止**为取值再回扫整张累计 FactSheet 并「猜」归属。  
- **不**改 B1/B2 生成逻辑；快照字段沿用现有 `EvidenceFact`（`factId,label,value,unit,observedAt,sourceTable,sourceId`）。

**`factIds[]` ↔ `contributedFacts[]` 一致性不变量（登记时必须满足）：**

| # | 不变量 |
| --- | --- |
| I1 | `factIds.size == contributedFacts.size` |
| I2 | 二者**同序**：对任意 `i`，`factIds[i] == contributedFacts[i].factId()` |
| I3 | `factIds` 内无重复；`contributedFacts` 内无重复 `factId` |
| I4 | 不允许「有 id 无快照」或「有快照无 id」 |
| I5 | 快照必须来自本次 `built` 的同一 `EvidenceFact` 实例拷贝，不得事后从累计 sheet 补齐 |

任一不变量在登记时被破坏 → **整条贡献登记失败** → 选择器按无贡献处理（通常 P13）；**禁止**自动丢弃不一致项后继续使用半份贡献。

三个必须分开的概念：

| 概念 | 含义 |
| --- | --- |
| 工具执行成功 | Invoker/方法未抛；可能返回业务说明或 `ERROR:` 字符串 |
| 事实贡献成功 | 产生 `built` 切片、`mergeSheet` 成功、并登记贡献（factIds 可为空） |
| 事实与用户问题相关 | §8.5 / §8.6 业务过滤之后 |

#### 7.3.2 `callId`

| 规则 | 说明 |
| --- | --- |
| 唯一性 | **单次** `PatientAssistantTurnContext` 生命周期内唯一；不得用 `toolCode` 充当 |
| 生成时机 | 每次实际工具调用开始时分配（进入 Tools 方法体、在 merge 之前；建议 `TurnContext.nextCallId()`，如 `c1`,`c2`,… 或 UUID） |
| 同工具多次 | 每次实际进入方法体必须新 callId；DEDUPED 未进入方法体则无新 callId |
| prefetch / 模型调用 | 二者均进入 `PatientAssistantTools` 方法，**均可**获得 callId；不依赖改造 `AgentToolInvoker` |
| 与 Invoker `toolCallId` | Harness 已有 `toolCallId`（`newId()` / 模型 request id），**当前未传入 Tools**；首版用 TurnContext 自增 callId；编码阶段可选对齐，**不强制重构 Invoker** |
| 并发 | C 端本轮工具在同 ThreadLocal 上 **串行**调用（prefetch 顺序 + ReAct 工具轮次）；本设计不假设并行工具调用 |

#### 7.3.3 `factIds[]` / 快照：生成、归属、稳定性

| 规则 | 说明 |
| --- | --- |
| 来源 | **仅**本次 `contextBuilder.build(...)` 返回的 `built` 中、且 `slice.code ∈ allowedSliceCodes`、`status=OK`、value 非空的 `EvidenceFact`（登记其 `factId` + 整条快照） |
| 禁止 | 从累计 `turn.sheet()` **反向扫描**推断贡献；禁止数组下标当稳定事实 ID；禁止把历史 sheet 同名事实归入本 call |
| 现有 factId 形态（只读核实） | 见 §8.6.1；TREND/GOALS/SERVICE 多为稳定模式；`plan.task.{n}` 的 **n 为调用内列举序号**（WARN） |
| 生成方 | factId **由 ContextBuilder（B1/B2）在 build 时写入**；B3 **不重新生成** factId，只采集本 call `built` 中已有 id |
| 作用域 | 贡献记录作用域 = **本 turn / 本 execution**；不跨 turn 复用 |
| 登记时机 | `mergeSheet(built)` **成功之后**立刻登记；merge 前已分配的 callId 写入该条贡献 |
| 多次调用 | 每次成功调用独立 `callId` + 独立 `factIds[]` / `contributedFacts[]` |
| 同 factId 冲突 | 分属各自 `callId` 的快照；选择器只使用入选 call 的快照；**禁止**覆盖另一 call 的归属或合并成一次贡献 |
| 与快照一致性 | 必须满足 §7.3.1 I1–I5；破坏则登记失败 |
| `plan.task.{n}` | 现状 factId 含不稳定序号；`sourceId`=任务业务 id。首版仍记录实际 factId+快照；跨调用稳定对齐 **PENDING**（不改 B1/B2） |

#### 7.3.3a GOALS `stableKey` 解析约束

B1 写入约定（`AssistantContextBuilder.addGoalFact` / `resolveStableGoalKey`）：

- factId 形态：`goal.{stableKey}.{field}`  
- `stableKey` 优先级：`goalId` → `matchKey` → `CarePlanHealthGoalsIdSupport.goalMatchKey` 派生；三者皆空则 **跳过该项**（不写事实）。  
- 常见 `stableKey`：UUID 型 `goalId`，或 `OUTCOME|WEIGHT` 类 matchKey（可含 `|`）。

**B3 解析规则（确定性）：**

1. 仅当 `factId` 以 `goal.` 开头且至少还有一个 `.` 时解析。  
2. `field` = **最后一个** `.` 之后的后缀（如 `category` / `progressPct` / `missing`）。  
3. `stableKey` = `goal.` 与末段 `field` 之间的全部字符。  
4. **同目标族**：仅当解析出的 `stableKey` 字符串完全相等时，才把多条 `goal.{key}.*` 视为同一目标。  
5. 判定「该类目目标」：同 `stableKey` 下必须存在 `goal.{stableKey}.category`，且其 `value` 与目标类目（如 `WEIGHT` / `HBA1C`）全等（大小写按入库值；匹配时建议 `equalsIgnoreCase` 与 B1 `upper` 写入习惯对齐）。  
6. **禁止**：用 label/展示文案模糊归族；禁止只匹配前缀 `goal.` 而不解析 key；禁止假设 `stableKey` 内再嵌套 `.` 字段分隔（与当前 B1 拼接约定一致——若未来 key 含 `.`，须另批改 B1，不得在 B3 猜测分割）。  
7. **禁止**修改 B1/B2 的 `resolveStableGoalKey` / factId 生成以迁就选择器。

#### 7.3.3b 事实有效性过滤（必须复用 B1/B2 语义）

进入事实说明前的「有效事实」判定 **不得另造一套**，须与现有 FactSheet 语义一致：

| 规则 | 依据（现状） | B3 行为 |
| --- | --- | --- |
| 切片 `status=OK` | ContextBuilder 对各 slice 置 OK/EMPTY/ERROR/SKIPPED | 非 OK 切片内事实 **不入**贡献候选 / 说明 |
| value 非空 | B1 `addGoalFact` 空 value 不写；Guard/Runner 亦要求有值 | 空 / blank **排除** |
| `*.missing` 不入列 | B2 进度不可算时写 `goal.{key}.missing`（原因文案） | factId 以 `.missing` 结尾 **排除**（业务缺失说明 ≠ 可罗列进度事实） |
| 不把 ERROR 切片当依据 | 工具失败 / slice ERROR | 排除 |
| 不重新定义体征「合理范围」 | B2 `VitalValueRules` / `LatestValidWeightSelector` 已在生成侧过滤体重 | B3 **不**再发明 plausible 阈值；已写入的 TREND/GOALS 事实按上表有效性处理 |
| 不把 pending 确认态当进度达成 | B1 可写 `goal.{key}.pending=PENDING_DOCTOR` | 首版事实说明 **排除** `*.pending`（与「只罗列可支撑回答的 OK 事实」一致） |

**禁止：** 在 B3 选择器内重新计算进度、改写 value、或把 missing 文案改述成「无记录所以…」类解释。

#### 7.3.4 成功登记时机表

| 场景 | 是否登记成功贡献 |
| --- | --- |
| 工具执行成功且 FactSheet `mergeSheet` 成功 | **是**（factIds 可为空列表，表示成功但无白名单内 OK 事实） |
| 工具执行异常 / abort | **否** |
| 工具返回 `ERROR:`（`loadAndSummarize` catch） | **否**（当前也不 merge） |
| 未入组早退、未 build | **否** |
| `listCapabilities` | **否** |
| **DEDUPED**（SAME_TURN 命中缓存，方法体不执行） | **不新增**贡献；选择器可使用**本轮已登记的同 toolCode 首次成功贡献**（见 §7.3.5） |
| merge 失败 | **否** |
| 贡献登记失败（实现异常） | 选择器必须按 **无贡献** 处理 → 通常 P13；**禁止**回扫整张 FactSheet |

#### 7.3.5 DEDUPED 与重复调用

- 患者工具均为 `AgentToolDedupe.SAME_TURN`：同 turn 同 toolCode 第二次调用返回缓存文本，**不**再次进入 Tools → **无**第二次 merge。  
- 因此「同工具连续两次成功并两次 merge」在 **当前去重开启时极少发生**；设计仍要求 callId 隔离，以防去重关闭或未来变更。  
- DEDUPED：**禁止**复制登记一份新贡献；事实说明若需要该工具数据，引用**已有**成功贡献的 callId/factIds。

#### 7.3.6 选择器读取规则

1. 读取本轮 `success=true` 贡献列表（按 callId 登记序）。  
2. DEDUPED 场景：不新增贡献；若需该工具数据，引用本轮同 `toolCode` **已有**成功贡献。  
3. 汇总入选 call 的 `contributedFacts` / `factIds`（可先按 theme 限制相关 toolCode）。  
4. **取值只读贡献快照**，不以累计 FactSheet 反推资格。  
5. §7.3.3b 有效性过滤（复用 B1/B2，不另造规则）。  
6. §8.6 业务相关过滤（主题 → 允许的 factId / stableKey+category 规则）。  
7. 稳定排序；截断 6；只罗列原文。  
8. 过滤后为空 / 贡献登记失败（含 I1–I5 破坏）/ 无成功贡献 → P13。  
9. **禁止**「贡献表缺失时回退整表扫描」。

#### 7.3.7 最小改造落点

- 优先：`PatientAssistantTurnContext` + `PatientAssistantTools` 成功 merge 路径。  
- **不**重构 `AgentToolInvoker`；**不**改 B1/B2 ContextBuilder 事实生成。  
- 弱方案（仅 trace+sliceCode）**不达标**。

---

## 8. 工具与切片映射核查（代码证据）

### 8.1 调用链

```text
PatientReActRunner.prefetch / agent @Tool
  → AgentToolInvoker
  → PatientAssistantTools.{listCapabilities|getVitalTrends|getPlanAndGoals|getServiceMode}
       → AssistantContextBuilder.build(intent)   // 可能写入多于 summarize 的切片
       → TurnContext.mergeSheet(built)           // 仅成功路径
       → summarizeSlices(built, declaredCodes)   // 仅影响返回给模型的摘要文本
```

### 8.2 ContextBuilder 实际写入（按 intent）

| intent | 方法 | 写入切片 |
| --- | --- | --- |
| 任意 | `addProfile` | `PROFILE` |
| STATUS/PLAN/…（`needMetrics`） | `addTrends` | `TREND` |
| **仅 STATUS** | `addInsights` | `INSIGHT`（`InsightQueryService.listInsights`，库内规则洞察展示文案） |
| STATUS/PLAN/…（`needPlan` 含 STATUS） | `addPlan` | `GOALS` + `PLAN_TODAY` |
| SERVICE | `addServiceMode` | `SERVICE`（在管文案） |

证据：`AssistantContextBuilder.build` / `needMetrics` / `needPlan`；`PatientAssistantTools.loadAndSummarize` 的 intent 参数。

### 8.3 工具声明的 summarize 范围（≠ merge 全集）

| 工具 | summarize 传入 codes | merge 实际可能含 |
| --- | --- | --- |
| `getVitalTrends` | TREND, INSIGHT, PROFILE | PROFILE + TREND + INSIGHT + **GOALS + PLAN_TODAY**（STATUS→needPlan） |
| `getPlanAndGoals` | GOALS, PLAN_TODAY, PROFILE | PROFILE + **TREND** + GOALS + PLAN_TODAY（PLAN→needMetrics） |
| `getServiceMode` | SERVICE, PROFILE | PROFILE + SERVICE |
| `listCapabilities` | 无 build | 无业务切片 |

### 8.4 B3 首版技术切片白名单（CONFIRMED）

> **技术切片白名单 ≠ 业务相关判定。**  
> 白名单只回答「这类事实**允许从哪个容器**进入候选」；**不**回答「这条事实是否回答了用户本问」。

| 工具 | 允许作为候选容器的切片（技术） | 备注 |
| --- | --- | --- |
| `getPlanAndGoals` | **`GOALS`, `PLAN_TODAY`** | 不含 PROFILE；须**本次调用**贡献的具体事实 |
| `getVitalTrends` | **`TREND`** | **不含** PROFILE / INSIGHT（首版）；TREND 内仍要做业务相关过滤 |
| `getServiceMode` | **`SERVICE`** | PROFILE 不纳入 |
| `listCapabilities` | **无** | 无业务事实贡献 → P13 路径 |

| 切片 | 首版技术白名单 | 理由 |
| --- | --- | --- |
| **PROFILE** | **不纳入** | 姓名/性别不能冒充进度/趋势依据 |
| **INSIGHT** | **不纳入** | 规则洞察展示文案；主题混杂与二次加工风险 |
| **TREND** | 可作为 vital 工具的**候选容器** | 含体重/血压/血糖等多种 metric；**不能**「凡在 TREND 即相关」 |
| **GOALS / PLAN_TODAY** | 可作为 plan 工具的**候选容器** | 仍须排除 missing，并按问题做目标/任务相关性过滤 |

### 8.5 技术切片 vs 业务相关（纠正「只要属于 TREND 就算相关」）

| 概念 | 含义 | 示例 |
| --- | --- | --- |
| **技术切片** | FactSheet 存储分区 / 工具候选容器 | `TREND`、`GOALS` |
| **业务相关** | 该**具体事实**是否支撑**本轮用户问题** | 问「体重进度」时，`trend.WEIGHT.latest` 可能相关；`trend.SLEEP.*` / `trend.bp.latest` **不相关** |

流水线：调用级贡献（满足 I1–I5）→ 技术白名单 → **§7.3.3b 有效性（B1/B2）** → **§8.6 业务相关过滤** → 截断拼装；过滤后为空 → P13。

### 8.6 首版业务相关性匹配表（确定性 · 基于真实代码字段）

#### 8.6.1 真实字段与 factId 核查（只读）

**匹配输入字段（真实存在，可用于确定性过滤）：**

| 输入 | 类/方法 / 字段 | 可靠用途 |
| --- | --- | --- |
| `topicHint` | `AssistantSendCommand.topic` → `TurnContext.topicHint`；值∈`AssistantIntentEnum`：`STATUS,GOAL,EXERCISE,DIET,SLEEP,PLAN,MEDICATION,SERVICE,CAPABILITY,CHITCHAT` | 粗路由；**不足**以区分体重/血压/血糖 |
| 用户原话 | Facade/Runner 本轮 `userMessage` | **首版子主题关键词**主依据 |
| `weakIntentFromMessage` | 关键词→CAPABILITY/PLAN/SERVICE/STATUS | 粗意图；体重/血压/血糖/笼统词**同归 STATUS**，**不能**单独做细匹配 |
| `weakIntentFromTrace` | 末工具→STATUS/PLAN/… | 工具路由残留；**不能**替代业务主题 |
| 贡献 `factId` | `EvidenceFact.factId` | TREND/GOALS/PLAN/SERVICE 匹配主键 |
| 贡献快照 `label/value/unit` | 同 `EvidenceFact` | 拼装罗列；**不做**模糊语义匹配 |
| `goal.*.category` | B1 自 JSON `goalCategory`（缺省回退 `metric`）写入，事实 field=`category` | 目标类目结构化匹配 |
| `goal.*.goalType` | `OUTCOME` / `BEHAVIOR` 等 | 辅助；B2 进度仅 OUTCOME+WEIGHT |
| DTO `taskCode`/`metricRef`/`category` | `CarePlanTodayTaskDto` | **DTO 有、FactSheet 无** → 不可用于首版任务细过滤 |

**TREND 卡片 metric（`AssistantConstants`）：**  
`WEIGHT`、`BLOOD_PRESSURE`、`BLOOD_GLUCOSE`、`BMI`、`SLEEP`、`EXERCISE`。

**TREND factId 模式（`AssistantContextBuilder.addTrends`）：**

| factId | 含义 | 代码具备 |
| --- | --- | --- |
| `trend.bp.latest` | 血压对（特殊前缀，非 `trend.BLOOD_PRESSURE.latest`） | 是 |
| `trend.{METRIC}.latest` | 最近值 | 是 |
| `trend.{METRIC}.delta` | 近窗变化 | 是 |
| `trend.{METRIC}.points` | 点数 | 是 |
| `trend.{METRIC}.stale` | 时效文案 | 是 |

EvidenceFact：**无**独立 `metricType` 列；metric 嵌在 factId 中。

**GOALS factId：** `goal.{stableKey}.{field}`；stableKey 解析见 §7.3.3a（`goalId`→`matchKey`→派生；B3 按末段 `field` 切分）。  
常见 field：`name,goalType,category,display,baseline,target,unit,...` + B2 `current,progressPct,remaining,drift,reached,direction,missing,...`。  
业务侧 `goalCategory` 真实集合（`CarePlanHealthGoalsSupport`）：OUTCOME∈`WEIGHT,BMI,BLOOD_PRESSURE,BLOOD_GLUCOSE,HBA1C,WAIST`；BEHAVIOR∈`EXERCISE_HABIT,DIET_HABIT,WATER_HABIT,SLEEP_HABIT,MONITOR_BP,MONITOR_GLUCOSE,MED_ADHERENCE,OTHER_HABIT,HABIT_ADHERENCE`。

**PLAN_TODAY factId：** `plan.done`、`plan.total`、`plan.task.{n}`（n=未完成任务列举序号，≤5）。写入时仅 `title`→value、`sourceId=task.id`；**未**写入 `taskCode`/`metricRef`/`category`。

**SERVICE：** `service.inCare`。

**体征库 `MetricTypeEnum`：** 含 `WEIGHT`、`BLOOD_PRESSURE_SYS/DIA`、`BLOOD_GLUCOSE`、`SLEEP_HOURS` 等；与 TREND 聚合名不完全同形（血压对外=`BLOOD_PRESSURE`/`trend.bp`）。

#### 8.6.2 问题主题识别（确定性 · 首版）

**匹配输入优先级：**  
1）扫描 **用户原话** 子主题关键词（下表）→  
2）`topicHint` 仅在无指标词时辅助映射 GENERIC/SERVICE/SLEEP/EXERCISE →  
3）仍无法得到具体主题 → `theme=UNKNOWN` → 过滤空 → **P13**。  

**不使用** `weakIntent=STATUS` 作为「任意 TREND 均相关」的依据。  
**禁止**二次 LLM / 重跑 Planner。

| 业务主题 theme | 用户原话关键词（`contains`） | topicHint 辅助（无指标词时） | 代码输入具备 |
| --- | --- | --- | --- |
| `WEIGHT` | 体重、减重、增重 | — | 是（原话） |
| `BMI` | BMI、体质指数 | — | 是 |
| `BLOOD_PRESSURE` | 血压 | — | 是 |
| `BLOOD_GLUCOSE` | 血糖 | — | 是 |
| `HBA1C` | 糖化、糖化血红蛋白、HBA1C、HbA1c | — | 是（原话） |
| `WAIST` | 腰围 | — | 是（原话） |
| `SLEEP` | 睡眠 | `SLEEP` | 是 |
| `EXERCISE` | 运动、锻炼 | `EXERCISE` | 是 |
| `GOALS_GENERIC` | 目标、进度（且**无**上列任一具体指标词） | `GOAL` | 是 |
| `PLAN_GENERIC` | 今日任务、打卡（且无指标词） | `PLAN` | 是 |
| `SERVICE` | 在管、入组 | `SERVICE` | 是 |
| `UNKNOWN` | 仅「体征/指标/趋势/健康状况/身体状况」等笼统词 | 仅 `STATUS` 无子词 | 是 → **P13** |

**冲突规则：** 更具体指标 theme（含 `HBA1C`/`WAIST`）**优先于** `GOALS_GENERIC`；已识别具体指标时 **禁止**再落入 GENERIC。多指标词并存且无法唯一裁定 → `UNKNOWN` → P13。

#### 8.6.3 主题 → 允许的 factId 规则（匹配规则）

| theme | 允许的事实（∈ 贡献 factIds ∩ 技术白名单；且过 §7.3.3b 有效性） | 代码是否具备 |
| --- | --- | --- |
| `WEIGHT` | `trend.WEIGHT.*`；按 §7.3.3a 同 `stableKey` 且 `category=WEIGHT` 的 goal 族 | **具备** |
| `BMI` | `trend.BMI.*`；`category=BMI` 的 goal 族 | **具备**（TREND+category）；B2 进度派生仅 WEIGHT，BMI 进度字段可能缺失属事实层现状 |
| `BLOOD_PRESSURE` | `trend.bp.*`、`trend.BLOOD_PRESSURE.*`；`category=BLOOD_PRESSURE` 的 goal 族 | **具备** |
| `BLOOD_GLUCOSE` | `trend.BLOOD_GLUCOSE.*`；`category=BLOOD_GLUCOSE` 的 goal 族 | **具备** |
| `HBA1C` | **仅** `category=HBA1C` 的 goal 族（当前无对等 `trend.HBA1C.*` 卡片） | **具备**（靠 GOALS `category`）；无匹配 goal → P13 |
| `WAIST` | **仅** `category=WAIST` 的 goal 族（当前无对等 `trend.WAIST.*` 卡片） | **具备**（靠 GOALS `category`）；无匹配 goal → P13 |
| `SLEEP` | `trend.SLEEP.*`；可选 `category=SLEEP_HABIT` 的 goal 族 | **具备** |
| `EXERCISE` | `trend.EXERCISE.*`；可选 `category=EXERCISE_HABIT` 的 goal 族 | **具备** |
| `GOALS_GENERIC` | 仅 theme 确为 GENERIC 时：贡献内全部有效 `goal.*`（不按 category 再切）。**不得**作为 HBA1C/WAIST/体重等明确指标问句的兜底 | **具备** |
| `PLAN_GENERIC` | `plan.done`、`plan.total`、`plan.task.*`（整类，不按任务类型细分） | **具备**（粗） |
| `SERVICE` | `service.inCare` | **具备** |
| `UNKNOWN` | **无** → P13 | — |

#### 8.6.4 不匹配反例（必须 P13 或剔条）

| 问题 | 贡献中事实 | 结果 |
| --- | --- | --- |
| 问体重 | 仅 `trend.SLEEP.*` | P13 |
| 问体重 | 仅 `trend.bp.latest` / 血压趋势 | P13 |
| 问体重 | 同调用体重+血压 | **只列**体重相关 |
| 问睡眠 | 仅 `trend.WEIGHT.*` | P13 |
| 问「最近指标怎么样」无具体词 | 任意 TREND | UNKNOWN → P13 |
| 问体重进度 | 仅 `goal.*.category=BLOOD_GLUCOSE` | 不列该 goal → 若无体重事实则 P13 |
| 问糖化 / HBA1C | 仅体重或血压 goal / TREND | **不得**进 `GOALS_GENERIC`；theme=`HBA1C`，无 `category=HBA1C` → P13 |
| 问腰围 | 仅其他类目 goal | theme=`WAIST`；无 `category=WAIST` → P13 |
| 问今日任务且要求「只要血压打卡」 | 仅有 title 文本的 `plan.task.*` | **UNSUPPORTED** 细过滤 → 不得用 title 模糊猜；整类 `PLAN_GENERIC` 或 P13（产品确认前偏 **P13** 更安全） |

#### 8.6.5 暂不支持（UNSUPPORTED / PENDING）

| 场景 | 原因 | 首版处理 |
| --- | --- | --- |
| 按任务 `metricRef`/`taskCode`/`category` 细过滤 PLAN | FactSheet **未写出**这些字段 | **UNSUPPORTED**（测试项 15 标记暂不支持） |
| `plan.task.{n}` 跨调用稳定 factId | n 为列举序号 | **WARN/PENDING** |
| 饮食 DIET 专题 TREND | 无 `trend.DIET.*` | **UNSUPPORTED** → P13 |
| 用药 MEDICATION 细匹配 | 无专用 TREND metric；weak 词「用药」归 STATUS | **UNSUPPORTED** → P13 |
| HBA1C / WAIST 的 **TREND** 卡片 | 无 `trend.HBA1C.*` / `trend.WAIST.*` | 主题仍走专用 theme + **GOALS category**；无 goal 则 P13；**禁止**改判 `GOALS_GENERIC` |
| INSIGHT / PROFILE | 技术白名单已排除 | 不参与 |

---

## 9. 最小实现架构（修订）

| 组件 | 职责 |
| --- | --- |
| `PatientAssistantFacade` | §10.4 状态机；status / SSE；`draftReply`/`finalReply`/`safetyAction`；调用选择器；**二次** Guard |
| **确定性选择/拼装逻辑** | 读**调用级贡献** → 技术白名单 → **§7.3.3b 有效性** → **§8.6 业务相关** → 排序截断 6 → 拼装 —— **独立于 Facade** |
| `AssistantReplyGuard` | 二次校验；Outcome 默认不动 |
| `PatientReActRunner` / Tools | 尽量不改主路径；成功路径登记 `ToolCallFactContribution`（另批） |
| `AssistantFactSheet` | 默认只读 |
| B1/B2 ContextBuilder | **禁止修改** |
| A5/A6/A7 | **禁止重构** |

**选择器形态（设计建议，本轮不建类）：**

- 优先：同包纯函数 / 小助手类（例名 `GroundingFallbackFacts`），输入：本轮 `ToolCallFactContribution[]` + 问题/弱意图，输出：事实说明或 empty。  
- **禁止**「整 slice 倒进说明」；**禁止**把筛选逻辑全部堆进 Facade。

---

## 10. 异常边界（重申）

| 场景 | 预期 |
| --- | --- |
| 数字未接地 + 有相关成功工具 OK 事实 | 事实说明 |
| 数字未接地 + 无相关成功工具 OK 事实 | P13 |
| 事实说明二次失败 | P13 |
| P13 二次失败 | FAILED |
| DB / 权限 / Planner 超时 / 预算 | **A5/A6 原语义**，不进 B3 |
| SSE 断开/超时 | A7 |
| 业务 missing | 可 COMPLETED 正常说明；≠ FAILED |

---

## 11. 测试方案（设计清单 · 本轮不执行）

### 11.1 原 D1–D11 + Guard / Facade / SSE（既有）

保留：P13 固定文案及二次 Guard；最多 6 条、稳定排序、只罗列事实；A5/A6/A7 预算/异常/SSE；不重新调用 Planner；ALWAYS_OK 风险债不在本轮顺带修复。

### 11.2 调用级归属（本轮补充）

| # | 场景 | 期望 |
| --- | --- | --- |
| C1 | 同工具第一次成功、第二次失败 | 只用第一次 call 的贡献事实 |
| C2 | 同工具第一次失败、第二次成功 | 只用第二次 call 的贡献事实 |
| C3 | 同工具连续两次成功（去重关闭或未来路径） | 不同 `callId` 隔离；不混用 |
| C4 | 不同工具贡献同名 Slice code | 不得混淆事实来源；按各自 call 的快照 |
| C5 | 历史 FactSheet 有同名事实，本轮工具失败 | **不得**使用历史/残留事实 |
| C6 | 同一 `factId` 出现在多次贡献 | 不得错误归属或覆盖；按入选 call 快照 |
| C7 | 贡献登记失败 | 选择器按无贡献 → P13；**禁止**回扫整张 FactSheet |
| C8 | DEDUPED | **不**重复登记贡献；可引用本轮首次成功同 toolCode 贡献 |

> 说明：当前患者工具 `SAME_TURN` 去重下，C3「两次成功均 merge」较少见；仍须作为契约测试（可在单测中绕过去重或直接注入两份贡献）。

### 11.3 业务相关性（本轮补充）

| # | 场景 | 期望 |
| --- | --- | --- |
| C9 | 问体重，只有睡眠事实 | P13 |
| C10 | 问体重，只有血压事实 | P13 |
| C11 | 问体重，同调用贡献体重+血压 | **只列**体重 |
| C12 | 问睡眠，只有体重事实 | P13 |
| C13 | 无法识别问题主题（笼统「指标/趋势」等） | P13 |
| C14 | GOALS 中多个目标，只选与问题目标类目匹配的事实 | **支持**（靠 `goal.*.category`）；多类目并存时剔除非匹配 key |
| C15 | PLAN_TODAY 多任务，只选与问题相关的任务 | **暂不支持（UNSUPPORTED）**——FactSheet 无 `taskCode`/`metricRef`；首版不得用 title 模糊匹配冒充通过；编码阶段对该项记 skip/文档化缺口，**不**伪造成通过条件 |

### 11.4 既有事实来源与切片回归

1. 成功贡献 + 业务相关 → 事实说明。  
2. 仅 PROFILE / 仅 INSIGHT → P13。  
3. missing 不入列；工具 ERROR ≠ GROUNDING_FAIL。  
4. \>6 条稳定截断。

### 11.5 safetyAction 场景 A–D

### 11.6 ALWAYS_OK 风险用例（§6.3）

### 11.7 A5–A7 / 回归约束

预算耗尽 / Planner 超时 / 权限 / DB 异常 **不进 B3**；SSE 断开/超时；B3 **不**重触发 Planner；**不**顺带收紧 ALWAYS_OK。

---

## 12. B3 / B4 边界

| B3 | B4 |
| --- | --- |
| 新请求 GROUNDING_FAIL 降级（已签收） | 原计划：历史 `FAILED+GROUNDING_FAIL` 展示兼容 |
| 新审计动作与 SSE | **B4 CANCELLED**：现有 C 端 FAILED 通用文案已覆盖 v1.2 D10；不实施兼容编码 |

详见 `HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md`。

---

## 13. 风险与待确认汇总

| ID | 内容 | 状态 |
| --- | --- | --- |
| AD-B3-01 | 保留 Outcome；三维分离；`groundingTrigger` 日志/JSON 优先 | **CONFIRMED** |
| AD-B3-02 | 三命名 + 场景 A–D；失败保持 `GROUNDING_FAIL` | **CONFIRMED** |
| AD-B3-03 | 首版不改 ALWAYS_OK；风险用例锁定 | **CONFIRMED** |
| 技术切片白名单 | §8.4 | **CONFIRMED** |
| 业务相关过滤 + 匹配表 | §8.5 / §8.6 | **CONFIRMED** |
| 调用级事实贡献表 | `ToolCallFactContribution` + `contributedFacts` 快照 | **CONFIRMED**；已实现 |
| PLAN 任务细匹配 | FactSheet 缺 `metricRef`/`taskCode` | **UNSUPPORTED**（签收债 · 未解决） |
| `plan.task.{n}` 稳定性 | 序号型 factId | **WARN**（签收债） |
| ALWAYS_OK / 0% / 100% | 已知债 | **未解决**（签收债 · 不本轮修） |
| 未建模有界词表外 NL | 不保证检出 | **签收债** |
| merge 后未登记事实残留 sheet | 可影响接地数字 / 模型摘要 | **签收债** |
| DEDUPED 端到端测 | 缺真实 Invoker 二次进入测 | **签收债** |
| 事实说明前缀「根据你的记录：」 | 相对「只罗列原文」略超 | **签收债** |

完整债表见 `HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md` §4。**不得**描述为已解决。

---

## 14. 当前阶段状态

**B3 正式签收（CONDITIONAL PASS）；B4 CANCELLED；Phase 1-B 以 B3 状态模型为统一基线。**
