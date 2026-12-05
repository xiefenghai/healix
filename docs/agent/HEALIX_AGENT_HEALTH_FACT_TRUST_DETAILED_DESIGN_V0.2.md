# Healix Agent 健康数据事实可信机制详细设计 v0.2

| 项 | 内容 |
| --- | --- |
| 状态 | **SIGNED_WITH_WARNINGS**（详细设计基线已签收；四处警告已并入正文强制约束） |
| 签收含义 | **不等于**授权编码；不等于启动 P0 |
| 上位文档 | [`HEALIX_AGENT_HEALTH_FACT_TRUST_ARCHITECTURE_V0.1.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_ARCHITECTURE_V0.1.md)（方案 A 基线） |
| 现状依据 | [`HEALIX_AGENT_END_TO_END_EXECUTION_FLOW.md`](./HEALIX_AGENT_END_TO_END_EXECUTION_FLOW.md) |
| 兼容约束 | [`HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`](./HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md)；Phase 1 Runtime 冻结契约 |
| 范围 | Patient Agent 健康数据问答 |
| 实施 | **未授权编码**；不启动 P0；每实施批次须单独授权 |
| 映射附件 | [`HEALIX_AGENT_HEALTH_FACT_ID_MAPPING_V0.1.md`](./HEALIX_AGENT_HEALTH_FACT_ID_MAPPING_V0.1.md)（**SIGNED_WITH_WARNINGS**）；未入表 / PENDING_MAPPING / PROPOSED 不得授权 |

本文把 v0.1 §14 六项推成可签收决策与落点说明。文中类名若标「拟议」，表示详细设计命名建议，实施阶段可微调，但职责边界不得漂移。

### 修订记录（文档批次）

| 批次 | 内容 |
| --- | --- |
| 评审意见归档 | 将架构评审七项结论与四处强制约束写入正文；状态 **SIGNED_WITH_WARNINGS**；**不等于编码授权**；本批次仅改本文档 |
| PHRASE_BLOCK 字段语义 | 修正 §5.4：`degradedFromModel = modelUsed`，与 §6.4 一致；不改 ReplyGuard 职责；不扩大范围 |

---

## 0. 签收摘要

### 0.1 六项决策（已接受基线）

| 编号 | 设计问题 | 决策 |
| --- | --- | --- |
| D1 | EvidenceFact 是否复用 | 保留现有 `EvidenceFact`；缺字段由 EvidenceSet 投影层补齐或受控扩展；禁止无来源推测；**direction 仅允许从明确变化事实推导**（§2.4） |
| D2 | sheet 与 EvidenceSet | sheet = 事实存储；EvidenceSet = 当前问题授权视图；Validator 只认 EvidenceSet；**使用时须与当前 TurnIdentity 再比对**（§4.1） |
| D3 | 强制取数位置 | **强化**现有 `planAndPrefetch` / `prefetchByPlan`；不新增并行预拉 |
| D4 | EvidenceValidator 位置 | 模型回答完成后、用户可见发布前；与 ReplyGuard **分立**；**同步 ApiResult 与 SSE 共用同一最终校验边界**（§5） |
| D5 | 校验如何实现 | 确定性规则；不以第二次 LLM 判真假；非健康数字首期保守放行 |
| D6 | 失败如何降级 | 统一可信降级；Validator FAIL **禁止**二次 LLM 绕过；**MIXED / sufficient 按保守规则**（§6.2） |

### 0.2 全局强制约束（已升格）

1. **事实隔离**：EvidenceSet 绑定 `accountId` / `peopleId` / Turn（及可信 `tenantId`），禁止跨用户、跨就诊人、跨 Turn 复用；**使用前**须用当前 `TurnIdentity` 再确认（不得只依赖构建时写入）。
2. **Streaming / 同步一致性**：`progress` / `ack` 可发；未经适用路径上的 EvidenceValidator 的**回答正文**，不得进入 SSE `replace`，也**不得**写入同步成功响应正文。
3. **可测试性**：`EvidenceValidator.validate(EvidenceSet, TurnIdentity, draftText) → Result` 必须纯确定性，单测无需真实 LLM。
4. **direction 推导收紧（签收警告① / 评审 4.1）**：仅明确变化量（`DELTA` 等）可根据符号推导 INCREASE/DECREASE；`weight.current=71kg` 等 `CURRENT_VALUE`**禁止**推导方向；**禁止仅凭 metric 名称**推导趋势方向。
5. **最终校验共用边界（签收警告③）**：同步与 Streaming 必须走同一套最终回答处理逻辑（ReplyGuard + 适用的 EvidenceValidator），禁止「仅 SSE 接入、同步直通 Runner 原文」。
6. **sufficient / MIXED 保守规则（签收警告④）**：不得因「有一部分事实」就判可回答；见 §6.2。

### 0.3 设计方向与现状差异（勿混读）

| | 现状（审计） | 本详细设计目标 |
| --- | --- | --- |
| 预拉后模型首轮 | envelope 条数摘要，数字靠 Tool Call | 注入 **授权** EvidenceSet 事实 |
| 模型不调 Tool | 可自由报数，无闸门 | 允许表达，须过 Validator |
| 最终闸门 | 仅 ReplyGuard（安全） | ReplyGuard + EvidenceValidator（同步与 SSE 共用） |
| 强制取数 | 已有 DIRECT 预拉，但非「回答可信」闭环 | 同一预拉路径强化为 Mandatory 语义 |

### 0.4 签收声明

- 评审结论：**SIGNED_WITH_WARNINGS**（四处警告已写入正文，实施时不得弱化）。
- **确认的是详细设计，不是编码授权。**
- 不修改生产代码；不启动 P0；不改变 ARR 移除结论；不修改 Phase 1 Runtime / Phase 2 已签收契约。

---

## 1. 类职责与调用关系

### 1.1 职责表

| 组件（现有 / 拟议） | 职责 | 变更性质 |
| --- | --- | --- |
| `HealthUnderstandingService` | 理解问题 → `HealthUnderstanding` | 复用，不重写 |
| `HealthDataRequirementPlanner` | → `HealthDataRequirementPlan` | 复用；评估 `requiredFacts` 与投影映射是否够用 |
| `PatientReActRunner.planAndPrefetch` / `prefetchByPlan` | 理解 → 规划 → 串行 DIRECT | **强化为 Mandatory 执行点**（D3） |
| `MandatoryDataExecutor`（拟议职责名） | 对上列强化职责的逻辑别名；**不是**第二条并行预拉链路 | 新增职责，优先落在 Runner 内方法/协作类 |
| `AssistantFactSheet` + `EvidenceFact` | 本轮事实存储与单条记录 | 复用；D1 |
| `EvidenceSet` + `EvidenceSetBuilder`（拟议） | 按 plan + 授权投影；携带完整性/失败原因 | 新增 |
| `PatientAssistantAgent` | 据 envelope（含授权事实）组织回答 | 保留；改 envelope 内容 |
| `AgentReplyPlainText.sanitize` | 去 Markdown 等 | 复用；仍在 Runner |
| `AssistantReplyGuard` | 安全 / 禁词 | **保持现职责**；不塞入事实校验 |
| `EvidenceValidator`（拟议） | 回答 ⊆ 授权事实 | 新增；D4/D5 |
| `FallbackAnswerBuilder`（拟议） | 统一确定性降级文案 | 评估吸收现有 `fallbackText` / `runFallback`；D6 |
| `PatientAssistantFacade` | SSE **与同步**共用最终回答处理；发布前串联 Guard → Validator（含 TurnIdentity） | 接入点 |
| `TurnIdentity`（拟议） | 当前 Turn 的 accountId / peopleId / tenantId / executionId（或 turnId） | 新增；Validator 比较对象 |

### 1.2 目标调用关系（Patient 健康数据问句）

```text
PatientAssistantFacade.send
  └─ PatientReActRunner.run
        ├─ planAndPrefetch / MandatoryDataExecutor   // D3
        │     ├─ understand
        │     ├─ HealthDataRequirementPlanner.plan
        │     ├─ prefetchByPlan (invokeDirect…)
        │     └─ EvidenceSetBuilder.from(plan, sheet, turn)  // D2
        ├─ [若 needHealthFacts && !EvidenceSet.sufficientForAnswer]
        │     └─ FallbackAnswerBuilder → RunResult(modelUsed=false, degradedFromModel=false)
        ├─ buildEnvelope(+ authorizedFacts from EvidenceSet)
        ├─ PatientAssistantAgent.handle
        └─ sanitize → RunResult(draft, sheet, evidenceSet, modelUsed, …)
  └─ finalizePatientReply(...)   // 同步与 SSE 共用；见 §5
        ├─ AssistantReplyGuard.validate
        ├─ EvidenceValidator.validate(set, currentTurnIdentity, text)  // 适用时
        │     ├─ PASS → finalText；degradedFromModel=false
        │     └─ FAIL → Builder；degradedFromModel=true；无二次 LLM
        └─ 同步写入 ApiResult 正文  /  SSE emit replace → done
```

说明：

- `MandatoryDataExecutor` 可实现为 Runner 包内协作类，由 `planAndPrefetch` 调用；**禁止** Facade 再开一套预拉。
- `EvidenceSet` 应挂在 `PatientAssistantTurnContext`（或 `RunResult`），随 Turn 生命周期销毁。
- **禁止** SSE 与同步各写一套「最终文本」逻辑。

### 1.3 与现有调用点对齐（源码顺序）

| 步骤 | 现码位置 | 本设计调整 |
| --- | --- | --- |
| sanitize | `PatientReActRunner.runPlanner` 在 `handle` 之后 | 保持 |
| ReplyGuard | `PatientAssistantFacade`，`replace` 前 | 保持 |
| EvidenceValidator | **无** | 插在 ReplyGuard **之后**、写入同步正文 / `emit(replace)` **之前** |
| progress | Runner / Facade 进度文案 | 保持；不承载最终数字正文 |

强制顺序：

```text
模型生成 → sanitize → AssistantReplyGuard → EvidenceValidator(set, TurnIdentity, text)
  → 同步 ApiResult 正文 与/或 SSE replace → done
```

与现码拆分点一致：sanitize 在 Runner；Guard+Validator+发布在 Facade 的**共用** `finalizePatientReply`（拟议名）。以「任何用户可见最终正文发布前必须过适用 Validator」为准。

**适用性门控（拟议）：**

| 情况 | 是否跑 EvidenceValidator |
| --- | --- |
| 本轮 EvidenceSet 标记 `requiresHealthFactGate=true` 且草稿来自回答模型 | **是** |
| ReplyGuard `PHRASE_BLOCK`（安全替换文案） | **否**（安全文案不经事实断言） |
| Capability 清单回落 / `listCapabilities` 固定文案 | **否** |
| Mandatory 阶段已因不足/失败走 Fallback、从未进回答模型 | **否**（文案由 Builder 确定性产出；可对 Builder 输出做轻量自检或信任模板） |
| Planner 判定无需健康数据（闲聊等） | **否** |

---

## 2. 数据结构：EvidenceFact → sheet → EvidenceSet

### 2.1 现有 EvidenceFact（复用，D1）

```text
EvidenceFact(
  factId, label, value, unit,
  observedAt, sourceTable, sourceId
)
```

**不**在本阶段假设已有 `metric` / `period` / `status` / `completeness`。

策略：

1. **默认**：投影层（`AuthorizedFact`）从 `factId` 约定、Slice、`HealthDataRequirementPlan.requiredFacts` 推导 metric/period；`status` 落在 EvidenceSet 条目上，而不是改写每条 record 的语义。
2. **仅当投影无法稳定追溯**时，再评估为 `EvidenceFact` **加法扩展**字段（另授权）；禁止借扩展塞入 ARR 式语义框架。
3. EvidenceSet / 投影层 **禁止**臆造 value、unit、direction。

### 2.2 AssistantFactSheet（存储载体）

保持现结构：

- Slice：`code`（TREND / GOALS / …）、`status`（OK / EMPTY / STALE / SKIPPED / ERROR）、`facts[]`
- Turn 内 `mergeSheet` 累积

规则：**sheet 中有某条事实 ≠ 本轮回答授权。**

### 2.3 EvidenceSet（授权视图，拟议）

```text
EvidenceSet
  turnId / executionId
  accountId, peopleId, tenantId     // 隔离键；构建时写入；使用时再与 TurnIdentity 比对
  plan: HealthDataRequirementPlan   // 或必要子集快照
  requiresHealthFactGate: boolean
  overallStatus: AVAILABLE | INSUFFICIENT | NOT_FOUND | QUERY_FAILED | MIXED
  sufficientForAnswer: boolean      // 见 §6.2；进入回答模型的唯一布尔门闩
  entries: List<AuthorizedFact>
  missingRequired: List<MissingFact>
  missingOptional: List<MissingFact> // 可选缺失：可继续，但须标注
  queryFailures: List<QueryFailure>
  authorizedFactIds: Set<String>

AuthorizedFact
  fact: EvidenceFact
  metric: enum/string
  factSemantic: CURRENT_VALUE | DELTA | TREND | GOAL_PROGRESS | …  // 映射表强制字段
  period: enum/string
  direction: INCREASE|DECREASE|STABLE|UNKNOWN|N/A
    // 仅当 factSemantic 允许推导时非 N/A；见 §2.4
  authorizationReason: string
  entryStatus: AVAILABLE|…
  required: boolean                 // 对本问题是否必需

MissingFact
  requiredFactKey, reason, required: boolean

QueryFailure
  toolCode, a6Kind, messageSanitized, blocking: boolean
```

构建原则：

- 输入：`plan` + `sheet` + Turn 身份 +（可选）本轮成功 `factContributions` 作审计旁证。
- 只投影 **映射附件 + plan.requiredFacts** 覆盖的条目；无关 Slice 事实不进入授权集。
- `dedupeCache` 命中时：仍须能从 sheet / contribution 找回 **同源** EvidenceFact；不得只留「缓存命中」而无事实条目。
- `sufficientForAnswer` 计算见 §6.2；**禁止**「有一部分 AVAILABLE 就放行进模型」。

### 2.4 factId → 投影映射与 direction 强制规则

完整映射为**实施前独立签收附件**（§11）。正文只固定规则，不塞满映射行。

#### 2.4.1 factSemantic 必须区分（强制 · 评审约束 4.1）

映射不得「只按指标名称」授权。**禁止仅凭 metric 名称推导趋势方向。** 每条映射至少标明 `factSemantic`（须区分 `CURRENT_VALUE`、`DELTA`、`TREND` 等）：

| factSemantic | 含义 | 可否由 value 符号推导 direction |
| --- | --- | --- |
| `CURRENT_VALUE` | 某时刻测量/当前值（如 71kg） | **否** → direction 固定 `N/A` |
| `DELTA` | 明确变化量（如 +1kg / -1kg） | **是**（+ → INCREASE，− → DECREASE，0 → STABLE） |
| `TREND` | 已由上游给出的趋势结论事实 | 仅当事实本身带方向字段/约定枚举；**禁止**把普通测量值当成 TREND |
| `GOAL_PROGRESS` 等 | 目标/方案进度 | 按映射表；默认不推导涨跌方向 |

**只有明确表示变化量的事实**，才允许通过正负号推导趋势方向：

- `weight.delta = +1kg` → `factSemantic=DELTA` → `direction=INCREASE`
- `weight.delta = -1kg` → `DELTA` → `DECREASE`
- `weight.current = 71kg` → `CURRENT_VALUE` → **不允许**推导 INCREASE 或 DECREASE

实施与单测必须覆盖「当前值正数不被当成上升」的反例。

#### 2.4.2 未入表不得授权（强制）

未进入映射附件的 factId / requiredFact：**不得**因出现在 sheet 中自动获得回答授权。

---

## 3. planAndPrefetch 强化边界（D3）

### 3.1 三个明确职责

在**现有** `planAndPrefetch` → `prefetchByPlan` 路径上完成：

1. 根据 Planner 结果确定**必须**获取的数据（`prefetchTools` / `requiredFacts`）。
2. **强制**串行 `invokeDirect`（保持现 A6：BUSINESS 继续；PERMISSION/UNKNOWN/ABORT 上抛）。
3. 将成功事实与失败状态交给 `EvidenceSetBuilder`（区分 NOT_FOUND / INSUFFICIENT / QUERY_FAILED）。

### 3.2 强化边界（允许 / 禁止）

| 允许 | 禁止 |
| --- | --- |
| 在 Runner 内抽协作类承载 Mandatory + EvidenceSet 构建 | 在 Facade / 新 Filter / 新异步任务再拉一套健康数据 |
| 预拉后构建 EvidenceSet 并写入 TurnContext | Planner 未识别需求时无条件拉全量指标 |
| 缓存命中后仍物化授权事实 | 因 cache hit 丢掉 provenance |
| 事实不足时跳过回答模型，直接 Fallback | 「先让模型猜，再靠 Validator 拦」作为默认策略 |
| 保留模型后续 Tool Call（非基础取数） | 把「是否取到基础健康数据」重新交给模型决定 |

### 3.3 与 envelope 的衔接

`buildEnvelope` 在 `requiresHealthFactGate && sufficientForAnswer` 时：

- 追加 **authorizedFacts** 结构化摘要（含 metric、**factSemantic**、period、value、unit、direction、status）；
- 明确标注：数据来自系统查询；禁止补充未提供数字；禁止串用时间范围；
- 若存在 `missingOptional`，须在授权块标注「可选事实缺失」，禁止模型把可选缺失补成确定数字；
- 可保留 planningSummary，但须继续声明「规划 ≠ 已查数据」；授权块与规划块分节。

`!sufficientForAnswer`（含必需缺失、阻断性查询失败）：**不调用** `handle`，不依赖 Prompt 约束防编造。

### 3.4 重复查询

继续依赖 `AgentExecutionContext.dedupeCache` / SAME_TURN。Mandatory 写入后，模型再 Call 同工具应命中缓存。**校验依据永远是 EvidenceSet，不是 cache 字符串。**

---

## 4. EvidenceValidator：规则与结果模型（D4 / D5）

### 4.1 结果模型（拟议）

```text
EvidenceValidationResult
  outcome: PASS | FAIL
  failureCodes: List<FailureCode>   // 可多码
  details: List<String>             // 可日志；勿默认回传用户原始模型句
  // 可选：抽出的健康断言列表（便于单测）

FailureCode（首期）
  NUMBER_UNSUPPORTED      // 健康数值无授权来源
  UNIT_MISMATCH
  METRIC_MISMATCH
  PERIOD_MISMATCH
  DIRECTION_MISMATCH
  UNSUPPORTED_DETERMINATE_CLAIM  // 缺失/失败却给出确定结论
  IDENTITY_MISMATCH       // EvidenceSet 与当前 Turn 身份不一致（防御）
```

接口形态（可测性约束；**签收警告②强制**）：

```text
TurnIdentity
  accountId, peopleId, tenantId, executionId  // 或 turnId；取自当前 Facade/Runner 正在处理的 Turn

EvidenceValidationResult validate(
    EvidenceSet evidenceSet,
    TurnIdentity currentIdentity,
    String draftText)
```

- **比较双方必须明确（评审约束 4.2）**：`evidenceSet` 内嵌身份 vs **当前正在处理的** `currentIdentity`（Turn）。核对 `accountId`、`peopleId`、`tenantId`（适用时）；executionId/turnId 建议一并核对。
- 仅检查 EvidenceSet「自己写的字段」而不传入当前 Turn，**不合格**。
- **不得**仅依赖 EvidenceSet 创建时写入的身份信息；**不得**使用其他 Turn 或其他就诊人的事实回答当前问题。
- 身份不一致 → `IDENTITY_MISMATCH` → FAIL。
- 允许等价写法：Facade 在调用 Validator 前先做 `assertSameTurn(set, currentIdentity)`，再 `validate(set, draft)`——比较双方与执行位置仍须在设计与测试中写明。
- 无 LLM、无 IO、无跨 Turn 可变白名单。
- 单测：构造 EvidenceSet + **故意错配的** TurnIdentity + draft → 必须 `IDENTITY_MISMATCH`。

### 4.2 校验范围（首期）

**纳入：**

- 健康指标数值（体重 kg、血压 mmHg、血糖 等）
- 单位
- 时间范围表述与授权 period 一致性（可枚举同义：最近7天 / 近一周 ↔ `last_7_days`）
- 趋势方向：仅当断言涉及方向，且授权集中存在**允许 direction 的** DELTA/TREND 类事实
- 「目前体重是 X」类当前值断言：仅当授权集含 `factSemantic=CURRENT_VALUE` 的对应事实

**明确不纳入（避免误伤；附条件接受已确认）：**

- 非健康度量数字：如「建议再记录 3 天」「每天 2 次提醒」——首期**保守放行**；仅当数字与健康指标断言搭配出现时才进入健康断言抽取。
- 安全禁词、诊断措辞：仍归 ReplyGuard。
- 散文文采、共情、无数字的解释：无健康断言则 PASS。

**禁止：** 简单「draft 中所有数字 ⊆ groundingNumbers()」整表白名单；禁止用 `CURRENT_VALUE` 的符号推导方向。

### 4.3 规则求值顺序（拟议）

1. **身份隔离**：`evidenceSet` 身份与 `currentIdentity` 全字段一致；否则 `IDENTITY_MISMATCH` → FAIL。
2. 从 draft 抽取**健康断言候选**（指标词 + 数值 + 可选单位 + 可选方向 + 可选时间词）。
3. 无候选 → PASS。
4. 每个候选按 metric + **factSemantic** 在授权集匹配；方向断言只能匹配 `direction≠N/A` 的条目。
5. 若 `!sufficientForAnswer`（本不应进模型；防御）且 draft 含确定方向/数值结论 → `UNSUPPORTED_DETERMINATE_CLAIM`。
6. 任一失败 → FAIL。

方向匹配示例：

| 事实 | 回答 | 结果 |
| --- | --- | --- |
| DELTA weight last_7_days +1kg | 「最近7天体重增加了1kg」 | PASS |
| 同上 | 「最近7天体重下降了1kg」 | FAIL DIRECTION_MISMATCH |
| 仅有 DELTA、无 CURRENT_VALUE | 「目前体重是71kg」 | FAIL NUMBER_UNSUPPORTED |
| CURRENT_VALUE=71kg | 回答宣称「增加了」且无 DELTA | FAIL DIRECTION_MISMATCH / NUMBER_UNSUPPORTED |

### 4.4 FAIL 后行为（D6）

1. 丢弃模型原始 draft（不写入用户可见 `replace`）。
2. 记审计 / harness 日志：failureCodes + executionId（可记 draft 哈希或截断，策略另定）。
3. `FallbackAnswerBuilder`：若有 AVAILABLE 授权事实 → 确定性句子/条目；否则明确「目前无法判断」并说明缺什么（来自 `missing` / `queryFailures`）。
4. **禁止**再次调用回答模型或「换 Prompt 重试」作为首版路径。

---

## 5. 最终发布时序（SSE **与同步**共用）

### 5.1 强制约束（签收警告③ · 评审约束 4.3）

同步 ApiResult 与 SSE `replace` **必须**经过同一套最终回答处理逻辑（拟议 `finalizePatientReply`）。

适用健康数据回答的强制链：

```text
Runner → sanitize → ReplyGuard → EvidenceValidator（适用时） → 最终响应
         （同步 ApiResult 正文 与/或 SSE replace）
```

任何健康数据回答在写入同步成功响应正文或发出 SSE `replace` 之前，都必须完成 `AssistantReplyGuard` 以及适用的 `EvidenceValidator`（含 `TurnIdentity`）。

**禁止**：

- 同步接口绕过 `EvidenceValidator`（适用路径上）；
- SSE 已接入 Validator，而同步仍直接返回 Runner 原始 `draft`；
- 提前向 SSE 客户端发布未经事实校验的回答正文。

### 5.2 SSE 目标时序

```text
ack
progress*                    // 思考/查看记录等；无最终数字正文承诺
… Runner（Mandatory → [Agent?] → sanitize）…
finalizePatientReply         // 与同步共用
  AssistantReplyGuard
  EvidenceValidator(set, currentIdentity, text)  // 适用时
replace { text: finalText }
done
```

失败路径：`error` + 不发成功语义的 `replace`（保持现 Facade 契约）；或安全/降级文案经 `replace` 后 `done`。

### 5.3 其他强制约束

- 不得将回答模型 token 流式刷到客户端（现网 Patient 亦未这样做；**改变须另开设计**）。
- `progress` 文案不得粘贴未校验的模型正文或未授权具体健康数值。

### 5.4 共用 finalize 伪代码（签收用）

```text
function finalizePatientReply(runResult, currentIdentity) -> FinalReply
  draft, sheet, evidenceSet, modelUsed, degradedFromModel ← runResult
  guarded ← replyGuard.validate(..., draft, sheet)
  if guarded.PHRASE_BLOCK:
      // 与 §6.4 一致：模型草稿被安全/能力文案替换 ⇒ degradedFromModel = modelUsed
      // （调用过回答模型则为 true；从未调用模型则为 false）
      return FinalReply(
          安全或能力回落文案,
          modelUsed = modelUsed,
          degradedFromModel = modelUsed,
          …)
  if shouldGate(evidenceSet):
      vr ← evidenceValidator.validate(evidenceSet, currentIdentity, guarded.text)
      if vr.FAIL:
          return FinalReply(fallbackBuilder.build(evidenceSet, vr),
                            modelUsed=modelUsed, degradedFromModel=true, …)
      return FinalReply(guarded.text, modelUsed=modelUsed, degradedFromModel=false, …)
  return FinalReply(guarded.text, modelUsed=modelUsed, degradedFromModel, …)

// SSE
final ← finalizePatientReply(...)
emit replace(final.text); emit done(...)

// 同步
final ← finalizePatientReply(...)   // 同一函数
apiResult.content ← final.text      // 不得绕过
```

---

## 6. Fallback 状态转换（D6）

### 6.1 统一入口

`FallbackAnswerBuilder` 吸收 / 包装：

- 现有 `runFallback` + `fallbackText`（最多 6 条「· 标签：值」）
- Mandatory 不足/失败
- EvidenceValidator FAIL

对外仍可保留 `runFallback` 方法名，但语义归入「可信降级」。

### 6.2 overallStatus、MIXED 与 sufficientForAnswer（签收警告④ · 评审约束 4.4）

`EvidenceSet.sufficientForAnswer`（文中亦称 sufficient）为首期进入回答模型的**唯一布尔门闩**，须与 overallStatus 一致：

| 条件 | overallStatus | sufficientForAnswer | 是否进回答模型 |
| --- | --- | --- | --- |
| **必需事实全部可用**，且无阻断性 QUERY_FAILED | `AVAILABLE`；若仅有可选缺失可为 `MIXED` | **true** | 是（须明确记录/标注 optional missing） |
| **任意必需事实缺失或不足** | `INSUFFICIENT` 或 `NOT_FOUND` | **false** | **否** → Builder |
| **存在阻断性查询失败** | `QUERY_FAILED` | **false** | **否** → Builder |
| 可选事实缺失但不影响当前问题 | 见上：可与必需齐全并存为 `MIXED` | **true**（仅当必需已齐） | 是；缺失状态必须记录 |
| 部分必需可用、部分必需缺失 | **不得**因部分可用判可回答；归入 `INSUFFICIENT`（即便诊断标签写 MIXED，`sufficientForAnswer` 仍为 false） | **false** | **否** |

对 `MIXED` 的首期定义：

- **允许** `overallStatus=MIXED` 表示「必需齐全 + 可选缺失」→ `sufficientForAnswer=true`，可进模型，但必须明确记录缺失的可选事实。
- **禁止**用 `MIXED` 表示「必需事实残缺但仍可答」。必需残缺一律 `sufficientForAnswer=false`。
- §2.3 字段、§3.3 envelope 门闩、本节状态机必须使用同一套规则。

```text
                    ┌─ PERMISSION/UNKNOWN/CONTEXT_* ─→ 上抛 / FAILED（现契约）
Mandatory 执行 ─────┤
                    ├─ 无需健康闸门 ─→ 既有 ReAct（不强制闸门）
                    └─ 需要闸门 ─→ build EvidenceSet
                                      ├─ sufficientForAnswer ─→ 回答模型 → finalize(Guard→Validator)
                                      │     （AVAILABLE，或 MIXED且仅可选缺失）
                                      │                    ├─ PASS → 用户可见模型文
                                      │                    └─ FAIL → Builder（degradedFromModel=true）
                                      ├─ !sufficient（必需 INSUFFICIENT/NOT_FOUND）→ Builder
                                      └─ !sufficient（阻断 QUERY_FAILED）→ Builder
Planner/Agent 不可用或 abort(非 CONTEXT) → Builder（现 runFallback 语义）
```

### 6.3 两类失败对照

| 失败类型 | 用户结果 | 是否进回答模型 |
| --- | --- | --- |
| 查询失败或必需事实不足 | 说明无法判断 / 缺什么 / 暂时无法获取 | **否** |
| Validator FAIL | 丢弃模型句；基于已验证事实确定性表达，或无法判断 | 已进过；**禁止再进** |

### 6.4 modelUsed 与 degradedFromModel（评审第 6 项已选定）

保留现有 `modelUsed` **统计语义不得改变**；**新增** `degradedFromModel`：

| 字段 | 含义 |
| --- | --- |
| `modelUsed=true` | 本轮确实调用过回答模型 |
| `modelUsed=false` | 本轮没有调用回答模型 |
| `degradedFromModel=true` | 模型生成过草稿，但最终草稿被丢弃，用户收到确定性降级结果 |
| `degradedFromModel=false` | 没有发生模型草稿被降级替换 |

| 场景 | modelUsed | degradedFromModel |
| --- | --- | --- |
| 模型回答，Validator PASS | true | false |
| 模型回答，Validator FAIL，Builder 接管 | true | true |
| 模型回答，ReplyGuard PHRASE_BLOCK，安全/能力文案替换 | true | true |
| 模型返回空内容，Fallback 接管 | true | true |
| Mandatory 不足，直接 Builder | false | false |
| 查询失败，直接 Builder | false | false |
| 未调用模型即 PHRASE_BLOCK（极少；若发生） | false | false |

（无 Agent / Planner abort → Builder：同「未调用回答模型」，`modelUsed=false`，`degradedFromModel=false`。）

实施不得静默混用或省略 `degradedFromModel`。

---

## 7. 测试与验收

### 7.1 单测（无 LLM）

| 用例 | 输入 | 期望 |
| --- | --- | --- |
| V-PASS-方向 | delta=+1 + 「增加了1kg」 | PASS |
| V-FAIL-方向 | 同上 + 「下降了1kg」 | DIRECTION_MISMATCH |
| V-FAIL-当前值 | 无 current weight + 「目前71kg」 | NUMBER_UNSUPPORTED |
| V-PASS-无断言 | 有事实 + 纯解释无数字 | PASS |
| V-PASS-非健康数字 | 「再记录3天」无体重断言 | PASS |
| V-FAIL-单位 | 事实 kg + 回答「增加1斤」且未授权斤 | UNIT_MISMATCH（若首期支持单位别名表则按表） |
| V-FAIL-period | 授权 last_7_days + 「最近30天…」确定结论 | PERIOD_MISMATCH |
| V-FAIL-缺失却确定 | overall INSUFFICIENT + 「肯定涨了2kg」 | UNSUPPORTED_DETERMINATE_CLAIM |
| V-ISO | EvidenceSet.peopleId ≠ currentIdentity.peopleId | IDENTITY_MISMATCH |
| V-DIR-当前值 | CURRENT_VALUE=71 不得推出 INCREASE | direction=N/A；答「增加了」→ FAIL |
| B-投影 | sheet 有无关 BMI 事实，plan 只要 weight delta | EvidenceSet 不含 BMI；答 BMI 数字 → FAIL |
| M-不足跳过模型 | 任意必需缺失 | 不调用 Agent；sufficientForAnswer=false；Builder |
| M-MIXED-可选 | 必需齐全 + 可选缺失 | sufficient=true；可进模型；envelope 标注 optional missing |
| M-MIXED-必需残缺 | 部分必需可用 | sufficient=false；跳过模型 |
| F-SYNC-SSE | 同步与 SSE 均走 finalize | 两边最终正文一致过 Guard+Validator |

### 7.2 集成 / 契约

- 安全 Guard、历史上下文、ReAct Tool、A6、SSE ack/progress/replace/done、**同步 ApiResult**、已签收 Patient 契约回归。
- 模型不调 Tool、但 `sufficientForAnswer` + envelope 含授权事实 → 仍可 PASS（验收核心）。
- Staff 链路零改动冒烟。

### 7.3 真实 C 端验收（签收后、授权实施后）

对应架构 v0.1 §12 十二条；特别强调：

- 流式界面不得先闪现未校验模型句再被 replace「纠正」（现架构单次 replace 已规避；实施后勿引入 token 流）。
- 跨就诊人切换后旧 EvidenceSet 不可见。

---

## 8. 与 ARR 移除、Phase 1/2 契约的兼容边界

| 允许 | 禁止 |
| --- | --- |
| 新增独立 `EvidenceValidator` | 把数字接地 / ARR / soft prove 加回 `AssistantReplyGuard` |
| 授权视图 + 可枚举健康断言 | 恢复 AnswerRequirement 投影体系、GroundingFallback、P13 语义堆 |
| 强化 `planAndPrefetch` | 重构整个 Patient ReAct Runtime / 升级 LangChain4j |
| 复用 EvidenceFact / sheet / dedupeCache | 删除 ToolProvider；改 Staff；改 Full Trace 已签收契约 |
| 确定性 Fallback | Validator FAIL 后二次 LLM 绕过 |
| 扩展事实字段（另授权） | 无来源的「补齐」事实 |

Phase 2 Understanding / Planner **保留**；本设计补的是「取数强制 + 回答闸门」，不是推倒重来。

---

## 9. 实施分期建议（签收后另授权）

仅规划，**非本轮实施许可**：

| 阶段 | 内容 |
| --- | --- |
| P0 | EvidenceSetBuilder + Turn 挂载；envelope 注入授权事实；不足则跳过模型 |
| P1 | EvidenceValidator 首期规则 + Facade 接入 + 单测矩阵 |
| P2 | FallbackAnswerBuilder 统一 runFallback / Validator FAIL |
| P3 | 映射表扩至血压/血糖/目标；C 端抽样验收 |

每阶段单独授权与回归。

---

## 10. 待签收清单 → 七项评审结论归档

| §10 | 评审意见（原文归档） | 评审结论 | 正文落点 |
| --- | --- | --- | --- |
| 1 | D1–D6 决策表 | **接受** | §0.1 |
| 2 | 三条全局约束升格为强制约束 | **接受** | §0.2-1..3 |
| 3 | Validator 在 Facade、ReplyGuard 之后；同步与 SSE 共用最终校验边界 | **接受**（附条件已并入强制） | §1.3、§5 |
| 4 | 非健康数字首期保守放行；校验聚焦健康指标断言 | **接受** | §4.2 |
| 5 | Mandatory 不足时跳过回答模型 | **接受** | §3.2、§6.2 |
| 6 | 保留 modelUsed 原语义，新增 degradedFromModel | **明确选择** | §6.4 |
| 7 | factId 映射表作为实施前独立签收附件 | **接受** | §11 |

**评审状态：`SIGNED_WITH_WARNINGS`**

含义：详细设计基线可以签收；四处警告已升格为正文强制约束。  
**这是详细设计评审签收，不代表编码授权。**

### 10.1 四处设计约束归档对照

| 评审约束 | 摘要 | 正文落点 |
| --- | --- | --- |
| 4.1 D1 方向推导 | 仅变化量可推方向；current 不可；须区分 factSemantic；禁仅凭 metric | §2.4、§0.2-4 |
| 4.2 D2/D5 身份校验 | `validate(set, TurnIdentity, draft)`；使用时再比对；不一致 → IDENTITY_MISMATCH | §4.1、§0.2-1 |
| 4.3 D4 同步/SSE | Runner→sanitize→ReplyGuard→EvidenceValidator→最终响应；禁同步绕过 | §5、§0.2-5 |
| 4.4 D6 MIXED | 必需全可用才可答；必需缺失/阻断失败跳过模型；可选缺失可继续但须记录 | §6.2、§2.3、§0.2-6 |

### 10.2 实施边界（签收重申）

- 不修改生产代码；不启动 P0/P1/P2/P3。
- 不改变 ARR 移除结论；不修改 Phase 1 Runtime / Phase 2 已签收契约；不改 Full Trace 已签收架构。
- 每个实施批次仍需单独授权。
- **不得**将本次设计签收解释为编码授权。

**当前结论：** 详细设计基线 **SIGNED_WITH_WARNINGS**。确认的是详细设计，**不是**编码授权。

---

## 11. factId 映射附件要求（实施前独立签收）

**决策（§10 第 7 项）：** 映射表作为实施前独立签收附件；**本评审文档批次不要求在 v0.2 正文内补齐全部实际映射行，也不得凭空编造 factId。**

独立附件须至少包含字段：

| 字段 | 要求 |
| --- | --- |
| factId / requiredFact | 明确事实标识 |
| metric | 体重、血压、血糖等 |
| factSemantic | CURRENT_VALUE / DELTA / TREND / GOAL_PROGRESS 等 |
| unit | 原始单位及允许别名 |
| period | 时间范围来源 |
| direction | 是否允许推导及推导依据（仅 DELTA 等） |
| source | 对应数据来源 |
| testCases | 正确映射与错误映射（含「当前值不得推导方向」） |

**强制：** 未进入映射表的 factId，不得因出现在 sheet 中就自动获得回答授权。

已签收附件：[`HEALIX_AGENT_HEALTH_FACT_ID_MAPPING_V0.1.md`](./HEALIX_AGENT_HEALTH_FACT_ID_MAPPING_V0.1.md)（**SIGNED_WITH_WARNINGS**）。

**门禁：** 映射已签收，可进入 **P0 实施方案评审**；映射签收 ≠ P0 编码授权。P0 方案见 [`HEALIX_AGENT_HEALTH_FACT_TRUST_P0_IMPLEMENTATION_PLAN.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_P0_IMPLEMENTATION_PLAN.md)（方案稿，未授权编码）。
