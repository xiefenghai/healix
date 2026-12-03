# Healix Agent Phase 2-B v0.1 定向架构复核报告

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2B_TARGETED_ARCHITECTURE_REVIEW` |
| 审查对象 | `docs/agent/HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN.md` v0.1 |
| 对象状态 | `PROPOSED / WAITING_FOR_ARCHITECTURE_REVIEW`（本轮**不**升签收） |
| 本报告状态 | **REVIEW_REPORT / READ_ONLY** |
| 审查日期 | 2026-12-03 |
| 性质 | 定向架构复核；≠ 重新设计；≠ 编码授权；≠ 关闭开放 AD |
| 本轮改动 | **仅新增本文件** |

证据标记约定：

| 标记 | 含义 |
| --- | --- |
| **CODE** | 已由仓库代码证实 |
| **SIGNED-DOC** | 已由签收/冻结文档证实 |
| **DESIGN** | 设计推论（非实现承诺） |
| **UNCONFIRMED** | 尚无法确认（本轮未测或证据不足） |

---

## 1. 核查范围与证据文件

### 1.1 范围

P0-1 Resolver 职责；P0-2 MAINTAIN×STATUS；P1-1 方案 B 安全；P1-2 趋势 latest 语义；P1-3 数据不足表达；以及其他有证据的契约冲突。

### 1.2 主要证据

| 类型 | 路径 |
| --- | --- |
| 设计对象 | `docs/agent/HEALIX_AGENT_PHASE2B_HEALTH_FACT_PROCESSING_DESIGN.md` |
| 2-A 基线 | `docs/agent/HEALIX_AGENT_PHASE2A_HEALTH_DATA_INVENTORY.md`（SIGNED） |
| Resolver | `backend/health-agent/.../AnswerRequirementResolver.java` |
| Facade 调用 | `backend/health-agent/.../PatientAssistantFacade.java` |
| Guard | `backend/health-agent/.../AssistantReplyGuard.java` |
| B3 / Theme | `backend/health-agent/.../GroundingFallbackFacts.java` |
| B2 写入 | `AssistantContextBuilder.writeProgressFacts` |
| Calculator | `GoalProgressCalculator.java` |
| 趋势 | `TrendSummaryService.java`；`AssistantContextBuilder.addTrends` |
| 产品/B2 | `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md`；`…_B2_ARCHITECTURE_DECISIONS.md` |
| AD-FACT-01 | 设计文 + Round2 签收 |

本轮**未执行**自动化测试（UNCONFIRMED 运行时结果）。

---

## 2. P0-1：B-P2-02 方案 B 与 Resolver 职责冲突

### 2.1 代码事实（CODE）

1. `AnswerRequirementResolver.resolve(String userMessage)` **仅接收用户文本**，无 peopleId、无目标状态、无 FactSheet。  
2. 识别规则为确定性关键词；复合命中 → `UNKNOWN`。  
3. Facade 主路径：`AnswerRequirement requirement = AnswerRequirementResolver.resolve(content);`（在 Tool 跑完之后，仍**只传** `content`）。  
4. Resolver **不能**获知「当前就诊人是否有合格体重 TARGET」。

### 2.2 对 Phase 2-B §9.7 方案 B 选项 B1 的判定

§9.7 写明选项 **B1：无目标时 Resolver 不映射为 CURRENT_VALUE**。

| 判定 | 说明 |
| --- | --- |
| **不可在不改 Resolver 契约的前提下实现** | Resolver 无目标状态输入；「有无目标」属业务数据判断 |
| **若强行让 Resolver 查库/读目标** | 会把 Requirement 识别与事实可用性混为一谈，违背 AD-FACT-01「确定性关键词、禁止 LLM」及现网职责分离（**DESIGN** 风险；与冻结「不改 Resolver」指令冲突） |

**结论（P0-1）：** Phase 2-B v0.1 将 B1 写成方案 B 的可行子选项，存在**实现闭环缺陷**。严重程度：**P0 / BLOCKER（相对「按原文实施方案 B-B1」）**。

### 2.3 兼容冻结契约、且不修改 Resolver/Guard 的可行拆分（DESIGN 建议，非批准）

保持两层分离：

| 层 | 职责 | 现网落点 |
| --- | --- | --- |
| Requirement 识别 | 只根据用户话判定「问题类型」 | Resolver（只读 message）→ 仍可为 `CURRENT_VALUE` |
| 事实可用性 / 能否回答 | Tool 是否贡献了 `goal.*.current` | Guard `numbersFromMatchingFacts` + Round2 `canProveRequirementMatch` |

**在不改 Resolver/Guard 时，方案 B 的可落地形态：**

| 子路径 | 行为 | 是否改契约 |
| --- | --- | --- |
| **B-compat（推荐表述修正）** | 无 `goal.*.current` 时：主路径 Guard FAIL → Round2 无法 prove → **P13**（或既有 B3 路径）。产品接受该降级，或引导换问法/去健康页 | **否** |
| **B3（产品口径）** | 宣称「助手数字版当前体重仅在有正式体重目标时提供」 | **否**（产品文案） |
| ~~B1 原文~~ | Resolver 按有无目标改映射 | **不可**（除非改 Resolver 签名/职责 → 须 AD，本轮禁止） |
| ~~B2 慎用~~ | 「非 Requirement 数字说明」易滑向 legacy sheet 白名单或绕过字段级接地 | **高风险**（见 §4） |

**Requirement 与可用性分离原则（CODE+SIGNED-DOC 一致）：**  
Resolver 回答「用户在问什么」；Guard/Theme 回答「本轮贡献能否支撑该问」。无目标时 CURRENT_VALUE **识别仍可成立**，**证明失败**走既有降级——这是冻结管道的既定行为，不是缺陷本身；缺陷在于 v0.1 把「Resolver 不映射」写成了解决方案。

---

## 3. P0-2：MAINTAIN 与 STATUS 接地兼容性

### 3.1 B2 MAINTAIN 实际 factId（CODE + SIGNED-DOC）

`GoalProgressCalculator.maintain`：**不**输出 `progressPct` / `remaining` / `reached`（`reached=null`）。  
`writeProgressFacts` 在 `MAINTAIN` 分支仅追加：`current`、`currentAt`、`direction`、`drift`，然后 `return`——**不写 `reached`**。

B2 架构决策（SIGNED-DOC）：维持输出 `current`、`target`（B1）、`direction=MAINTAIN`、`drift`；**不**输出 `progressPct`；**不**输出减/增重意义上的 `remaining`。缺失时不生成 `reached`。

### 3.2 Guard STATUS 允许字段（CODE）

`isAllowedFactId`：`STATUS` → 仅 `goal.*.reached`。  
`statusClaimsSupported`：正向/负向「达标」话术必须匹配 contribution 中 `reached=true/false`。

### 3.3 Resolver STATUS 触发（CODE）

`looksStatus`：`是否达标` / `达标了吗` / … —— **不区分** LOSE/GAIN/MAINTAIN。

### 3.4 兼容性结论

| 用户问法（例） | Requirement | MAINTAIN 贡献 | soft prove / Guard | 结果 |
| --- | --- | --- | --- | --- |
| 「达标了吗？」 | STATUS | 无 `reached` | 无法 prove / STATUS 不支持 | **P13 或 GROUNDING 降级**（CODE 路径） |
| 「现在体重多少？」 | CURRENT_VALUE | 有 `goal.*.current`（若计算成功） | 可 prove | **可回答**（CODE） |
| 「偏差多少？」类 | 通常 **UNKNOWN**（无专用关键词） | 有 `drift` 但不绑定 UNKNOWN | UNKNOWN 禁止业务数字 | 易 P13（CODE） |

**结论（P0-2）：** 在现有产品契约下，MAINTAIN **本来就不提供** `reached`；STATUS 问句对维持目标**不能**经 Guard 数字接地「达标」结论。这与 B2「维持展示偏差、不做进度百分比」一致（SIGNED-DOC），但与 Phase 2-B 若隐含「STATUS 覆盖维持状态」则不兼容。

**不改 B2/Guard/AnswerRequirement 的安全表达（DESIGN）：**

1. 维持目标状态：引导问「当前体重 / 目标体重 / 偏差」，依赖已有 `current`（CURRENT_VALUE）与 B1 `target`；`drift` 数字若要进主路径回答，**现网无对应 Requirement** → 默认只能 P13 或无数字说明（CODE 限制）。  
2. 「达标了吗」对 MAINTAIN：接受既有 **P13**，或产品文案说明维持目标不使用达标百分比语义。  
3. **不得**为了 STATUS 给 MAINTAIN 补写 `reached`（会重定义 B2）。

严重程度：**P0 / WARNING→需修订设计表述**（非 B2 实现 bug；是 v0.1 覆盖面未写清）。

---

## 4. P1-1：CURRENT_VALUE 方案 B 安全性

### 4.1 对 §9.7 B1/B2/B3 的审查

| 选项 | 与 Resolver 职责 | 绕过 Guard 风险 | 把 latest 当有效当前 | 判定 |
| --- | --- | --- | --- | --- |
| B1 | **冲突**（见 P0-1） | 若改 Resolver 映射到 UNKNOWN，无目标问体重时禁止业务数字——安全但实现越权 | 否 | **不可按原文实施** |
| B2 | 模糊 | **高**：若走 `validate(..., requirement=null)` legacy（sheet∪ALWAYS_OK），`trend.WEIGHT.latest` 数字可进 sheet 白名单，**存在绕过字段级 CURRENT_VALUE 约束的路径**（CODE：legacy `groundingOkLegacy`） | **有风险** | **不推荐** |
| B3 | 兼容 | 低：坚持有目标才提供数字 CURRENT_VALUE；否则 P13 | 否（不放行 latest） | **可与 B-compat 组合** |

### 4.2 无目标时如何处理「现在体重多少」（推荐）

**推荐（DESIGN，待用户确认，不改 Resolver/Guard）：**

1. Resolver 继续将「现在体重多少」识别为 `CURRENT_VALUE`（职责不变）。  
2. 无 `goal.*.current` → 主路径字段接地失败 → Round2 无法 prove → **P13**（或既有安全回复）。  
3. 产品可补充：引导查看健康页 / 先建立管理目标 / 换问「最近体重有什么变化」（TREND，需 delta）。  
4. **明确禁止**将 `trend.WEIGHT.latest`（含 overall 回填）表述为「当前有效体重」回答依据。  
5. 若产品强需求无目标数字回答 → 单独立 AD（方案 A 收紧版或方案 C），**不得**用 B2 绕过。

严重程度：原 B2 选项 **P1 / WARNING（安全）**；推荐改为 **B-compat + B3**。

---

## 5. P1-2：趋势 latest 语义核查

对照 `TrendSummaryService.fillScalar` / `fillLatestOverall` / `addTrends`（CODE）：

| 符号 | 实际语义 | 可作趋势展示？ | 可作「当前有效体重」回答依据？ |
| --- | --- | --- | --- |
| 7 日窗末点 | 窗内 series 排序后末点 → `latest`/`latestAt`/`latestSourceId` | **是** | **否**（非 B2 Selector；且 Guard CURRENT_VALUE 不认） |
| `fillLatestOverall` | 窗内无点时回填**全量最近一条** | **是**（展示「较早记录」） | **否**；且 **B2 AD-1 明确禁止**用其作进度 current（SIGNED-DOC） |
| `trend.WEIGHT.latest` | 上述 latest 写入 Fact | **是**（元数据/展示） | **否**（CODE：`isAllowedFactId` CURRENT_VALUE 排除） |
| `trend.WEIGHT.delta` | 窗内首→末差值；仅 `pts.size()>=2` | **是**；且为 TREND **唯一**接地字段 | 不适用「当前值」 |
| `trend.WEIGHT.points` | 点数 | **是**（元数据） | 否；TREND Guard 不靠 points 放行变化结论 |
| `trend.WEIGHT.stale` | `latestAt < now-14d` | **是**（时效提示） | 否；且 stale 时更不能冒充当前有效 |

**delta 充分性：** `sufficient = pts.size() >= 2`（CODE）。不足则无 delta → TREND soft prove 失败。

**与 14 日进度窗：** 不得合并（2-A / 2-B 已强调；CODE 常量分离）——本轮**无冲突**，仅需设计文持续钉死 overall latest ≠ Selector current。

---

## 6. P1-3：数据不足与缺失表达

### 6.1 TREND 不足实际路径（CODE）

1. 无 delta → 主路径若 draft 含变化数字 → Guard FAIL（仅 delta 数字合法）。  
2. Round2：`canProveRequirementMatch` 对 TREND 需最终集含 `trend.*.delta`；无则**跳过** `build` → **P13**。  
3. Tool 摘要字符串仍可能告知模型点数不足（**不**等于用户可见接地成功）。

### 6.2 missing 与 contribution / finalFacts（CODE）

| 步骤 | missing 行为 |
| --- | --- |
| `tryBuildContribution` | **会纳入**（未按 `.missing` 过滤；只要切片 OK 且 value 非空） |
| `collectValidFacts` / `isValidFact` | **排除** `*.missing` / `*.pending` |
| `collectFinalFacts` / B3 `build` | **不会罗列** missing 原因给用户 |
| Guard 主路径 | missing 的 factId 不匹配 CURRENT_VALUE/TREND/… 允许后缀，**不能**靠 missing 放行数字 |

### 6.3 P13 是否唯一安全降级？

**否（CODE）。** Facade `applyGroundingDegrade`：

1. 若 `canProveRequirementMatch` → `GroundingFallbackFacts.build` 罗列 → legacy 二次 `validate(sheet)`；  
2. 否则或二次失败 → **P13**；  
3. P13 再失败 → `FAILED` + `GROUNDING_FAIL` error。

故：在**能 prove** 时，B3 确定性罗列是另一条已签收路径；**不能 prove** 时 P13 是主安全用户文案。TREND 无 delta、CURRENT_VALUE 无 goal.current、STATUS 无 reached → 通常走 **P13**（CODE）。

### 6.4 不改 AnswerRequirement / Guard / EvidenceFact 时，有限表达不足信息？

| 手段 | 可行性 | 说明 |
| --- | --- | --- |
| 接受 P13 | **是** | 现网默认 |
| B3 罗列非 missing 元数据（如 points） | **有限** | 仅当 soft prove 已通过；无 delta 时 prove 失败，**列不出**「不足原因」 |
| Tool 摘要影响模型草稿 | **是但无用户保证** | 草稿仍须过 Guard；不足时难输出数字结论 |
| 依赖 contribution 内 missing | **对用户罗列无效** | 被 `isValidFact` 滤掉 |
| 新增 Requirement / 新框架 | **禁止**（本轮指令） | — |

**结论：** 在冻结面上，**面向用户的数据不足解释能力很弱**；安全降级主要是 **P13**（及 prove 成功时的 B3 罗列）。若产品要「明确告诉为何不能算趋势/进度」，在不改三件套的前提下**几乎只能**接受 P13 或改 Prompt/产品引导（无结构化不足事实出站）。要结构化不足出站 → 须另议 AD（例如允许特定非数字状态句，或调整 B3 对 missing 的策略）——**本轮不关闭**。

严重程度：**P1 / WARNING（产品能力缺口，非实现自相矛盾）**。

---

## 7. 其他契约冲突（有证据）

| ID | 问题 | 证据类型 | 说明 |
| --- | --- | --- | --- |
| X-1 | §9.7 方案 B 子选项 B1 与 Resolver 零参消息契约冲突 | CODE + DESIGN | 见 P0-1；**须修订 v0.1 表述** |
| X-2 | §9.7 B2「非 Requirement 数字说明」易撞 legacy sheet 路径 | CODE | 二次校验/`validate` 无 Requirement 时用 sheet∪ALWAYS_OK |
| X-3 | MAINTAIN 无 STATUS 接地字段未在 2-B 场景矩阵展开 | CODE + SIGNED-DOC | 见 P0-2 |
| X-4 | `drift` 无 Requirement 绑定 | CODE | 维持偏差问句易 UNKNOWN→禁数字 |
| X-5 | missing 进 contribution 但不出 B3 | CODE | 设计若期望「罗列缺失原因」则与现网不符 |
| X-6 | 派生 `observedAt=asOf`（进度写入）vs 原始 `recorded_at` | CODE | 2-B 已部分提及；须避免把 asOf 解释为测量时刻 |
| X-7 | `sourceId=goal:key|vital:id` | CODE | 与 2-B 描述一致；无冲突 |
| X-8 | V10 零参 / 14 日 vs 7 日 / AD-FACT Round1·2 / A6·B3 | CODE + SIGNED-DOC | 2-B 主文与冻结**方向一致**；未见主张直接改 V10/B1/B2 |
| X-9 | 方案 A/C 若落地必触 Guard 或新 factId 允许集 | DESIGN | 2-B 已标待 AD——正确 |

未发现 2-B 主文主张「合并 7/14 窗」或「重定义 B2 公式」——**无此类冲突**。

---

## 8. 问题严重程度与建议汇总

| ID | 严重度 | 建议（只读建议，不实施） |
| --- | --- | --- |
| P0-1 | **BLOCKER（设计闭环）** | 修订 §9.7：删除/改写 B1；改为 B-compat（识别仍 CURRENT_VALUE，无 current→P13）+ 可选 B3 产品口径 |
| P0-2 | **WARNING（覆盖缺口）** | 补充 MAINTAIN×STATUS/drift 场景；明确维持不用达标 Requirement |
| P1-1 | **WARNING（安全）** | 废弃或严格限制 B2 绕行；禁止 latest→当前有效 |
| P1-2 | **INFO（已对齐，需钉死）** | 保持 overall latest ≠ Selector current 的对照表 |
| P1-3 | **WARNING（能力）** | 承认不足表达依赖 P13；若要结构化不足须另 AD |
| X-5 | **INFO** | 勿设计「B3 说出 missing 原因」除非另 AD |

---

## 9. 是否需要修订 Phase 2-B v0.1

**是，建议修订后再评审签收。** 最低修订面：

1. §9.7 方案 B 重写子选项（去掉不可实现的 Resolver 分支；标清 B-compat）。  
2. 增补 MAINTAIN 与 STATUS / drift 问句矩阵。  
3. 明确 missing 不进入用户可见 B3 罗列。  
4. 明确无目标 CURRENT_VALUE 的既有安全终点是 P13（在不改契约前提下）。

修订仍保持状态 `PROPOSED`，由用户授权改文档；**本轮未改** 2-B 正文。

---

## 10. 必须单独建立 AD 的事项

| 事项 | 是否必须 AD | 说明 |
| --- | --- | --- |
| 无目标仍要数字回答当前体重（方案 A/C） | **是** | 改 Guard 允许集或新 factId 绑定 |
| 有参时间范围 Tool | **是**（B-P2-01） | 触碰 V10 |
| 修改 EvidenceFact record | **是** | 2-B 已倾向否 |
| 让 B3 罗列 missing 原因 / 新不足 Requirement | **是** | 改 B3 或 AD-FACT 行为 |
| 为 drift 增加 Requirement 字段绑定 | **是** | 扩枚举或改 Guard |
| B-compat（P13 + 产品口径） | **否** | 不改冻结代码契约 |
| 文档修订澄清 MAINTAIN×STATUS | **否** | 设计文档修正 |

**本轮不自动关闭** B-P2-01 / B-P2-02 等开放决策。

---

## 11. 总评

Phase 2-B v0.1 在「复用 B1/B2、区分 7/14 窗、不新建平行事实框架、V10 零参优先」上与冻结基线**总体同向**。  
定向复核发现的关键问题是：**方案 B 的 B1 子选项与 Resolver 只读消息契约不闭环**；以及 **MAINTAIN 与 STATUS/`drift` 的接地空白未写清**；另有 **B2 绕行 Guard 的安全隐患表述**。

在不修改 Resolver/Guard/B2 的前提下，B-P2-02 的可行默认路径是：**保持 CURRENT_VALUE 识别 + 无 `goal.*.current` 则 P13 + 产品引导**；任何放行 `trend.WEIGHT.latest` 或改 Resolver 查目标的做法都必须另立 AD。

---

## 附录：本轮禁止事项遵守

- 未修改 Java/SQL/前端/配置/测试。  
- 未修改 Phase 1、AD-FACT-01、B1/B2/B3、Phase 2-A SIGNED、Phase 2-B v0.1。  
- 未新增 Tool/Service/DTO/枚举；未编码；未将提案标为 SIGNED。  
- **唯一新增：** 本评审报告。

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

