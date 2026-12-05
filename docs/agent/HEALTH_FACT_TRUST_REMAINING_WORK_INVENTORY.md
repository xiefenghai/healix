# Healix Agent Health Fact Trust — 余项基线盘点（P0 完成后）

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALTH_FACT_TRUST_REMAINING_WORK_INVENTORY` |
| 性质 | **只读**架构与代码盘点；**非**编码任务；**非** P1/P2/P3/D4 方案签收 |
| 盘点日期 | 2026-12-05 |
| 基线 | P0 S0–S6 已实施（见 `HEALIX_AGENT_HEALTH_FACT_TRUST_P0_ACCEPTANCE_RECORD.md`） |
| 上位设计 | v0.2 `SIGNED_WITH_WARNINGS`；Mapping v0.1 `SIGNED_WITH_WARNINGS` |
| 本轮改动 | 仅新增本文档；未改生产代码 / 测试 / Prompt / 配置 |

状态枚举（用于下文各项）：`IMPLEMENTED` | `PARTIALLY_IMPLEMENTED` | `NOT_IMPLEMENTED` | `NEEDS_VERIFICATION`

---

## 1. 当前 P0 真实代码基线

### 1.1 包与类型一览（均在 `backend/health-agent`）

| 类型 | 路径 | 状态 |
| --- | --- | --- |
| `EvidenceSet` | `.../assistant/evidence/EvidenceSet.java` | **IMPLEMENTED** |
| `EvidenceSetBuilder` | `.../assistant/evidence/EvidenceSetBuilder.java` | **IMPLEMENTED**（P0 投影范围） |
| `AuthorizedFact` | `.../assistant/evidence/AuthorizedFact.java` | **IMPLEMENTED** |
| `MissingFact` | `.../assistant/evidence/MissingFact.java` | **IMPLEMENTED** |
| `QueryFailure` | `.../assistant/evidence/QueryFailure.java` | **IMPLEMENTED** |
| `EvidenceOverallStatus` | `.../assistant/evidence/EvidenceOverallStatus.java` | **IMPLEMENTED** |
| `FactDirection` | `.../assistant/evidence/FactDirection.java` | **IMPLEMENTED** |
| `TurnIdentity` | `.../assistant/evidence/TurnIdentity.java` | **IMPLEMENTED**（fail-closed） |
| `FactIdMappingRules` | `.../assistant/evidence/FactIdMappingRules.java` | **IMPLEMENTED**（签收可授权子集） |
| `PatientAssistantTurnContext` EvidenceSet 挂载 | `.../assistant/react/PatientAssistantTurnContext.java` | **IMPLEMENTED** |
| Runner 门闩 / Envelope | `.../assistant/react/PatientReActRunner.java` | **IMPLEMENTED** |
| `EvidenceValidator` | — | **NOT_IMPLEMENTED** |
| `FallbackAnswerBuilder` | — | **NOT_IMPLEMENTED** |
| `finalizePatientReply`（设计拟议共用链） | — | **NOT_IMPLEMENTED**（现为 Facade 内联 ReplyGuard） |
| `healix.agent.patient.evidence-set.enabled` | — | **NOT_IMPLEMENTED**（本仓库未见） |

### 1.2 EvidenceSet 实际字段

```text
EvidenceSet
  identity: TurnIdentity
  requiresHealthFactGate: boolean
  overallStatus: EvidenceOverallStatus   // AVAILABLE | INSUFFICIENT | NOT_FOUND | QUERY_FAILED | MIXED
  sufficientForAnswer: boolean
  entries: List<AuthorizedFact>          // 授权投影，非整张 sheet
  missingRequired / missingOptional: List<MissingFact>
  queryFailures: List<QueryFailure>
  authorizedFactIds: Set<String>         // 由 entries 派生
```

`AuthorizedFact`：`EvidenceFact fact` + `metric` / `factSemantic` / `period` / `direction` / `authorizationReason` / `required`。

底层 `EvidenceFact`（`health-core`，**未在 P0 改契约**）：

```text
factId, label, value, unit, observedAt, sourceTable, sourceId
```

**不含**独立 `status` 字段；Envelope 注入时用切片为 OK 的约定写死 `status=OK`（`PatientReActRunner.appendAuthorizedFacts`）。

### 1.3 构建规则（Builder）

入口：`EvidenceSetBuilder.build(plan, sheet, identity, inCare, queryFailures)`。

| 规则 | 实现要点 | 状态 |
| --- | --- | --- |
| 无健康闸门（如仅 CAPABILITIES/SERVICE） | `requiresHealthFactGate=false`，`sufficient=true`，entries 空 | **IMPLEMENTED** |
| blocking `QueryFailure` | `overallStatus=QUERY_FAILED`，`sufficient=false` | **IMPLEMENTED** |
| `PENDING_MAPPING` requiredFact | `BP_TREND`/`BMI_TREND` → missing + `!sufficient` | **IMPLEMENTED** |
| WEIGHT_CURRENT 互斥分支 A/B | Care+goal.current vs Free/latest+非 stale | **IMPLEMENTED** |
| 字面 factId | 如 `trend.bp.latest`；`trend.BLOOD_PRESSURE.latest` 不命中 | **IMPLEMENTED** |
| ERROR slice 跳过 | `indexFacts` 跳过 `STATUS_ERROR` | **IMPLEMENTED** |
| optional 缺失 | `MIXED` + `sufficient=true`（required 齐） | **IMPLEMENTED** |
| Envelope 标注 missingOptional | 设计 v0.2 §3.3 要求；`appendAuthorizedFacts` **未**写出可选缺失注记 | **NOT_IMPLEMENTED**（相对设计；P0 验收未强制） |
| period 来自问句 `HealthTimeRange` | period 由 `FactIdMappingRules.periodForAuthorizedFactId` **静态**映射；未写入问句时间窗 | **PARTIALLY_IMPLEMENTED**（有 period 字段，非问句驱动） |

### 1.4 身份校验规则（TurnIdentity + TurnContext）

| 规则 | 位置 | 状态 |
| --- | --- | --- |
| 核心字段非空 | `TurnIdentity.hasCoreIdentity` / `matches` | **IMPLEMENTED** |
| executionId 双方非空且相等 | `matchesStrict`；双方皆空 → false | **IMPLEMENTED** |
| `turnIdentity()` 取 `AgentExecutionContext.executionId` | `PatientAssistantTurnContext.turnIdentity()` | **IMPLEMENTED** |
| attach / require 再比对 | `attachEvidenceSet` / `requireEvidenceSetMatchingTurn` | **IMPLEMENTED** |
| `close()` 清空 evidenceSet | `PatientAssistantTurnContext.close` | **IMPLEMENTED** |

测试依据：`TurnIdentityTest`；`EvidenceSetBuilderTest` attach 系列；`PatientReActRunnerEvidenceGateTest` 身份错配。

### 1.5 Patient 调用链（真实）

```text
PatientAssistantFacade.send
  → AgentExecutionContext.open(...)          // executionId 可用
  → PatientReActRunner.run(...)
       PatientAssistantTurnContext.open(...)
       runPlanner:
         planAndPrefetch(userMessage)
           → understandingService.understand
           → HealthDataRequirementPlanner.plan(understanding, turn.inCare)
           → prefetchByPlan → toolInvoker.invokeDirect（BUSINESS → QueryFailure(blocking=true)）
         mountEvidenceAndAllowHandle(turn, queryFailures)
           → EvidenceSetBuilder.build(..., turn.inCare(), failures)
           → attachEvidenceSet / requireEvidenceSetMatchingTurn
           → requiresHealthFactGate && !sufficient → false
         [若 false] degradeWithoutModel → fallbackText → RunResult(modelUsed=false)
         [若 true]  buildEnvelope(+ planningSummary + authorizedFacts)
                   recheckEvidenceBeforeHandle
                   agent.handle(executionId, envelope)
                   sanitize → RunResult(modelUsed=true)
       finally PatientAssistantTurnContext.close()  // **清空 evidenceSet**
  → replyGuard.validate(tenantId, peopleId, draft, sheet)   // 仅禁词/Safety；无数字接地
  → finishAssistant / SSE replace+done（或 FAILED error）
```

关键方法签名（Runner）：

- `List<QueryFailure> planAndPrefetch(String userMessage)`
- `List<QueryFailure> prefetchByPlan(HealthDataRequirementPlan plan)`
- `boolean mountEvidenceAndAllowHandle(PatientAssistantTurnContext turn, List<QueryFailure> queryFailures)`
- `private RunResult degradeWithoutModel(PatientAssistantTurnContext turn, boolean inCare)`
- `static void appendAuthorizedFacts(StringBuilder sb, EvidenceSet set)`
- `RunResult`：**无** `evidenceSet` / `degradedFromModel` 字段（相对设计为 **PARTIALLY_IMPLEMENTED** / P0 有意最小）

### 1.6 已实现 vs 尚未实现（P0 边界内对照设计）

| 能力 | 状态 |
| --- | --- |
| prefetch 后 EvidenceSet 构建与挂载 | **IMPLEMENTED** |
| insufficient 跳过 `handle` | **IMPLEMENTED** |
| authorizedFacts 注入（与 planningSummary 分节） | **IMPLEMENTED** |
| fallback 不二次调用回答模型 | **IMPLEMENTED** |
| RunResult 携带 EvidenceSet | **NOT_IMPLEMENTED** |
| Facade 消费 EvidenceSet / Validator | **NOT_IMPLEMENTED** |
| Envelope 可选缺失标注 | **NOT_IMPLEMENTED** |
| 功能开关热关断 | **NOT_IMPLEMENTED** |

---

## 2. P1：EvidenceValidator — 现状与缺口

设计接口（v0.2 §4，**方案未单独再签收为编码授权**）：

`EvidenceValidationResult validate(EvidenceSet, TurnIdentity currentIdentity, String draftText)`  
接入点拟议：`finalizePatientReply`（ReplyGuard 之后、同步正文/SSE replace 之前）。

### 2.1 校验需求逐项

| # | 需求 | 已有字段/逻辑 | 缺失 | 建议校验位置 | 状态 |
| --- | --- | --- | --- | --- | --- |
| P1-1 | Turn 身份一致性 | `EvidenceSet.identity`；`TurnIdentity.matchesStrict`；TurnContext attach/require | Facade 侧**无**现成 `currentIdentity` 传入 Validator；`RunResult` 无 set；`close()` 已清 set | Facade finalize：用 cmd + `AgentExecutionContext` 构造 `TurnIdentity`，与 **传出的** set 比对 | 身份原语 **IMPLEMENTED**；端到端接线 **NOT_IMPLEMENTED** |
| P1-2 | factId ↔ Mapping 授权 | `FactIdMappingRules.isAuthorizedFactId`；`authorizedFactIds`；Builder 已过滤未授权 | Validator 仍须对 **draft 抽取的断言** 做匹配，不能只信 set 内 id | Validator 内 metric+factSemantic 匹配 | 授权表 **IMPLEMENTED**；draft 断言抽取 **NOT_IMPLEMENTED** |
| P1-3 | 必需事实齐全 | `sufficientForAnswer`；`missingRequired`；门闩已阻断进模型 | 防御：若仍进模型且 `!sufficient` + 确定结论 → `UNSUPPORTED_DETERMINATE_CLAIM`（设计 §4.3） | Validator 防御分支 | 门闩侧 **IMPLEMENTED**；Validator 防御 **NOT_IMPLEMENTED** |
| P1-4 | 值/单位/时间/来源有效 | `EvidenceFact.value/unit/observedAt/sourceTable/sourceId`；`AuthorizedFact.metric/period` | **不得臆造字段**；`sourceId` 在多处写入可为 null（Mapping 已注明）；无独立「有效性」枚举；无 Validator 规则码 | Validator：值解析+单位枚举；来源弱证明策略须产品钉死 | 字段存在 **IMPLEMENTED**；规则引擎 **NOT_IMPLEMENTED** |
| P1-5 | 时间范围符合本轮问题 | 授权 `period` 静态（`last_7_days` / `as_of_observation`）；问句有 `HealthUnderstanding.timeRange` | EvidenceSet **未绑定**问句 `HealthTimeRange`；无同义词典（「近一周」↔`last_7_days`） | Validator +（可选）构建时写入 questionPeriod | **PARTIALLY_IMPLEMENTED**（有 period，无问句对齐） |
| P1-6 | 趋势方向证据 | `FactDirection`；仅 DELTA 由 value 符号推导；CURRENT → N_A | draft 方向词抽取与匹配未实现 | Validator DIRECTION_MISMATCH | 事实侧方向 **IMPLEMENTED**；文本校验 **NOT_IMPLEMENTED** |
| P1-7 | 查询失败/空/部分可区分 | `EvidenceOverallStatus`；`QueryFailure`；`missingRequired/Optional`；BUSINESS→blocking failure | Facade/审计未结构化消费这些字段；空 content 与门闩降级共用 fallback 文案路径 | Validator + FallbackBuilder 消费 status | 模型字段 **IMPLEMENTED**；发布链消费 **NOT_IMPLEMENTED** |

### 2.2 P1 阻塞点（源码级）

1. **`RunResult` 无 `evidenceSet`**，且 `run()` 的 `finally` **必定** `TurnContext.close()` 清空挂载 → Facade **当前无法**在 ReplyGuard 之后拿到本轮 EvidenceSet，除非：
   - 在 `close` 前拷贝进 `RunResult`，或
   - 改变生命周期（均属编码变更，须另授权）。
2. **无 draft 健康断言抽取器**（设计明确禁止「draft 全数字 ⊆ groundingNumbers」整表白名单）。
3. **`AssistantReplyGuard` 仅禁词/Safety**（`AssistantReplyGuard.java`）——数字接地职责已移除；Validator **不得**塞进 Guard 改职责（冻结约束）。
4. **无** `EvidenceValidationResult` / `FailureCode` 类型。

**P1 整体状态：`NOT_IMPLEMENTED`（依赖 P0 字段为 PARTIAL 就绪）。**

---

## 3. P2：FallbackBuilder 与 FAIL 终态语义

### 3.1 现有降级路径

| 触发 | 方法 | 是否调回答模型 | 文案来源 | 状态 |
| --- | --- | --- | --- | --- |
| 健康闸门不足 / 身份不全 / 挂载失败 | `degradeWithoutModel` | 否 | `fallbackText(turn)`（遍历 **sheet** OK 事实，最多 6 条） | **IMPLEMENTED**（P0） |
| agent 不可用 / abort（非 CONTEXT）/ 部分 RuntimeException | `runFallback` | 否 | 有 OK 事实→`fallbackText`；否则 DIRECT `listCapabilities` | **IMPLEMENTED** |
| handle 返回空 content | `runPlanner` 内 | 否（当轮已调过 handle） | `fallbackText` | **IMPLEMENTED** |
| Input Guard / ReplyGuard PHRASE_BLOCK | Facade | 不进 Runner / 替换文案 | 固定拒答或 capabilityFallback | **IMPLEMENTED**（既有） |
| Validator FAIL → FallbackBuilder | — | 设计要求禁止再调模型 | — | **NOT_IMPLEMENTED** |

### 3.2 可复用确定性表达

- **有**：`fallbackText` 拼接 sheet 标签+value+unit；`capabilityFallback`；InputGuard 固定回复。
- **缺口**：未按 `EvidenceSet.entries` / `missingRequired` / `queryFailures` 生成「有什么 / 缺什么」；`fallbackText` 可能带出 **未授权** sheet 事实（与授权视图不一致）→ P2 风险。
- 状态：**PARTIALLY_IMPLEMENTED**（有确定性字符串能力，非设计中的 FallbackAnswerBuilder）。

### 3.3 Validator FAIL 后不调模型 / 同步·SSE 一致

| 问题 | 现状 | 状态 |
| --- | --- | --- |
| FAIL 后不调回答模型 | 无 Validator；门闩路径已保证不足时不调 handle | 门闩 **IMPLEMENTED**；FAIL 后链 **NOT_IMPLEMENTED** |
| 同步与 SSE 同一 finalize | Facade `send` 共用一段；仅 ReplyGuard，无 Validator 段 | 共用入口 **PARTIALLY_IMPLEMENTED**；完整 finalize **NOT_IMPLEMENTED** |
| `degradedFromModel` 契约 | `RunResult` / Facade **无**该字段；不得擅自定义终态语义 | **NOT_IMPLEMENTED**（且 P0 验收禁止静默定契约） |
| 重复降级 / 状态覆盖 | 门闩降级后再经 ReplyGuard；PHRASE_BLOCK 可再次改写文案；BUSINESS 失败既记 QueryFailure 又可能 sheet 空→fallbackText 通用句 | **NEEDS_VERIFICATION**（需 P2 设计钉死优先级）；源码可见多层改写点 |

**P2 整体：`NOT_IMPLEMENTED`（可部分复用 fallbackText，但不能当作已完成 Builder）。**

---

## 4. P3：Mapping 扩展与 C 端抽样

### 4.1 代码已授权 factId（`FactIdMappingRules`）

**精确集合：**  
`trend.WEIGHT.{delta,latest,points,stale}`，`trend.BLOOD_GLUCOSE.{delta,latest}`，`trend.bp.latest`，`plan.done`，`plan.total`。

**模式：** `goal.{key}.` + 后缀  
`progressPct|remaining|reached|current|currentAt|target|name|direction|missing`  
（`.target` 等语义仍为 Mapping **PROPOSED** 升格前的「other」承载，**未**升格枚举。）

### 4.2 未授权 / 受限（文档 + 代码一致处）

| 项 | 代码行为 | Mapping 标注 |
| --- | --- | --- |
| `BP_TREND` / `BMI_TREND` | `PENDING_MAPPING` → `!sufficient` | PENDING_MAPPING |
| `trend.BLOOD_PRESSURE.delta` 作整体血压方向 | 不作为 BP_TREND 放行 | PENDING_MAPPING |
| `plan.task.*` 完成态 | Builder 概况仅 done+total；任务完成 **不**授权 | PENDING_MAPPING |
| GOAL_TARGET / GOAL_REMAINING 枚举升格 | 未新增 factSemantic 枚举 | PROPOSED |
| BMI 窗口趋势 / 强 provenance | 默认不放行 BMI_TREND | PENDING / 产品决策 |
| `BMI_CURRENT` / `VITALS_TREND` / `VITAL_CURRENT` | 在 `HEALTH_GATE_REQUIRED_FACTS` 中（会触发闸门）；Builder `resolveRequirement` **无**分支 → `UNMAPPED_OR_UNAUTHORIZED` → insufficient | 规划占位 / 未授权 |

状态：边界遵守 **IMPLEMENTED**（相对签收 Mapping）；扩权 **NOT_IMPLEMENTED**（正确）。

### 4.3 requiredFact ↔ 数据字段（Builder `resolveRequirement`）

| requiredFact | 主要 R 投影 | 状态 |
| --- | --- | --- |
| WEIGHT_TREND_DELTA | `trend.WEIGHT.delta`（+ optional latest/points） | **IMPLEMENTED** |
| WEIGHT_CURRENT | goal.*.current 或 latest（分支） | **IMPLEMENTED** |
| GLUCOSE_* | delta / latest | **IMPLEMENTED** |
| BP_CURRENT | `trend.bp.latest` | **IMPLEMENTED** |
| BP_TREND / BMI_TREND | PENDING → 不满足 | **IMPLEMENTED** |
| GOAL_* | 后缀匹配 | **IMPLEMENTED** |
| PLAN_* | plan.done + plan.total | **IMPLEMENTED** |

### 4.4 现有测试覆盖的事实类型（单测夹具，非整仓/非真用户）

`EvidenceSetBuilderTest`：WEIGHT 分支、GLUCOSE、GOAL 后缀、PLAN 概况、BMI/insight 不泄漏、BP_TREND pending、bp.latest 字面、MIXED、QueryFailure、CAPABILITIES。  
`PatientReActRunnerEvidenceGateTest`：不足/查询失败/pending/sufficient Envelope/optional/capabilities/身份。  
**无**真实 C 端流量抽样套件。

### 4.5 真实 C 端抽样所需条件（盘点，非实施）

| 条件 | 说明 | 状态 |
| --- | --- | --- |
| 真实账号/就诊人数据 | 含体重趋势、血糖同餐次、Care 目标、Free 无 goal 等 | **NEEDS_VERIFICATION**（环境与隐私外本仓不可证） |
| 同步 + SSE 真 HTTP | health-app 控制器与前端消费 | 本仓有 Facade 单测；真 HTTP **NOT_IMPLEMENTED**（P0/S5 未做） |
| 真 LLM | 断言抽取与 Validator 误伤率 | **NOT_IMPLEMENTED** |
| 金标问答对 | 「问句 → 允许/禁止数字与方向」 | Mapping 有场景表；未落地为业务金标库 | **PARTIALLY_IMPLEMENTED**（文档级） |

**禁止：** 用 Mock sheet 宣称真实业务效果；不得把 PENDING/PROPOSED 当可用。

**P3 整体：`NOT_IMPLEMENTED`（扩权与抽样）；Mapping 边界盘点 `IMPLEMENTED`。**

---

## 5. D4：功能开关

| 检查面 | 结果 | 状态 |
| --- | --- | --- |
| 配置定义 / `@Value` / Properties 类 | 未见 `healix.agent.patient.evidence-set.enabled` | **NOT_IMPLEMENTED** |
| `application.yml` / `application-*.yml` | 无该键；仅有 `healix.agent.patient-enabled` 等既有项 | **NOT_IMPLEMENTED** |
| `deploy/**`、`deploy/env*.example`、docker compose env | grep 无 evidence-set | **NOT_IMPLEMENTED**（本仓库） |
| Runner 读取路径 | `mountEvidenceAndAllowHandle` **无**开关分支；门闩对健康闸门问句**常开** | **IMPLEMENTED**（常开行为） |
| 本仓外部署覆盖（K8s Secret、未入库 env） | 无法从本仓库证伪 | **NEEDS_VERIFICATION** |

**安全关闭现状：** 无热关断 → 只能 **代码 revert** 或后续另授权加开关。  
方案曾建议「默认 false」；**实际代码与「默认关闭」相反（逻辑常开）**——上线/回滚演练须按此事实规划。

**D4 整体：`NOT_IMPLEMENTED`（开关本体）；运行时常开行为可观测为 `IMPLEMENTED`。**

---

## 6. 阶段依赖关系

```text
P0（已完成）
  EvidenceSet + Builder + TurnIdentity + Runner 门闩 + Envelope
        │
        ├─► D4 功能开关（可选，可与 P1 并行设计）
        │     依赖：明确 on/off 语义 = 跳过门闩+跳过 authorizedFacts 注入
        │
        ▼
P1 EvidenceValidator
  硬依赖：本轮 EvidenceSet 能送达 Facade（RunResult 或等价）
  硬依赖：TurnIdentity 再比对 API
  硬依赖：draft 健康断言抽取（新能力；非 Guard）
  软依赖：period/问句时间对齐策略（产品+Mapping）
        │
        ▼
P2 FallbackBuilder + FAIL 终态
  硬依赖：P1 FailureCode / EvidenceValidationResult
  硬依赖：finalize 共用链（同步=SSE）
  软依赖：degradedFromModel 契约另签
  风险：fallbackText 读整张 sheet → 应改为只读 authorized / missing
        │
        ▼
P3 Mapping 扩权 + C 端抽样
  硬依赖：P1 规则稳定（否则扩权无法测「回答是否被误放/误杀」）
  硬依赖：真实数据与隐私合规环境
  禁止：抽样前把 PENDING 当授权
```

---

## 7. 建议实施顺序与批次划分（建议，非授权）

| 建议批次 | 内容 | 前置 | 备注 |
| --- | --- | --- | --- |
| **B0 / D4**（可选优先） | 落地 `evidence-set.enabled`；默认值与部署覆盖策略；off=无门闩无授权块 | 产品确认默认开/关 | 缓解常开回滚风险；**须单独编码授权** |
| **P1-a** | `RunResult`（或等价）传出 EvidenceSet；close 前快照；Facade 持有 current TurnIdentity | P0 | 契约变更最小集 |
| **P1-b** | `EvidenceValidator` + FailureCode + 单测矩阵（无 LLM） | P1-a | 不改 ReplyGuard 职责 |
| **P1-c** | 接入 `finalizePatientReply`（Guard→Validator→replace） | P1-b | 同步/SSE 共用 |
| **P2** | FallbackAnswerBuilder；FAIL 丢弃模型 draft；审计码；厘清与门闩降级优先级 | P1-c | 另钉 `degradedFromModel` |
| **P3** | Mapping 修订签收 → Rules 扩权 → 真环境抽样 | P1 稳定；建议 P2 后 | 不以 Mock 代真实验收 |

**阻塞点摘要：**  
(1) EvidenceSet 无法出 Runner → 阻塞 P1 Facade 接入；  
(2) 无断言抽取 → 阻塞 Validator 有意义；  
(3) 无开关 → 阻塞「配置关闭」回滚剧本；  
(4) P3 真抽样环境 → **NEEDS_VERIFICATION**。

---

## 8. 尚无法从源码确认的事项

| 事项 | 原因 | 状态 |
| --- | --- | --- |
| 仓外部署是否注入 evidence-set 相关 env | 本仓库 deploy/app 配置均无；远程集群未查 | **NEEDS_VERIFICATION** |
| 生产是否已启用 Patient Agent 且跑通门闩 | 需运行环境与流量；本盘点只读静态代码 | **NEEDS_VERIFICATION** |
| `sourceId` 为空时 Validator 产品策略 | Mapping 记 VERIFIED 行为可为 null；产品未钉「弱来源是否 FAIL」 | **NEEDS_VERIFICATION** |
| 多层降级文案最终用户可见优先级 | 需 P2 设计；代码仅显示存在多路径 | **NEEDS_VERIFICATION** |
| 真 LLM 下方向/单位同义表述误伤率 | 无真 LLM 验收 | **NEEDS_VERIFICATION** |

---

## 9. 可能影响既有冻结契约的风险点

| 风险 | 说明 | 相关约束 |
| --- | --- | --- |
| 扩展 `EvidenceFact` | P1 若缺字段易冲动改 record | **禁止**静默改；投影层补齐优先 |
| 把数字校验塞进 `AssistantReplyGuard` | 与「仅禁词/Safety」签收冲突 | 冻结 Guard 职责 |
| 恢复 ARR / soft prove | 与 ARR 移除基线冲突 | 禁止借 P1 恢复 |
| `RunResult` / API 增加字段 | 客户端或审计依赖需兼容策略 | 最小必要；默认不影响客户端 |
| fallback 读整张 sheet | 与「只信 EvidenceSet」原则冲突 | P2 必须收敛 |
| D4 默认 false vs 现网常开 | 加开关时默认值一刀切会导致行为回退 | 部署覆盖与发布说明 |
| Mapping 扩权未签收先改 Rules | 破坏 SIGNED_WITH_WARNINGS 边界 | P3 先修订 Mapping |
| Staff / Phase1 Runtime / Full Trace | 余项不得顺手改 | 范围隔离 |
| 宣称整仓/真 C 端已验收 | 与 P0/S5 口径冲突 | 禁止 |

---

## 10. 结论总表

| 域 | 状态 |
| --- | --- |
| P0 证据模型 + Runner 门闩 + Envelope | **IMPLEMENTED** |
| P0 RunResult/Facade 传出 EvidenceSet | **NOT_IMPLEMENTED** |
| P1 EvidenceValidator | **NOT_IMPLEMENTED** |
| P1 所需字段就绪度 | **PARTIALLY_IMPLEMENTED** |
| P2 FallbackBuilder / FAIL 终态 / degradedFromModel | **NOT_IMPLEMENTED** |
| P2 现有确定性 fallback 可复用性 | **PARTIALLY_IMPLEMENTED** |
| P3 Mapping 扩权与 C 端抽样 | **NOT_IMPLEMENTED** |
| P3 未授权边界在代码中的遵守 | **IMPLEMENTED** |
| D4 evidence-set 开关 | **NOT_IMPLEMENTED** |
| D4 门闩常开行为 | **IMPLEMENTED**（可观测） |
| 仓外部署是否另有开关 | **NEEDS_VERIFICATION** |

**明确：P1 / P2 / P3 / D4 均未获本盘点视为「方案已签收可编码」；仅提供实施依据。**

---

## 11. 主要源码与测试索引

| 用途 | 路径 |
| --- | --- |
| Evidence 包 | `backend/health-agent/src/main/java/com/healix/agent/assistant/evidence/` |
| TurnContext | `.../react/PatientAssistantTurnContext.java` |
| Runner | `.../react/PatientReActRunner.java` |
| Facade 收尾 | `.../PatientAssistantFacade.java`（`replyGuard.validate` → `finishAssistant` / SSE） |
| EvidenceFact | `backend/health-core/src/main/java/com/healix/core/assistant/dto/EvidenceFact.java` |
| ReplyGuard | `.../AssistantReplyGuard.java` |
| Builder 单测 | `.../test/.../EvidenceSetBuilderTest.java` |
| 门闩单测 | `.../test/.../PatientReActRunnerEvidenceGateTest.java` |
| 身份单测 | `.../test/.../TurnIdentityTest.java` |
| Mapping 签收 | `docs/agent/HEALIX_AGENT_HEALTH_FACT_ID_MAPPING_V0.1.md` |
| 设计 Validator/Fallback | `docs/agent/HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md` §4–§5 |
| P0 验收 | `docs/agent/HEALIX_AGENT_HEALTH_FACT_TRUST_P0_ACCEPTANCE_RECORD.md` |
