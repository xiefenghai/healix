# Healix Agent 健康数据事实可信 — P1 设计 v0.1.3

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_HEALTH_FACT_TRUST_P1_DESIGN_V0.1` |
| 版本 | **v0.1.3**（相对 v0.1.2 定向修订） |
| 状态 | **PENDING_REVIEW**（设计待签收；**当前不得启动 P1 编码**） |
| 范围 | **P1-a / P1-b / P1-c** 仅 |
| 上位 | v0.2 详细设计 `SIGNED_WITH_WARNINGS`；Mapping v0.1 `SIGNED_WITH_WARNINGS`；P0 验收 `PASS WITH WARNINGS` |
| 盘点依据 | `docs/agent/HEALTH_FACT_TRUST_REMAINING_WORK_INVENTORY.md`（已通过） |
| 兼容 | ARR 移除结论不变；`AssistantReplyGuard` 职责不变；不改 `EvidenceFact` 契约；不扩 Mapping；不进 P2/P3 |
| 编码授权口径 | **总体授权已覆盖剩余 D4、P1、P2、P3 编码工作**，但必须遵守各阶段设计评审、批次实施与验收边界。**本设计尚未签收，当前不得启动 P1 编码**。P1 签收后仅解锁 **P1-a → P1-b → P1-c**，**不**代表 P2/P3 已获设计签收。D4 无需重新申请总体编码授权，但须先形成独立实施方案并完成评审后方可编码。 |

### 修订记录

| 批次 | 内容 |
| --- | --- |
| v0.1 起草 | 余项盘点通过后启动；固定 P1-a→b→c；纳入 EvidenceSet 生命周期传递为首要前置 |
| v0.1.1 定向修订 | shouldGate 与 set 解耦；draftOrigin；ERROR 原则；不可变初稿 |
| v0.1.2 定向修订 | FAIL closed→§6.3；ERROR→COMPLETED；§2.7 强制防御性复制；授权初对齐 |
| **v0.1.3 定向修订** | ① Guard PHRASE_BLOCK 短路 Validator + `evidenceOutcome=SKIPPED`；② 定义 EvidenceSet `usable`（结构可用 ≠ 身份匹配 ≠ 足以回答）；③ 修正 W6/D4 与总体授权措辞。**仅改本文档**；状态仍 **PENDING_REVIEW** |

#### v0.1.1 四项修订说明

| # | 评审要求 | 本文处理 |
| --- | --- | --- |
| 1 | `shouldGate` 不得依赖 `evidenceSet != null`；应闸门但 set 缺失须 FAIL closed；仅 D4=off 退回仅 Guard | §2.2 / §2.3 / **§4.2**：`healthFactGateRequired` 独立闸门；`shouldGate = D4_on && healthFactGateRequired`。缺 set 出口在 **v0.1.2** 唯一钉死为 FAIL→§6.3。仅 **D4=off** 退回仅 Guard。 |
| 2 | 区分 `modelUsed` 与 draft 来源；空模型→fallbackText；`degradedFromModel` 仅在实际丢弃模型草稿时为 true | 新增 **§2.6 DraftOrigin**；§5 重写：`modelUsed` 保持 P0「是否调用过回答模型」统计语义不变；`draftOrigin=MODEL \| DETERMINISTIC`；空 `handle` 内容后 `fallbackText` → `DETERMINISTIC` 且 `modelUsed` 仍可为 true；`degradedFromModel` 仅当最终文替换的是 **MODEL** 来源草稿时为 true。 |
| 3 | 固定 Validator ERROR 终态；与 FAIL 区分；同步/SSE 同结果 | 三分法与「ERROR≠FAIL 降级」在 v0.1.1 已立；**终态 status 在 v0.1.2 钉死为 COMPLETED**（见 §5.3）。 |
| 4 | EvidenceSet 深层不可变；无法保证则防御性复制；不改 EvidenceFact 契约 | 见 v0.1.2：**§2.7 重写** — record ≠ 自动深层不可变；对 `EvidenceFact` **逐组件**核验；P1-a **强制**按字段防御性复制进快照（不改字段契约）。 |

#### v0.1.2 三项技术修订 + 授权表述

| # | 问题 | 本文处理 |
| --- | --- | --- |
| 1 | FAIL closed 出口须唯一 | §2.3 / §4.2 / **§5.1**：应闸门且 set 缺失/不可用 → **唯一**按 **FAIL** 处理：丢弃原草稿 → **仅**走 §6.3 确定性事实降级；记 `EVIDENCE_SET_UNAVAILABLE`；`degradedFromModel` 仅当被丢弃草稿为 MODEL。**删除**「或固定不可用文案」二选一。 |
| 2 | ERROR 终态状态须固定 | **§5.1 / §5.3**：`FinalReply.status = COMPLETED`；`evidenceOutcome = ERROR`；固定不可用文案；不调 §6.3；不发原草稿；记内部异常日志。不再留「或其他安全状态」。 |
| 3 | record 不能证明深层不可变 | **§2.7**：列出 `EvidenceFact` 全部组件类型与可变性；当前组件均为不可变值类型，但共享引用/未来字段仍有风险 → 「载荷深层只读」标为需隔离保证；**P1-a 强制**快照时防御性复制 `EvidenceFact`（新 record 实例）。 |
| 4 | 授权状态表述 | 页眉与 §12：总体授权已覆盖 P1；**设计未签收前不得开工**；签收后按 a→b→c 实施（v0.1.3 再对齐 D4/P2/P3 边界）。 |

#### v0.1.3 三项定向修订

| # | 问题 | 本文处理 |
| --- | --- | --- |
| 1 | Guard 优先级 | **§4.1 / §5.1 / §5.3 / §6.1**：`PHRASE_BLOCK` **短路**后续 Validator；保留 Guard 固定文案与终态；`evidenceOutcome=SKIPPED`；`degradedFromModel` 按 `draftOrigin`；Validator FAIL/ERROR **不得**覆盖已成立的 Guard BLOCKED。 |
| 2 | EvidenceSet `usable` | 新增 **§4.2.1**：`usable` 仅表示结构与必要数据可用；**不含** TurnIdentity 匹配、**不表示**足以支持回答；`null`/结构不可用 → `EVIDENCE_SET_UNAVAILABLE`（仍唯一 FAIL→§6.3）；身份不匹配 → Validator `IDENTITY_MISMATCH`。 |
| 3 | W6 / D4 授权措辞 | 页眉、§8、§9、**W6**、§11/§12：总体授权覆盖剩余 D4/P1/P2/P3，但须遵守各阶段设计评审与批次边界；P1 签收只解锁 a→b→c；D4 不需重申总体编码授权，须独立方案评审后编码。 |

**仍不重开：** P1-a→b→c；`healthFactGateRequired`；DraftOrigin/`modelUsed`；Guard/Validator 职责分立；不恢复 ARR；不扩 Mapping；不带入 P2/P3 设计；W1–W5 及其他 W6 外警告保留。

---

## 0. 背景与问题陈述

### 0.1 P0 已交付（保持不动）

- `EvidenceSet` / Builder / `TurnIdentity` / Runner 门闩 / `authorizedFacts` Envelope
- `requiresHealthFactGate && !sufficientForAnswer` → 不调用回答模型
- 身份 fail-closed；PENDING_MAPPING / PROPOSED 不授权

### 0.2 盘点关键发现（P1 必须先解）

P1 的主要障碍**不只是缺少** `EvidenceValidator`，而是：

1. `PatientReActRunner.run` 在 `finally` 中 `PatientAssistantTurnContext.close()` **清空** `evidenceSet`；
2. `RunResult` **未携带** `EvidenceSet`；
3. Facade 最终发布路径**只有** `AssistantReplyGuard`，无法消费本轮授权视图。

因此：即使实现 Validator，若 EvidenceSet 传不到最终校验层，校验仍无法成立。

### 0.3 P1 目标（本设计）

| 子批次 | 目标 |
| --- | --- |
| **P1-a** | EvidenceSet **安全传出** Runner；独立传递 `healthFactGateRequired` 与 `draftOrigin`；明确生命周期与空值语义 |
| **P1-b** | 独立 `EvidenceValidator`：只认 EvidenceSet + 当前 TurnIdentity + draft；确定性、可单测 |
| **P1-c** | 共用 `finalizePatientReply`：ReplyGuard →（适用时）Validator → 同步正文 / SSE `replace`；禁止未校验正文提前返回 |

### 0.4 明确不在 P1

| 排除 | 归属 |
| --- | --- |
| 统一 `FallbackAnswerBuilder` 重构与完整降级文案矩阵 | **P2** |
| Mapping 扩权、真 C 端抽样 | **P3** |
| `healix.agent.patient.evidence-set.enabled` 落地 | **D4**（建议先于或并行于 P1 编码，**本文不展开完整 D4 方案**；见 §9） |
| 恢复 ARR / soft prove / 数字接地塞进 ReplyGuard | **禁止** |
| Staff 路径改造 | **禁止** |

### 0.5 路线位置（项目已确认顺序）

```text
D4（建议）→ P1-a → P1-b → P1-c → P2 → P3
```

P1 设计假设：编码阶段门闩逻辑可关断与否由 D4 决定；**无论 D4 是否先落地，P1-a/b/c 的接口与语义不变**。D4=off 时：`shouldGate=false`，行为退回「仅 Guard」。

---

## 1. 原则与强制约束（继承 v0.2）

1. **事实隔离**：使用前必须用**当前** `TurnIdentity` 与 set 内嵌身份 `matchesStrict`；不得只信构建时写入。
2. **Validator 只认 EvidenceSet**：禁止为校验去重读未授权 sheet / 其他就诊人 / 跨 Turn 缓存正文。
3. **与 ReplyGuard 分立**：Guard = 安全/禁词；Validator = 健康事实断言 ⊆ 授权集。Guard `PHRASE_BLOCK` **优先短路** Validator（§4.1 / §6.1）。
4. **同步 = SSE**：同一 `finalizePatientReply`；未经适用 Validator 的回答正文不得进入成功 ApiResult，也不得进入 SSE `replace`。
5. **确定性**：`validate(...)` 无 LLM、无 IO、无跨 Turn 可变白名单；单测无需真模型。
6. **direction**：仅 DELTA 等明确变化事实可有非 `N_A` 方向；禁止用 CURRENT_VALUE 或 metric 名推方向。
7. **FAIL/ERROR 禁止二次回答模型**（v0.2 D6）：FAIL → §6.3；ERROR → 固定不可用文案且 `status=COMPLETED`（§5.1/§5.3）；完整 Builder 属 P2。
8. **闸门意图 ≠ set 是否非空**：不得用 `evidenceSet == null` 绕过本应适用的事实校验（§4.2）。

---

## 2. P1-a：EvidenceSet 生命周期与传递

### 2.1 问题（源码事实）

```text
run() {
  open TurnContext
  try { … build/attach EvidenceSet … return RunResult(无 evidenceSet) }
  finally { TurnContext.close() → evidenceSet = null }
}
```

Facade 在 `run` 返回后无法再从 TurnContext 读取 set。

### 2.2 决策：快照进入 `RunResult`

**选定：** 在构造 `RunResult` 时写入本轮 EvidenceSet 快照，并**独立**写入闸门意图与草稿来源。

```text
RunResult (
  draft,
  sheet,                      // 既有；审计/兼容；Validator 不得用其作授权源
  evidenceSet,                // P1-a 新增；可为 null
  healthFactGateRequired,     // P1-a 新增；bool；与 set 是否成功无关
  draftOrigin,                // P1-a 新增；MODEL | DETERMINISTIC（§2.6）
  modelUsed,                  // 既有统计语义不变（§2.6）
  toolTrace, weakIntent, actions, factContributions, understanding
)
```

| 决策点 | 选择 | 理由 |
| --- | --- | --- |
| 传递载体 | `RunResult` 扩展字段 | Facade 已只消费 RunResult；与 v0.2 一致并补闸门意图 |
| `healthFactGateRequired` | `FactIdMappingRules.requiresHealthFactGate(plan.requiredFacts())`，在 Runner **close 前**写入 | **可信来源 = 本轮 Planner 结果**，不依赖 set 传递成败 |
| 拷贝 / 隔离 | 见 §2.7 | 防止 close 后或 sheet 后续突变影响 Facade |
| 何时取值 | `toRunResult` / `degradeWithoutModel` / `runFallback` 在 close 前快照 | 避免竞态 |
| `degradedFromModel` | **不**写入 RunResult；由 P1-c `FinalReply` 根据 `draftOrigin` + 结局计算 | 不改 P0 `modelUsed` 统计契约 |

### 2.3 `healthFactGateRequired` / `evidenceSet` 空值与生命周期

**`healthFactGateRequired` 生命周期：**

1. `planAndPrefetch` 完成后由 `requirementPlan.requiredFacts` 计算；
2. 写入 `RunResult`；
3. Facade finalize **只读 RunResult 字段**，不回读 TurnContext，不因 `evidenceSet==null` 改写该布尔值。

| 场景 | `healthFactGateRequired` | `evidenceSet` | finalize 行为（D4=on） |
| --- | --- | --- | --- |
| 无健康闸门（如 CAPABILITIES） | **false** | null 或 gate=false 的空集 | `shouldGate=false` → 仅 Guard |
| 闸门路径构建并挂载成功 | **true** | 非 null（sufficient 或 insufficient 均宜带上） | `shouldGate=true` → 见 §4–§5 |
| 应闸门但身份不全 / attach 失败 / 传递丢失 | **true** | **null** | `shouldGate=true` → **唯一 FAIL closed**（§5.1）：丢弃原草稿 → §6.3；码 `EVIDENCE_SET_UNAVAILABLE` |
| D4=off | 字段仍可如实记录计划意图 | 可不构建 | **`shouldGate=false`**（唯一允许的「仅 Guard」退回） |

**约束：** insufficient 门闩降级时，仍应尽量把构建出的 EvidenceSet（含 `missingRequired` / `queryFailures`）放入 RunResult。

### 2.4 TurnIdentity 在 Facade 侧

```text
currentIdentity = TurnIdentity(
  accountId = cmd.accountId,
  peopleId  = cmd.peopleId,
  tenantId  = cmd.tenantId,
  executionId = AgentExecutionContext 本轮 executionId
)
```

须在 `AgentExecutionContext` 仍打开时取值（exec open → run → finalize → close）。

### 2.5 测试要求（P1-a）

1. sufficient：`evidenceSet != null` 且 `matchesStrict(current)`；`healthFactGateRequired=true`。
2. insufficient：`modelUsed=false`，`draftOrigin=DETERMINISTIC`，set 宜非空并带 missing。
3. CAPABILITIES：`healthFactGateRequired=false` → finalize `shouldGate=false`。
4. `close` 后 `result.evidenceSet()` 仍可读。
5. **应闸门但 set=null**：Facade 单测证明走唯一 FAIL→§6.3（`EVIDENCE_SET_UNAVAILABLE`），不得发布原 MODEL 正文。
6. 身份错配 set 不得作为成功授权视图发布。

### 2.6 `modelUsed` 与草稿来源（DraftOrigin）

**保留 P0 `modelUsed` 统计语义（不得修改已签收契约）：**

- `modelUsed=true`：本轮调用过回答模型 `PatientAssistantAgent.handle`（无论返回是否为空）。
- `modelUsed=false`：未调用回答模型（门闩不足、`degradeWithoutModel`、`runFallback`、agent 不可用等）。

**新增 `draftOrigin`（P1-a，与 modelUsed 正交）：**

| draftOrigin | 含义 | 典型路径 |
| --- | --- | --- |
| **MODEL** | `draft` 正文来自模型返回内容（经 sanitize） | handle 返回非空 content |
| **DETERMINISTIC** | `draft` 正文来自 Runner 确定性逻辑 | 门闩 `fallbackText`；`runFallback`；**handle 返回空/空白后改用 `fallbackText`** |

P0 现状（源码）：handle 后若 content 无文本，则 `draft=fallbackText(...)` 且仍 `modelUsed=true`。P1 **承认**该组合，用 `draftOrigin=DETERMINISTIC` 标明正文已非模型生成句。

**`degradedFromModel`（仅 FinalReply，§5）：**

- **true**：最终用户可见文案**替换/丢弃**了 `draftOrigin=MODEL` 的草稿（Validator FAIL/ERROR，或 Guard PHRASE_BLOCK 作用于模型草稿）。
- **false**：未丢弃模型生成草稿——包括：发布 MODEL 草稿；或全程 `draftOrigin=DETERMINISTIC`（含「调过模型但正文已是 fallbackText」）；或未调模型。

不得用 `modelUsed==true` 单独推断「当前 draft 是模型散文」。

### 2.7 EvidenceSet 深层不可变与隔离（源码核验 + P1-a 强制）

**原则：** Java `record` **只保证组件引用不可重新赋值**，**不**自动保证组件指向的对象不可变。设计不得仅凭「是 record」宣称深层只读。

#### 2.7.1 `EvidenceFact` 组件逐项核验（本仓库当前源码）

路径：`backend/health-core/src/main/java/com/healix/core/assistant/dto/EvidenceFact.java`

| 组件 | 类型 | 是否不可变值 / 安全引用 | 说明 |
| --- | --- | --- | --- |
| `factId` | `String` | 是（不可变） | |
| `label` | `String` | 是 | |
| `value` | `String` | 是 | |
| `unit` | `String` | 是 | |
| `observedAt` | `LocalDateTime` | 是（不可变时间类型） | |
| `sourceTable` | `String` | 是 | |
| `sourceId` | `String` | 是 | |

当前 **无** `List` / 数组 / 可变 Map 等组件。若未来在**不改对外字段名语义**的前提下增加可变类型组件，必须同步更新本表并做不可变包装或防御性复制。

#### 2.7.2 周围对象

| 对象 | 形态 | 结论 |
| --- | --- | --- |
| `EvidenceSet` | final + `List.copyOf` / `Set.copyOf` | 列表外壳不可变；元素仍为引用 |
| `AuthorizedFact` | `record`，持有 `EvidenceFact fact` | 无其它可变字段；**别名风险 = 与 sheet 共享同一 `EvidenceFact` 实例** |
| `MissingFact` / `QueryFailure` / `TurnIdentity` | `record`，组件为 String/enum/boolean | 当前可视为不可变 |
| `AssistantFactSheet.Slice.facts` | `ArrayList` | **可变**；可增删/替换列表槽位中的引用 |

#### 2.7.3 结论状态

| 命题 | 状态 |
| --- | --- |
| 「仅因 EvidenceFact 是 record，嵌套载荷即深层只读」 | **不成立**（逻辑错误；已纠正） |
| 「当前 EvidenceFact **组件类型**均为不可变值类型」 | 本仓库源码核验：**成立**（§2.7.1） |
| 「RunResult 持有的授权视图与 sheet **无共享可变别名**」 | **未自动成立**（共享同一 record 实例；列表可换槽）→ 须隔离 |
| 仓外改写 / 不同制品线 | **NEEDS_VERIFICATION** |

#### 2.7.4 P1-a **强制**实施要求（不改 EvidenceFact 字段契约）

1. RunResult **只**发布 `EvidenceSet`，禁止传出 TurnContext / 可变 sheet 作授权源。
2. 构建或写入 RunResult 快照时：对每条纳入 `AuthorizedFact` 的 `EvidenceFact` **按字段构造新 `EvidenceFact(...)` record 实例**（防御性复制），再包进 `AuthorizedFact`；**不得**仅保存 sheet 列表中的原引用指望「碰巧不可变」。
3. `EvidenceSet` 继续对 `entries` 等使用不可变列表拷贝。
4. Facade / Validator **不得**写入该 set 的集合。
5. **禁止**修改 `EvidenceFact` 的字段集合或语义以「实现不可变」；隔离在投影/快照层完成。

---

## 3. P1-b：EvidenceValidator

### 3.1 职责边界

| 组件 | 做 | 不做 |
| --- | --- | --- |
| `EvidenceValidator` | draft 中**可枚举健康事实断言** ⊆ EvidenceSet 授权条目；身份再确认 | 安全禁词（Guard）；文采；非健康数字保守放行 |
| `AssistantReplyGuard` | 既有 Safety + 诊断/改药禁词 | 数字接地、ARR、soft prove |
| `EvidenceSetBuilder` | 构建授权集（P0 已有） | 校验模型句子 |

### 3.2 接口（可测性强制）

```text
EvidenceValidationResult validate(
    EvidenceSet evidenceSet,       // 调用方保证：shouldGate 且非 null；null 由 finalize 直接按 FAIL→§6.3，可不调用
    TurnIdentity currentIdentity,
    String draftText)

EvidenceValidationResult
  outcome: PASS | FAIL | ERROR
  failureCodes: List<FailureCode>    // FAIL 时至少 1；ERROR 可记内部码
  details: List<String>              // 日志用；默认不回传用户原始模型句

FailureCode（首期，对齐 v0.2 §4.1）
  IDENTITY_MISMATCH
  NUMBER_UNSUPPORTED
  UNIT_MISMATCH
  METRIC_MISMATCH
  PERIOD_MISMATCH
  DIRECTION_MISMATCH
  UNSUPPORTED_DETERMINATE_CLAIM
  EVIDENCE_SET_UNAVAILABLE          // 可选：finalize 在 set==null 时使用（亦可不调 validate）
```

| outcome | 含义 | finalize 行为（同步=SSE） |
| --- | --- | --- |
| **PASS** | 无健康断言，或断言均被授权集支持 | 发布 **Guard 后正文** |
| **FAIL** | 断言不被授权集支持；**身份失败**（`IDENTITY_MISMATCH`）；不足却含确定结论 | **丢弃**原草稿 → **唯一**走 §6.3；见 §5.1。另：finalize 在 set `null`/`!usable` 时**不调用** Validator，仍以 `evidenceOutcome=FAIL` + `EVIDENCE_SET_UNAVAILABLE` 走同一 §6.3 出口（§4.2.1） |
| **ERROR** | Validator 自身异常（bug/非法参数/未预期抛错） | **丢弃**原草稿 → 固定不可用文案；**`status=COMPLETED`**；**`evidenceOutcome=ERROR`**；**不**调用 §6.3；记内部错误；禁止二次 LLM。仅当 Guard **未** PHRASE_BLOCK |

**不设**「半通过」。无法抽出健康断言且无指标词 → **PASS**。

### 3.3 只消费 EvidenceSet

校验匹配时唯一事实来源：`entries` / `authorizedFactIds` / `AuthorizedFact` 语义字段 / `sufficientForAnswer` / `missing*` / `queryFailures`。

**禁止：** 扫全表 sheet；未授权 factId；跨 Turn 缓存。

`sourceId==null`：P1 默认不单独 FAIL（Mapping 允许）；日志可记。过弱来源是否升级 FAIL → **NEEDS_VERIFICATION**（产品）。

### 3.4 可枚举健康事实断言（Claim Extraction）

#### 3.4.1 目标

```text
HealthFactClaim
  metric, factSemantic, value?, unit?, direction?, periodHint?, rawSpan
```

禁止「全文所有数字 ⊆ groundingNumbers」。

#### 3.4.2 首期纳入的断言形态

| 形态 | 示例 | 需要的授权 |
| --- | --- | --- |
| 当前值 | 「目前体重 71kg」 | CURRENT_VALUE + metric + 值 |
| 窗口变化量 | 「近一周重了 1.2kg」 | DELTA + 值/方向一致 |
| 方向-only | 「最近体重上升了」 | DELTA 且 direction≠N_A |
| 目标进度 | 「完成了 40%」 | GOAL_PROGRESS 授权 |
| 计划概况 | 「今天完成 2/5」 | plan.done+total |

#### 3.4.3 不抽 / 保守放行

非指标度量、纯共情 → 不抽 → PASS。安全措辞 → Guard。

#### 3.4.4 抽取约束

确定性规则；单位/时间同义首期按 Mapping；问句 `HealthTimeRange` 未进 set → period 校验偏弱（W2）；可选只读传入 `understanding.timeRange` 增强，不改 EvidenceFact。

### 3.5 规则求值顺序（强制）

```text
1. （finalize）healthFactGateRequired && set==null → 不调用或立即 FAIL EVIDENCE_SET_UNAVAILABLE；不得 PASS
2. !set.matchesTurn(currentIdentity) → FAIL IDENTITY_MISMATCH
3. claims ← extract(draft)
4. claims 空 → PASS
5. !sufficient && 确定数值/方向结论 → FAIL UNSUPPORTED_DETERMINATE_CLAIM
6. 逐 claim 匹配 metric/semantic/unit/direction/period/value → 失败码
7. 任一失败 → FAIL；否则 PASS
（validate 抛异常 → finalize 捕获为 ERROR，不冒泡成未校验发布）
```

数值：首期容差 0；血压 `sys/dia` 结构化精确匹配。

### 3.6 测试矩阵（P1-b 必做，无 LLM）

| 用例 | 期望 |
| --- | --- |
| 错配 TurnIdentity | FAIL IDENTITY_MISMATCH |
| 仅有 DELTA，draft 报当前体重 | FAIL NUMBER_UNSUPPORTED |
| DELTA +1，draft 说下降 | FAIL DIRECTION_MISMATCH |
| DELTA 正确陈述 | PASS |
| CURRENT 正确 | PASS |
| draft 含未授权 BMI | FAIL |
| 「再记录3天」 | PASS |
| !sufficient + 确定结论 | FAIL UNSUPPORTED_DETERMINATE_CLAIM |
| Validator 抛异常 | finalize → ERROR 固定文案，不发原 draft |

---

## 4. P1-c：最终收尾接入（finalize）

### 4.1 目标调用关系

```text
PatientAssistantFacade.send
  ├─ … InputGuard / caps …
  ├─ RunResult ← PatientReActRunner.run
  └─ FinalReply ← finalizePatientReply(runResult, currentIdentity, …)
        ├─ AssistantReplyGuard.validate(...)
        │     └─ if PHRASE_BLOCK:                            // Guard 优先；短路 Validator
        │           finalText = Guard 固定安全/能力文案
        │           status    = Guard 终态（BLOCKED / 既有映射）
        │           evidenceOutcome = SKIPPED
        │           degradedFromModel = (draftOrigin==MODEL)
        │           → 直接进入 finish / SSE / Sync（不再跑 Validator，
        │             不再因 set 缺失走 §6.3，也不允许 Validator 覆盖）
        ├─ else if shouldGate(runResult):                    // §4.2；不依赖 set!=null
        │     if evidenceSet == null || !usable(evidenceSet): // §4.2.1
        │           → FAIL（EVIDENCE_SET_UNAVAILABLE）：丢弃原草稿 → §6.3 唯一出口
        │     else:
        │           vr ← EvidenceValidator.validate(set, currentIdentity, guarded.text)
        │           ├─ PASS  → finalText = guarded.text；status=COMPLETED
        │           ├─ FAIL  → finalText = deterministicDegrade(…)；§6.3
        │           │           （含 IDENTITY_MISMATCH；见 §4.2.1）
        │           └─ ERROR → finalText = FIXED_UNAVAILABLE；status=COMPLETED；
        │                       evidenceOutcome=ERROR；不调 §6.3
        └─ else  // 仅 D4=off 或 healthFactGateRequired=false
              finalText = guarded.text；evidenceOutcome=SKIPPED（未适用闸门）
  ├─ finishAssistant / 审计（同一 FinalReply）
  ├─ SSE: replace(finalText) → done
  └─ Sync: ApiResult 正文 = finalText
```

**禁止：** 绕过 finalize 发布 `draft`。  
**禁止：** 在 Guard 已 `PHRASE_BLOCK` 后仍调用 Validator，或以 Validator FAIL/ERROR 文案/状态覆盖 Guard 结果。

### 4.2 `shouldGate` 规则（v0.1.1 修订）

```text
d4Enabled = healix.agent.patient.evidence-set.enabled
            （D4 未实现前：视为 true，与现网门闩常开一致）

shouldGate(runResult) =
  d4Enabled
  && runResult.healthFactGateRequired
```

**明确：**

| 条件 | 行为 |
| --- | --- |
| Guard 已 `PHRASE_BLOCK` | **优先短路**；不进入本表后续行；见 §4.1 / §6.1 |
| `shouldGate=false` 因 **D4=off** | **唯一**允许的「因开关退回仅 Guard」；不跑 Validator；不要求 EvidenceSet |
| `shouldGate=false` 因 **healthFactGateRequired=false** | 普通能力问句等；仅 Guard |
| `shouldGate=true` 且 set **usable** | 调用 Validator（身份匹配在 Validator 内判定） |
| `shouldGate=true` 且 set **缺失/!usable** | **唯一 FAIL**：丢弃原草稿 → **§6.3**；码 `EVIDENCE_SET_UNAVAILABLE`；`degradedFromModel` 仅当原草稿为 MODEL |
| ~~`evidenceSet != null` 作为 shouldGate 条件~~ | **禁止**（v0.1 缺陷，已删除） |
| ~~仅用 `modelUsed` 决定是否闸门~~ | **禁止**；草稿来源见 `draftOrigin` |

`healthFactGateRequired` 的可信来源与生命周期见 §2.3。

### 4.2.1 EvidenceSet `usable`（v0.1.3 钉死）

`usable(evidenceSet)` **仅**表示：对象非 null，且结构与必要数据完整到可交给 Validator 消费（例如不可变列表外壳、必要字段可读取、快照形态合法）。

| `usable` **是** | `usable` **不是** |
| --- | --- |
| 结构 / 必要数据可用 | TurnIdentity `matchesStrict` 是否通过 |
| 可安全传入 `EvidenceValidator.validate` | `sufficientForAnswer` / 事实是否足以支持回答 |
| | 断言是否被授权（那是 Validator PASS/FAIL） |

**分支：**

| 情况 | 处理 |
| --- | --- |
| `evidenceSet == null` 或 `!usable` | finalize **不**调用 Validator；**唯一**按 FAIL → §6.3；码 **`EVIDENCE_SET_UNAVAILABLE`** |
| set usable，但身份不匹配 | **调用** Validator；期望 **FAIL** + **`IDENTITY_MISMATCH`**（仍走 §6.3，不是 `EVIDENCE_SET_UNAVAILABLE`） |
| set usable，事实不足却含确定结论 | Validator **FAIL** + `UNSUPPORTED_DETERMINATE_CLAIM` 等（既有矩阵） |

不改变 v0.1.2 已钉死的 FAIL closed 唯一出口（§6.3）。

### 4.3 progress / ack

保持现契约；不得粘贴未校验模型正文或未授权健康数值。最终数字结论只在 finalize 之后的 `replace` / 同步正文。

### 4.4 对 `draftOrigin=DETERMINISTIC` 的校验

当 Guard **未** PHRASE_BLOCK，且 `shouldGate=true`，且 `draftOrigin=DETERMINISTIC`：

- 仍须有 **usable** EvidenceSet；若 `null`/`!usable` → 同上 **唯一 FAIL → §6.3**（`EVIDENCE_SET_UNAVAILABLE`）。
- 若 usable：可对确定性正文跑 Validator（缓解 W1；身份不匹配 → `IDENTITY_MISMATCH`）；完整收敛仍归 **P2**（W1 不关闭）。
- 若 Validator FAIL：§6.3；`degradedFromModel=false`（草稿非 MODEL）。

---

## 5. PASS / FAIL / ERROR 与 `degradedFromModel`

### 5.1 用户可见策略（同步 = SSE 同一 FinalReply）

| 情况 | 用户可见 | status / evidenceOutcome | modelUsed | degradedFromModel |
| --- | --- | --- | --- | --- |
| Guard OK + Validator PASS | Guard 后正文 | COMPLETED / PASS | 原统计值 | **false** |
| Guard **PHRASE_BLOCK** 且 draftOrigin=MODEL | **保留** Guard 固定安全/能力文 | **Guard 终态** / **SKIPPED**（短路，不跑 Validator） | 原值 | **true** |
| Guard **PHRASE_BLOCK** 且 draftOrigin=DETERMINISTIC | **保留** Guard 固定安全/能力文 | **Guard 终态** / **SKIPPED** | 原值 | **false** |
| Validator **FAIL** 且 draftOrigin=MODEL（仅 Guard 未 BLOCK） | §6.3；**`status=COMPLETED`** | COMPLETED / FAIL | 原值 | **true** |
| Validator **FAIL** 且 draftOrigin=DETERMINISTIC（仅 Guard 未 BLOCK） | §6.3；**`status=COMPLETED`** | COMPLETED / FAIL | 原值 | **false** |
| Validator **ERROR**（仅 Guard 未 BLOCK） | 固定「事实校验暂时不可用」；**不**调 §6.3；不回显原草稿；记内部异常 | **COMPLETED** / **ERROR** | 原值 | **true 仅当 draftOrigin=MODEL**；否则 false |
| shouldGate 且 set 缺失/`!usable`（仅 Guard 未 BLOCK） | **唯一按 FAIL**：§6.3 + `EVIDENCE_SET_UNAVAILABLE` | COMPLETED / FAIL | 原值 | 仅当被丢弃草稿为 MODEL → true |
| P0 门闩不足（未调模型，DETERMINISTIC） | Runner 确定性文 | 既有 / SKIPPED 或 N/A | false | false |
| D4=off 或无健康闸门（Guard OK） | Guard 后正文 | COMPLETED / SKIPPED | 视情况 | false |

### 5.2 「无法判断」

- 抽取不到健康断言 → **PASS**（不是 ERROR）。
- Validator 内部 bug → **ERROR**，不得 PASS。

### 5.3 ERROR vs FAIL vs Guard 短路 vs 现有异常契约（唯一钉死）

| 类型 | `FinalReply.status` | `evidenceOutcome` | 用户正文 | 其它 |
| --- | --- | --- | --- | --- |
| Guard **PHRASE_BLOCK** | **Guard 既有终态**（BLOCKED 等） | **SKIPPED** | **保留** Guard 固定安全/能力文案 | **短路**：不调用 Validator；不以 Validator FAIL/ERROR 覆盖 |
| **FAIL**（Validator 返回；或 finalize 因 set 缺失/`!usable` 记 `EVIDENCE_SET_UNAVAILABLE`；含 `IDENTITY_MISMATCH`） | **COMPLETED** | **FAIL** | **仅** §6.3 确定性事实降级 | 仅当 Guard **未** BLOCK；丢弃原草稿；禁止二次 LLM |
| Validator **ERROR** | **COMPLETED** | **ERROR** | **固定**事实校验不可用文案 | 仅当 Guard **未** BLOCK；**不**调用 §6.3；记内部异常；丢弃原草稿；禁止二次 LLM |
| PERMISSION / CONTEXT / BUSINESS 等 | 现有契约（含 FAILED / SSE error） | 不适用 | 现有 | **不进入** Validator |

选用 Validator 路径 `COMPLETED` 的理由：系统已生成**确定性安全回复**并作为成功路径正文发布；异常性保留在 `evidenceOutcome` 与审计日志。Guard BLOCKED 路径**不**改写成 COMPLETED 去迁就 Validator。现有状态机与 SSE：`replace` + `done` 与对应终态一致；**不得**对 ERROR 再映射为另一套未声明的终态。

同步与 SSE **必须**使用同一次 `finalizePatientReply` 的 `FinalReply`。

### 5.4 `FinalReply`（拟议）

```text
FinalReply
  text
  status
  modelUsed                 // 透传统计，语义不变
  draftOrigin               // 透传或回显
  degradedFromModel         // 按 §5.1
  safetyAction
  evidenceOutcome           // PASS|FAIL|ERROR|SKIPPED
  evidenceFailureCodes
```

默认不写入客户端 DTO；服务端审计可用。

---

## 6. 复用 ReplyGuard / fallback，且不恢复 ARR

### 6.1 ReplyGuard（优先级，v0.1.3）

签名与职责不变；finalize 中**先于** Validator；不恢复 ARR。

- `PHRASE_BLOCK`：**短路**后续 EvidenceValidator 与 set 缺失 FAIL 分支。
- 用户可见正文与 `status`：**保留 Guard 结果**。
- `evidenceOutcome = SKIPPED`；`degradedFromModel = (draftOrigin == MODEL)`。
- **禁止**用 Validator FAIL/ERROR 覆盖已成立的 Guard BLOCKED。

### 6.2 现有 Runner fallback

`degradeWithoutModel` / `runFallback` / `fallbackText`：P0 行为保留；空模型输出后的 `fallbackText` 必须标 `draftOrigin=DETERMINISTIC`（§2.6）。

### 6.3 Validator FAIL 临时降级（P1 最小）

```text
deterministicDegrade(evidenceSet, vr):
  优先：仅基于 evidenceSet.entries 的有限说明
  否则：明确无法根据已授权记录确认
  禁止：未授权 sheet；禁止二次 handle
```

- **FAIL**（含 `EVIDENCE_SET_UNAVAILABLE`）：**必须**走本函数（set 为 null 时走「否则」分支：明确无法根据已授权记录确认，仍属 §6.3，**不是** ERROR 固定文案）。
- **ERROR**：**禁止**调用本函数；只用 §5.1 固定不可用文案。

完整 Builder → **P2**。

---

## 7. 文件改动清单（拟议；设计签收前不得开工）

### 7.1 拟修改

| 文件 | P1 子批 | 要点 |
| --- | --- | --- |
| `PatientReActRunner.java` | a | `RunResult`：`evidenceSet`、`healthFactGateRequired`、`draftOrigin`；快照时 **强制** EvidenceFact 防御性复制；空模型→fallback 标注 |
| `PatientAssistantFacade.java` | c | `finalizePatientReply`；§4.2 shouldGate；PASS/FAIL/ERROR；同步/SSE |

### 7.2 拟新增

| 文件 | P1 子批 | 要点 |
| --- | --- | --- |
| `EvidenceValidator.java` 等 | b | 结果模型 + 抽取器 + 单测 |
| Facade/Runner 契约测试 | a/c | Guard PHRASE_BLOCK→SKIPPED 短路；`usable`；set 缺失→§6.3 FAIL；draftOrigin；ERROR→COMPLETED+固定文案 |

### 7.3 明确不改

`EvidenceFact` 字段契约、`AssistantReplyGuard` 职责、Staff、Mapping 扩权、ARR、LangChain4j、schema。

---

## 8. 实施顺序与验收门槛（编码阶段）

| 顺序 | 批次 | 完成定义 |
| --- | --- | --- |
| 0 | D4（建议） | 开关可关断；**总体编码授权已覆盖**，但须**独立实施方案 + 评审通过**后方可编码（见 §9） |
| 1 | P1-a | RunResult 三字段；§2.7 强制防御性复制；close 后可用；§2.5 |
| 2 | P1-b | Validator 矩阵 §3.6 |
| 3 | P1-c | finalize；Guard PHRASE_BLOCK 短路；`usable`；set 缺失唯一 §6.3 FAIL；ERROR→COMPLETED+固定文案；同步=SSE |

**不得**在 P1-a 未完成时宣称 Validator 已闭环。

---

## 9. 与 D4 / P2 / P3 的接口预留

| 项 | P1 态度 |
| --- | --- |
| D4 开关 | `shouldGate` 唯一「因开关退回仅 Guard」来源；未实现前默认 on；**不需**重申总体编码授权，但须独立方案评审后编码 |
| P2 FallbackBuilder | 替换 §6.3；收敛 W1 sheet 泄漏；**须另做 P2 设计签收**（P1 签收不解锁） |
| P3 Mapping | 只扩 Rules/词典，不改 Validator 接口；**须另做 P3 设计签收** |

---

## 10. 风险与 WARNING（保留，不擅自关闭）

| ID | 说明 |
| --- | --- |
| W1 | `fallbackText` 读整张 sheet：门闩降级路径在 P2 前可能露出未授权行 |
| W2 | 问句 `HealthTimeRange` 未进 EvidenceSet：period 校验首期偏弱 |
| W3 | 严格数值相等可能导致「约 71」类误杀；需抽样后调（P3），P1 默认严格 |
| W4 | D4 未落地时仅能 revert 关断；与「常开」并存 |
| W5 | 抽取词典遗漏 → 漏检（假 PASS）；过宽 → 误杀；须靠单测金标句滚动补充 |
| W6 | 总体授权已覆盖剩余 D4/P1/P2/P3 编码，但**必须**遵守各阶段设计评审、批次实施与验收边界。P1 本设计签收**只**解锁 P1-a→P1-b→P1-c，**不**等于 P2/P3 设计已签收，也**不**等于整仓/真 LLM 已验收。D4 不需重申总体编码授权，但须独立实施方案评审通过后才能编码。设计未签收前，对应阶段仍不得开工。 |

---

## 11. 评审清单（签收后方可按总体授权启动 P1-a→b→c）

- [ ] P1 范围仅 a/b/c；未偷带 P2/P3/ARR
- [ ] Guard `PHRASE_BLOCK` 短路 Validator；`evidenceOutcome=SKIPPED`；不以 Validator 覆盖 Guard BLOCKED
- [ ] `usable` 仅结构可用；身份不匹配 → Validator `IDENTITY_MISMATCH`；null/`!usable` → `EVIDENCE_SET_UNAVAILABLE` → §6.3
- [ ] `shouldGate` 不依赖 `evidenceSet!=null`；仅 D4=off 因开关退回仅 Guard
- [ ] `modelUsed` 语义不变；`draftOrigin`；`degradedFromModel` 仅丢弃/替换 MODEL 草稿时为 true
- [ ] PASS/FAIL/ERROR：ERROR → `status=COMPLETED` + `evidenceOutcome=ERROR` + 固定文案 + 不调 §6.3；同步=SSE
- [ ] §2.7：组件逐项核验 + P1-a **强制**防御性复制；不改 EvidenceFact 字段契约
- [ ] Validator 与 Guard 分立；无全文数字白名单；无二次 LLM
- [ ] W1–W6 仍保留
- [ ] 授权口径正确：总体覆盖 D4/P1/P2/P3；**本签收只解锁 P1-a→b→c**；D4 须独立方案评审；P2/P3 须各自设计签收

---

## 12. 签收栏（人工填写）

| 角色 | 姓名 | 日期 | 结论（PASS / PASS WITH WARNINGS / FAIL） | 备注 |
| --- | --- | --- | --- | --- |
| 技术评审 | | | | |
| 产品 / Owner | | | | |

**当前状态：P1 设计 v0.1.3 定向修订完成；仍为 PENDING_REVIEW；设计签收前不得启动 P1 编码；签收后仅按 P1-a→P1-b→P1-c 实施（总体授权已覆盖，但不得扩至未签收的 P2/P3；D4 须独立方案评审后编码）。**
