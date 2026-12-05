# Healix Agent 健康数据事实可信机制架构设计 v0.1

| 项 | 内容 |
| --- | --- |
| 状态 | **DRAFT** |
| 设计范围 | Patient Agent 健康数据问答 |
| 架构方向 | 系统主导取数，模型负责表达（方案 A） |
| 实施状态 | **尚未授权编码** |
| 依据 | [`HEALIX_AGENT_END_TO_END_EXECUTION_FLOW.md`](./HEALIX_AGENT_END_TO_END_EXECUTION_FLOW.md) 源码审计；方案 A 已确认为架构基线 |
| 关系 | **不是**恢复已移除的 ARR / 复杂语义接地（见 [`HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`](./HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md)）。本设计用「强制取数 + 独立事实校验」替代「回答阶段 Requirement 语义匹配」 |
| 详细设计 | [`HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md)（**PENDING_SIGN_OFF**） |

本文为 v0.1 架构基线；六项详细决策见 v0.2。**不代表**详细设计已签收，也**不代表**授权编码实施。

---

## 1. 设计背景

根据当前《Healix Agent 执行机制说明（源码还原）》及已完成的源码审计，Patient Agent 当前已经具备：

- `HealthUnderstandingService`：健康问题理解。
- `HealthDataRequirementPlanner`：健康数据需求规划。
- `AgentToolInvoker.invokeDirect`：直接执行工具。
- `TurnContext.sheet`（`AssistantFactSheet`）：保存本轮事实数据。
- `AgentExecutionContext.dedupeCache`：保存本轮工具执行结果缓存。
- `PatientAssistantAgent`：执行模型回答。
- `AssistantReplyGuard`：最终回答安全检查。

但现有执行链路仍存在事实可信方面的缺口：

1. Java 已经预取到健康数据，但首轮模型上下文可能只包含事实摘要，不包含具体数值。
2. 模型是否调用工具仍由模型决定，Java 没有强制执行机制。
3. `AssistantReplyGuard` 当前不负责验证回答中的健康数字是否来自真实事实。
4. 事实查询失败、事实不完整和模型回答不可信之间，尚未形成统一的系统级降级机制。

因此，当前机制不能保证每一条健康数据回答都具有可验证的事实来源。

审计钉死的三层对比（现状，非目标态）：

| 链路 | 今天能否确定 |
| --- | --- |
| 数据采集 | 能：DIRECT 预拉可确定查到真实数据（有记录时） |
| 模型执行 | 不能：不能确定模型会发起 Tool Call |
| 答案可信 | 不能：不能确定答案数字来自 EvidenceFact / Tool Result |

---

## 2. 设计目标

建立一条系统可控的健康数据问答链路：

识别数据需求 → 强制执行查询 → 构建事实集 → 模型组织表达 → 校验回答 → 返回用户。

具体目标：

- 健康数据查询不依赖模型主动调用工具。
- 每个健康数据事实都有明确来源和有效性状态。
- 模型只能依据本轮授权提供的事实回答健康数据问题。
- 数据不足、查询失败、模型编造数字时，系统必须有确定的处理结果。
- 保留现有 ReAct 和工具体系，不改变其原有业务职责。
- 能通过自动化测试验证事实获取、模型表达和最终回答之间的关系。

---

## 3. 核心架构决策

### D1：健康数据获取由系统主导

对于识别为需要个人健康数据的问题，Java 必须根据数据需求规划结果执行必要的数据查询。

模型是否主动发起 Tool Call，不再决定基础健康数据是否被获取。

现有工具调用机制继续保留，但不再作为基础健康数据获取的唯一入口。

### D2：事实与模型表达分离

系统负责确定事实：

- 指标及数值。
- 时间范围。
- 变化方向。
- 数据来源。
- 数据完整性。
- 事实有效性。

模型负责自然语言表达：

- 解释事实。
- 组织回答。
- 提供适当的上下文说明。
- 表达不确定性。

模型不能创建、修改或补齐系统没有提供的健康事实。

### D3：事实校验由系统执行

模型生成回答后，Java 必须执行事实校验。

校验失败时，未经校验的模型回答不得直接返回用户。

### D4：事实不足时优先可信降级

当数据不存在、不完整、查询失败或事实无法支持用户问题时，系统应返回明确的不确定性表达。

不允许模型通过推测补齐数据。

---

## 4. 目标执行链路

```text
用户输入
   |
   v
PatientAssistantFacade
   |
   v
PatientReActRunner
   |
   v
健康问题理解
   |
   v
HealthDataRequirementPlanner
   |
   v
MandatoryDataExecutor
   |
   +---- 查询成功
   |        |
   |        v
   |    EvidenceSet
   |        |
   |        v
   |    PatientAssistantAgent
   |        |
   |        v
   |    模型生成回答
   |        |
   |        v
   |    EvidenceValidator
   |        |
   |        +---- PASS
   |        |      |
   |        |      v
   |        |   返回模型回答
   |        |
   |        +---- FAIL
   |               |
   |               v
   |         FallbackAnswerBuilder
   |               |
   |               v
   |           返回可信降级回答
   |
   +---- 查询失败 / 事实不足
            |
            v
       可信降级回答
```

说明：

- `MandatoryDataExecutor` 是拟新增的系统执行职责，不代表当前代码中已经存在同名实现。
- `EvidenceSet` 是拟新增的事实集合概念。
- `EvidenceValidator` 是拟新增的回答事实校验职责。
- 具体类名、接口和现有类复用方式需要在详细设计及源码核对阶段确定。

与**当前**链路的关键差异（仅目标态，勿读成已实现）：

| 点 | 今天（审计） | 本设计目标 |
| --- | --- | --- |
| 预拉后进模型 | envelope 多为条数摘要，具体数字靠模型再调 Tool | 授权事实进入模型上下文 |
| 模型不调 Tool | 可直接文本结束；系统不拦数字 | 仍可表达，但须通过 EvidenceValidator |
| 最终闸门 | Reply Guard 仅安全/禁词 | Reply Guard（安全）+ EvidenceValidator（事实）分立 |

---

## 5. 核心职责划分

| 组件 | 职责 | 设计定位 |
| --- | --- | --- |
| `HealthUnderstandingService` | 理解健康问题 | 复用 |
| `HealthDataRequirementPlanner` | 规划数据需求 | 复用并评估增强 |
| `MandatoryDataExecutor` | 强制执行必要的数据查询 | 新增职责 |
| `EvidenceFact` | 描述单条健康事实 | 评估复用现有 `EvidenceFact` |
| `EvidenceSet` | 管理本轮事实集合 | 新增概念 |
| `PatientAssistantAgent` | 根据事实生成回答 | 保留 |
| `EvidenceValidator` | 校验回答事实 | 新增职责 |
| `FallbackAnswerBuilder` | 构建可信降级回答 | 评估复用现有 fallback |
| `AssistantReplyGuard` | 安全边界检查 | 保留现有职责 |

特别说明：

`AssistantReplyGuard` 和 `EvidenceValidator` 应当是两个不同的逻辑职责。

前者负责安全约束，后者负责事实可信性。不能因为两者都在最终回答阶段执行，就将它们混为一个校验机制。

历史对照：已移除的 ARR / `groundingOk` / soft prove 是把「需求投影 + 数字白名单 + 语义证明」塞进 Reply Guard 的路径，联调误伤高（见 ARR 移除记录）。本设计显式**分拆**校验职责，并要求校验规则可测、可解释；**禁止**在未签收详细设计前把旧 ARR 逻辑原样粘回 Guard。

---

## 6. EvidenceFact 与 EvidenceSet

### 6.1 EvidenceFact

建议事实模型至少包含：

| 字段 | 含义 |
| --- | --- |
| factId | 事实唯一标识 |
| metric | 指标类型，如 weight、bloodPressure、bloodGlucose |
| value | 事实数值或结构化值 |
| unit | 单位 |
| period | 数据对应的时间范围 |
| source | 事实来源 |
| observedAt | 数据观测时间 |
| status | 事实状态 |
| completeness | 数据完整性 |
| provenance | 来源记录或查询依据 |

具体字段类型和枚举值需要结合现有 `EvidenceFact` 实现确定，不在本设计稿中假设现有类已经具备全部字段。

### 6.2 EvidenceSet

`EvidenceSet` 表示当前用户问题对应的事实集合。

建议包含：

- 本轮问题标识。
- 数据需求。
- 查询执行结果。
- 可用事实列表。
- 不可用事实及原因。
- 整体完整性状态。

`EvidenceSet` 必须与当前用户、当前就诊人、当前 Turn 绑定，不能跨用户或跨 Turn 复用。

### 6.3 事实状态

建议至少区分：

- `AVAILABLE`：事实可用。
- `INSUFFICIENT`：事实不足。
- `NOT_FOUND`：没有找到对应数据。
- `QUERY_FAILED`：查询失败。
- `INVALID`：事实不符合有效性要求。

不能将「查询成功」等同于「事实足以回答问题」。

---

## 7. 模型上下文设计

当系统完成必要数据查询后，模型应获得完整且明确的事实输入。

例如用户问：

「最近7天我的体重是增加了还是减少了？」

系统获得事实：

```json
{
  "metric": "weight",
  "period": "last_7_days",
  "change": 1,
  "unit": "kg",
  "direction": "increase",
  "status": "AVAILABLE"
}
```

模型上下文必须明确：

1. 这些数据来自系统查询，不是模型推测。
2. 只能依据提供的事实回答。
3. 不允许补充未提供的起始值、结束值或其他数字。
4. 事实不足时必须明确说明。
5. 不得将其他时间范围的数据当作最近7天的数据。

模型仍然可以调用现有工具完成其他需要的业务操作，但基础健康数据事实不能依赖模型再次主动调用工具才能获得。

---

## 8. EvidenceValidator 设计

### 8.1 校验目标

校验模型回答是否超出系统事实支持范围。

至少覆盖：

- 数值是否有对应事实。
- 单位是否正确。
- 指标是否一致。
- 时间范围是否一致。
- 增加、减少、稳定等方向性结论是否有事实支持。
- 是否将缺失数据表达为确定结论。
- 是否出现事实集之外的健康数字。

### 8.2 校验原则

不能仅依赖简单的数字字符串匹配。

例如：

事实：体重近7日变化 +1kg。

回答：「最近7天体重增加了1kg。」——应当通过。

回答：「最近7天体重下降了1kg。」——应当失败。

回答：「目前体重是71kg。」——如果事实集中没有当前体重事实，也应当失败。

### 8.3 校验失败处理

校验失败后：

1. 不返回未经校验的模型原始回答。
2. 记录失败原因。
3. 优先使用已有事实生成确定性降级回答。
4. 如果事实本身不足，则明确告诉用户目前无法判断。
5. 不允许通过再次生成模型回答来绕过校验。

是否允许有限次数的重新生成，应当作为后续独立决策，不纳入首版必要能力。

与已废弃 ARR 的边界：首版校验应优先覆盖**可枚举断言**（数字、单位、方向词、是否在授权 factId 集合内），避免恢复「Requirement 字段投影 + 散文语义证明」整套机制，除非详细设计另签收。

---

## 9. 异常与降级路径

| 场景 | 系统行为 | 用户获得的结果 |
| --- | --- | --- |
| 查询成功，事实完整，回答校验通过 | 返回模型回答 | 正常解释 |
| 查询成功，事实完整，模型未调用工具 | 仍可基于已获取事实回答 | 正常解释 |
| 查询成功，但事实不足 | 阻止确定性结论 | 明确说明数据不足 |
| 查询失败 | 不允许模型补造数据 | 说明暂时无法获取 |
| 模型生成无事实支持的数字 | 拦截模型回答 | 返回可信降级表达 |
| 模型生成方向性错误 | 拦截模型回答 | 返回事实支持的表达 |
| 模型生成纯解释，没有额外事实断言 | 根据事实和回答语义校验 | 允许通过 |

---

## 10. 与现有 ReAct 的关系

本设计不取消 ReAct。

调整后的职责是：

- 系统负责强制获取基础健康数据。
- 模型负责理解、解释和组织回答。
- ReAct 继续处理需要多步推理、工具组合和业务交互的问题。
- ToolProvider 和现有工具注册机制继续保留。
- 对于已经由 `MandatoryDataExecutor` 获取的事实，应避免同一 Turn 内重复查询。
- 可以评估复用 `AgentExecutionContext.dedupeCache`，但不能将工具缓存直接当作事实校验依据。

ReAct 不再承担「是否获取基础健康数据」的最终决定权。

---

## 11. 首期实施边界

首期建议先限定在 Patient Agent 的健康数据问答：

- 体重。
- 血压。
- 血糖。
- 健康指标趋势。
- 健康目标及方案执行情况。

具体哪些问题必须强制取数，由数据需求规划结果决定，而不是通过简单关键词列表决定。

首期不扩展到 Staff Agent，不改变机构健管师工作台的执行路径。

---

## 12. 验收标准

至少覆盖以下场景：

1. 数据完整，模型正常回答。
2. 数据完整，模型不主动调用工具，仍然可以正确回答。
3. 数据缺失，模型不能编造数字。
4. 数据查询失败，模型不能猜测结果。
5. 模型生成错误数字，必须被拦截。
6. 模型生成错误单位，必须被拦截。
7. 模型生成错误变化方向，必须被拦截。
8. 事实时间范围不一致，必须被拦截。
9. 事实完整但模型只做文字解释，允许通过。
10. 不同用户、不同就诊人、不同 Turn 的事实不能串用。
11. Streaming 模式不能提前输出未经最终事实校验的回答内容。
12. 现有安全 Guard、历史上下文、ReAct 工具调用和已签收契约回归通过。

---

## 13. 非目标

本设计不授权：

- 修改现有生产代码。
- 重构整个 Patient ReAct Runtime。
- 重写 `HealthUnderstandingService`。
- 重写 `HealthDataRequirementPlanner`。
- 删除或替换现有 `EvidenceFact`。
- 删除现有 ToolProvider 或工具注册机制。
- 修改 Staff Agent 链路。
- 修改 Full Trace 架构和已签收契约。
- 升级 LangChain4j。
- 改变现有健康数据查询工具的业务语义。

---

## 14. 当前待确认事项

进入详细设计前，需要进一步确认。下列「源码初判」来自现网审计与类定义阅读，**供详细设计消化，不视为已签收结论**。

### 14.1 现有 EvidenceFact 是否能够直接承载完整事实及来源信息

**源码初判：** 现有 `com.healix.core.assistant.dto.EvidenceFact` 为：

`factId, label, value, unit, observedAt, sourceTable, sourceId`

**有：** 标识、展示标签、值、单位、观测时间、表级/行级 provenance。

**缺（相对 §6.1 建议）：** `metric`、`period`、`status`、`completeness`；`source` 语义拆在 `sourceTable`/`sourceId`；方向/变化量通常写在 `value`/`label` 或依赖固定 `factId`（如 `trend.WEIGHT.delta`），并非一等字段。

**含义：** 不宜假设「现有 record 已够用」；详细设计需在「扩展 EvidenceFact」vs「EvidenceSet 外挂元数据 + 保留现有 record」之间做选择。**禁止**本阶段直接改生产 DTO。

### 14.2 TurnContext.sheet 与新 EvidenceSet 的职责边界

**源码初判：**

- `PatientAssistantTurnContext.sheet` = `AssistantFactSheet`（按 Slice：`TREND` / `GOALS` / …，Slice.status = `OK|EMPTY|STALE|SKIPPED|ERROR`）。
- 工具成功路径 `mergeSheet`；`factContributions` 另表登记，**当前不参与最终校验**。
- envelope 仅用 `summarizeSheetBrief`（条数级），具体数字不进首轮。

**建议边界（待签收）：**

| 对象 | 建议职责 |
| --- | --- |
| `AssistantFactSheet` | 继续作为工具构建/合并的**存储与审计载体** |
| `EvidenceSet` | 面向「本轮问题」的**授权事实视图**：需求、完整性、可用/不可用原因、可交给模型与 Validator 的子集 |
| `dedupeCache` | 仅防同 Turn 重复执行；**不是**校验白名单 |

EvidenceSet 可以是 sheet 的投影 + plan 状态，而不必一开始替换 sheet。

### 14.3 强制取数应放在何处、如何避免重复

**源码初判：** 强制取数雏形已在 `PatientReActRunner.planAndPrefetch` → `prefetchByPlan` → `invokeDirect`。缺口主要是：

1. 预取结果**未**以完整事实进入回答模型上下文；
2. 预取失败/不足与「是否仍让模型自由作答」未统一闸门；
3. 回答可信不依赖「模型是否再 Call」。

**建议落点（待签收）：** 将 `MandatoryDataExecutor` 定义为对现有 `planAndPrefetch`/`prefetchByPlan` 的**职责强化**（同一 Runner 位置），而不是另开第二条并行预拉。重复查询继续依赖现有 SAME_TURN / `dedupeCache`；Mandatory 路径写 cache 后，模型再 Call 同工具应命中缓存而非二次查库。

### 14.4 数值、单位、方向性、时间范围的确定性规则

**源码初判：** 曾用 `groundingNumbers()` 做数字字符串白名单（含散文抽数），已从 Reply Guard **移除**；`factId` 约定较稳定（如趋势 delta），适合做**字段级**授权，而不是全文抽数。

**待详细设计钉死：**

- 授权集合：本轮 EvidenceSet 中 `AVAILABLE` 的 factId → value/unit/direction 映射；
- 方向词：与 `direction` / 符号（+/-）对照表；
- 时间范围：以 plan/period 枚举为准，禁止跨 period 数字互认；
- 首版是否只校验「出现的健康断言」，对无数字纯解释直接 PASS（与验收 §12.9 一致）。

### 14.5 Streaming 如何保证未经校验内容不提前展示

**源码初判（Patient 现网）：** Facade 在 Runner 全程仅发 `progress`；在 `replyGuard.validate` **之后**才 `emit(sse, "replace", …)`。未见将回答模型 token 流式刷到客户端的路径。

**含义：** 在**不改变**现有 SSE 契约的前提下，于 `replace` 前插入 EvidenceValidator，即可满足验收 §12.11「不提前输出未经最终事实校验的回答」。若未来改为 token streaming，必须另开设计，否则会打破本约束。

### 14.6 现有 Planner fallback 如何与统一事实降级衔接

**源码初判：** `runFallback`：有 OK 事实 → `fallbackText`（最多 6 条「· 标签：值」）；否则 `listCapabilities` / `PATIENT_UNAVAILABLE`；`modelUsed=false`。这已是**确定性、可证明**文本。

**建议衔接（待签收）：**

| 触发 | 与本设计关系 |
| --- | --- |
| 无 Agent / Planner abort / 非 PERMISSION·UNKNOWN 异常 | 可归入 `FallbackAnswerBuilder` 的一种入口，优先复用 sheet 罗列 |
| Mandatory 事实不足 / 查询失败 | **不应**再进回答模型；直接可信降级 |
| EvidenceValidator FAIL | 用已有 AVAILABLE 事实生成确定性文案；不足则「无法判断」；**禁止**二次 LLM 绕过 |
| handle 成功但 content 空（现码 `modelUsed=true` + fallbackText） | 详细设计需统一语义，避免与「未跑模型」混淆 |

---

## 15. 当前结论

- 方案 A（系统主导取数，模型负责表达）已确认作为架构设计基线。
- 本文为 **v0.1 DRAFT**：记录目标链路、职责与验收，并附源码初判供详细设计消化。
- **不代表**设计最终签收，**不代表**授权编码实施。
- 下一步：审阅并签收 [`HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md`](./HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md)；签收后再谈实施授权。
