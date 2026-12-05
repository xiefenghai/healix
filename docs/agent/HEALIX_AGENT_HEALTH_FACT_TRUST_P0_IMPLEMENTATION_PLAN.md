# Healix Agent 健康数据事实可信 — P0 实施方案

| 项 | 内容 |
| --- | --- |
| 状态 | **PENDING_REVIEW**（实施方案待评审；**未授权编码**） |
| 上位 | v0.2 详细设计（`SIGNED_WITH_WARNINGS`）；Fact ID Mapping v0.1（`SIGNED_WITH_WARNINGS`） |
| P0 范围（v0.2 §9） | EvidenceSetBuilder + Turn 挂载；envelope 注入授权事实；不足则跳过回答模型 |
| 明确不在 P0 | EvidenceValidator（P1）；统一 FallbackAnswerBuilder / Validator FAIL（P2）；映射扩权与 C 端抽样（P3）；Staff；ARR 恢复 |

**本文件只出方案。评审通过并另行授权前，不得修改生产代码。**

---

## 1. P0 目标与非目标

### 1.1 目标

1. 在现有 `planAndPrefetch` → `prefetchByPlan` 之后，用 **EvidenceSetBuilder** 按已签收 Mapping 投影授权事实，挂到 `PatientAssistantTurnContext`。
2. `requiresHealthFactGate && !sufficientForAnswer` 时：**不调用** `PatientAssistantAgent.handle`，走确定性降级（复用现有 `fallbackText` / `runFallback` 能力即可，不强制在本批完成 P2 统一 Builder 重构）。
3. `sufficientForAnswer` 时：`buildEnvelope` 注入 **authorizedFacts**（含 metric / factSemantic / period / value / unit / direction / status），使回答模型首轮可见授权数字，而不依赖其主动 Tool Call 才能「看见」事实。
4. Mapping 中 **PENDING_MAPPING / PROPOSED / 未入表** 一律不授权、不注入、不因 sheet 存在而放行。

### 1.2 非目标（禁止本批顺手做）

- 不实现 `EvidenceValidator` / `finalizePatientReply` 中的 Validator 段（属 P1）。
- 不改 `AssistantReplyGuard` 职责；不加回 ARR / soft prove。
- 不扩展 Mapping：不把 BP 整体方向、舒张压趋势、任务完成态、GOAL_TARGET/REMAINING 枚举升格为已授权。
- 不改 Staff、Tool 业务语义、LangChain4j 版本、Full Trace 契约。
- 不引入并行预拉链路。

---

## 2. 文件改动清单（拟议）

路径以现网包结构为准；类名可微调，职责不得漂移。

### 2.1 拟新增（health-agent）

| 文件（拟议） | 职责 |
| --- | --- |
| `.../assistant/evidence/EvidenceSet.java`（及内部类型：`AuthorizedFact`、`MissingFact`、`QueryFailure`、overallStatus 枚举） | 本轮授权视图；绑定 Turn 身份键；`sufficientForAnswer` / `requiresHealthFactGate` |
| `.../assistant/evidence/EvidenceSetBuilder.java` | 输入：`HealthDataRequirementPlan` + `AssistantFactSheet` + Turn 身份 + Mapping 规则；输出 EvidenceSet；实现 WEIGHT_CURRENT 互斥分支；PENDING_MAPPING → 不满足 |
| `.../assistant/evidence/FactIdMappingRules.java`（或资源表） | 将已签收 Mapping v0.1 中 **可授权** 行落成可测常量/表（不含 PROPOSED 升格、不含 PENDING_MAPPING 授权） |
| `.../test/.../EvidenceSetBuilderTest.java` | 无 LLM：分支、投影、PENDING、字面匹配、MIXED/optional |

### 2.2 拟修改（health-agent）

| 文件 | 改动要点 |
| --- | --- |
| `PatientAssistantTurnContext.java` | 挂载/清理 `EvidenceSet`；Turn 结束销毁 |
| `PatientReActRunner.java` | `planAndPrefetch` 后构建 EvidenceSet；门闩跳过 `handle`；`buildEnvelope` 注入授权块；`RunResult` 携带 evidenceSet（及既有 sheet/trace） |
| `PatientReActRunner` 内 `buildEnvelope` / `summarizeSheetBrief` | 授权块与 planningSummary 分节；不足时不进模型 |
| `PatientAssistantFacade.java` | **P0 最小**：若需把 evidenceSet 传入审计/后续，仅透传字段；**不**接 Validator（P1）。同步/SSE 路径保持现行为，仅消费 Runner 已降级或已注入事实后的 draft |
| （可选）`RunResult` record | 增加 `evidenceSet`、必要时占位 `degradedFromModel=false`（P0 无 Validator FAIL；空 content→fallback 的 degraded 语义可在 P1/P2 对齐） |

### 2.3 明确不改

| 范围 | 说明 |
| --- | --- |
| `EvidenceFact` record（health-core） | P0 默认不扩展字段；投影层补齐 |
| `AssistantReplyGuard` | 仍仅安全/禁词 |
| `HealthUnderstandingService` / Planner 主逻辑 | 不重写；只消费其 `requiredFacts` |
| `AgentToolInvoker` / ToolProvider / 工具业务 | 不改语义；继续 DIRECT 预拉 + dedupe |
| Staff / Prompt 大改 / schema.sql / application.yml | 不在 P0 |
| Mapping 文档中 PENDING/PROPOSED 项 | 不实施授权 |

### 2.4 文档（随实现另批或本方案评审后）

| 文件 | 说明 |
| --- | --- |
| 本方案 | 评审通过后可标 ACCEPTED_FOR_IMPLEMENTATION（仍须单独编码授权） |
| Mapping / v0.2 | 实施中发现冲突只开修订单，不静默改签收结论 |

---

## 3. 实施顺序

```text
S0  冻结输入：v0.2 §1–§3、§6.2；Mapping §2.1.1 / §2.2.1 / §2.3（不含 PROPOSED 升格）/ §2.4.1 概况 / §5
S1  FactIdMappingRules：只录入 VERIFIED 且首期可授权行（体重趋势/当前分支；血糖趋势单位；goal progressPct/remaining/reached 按后缀；plan 概况 done+total；BP/BMI 方向类不授权）
S2  EvidenceSet + Builder：投影、互斥分支、PENDING_MAPPING→!sufficient、字面 factId 匹配
S3  TurnContext 挂载 + 单测矩阵（无 LLM）
S4  Runner：prefetch 后 build EvidenceSet → 门闩 → envelope 授权块 / 跳过 handle
S5  既有 Patient 契约回归（安全 Guard、SSE ack/progress/replace/done、同步 ApiResult、A6、Tool）
S6  评审检查单 + 回滚演练说明（仍不自动合并）
```

依赖：S1→S2→S3→S4→S5。S0 为评审门禁。

---

## 4. Mapping 落地边界（P0 授权子集）

| 纳入 P0 实现 | 排除（保持未授权） |
| --- | --- |
| `WEIGHT_TREND_DELTA` → `trend.WEIGHT.delta`（+ optional latest/points/stale） | `BP_TREND` 整体方向；收缩压专用趋势未另签收前不作为「血压升高」授权 |
| `WEIGHT_CURRENT` 分支 A/B | `diastolicDelta` 物化 |
| `GLUCOSE_TREND` / `GLUCOSE_CURRENT`（mmol/L；同餐次 delta） | `BMI_TREND` 窗口增减；BMI 强 provenance 产品未定时可仅投影 latest 并按 Mapping PENDING 产品决策——**默认 P0 不对 BMI 趋势方向放行** |
| `GOAL_PROGRESS` / `GOAL_REMAINING` / `GOAL_STATUS`（按 factId 后缀；不引入新枚举名到运行时契约） | `GOAL_TARGET` / `GOAL_REMAINING` **枚举升格**（PROPOSED） |
| `PLAN_*` **概况**：`plan.done` + `plan.total` | 具体任务完成态；执行率公式 |
| `trend.bp.latest` 作为 CURRENT 字面匹配 | 未登记 factId / 大小写变体 |

---

## 5. 测试范围

### 5.1 单测（无 LLM，P0 必做）

| 用例族 | 覆盖 |
| --- | --- |
| Builder 分支 | Mapping T-WC-A1/B1/B2/F1/F2/NO-AND |
| 投影隔离 | sheet 有 BMI/insight，plan 只要 weight delta → EvidenceSet 不含未授权项 |
| PENDING | BP 整体方向 requiredFact → `sufficientForAnswer=false` |
| 字面匹配 | `trend.bp.latest` 命中；`trend.BLOOD_PRESSURE.latest` 不命中 |
| Goal 后缀 | target 不进 current 授权键；remaining ≠ progressPct |
| Plan | 概况 done+total；仅 task title 不使任务完成问句 sufficient |
| MIXED | 必需齐 + optional 缺 → sufficient true 且记录 missingOptional |
| 门闩 | !sufficient → Runner **不调用** agent.handle（mock 验证） |
| Envelope | sufficient 时含授权数字块；规划摘要与授权块分节 |

### 5.2 集成 / 契约回归（P0 必做）

- Patient 同步 + SSE：既有 ack / progress / replace / done；FAILED/BLOCKED 路径。
- Input Guard / ReplyGuard 禁词行为不变。
- DIRECT 预拉 + SAME_TURN dedupe 仍工作。
- Free/Care Planner 既有行为：无需求时不无条件全量预拉。
- Staff 冒烟：零行为变化。

### 5.3 P0 明确不做的测试

- EvidenceValidator 数字/方向拦截矩阵（P1）。
- Validator FAIL → degradedFromModel（P1/P2）。
- 真实 C 端抽样（P3）。

---

## 6. 回滚方案

| 层级 | 做法 |
| --- | --- |
| 功能开关（建议） | 配置项如 `healix.agent.patient.evidence-set.enabled`（默认 false 直至授权开启）；关闭时行为 = 现网：仅条数摘要 envelope + 模型可 Tool Call，**无**强制跳过模型门闩 |
| 代码回滚 | 单 PR/单提交集中 P0；revert 即可去掉 Builder/门闩/envelope 块 |
| 数据 | P0 无 schema 变更；无迁移可回滚 |
| 兼容 | 关闭开关后审计字段缺 evidenceSet 可空；不得要求客户端依赖新字段 |

回滚验收：开关 off 或 revert 后，体重问句回归到签收前「预拉 + 软约束 Tool」路径；无新增强制跳过模型。

---

## 7. 风险与依赖

| 风险 | 缓解 |
| --- | --- |
| envelope 注入后模型仍编造 | P0 接受该残留；P1 Validator 补闸门（已在 v0.2 分期） |
| Mapping 与源码 factId 漂移 | Rules 单测钉死字面；发现漂移开 Mapping 修订，不私自扩权 |
| 降级文案体验变差 | 优先复用 `fallbackText`；文案打磨不阻 P0 门闩正确性 |
| 与 P1 finalize 重叠 | P0 Facade 不接 Validator，避免半套闸门 |

---

## 8. 评审清单（通过后方可另议编码授权）

- [ ] P0 范围与非目标无扩大
- [ ] 文件清单无触及 Staff / ARR / Guard 数字接地
- [ ] Mapping 授权子集与 PENDING/PROPOSED 排除正确
- [ ] 实施顺序与测试/回滚可执行
- [ ] 确认：**方案 ACCEPTED ≠ 编码授权**；编码须另开批次授权

---

## 9. 当前结论

- Mapping v0.1 与 v0.2 已可作为 P0 **方案输入**。
- 本方案状态：**PENDING_REVIEW**。
- **未授权编码；未启动 P0 实现。**
