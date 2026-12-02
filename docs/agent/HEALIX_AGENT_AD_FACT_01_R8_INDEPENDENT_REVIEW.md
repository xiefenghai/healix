# AD-FACT-01 R8 独立架构评审报告

| 项 | 内容 |
| --- | --- |
| 评审对象 | `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md`（**R8**） |
| 评审日期 | 2026-12-02 |
| 评审性质 | **只读、独立、反例驱动**；非实现、非润色、非编码授权 |
| 最终结论 | **NEEDS_REVISION** |

---

## 1. 总体结论

R8 在方向上正确回应了 R7 的三个主题（Claim 语义对齐、历史时间边界传入 B3、完整身份冲突矩阵），并补了 SKIP 顺序、去重算法、MISSING/VALUE 资格等 P1 项。

但以「可进入正式架构通过 / 实现设计讨论」标准衡量，R8 **尚未闭环**：

1. **ClaimIntent / PredicateType 缺少可落地的确定性解析规则**，与「必须确定性」自我要求矛盾；枚举存在语义重叠，严格精确匹配会导致大量合理问句落入 UNKNOWN→GROUNDING_FAIL。  
2. **`explicitScopeCompatibilityRegistry`、`missingSemantics`、`missingUseCase`、`temporalConstraintAllowsClaim` 等为未定义或半定义占位**，伪代码不可完整实现。  
3. **`TemporalAnswerConstraint` 与已签收 B3 实现/契约存在张力**：现网 `GroundingFallbackFacts.build(contributions, userMessage, topic)` 无该参数；B3「只罗列、不做解释」无法满足 `CURRENT_SUBQUESTION_ONLY` 要求的显式时间边界话术，该模式在 B3 上实际退化为恒 P13，却仍写 `allowCurrentFacts=true`。  
4. **VALUE/VALUE 同值归并**在未约束 `derivation` / `recordedAt` / 依赖图差异时，可能掩盖「同身份不同来源语义」风险。  

R7 三个 BLOCKER：**结构上有回应，闭环上未完成**（详见 §3）。

**不建议**在当前 R8 文本上直接进入实现设计讨论；应先完成最小必要修订（§8）。

---

## 2. 评审范围与证据文件

### 2.1 文档（只读）

| 文件 | 用途 |
| --- | --- |
| `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` | R8 评审主对象 |
| `docs/agent/HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` | v1.2 冻结主文（§10.2–10.4 / P13） |
| `docs/agent/HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md` | B1 签收与 pending / healthGoals 规则 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md` | B2 签收 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md` | 14 天窗、公式、MISSING、禁历史 fallback |
| `docs/agent/HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md` | B3 CONDITIONAL PASS、技术债、四路径 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B3_ARCHITECTURE_DECISIONS.md` | B3 只罗列/排除 missing/本轮 contribution |

### 2.2 代码（只读，验证可落地性）

| 文件 | 证据要点 |
| --- | --- |
| `PatientAssistantFacade.java` `applyGroundingDegrade` | B3 入口仅 `GroundingFallbackFacts.build(contributions, userMessage, cmd.topic())`，**无**时间约束参数 |
| `GroundingFallbackFacts.java` | 主题关键词、最多 6 条、只罗列；**无** `TemporalAnswerConstraint` |
| `AssistantReplyGuard.java` | 仍存在 `ALWAYS_OK`（B3 债 #4，R8 未关闭——符合「不擅自关债」） |
| `GoalProgressCalculator.java` | `progressPct` / `remaining`(kg) / `reached` 三分量，与 R8 PredicateType 映射需显式规则 |
| B3 单测 `AssistantPhaseB3GroundingDegradeTest` | 四路径：FALLBACK / SAFE_REPLY / FAILED+error 无 done |

本轮**未**修改任何上述文件；唯一新增本评审报告。

---

## 3. R7 三个 BLOCKER 逐项复核

依据 R8 文档自称的 R7 BLOCKER：

| R7 BLOCKER（R8 表述） | R8 是否给出结构 | 是否真正闭环 | 说明 |
| --- | --- | --- | --- |
| BLOCKER-1：Claim 语义 / `claimIntent` | 有枚举、兼容矩阵、五维对齐 | **否** | 缺确定性解析规则表；Intent/Predicate 重叠；严格匹配过杀（见 R8-REVIEW-001/002/008） |
| BLOCKER-2：历史失败后 B3 勿用当前事实 | 有 `TemporalAnswerConstraint` 与 CandidateBuilder 接收要求 | **否** | 传递链未钉到现有 `build(...)` 签名；`CURRENT_SUBQUESTION_ONLY` 与 B3「不做解释」冲突（见 R8-REVIEW-004/005） |
| BLOCKER-3：完整身份冲突矩阵 | 有 VALUE/VALUE、MISSING/MISSING、VALUE/MISSING 与 `dedupeByFullIdentity` | **部分** | 矩阵主体清楚，但 `missingSemantics` 等字段未定义；同值归并来源差异不足（见 R8-REVIEW-006/007） |

---

## 4. R8 新增规则反例审查（问题清单）

### R8-REVIEW-001

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **BLOCKER** |
| 对应章节 | §5.0.3「必须由确定性解析规则得到」；全文无 Intent 解析表 |
| 问题描述 | 声明 ClaimIntent/PredicateType 必须确定性解析，但 R8 **未给出**任何关键词/句法/优先级规则，也未定义与 Topic/Scope/Time 解析的先后顺序。实施者无法证明「一期无法确定 → UNKNOWN」之外的成功路径是确定性的。 |
| 复现输入 | 问：「最近体重怎么样？」；答：「最近体重 89kg。」 |
| 预期行为 | 要么有明确规则把该问句定为 CURRENT_VALUE（或 TREND/STATUS 之一），并对齐绑定；要么明确该句一期 UNKNOWN→FAIL→B3/P13。 |
| 当前 R8 行为 | Intent 解析未定义 → 任意实现都可能标 CURRENT_VALUE 或 TREND 或 STATUS；评审无法判定正确性。 |
| 根因 | 缺少与 B3 `resolveTheme` 同级的确定性 Intent/Predicate 解析规范。 |
| 修订建议 | 增补一期封闭规则表（触发词、互斥优先级、默认 FAIL 列表）；禁止「凭语感选 Intent」。 |
| 冻结基线影响 | 无；纯助手层 Guard 规则补全。 |

### R8-REVIEW-002

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **BLOCKER** |
| 对应章节 | §5.0.3 ClaimIntent=`STATUS` 与 PredicateType=`STATUS`；GOAL_PROGRESS vs PERCENTAGE/DELTA/ACHIEVEMENT |
| 问题描述 | （1）`ClaimIntent.STATUS` 与 `PredicateType.STATUS` 同名异构，语义重叠，易在对齐矩阵中误用。（2）B2 已签收同时产出 `progressPct`、`remaining`(kg)、`reached`；问「减重目标完成多少 / 还差多少 / 达标了吗」应对应不同 Predicate，R8 未给出问句→Predicate→事实字段的映射，无法证明「GOAL_PROGRESS 能正确区分百分比、公斤差额、达成状态」。 |
| 复现输入 | 问：「减重还差多少公斤？」；答：「还差 3kg。」候选：`goal.X.remaining=3`（VALUE）且另有 `progressPct=5`。 |
| 预期行为 | ClaimIntent=GOAL_PROGRESS，PredicateType 应为可绑定 remaining 的类型（如 DELTA 或单独 REMAINING）；不得误绑 5%。 |
| 当前 R8 行为 | Predicate 仅有 DELTA/PERCENTAGE/ACHIEVEMENT/VALUE…；「还差多少」未规定；可能标 PERCENTAGE 或 DELTA 或 VALUE，绑定歧义。 |
| 根因 | Intent 与 Predicate 边界不清；未对齐 B2 输出字段。 |
| 修订建议 | 重命名消歧（如 `ClaimIntent.STATUS_JUDGEMENT` vs `PredicateType.STATEFUL`）；增加 GOAL 问句→`progressPct`/`remaining`/`reached` 确定性映射表。 |
| 冻结基线影响 | **不改** B2 公式；只读映射。若映射与 B2 字段冲突需标 NEEDS DECISION，不得改 B2。 |

### R8-REVIEW-003

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **BLOCKER** |
| 对应章节 | §5.0.5 `explicitScopeCompatibilityRegistry` |
| 问题描述 | Scope 兼容依赖「精确集合相等 **或** 注册表」；注册表**无条目、无 schema、无登记流程**。一期等价于「仅当 `claimScopes == questionScopes`」。若问句解析出多 Scope 集合而回答 Claim 为单 Scope，即使语义正确也会失败；注册表成为不可实现占位。 |
| 复现输入 | 问句分段后 `scopes={CURRENT_STATUS}`；回答 Claim `scopes={CURRENT}`（命名不齐）或问句误收 `{CURRENT_STATUS, SYSTEM}`。 |
| 预期行为 | 有显式别名/单元素规范，或注册表列出允许对。 |
| 当前 R8 行为 | 未登记 → 不兼容 → UNALIGNED/FAIL。 |
| 根因 | 占位注册表 + 集合相等过严，无 Scope 枚举归一表。 |
| 修订建议 | 要么删注册表改「一期仅允许单元素 Scope 且枚举精确相等」；要么给出一期注册表全文（含允许对）。统一 Scope 枚举名与既有 UsageScope。 |
| 冻结基线影响 | 无。 |

### R8-REVIEW-004

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **BLOCKER** |
| 对应章节 | §5.3.2–5.3.5；§5.10 B3 入口；对比 `PatientAssistantFacade.applyGroundingDegrade` / `GroundingFallbackFacts.build` |
| 问题描述 | R8 要求 Facade 保留并传递 `TemporalAnswerConstraint` 到 CandidateBuilder，但未定义：**对象在哪创建、`build` 签名如何扩展、过滤发生在 theme 前还是后、过滤后 0 条是否仍走既有「null→P13」**。现码证据：`build(contributions, userMessage, topic)` 三参，按主题滤事实，**无时间维**。声称「B3 四路径不变」成立，但「禁止历史失败后当前事实替代」在现架构下**无法仅凭文档自觉生效**。 |
| 复现输入 | 问：「之前你说完成了 5% 是多少？」；本轮 contribution 含当前 `progressPct=5`；主 Guard FAIL。 |
| 预期行为 | B3 不得罗列当前 5% 冒充历史答案 → 应无相关可陈列事实 → P13。 |
| 当前 R8 行为 | 文档要求禁止；**按现码** `GOALS_GENERIC`+progress 事实会罗列当前 5%（违反目标）。R8 未给出最小接口补丁规格。 |
| 根因 | 约束对象传递链不完整；与现 B3 API 脱节。 |
| 修订建议 | 在 AD-FACT-01 中明确最小助手层改动：`GroundingFallbackFacts.build(..., TemporalAnswerConstraint)`；`HISTORICAL_ONLY`/`UNKNOWN` → 直接 null；不改 SSE/P13/四路径。标注「实现时需改 Facade/Builder，**不**改 v1.2 状态机」。 |
| 冻结基线影响 | **不改变** B3 签收四路径/P13/SSE；属助手层筛选增量。须声明不关闭 B3 债。 |

### R8-REVIEW-005

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MAJOR** |
| 对应章节 | §5.3.3–5.3.5 `CURRENT_SUBQUESTION_ONLY` |
| 问题描述 | 该模式要求输出「仅看当前记录」等**解释性时间边界**；B3 签收契约为「只罗列事实原文、不做解释」，前缀债为「根据你的记录：」。R8 虽写「模板无法表达则 P13」，则 `allowCurrentFacts=true` 在 B3 事实说明路径上**几乎永假**，与表格「可只回答当前体重」场景矩阵 #12 不一致。 |
| 复现输入 | 「之前完成了 5%。另外现在体重是多少」+ 当前 89kg；主 Guard 因历史侧 FAIL。 |
| 预期行为 | 要么 P13；要么扩展非 B3 确定性模板（另案）。不得假装 B3 罗列即可「明确仅当前侧」。 |
| 当前 R8 行为 | 场景矩阵暗示可答当前；§5.3.5 又要求边界话术→实际应 P13。 |
| 根因 | 产品期望与 B3「只罗列」契约冲突未显式裁决。 |
| 修订建议 | 一期写死：`CURRENT_SUBQUESTION_ONLY` 在 B3 **一律 P13**（或另定义非解释性罗列策略且不暗示历史比较）；改场景矩阵，避免假 PASS。 |
| 冻结基线影响 | 遵守 B3「不做解释」则选 P13；**不得**为凑边界话术改 P13 文案或放开解释性 B3。 |

### R8-REVIEW-006

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **BLOCKER** |
| 对应章节 | §5.4.3–5.4.4；§5.4.8–5.4.9 `missingSemantics` / `missingUseCase` / `missingExplanationEligible` |
| 问题描述 | MISSING 资格与 MISSING/MISSING 归并依赖 `annotation.missingSemantics`、`missingUseCase`，R8/R7 Annotation 字段表**未定义**其枚举、谁写入、与 B2 `goal.*.missing` 如何对应。B3 决策明确事实说明排除 missing；Tool ERROR/空数组排除规则有文字，但「既有数据契约明确标注 MISSING」未指到具体 Java/DTO 字段。 |
| 复现输入 | B2：14 天无有效体重 → 产出 missing 类事实；回答「当前没有可用的体重进度记录」。 |
| 预期行为 | 能判定是否 `missingExplanationEligible` 且语义=进度窗缺失。 |
| 当前 R8 行为 | 字段不存在于设计落点 → 实现只能猜。 |
| 根因 | 资格函数引用未定义 Annotation 扩展。 |
| 修订建议 | 定义 `MissingSemantics` 枚举（如 NO_VALUE_IN_WINDOW / NO_GOAL / PENDING_CONFIRM）及与 B2 missing 的只读映射；写清禁止从空数组推断。 |
| 冻结基线影响 | 不改 B2 MISSING 语义；只加注解层映射。 |

### R8-REVIEW-007

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MAJOR** |
| 对应章节 | §5.4.8 VALUE/VALUE 同值归并；§5.4.9 `allSourcesCompleteAndTrusted` |
| 问题描述 | 同完整身份、同值、来源完整即可归并，**未要求** `derivation` 一致、依赖图一致、`recordedAt`/`snapshotFingerprint` 一致。可能把「正确 DERIVED 进度」与「另一 call 错误标注的同 key 同值」合成逻辑候选，掩盖双源风险（B1 债：同 key 重复原始事实）。 |
| 复现输入 | callA：`goal.X.progressPct=5` DERIVED 依赖完整；callB：同 id 同值但 revision/依赖可疑却仍被标合格（或指纹不同）。 |
| 预期行为 | 依赖/revision/指纹不一致 → AMBIGUOUS 或 CONFLICT，不得归并后当单一可信值。 |
| 当前 R8 行为 | 条文写「不存在 Annotation、revision、provenance 或依赖冲突」才归并，但未定义如何比较两来源依赖图；`allSourcesCompleteAndTrusted` 无算法。 |
| 根因 | 归并谓词半定义。 |
| 修订建议 | 归并前强制：同 derivation 类型；依赖 factId 集合相等；指纹一致或显式允许的等价类；否则 AMBIGUOUS。 |
| 冻结基线影响 | 不关闭 B1 同 key 债；Guard 侧保守拒绝。 |

### R8-REVIEW-008

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MAJOR** |
| 对应章节 | §5.0.5 一期严格 Intent 匹配；§5.0.6 |
| 问题描述 | 严格精确匹配 + Intent 解析不全 → 大量自然问句无法唯一 Intent，整答 FAIL，转入 B3。B3 又按粗主题罗列，可能「主路径几乎永不 PASS、仅靠 B3 罗列」——与「事实级对齐」目标相比，体验与架构重心漂移。是否可接受需产品/架构显式决策，R8 当作已解决。 |
| 复现输入 | 问：「我的体重达标了吗，现在多少？」→ STATUS + CURRENT_VALUE 两问；答：「89kg，还没达标。」 |
| 预期行为 | 两 Claim 分绑 VALUE 与 ACHIEVEMENT/`reached`。 |
| 当前 R8 行为 | 若 STATUS 无独立达标事实或 Predicate 映射不清 → FAIL；或「怎么样」类问句 Intent UNKNOWN → FAIL。 |
| 根因 | 过严矩阵 + 解析缺口。 |
| 修订建议 | 一期支持问句清单（allowlist）+ 其余 FAIL；或有限降级表（须评审）。不得假装覆盖全部自然语言。 |
| 冻结基线影响 | 无强制基线冲突；属助手层范围。 |

### R8-REVIEW-009

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MAJOR** |
| 对应章节 | §5.0.4 A8；§5.0.6「89kg，说明已经达标」 |
| 问题描述 | STATUS Claim 需要「独立可信来源」，但未定义：绑定 `reached`？禁词表？谁生成 STATUS 事实？模型生成「未达标」而只有 `reached=false` 时如何数字接地？无数字的 STATUS 句是否走非 NumericClaim 路径？ |
| 复现输入 | 问：「当前体重是否达标？」；答：「目前未达标。」（无数字）候选：`goal.X.reached=false`。 |
| 预期行为 | 非 Numeric 的 STATUS 主张仍须接地。 |
| 当前 R8 行为 | 主流程偏 NumericClaim/MissingExplanationClaim；STATUS 无第三类 Claim 类型。 |
| 根因 | STATUS/ACHIEVEMENT 主张载体缺失。 |
| 修订建议 | 增加 `StatusClaim` 或规定 STATUS 必须带可绑定字面量/枚举；否则一期 STATUS 问句一律 FAIL→B3/P13。 |
| 冻结基线影响 | 无。 |

### R8-REVIEW-010

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MAJOR** |
| 对应章节 | §5.4.8 VALUE/MISSING；identity 仅五字段 |
| 问题描述 | 同 `logicalKey+timeDimension` 的 VALUE 与 MISSING 一律 CONFLICT。若 VALUE 来自「窗内最新有效体重」、MISSING 来自「进度因 pending 不可算」——B1/B2 语义上可并存（有体重无进度）。完整身份若共用过于粗的 logicalKey，会误杀。 |
| 复现输入 | `vital:weight:current` VALUE 89；`goal.X.missing` MISSING；若错误共用同一 logicalKey 则 CONFLICT。 |
| 预期行为 | 不同 metric/logicalKey 不冲突（R8 已写）；须保证 B2 missing 的 logicalKey **不等于** current weight。 |
| 当前 R8 行为 | 依赖 `resolveBusinessFactIdentity` 映射正确，但 R8 未给出 B2 missing 的 identity 样例。 |
| 根因 | 身份映射示例不足。 |
| 修订建议 | 补 B1/B2 事实→identity 对照表（含 missing、reached、remaining）。 |
| 冻结基线影响 | 不改 B1/B2；只读映射。 |

### R8-REVIEW-011

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MINOR** |
| 对应章节 | §5.10 第五步 `applyValueMissingConflictsFullIdentity` 后接 `dedupeByFullIdentity` |
| 问题描述 | 两函数均处理 VALUE/MISSING；前者无函数体定义，与 dedupe 内逻辑重复。不造成行为错误若二者一致，但增加实现漂移风险。 |
| 复现输入 | 同身份 VALUE+MISSING。 |
| 预期行为 | 绑定前双方移出。 |
| 当前 R8 行为 | 文档要求正确，但双重入口未合并说明。 |
| 根因 | 伪代码重复。 |
| 修订建议 | 删除其一或写明「apply* 为 dedupe 的前置别名，实现只保留 dedupe」。 |
| 冻结基线影响 | 无。 |

### R8-REVIEW-012

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MINOR** |
| 对应章节 | §5.10 SKIP 后再 CBC；§5.7 SystemConstant |
| 问题描述 | SKIP 后 `nonSkipped(claims)` 建 CBC——与 P1-1 一致，良好。但 SystemConstant 与 DURATION「近7天」的 Intent（TREND）对齐未在绑定步骤写清常量是否需要 claimIntent。场景矩阵覆盖不足。 |
| 复现输入 | 「近7天体重变化」中的「7」。 |
| 预期行为 | DURATION + Registry + TREND Intent。 |
| 当前 R8 行为 | 大致可推断，未钉死。 |
| 根因 | 常量绑定与 Intent 交叉规则弱。 |
| 修订建议 | 一行规则：SystemConstant 绑定仍要求 CBC Intent/Time 与 `allowedScopes` 一致。 |
| 冻结基线影响 | 无。 |

### R8-REVIEW-013

| 字段 | 内容 |
| --- | --- |
| 严重级别 | **MINOR** |
| 对应章节 | §D 冻结检查；B3 验收 §4 |
| 问题描述 | R8 正确保持 B3 技术债开放（含 ALWAYS_OK）。无「关闭债」问题。记为通过项旁注。 |
| 复现输入 | — |
| 预期行为 | 不关债。 |
| 当前 R8 行为 | 未关债。 |
| 根因 | — |
| 修订建议 | 无需改；实现阶段不得借 AD-FACT-01「顺手」收紧 ALWAYS_OK 除非单独立项。 |
| 冻结基线影响 | 无。 |

---

## 5. 伪代码与数据结构一致性审查

| 检查项 | 结果 |
| --- | --- |
| SKIP 先于 CBC | **一致**（§5.10 第一步） |
| CBC 覆盖 Numeric + Missing | **一致** |
| 历史约束在绑定侧 | **有** `temporalConstraintAllowsClaim`（函数未定义体 → 缺口） |
| 历史约束在 B3 侧 | **正文有、签名无**（与代码脱节）→ R8-REVIEW-004 |
| 冲突先于去重/绑定 | **意图一致**；双重函数 → R8-REVIEW-011 |
| conflictFacts 阻断语义 | 仅移出冲突身份；**未**规定「无关 conflict 是否整答 FAIL」——可接受，但应写明 |
| SystemConstant vs NumericClaim | 弱一致 → R8-REVIEW-012 |
| 未定义符号 | `explicitScopeCompatibilityRegistry`、`missingSemantics`、`missingUseCase`、`allSourcesCompleteAndTrusted`、`temporalConstraintAllowsClaim`、`buildClaimBindingContext` 的 Intent 填充规则、`applyValueMissingConflictsFullIdentity` 体 |
| 断言 ALIGNED vs Claim 级 | R8 已强调 Claim 级；五维对齐在 Claim CBC 上——**结构 OK**，解析规则不足 |

---

## 6. 冻结基线兼容性矩阵

| 基线 | 是否被 R8 改写正文/签收 | 证据 | 风险 |
| --- | --- | --- | --- |
| Phase 1 v1.2 | **否**（声明不改） | 主文仍为 v1.2；本轮只读 | 无直接修改 |
| A0–A8 / A6 taxonomy / Harness | **否** | R8 §0 / §A | 无 |
| B1 healthGoals / pending | **否** | B1 签收记录规则仍在；R8 未改签收文 | identity 映射若误绑 pending 数值需防（实现风险，非文档改基线） |
| B2 14 天 / 公式 / 禁历史 fallback / MISSING | **否** | B2 AD 文档仍冻结 | Predicate 映射若逼改公式 → 禁止；当前是映射缺口而非改公式 |
| B3 四路径 / P13 / SSE / 异常 / 6 条 / 本轮 contribution | **声明不改** | 验收记录 + Facade 测试路径 | **行为增量**（时间过滤）须保持「0 条→P13」；不得改 P13 字句 |
| B3 技术债 | **未关闭** | 验收 §4 vs R8 §D | 合规 |
| B4 | CANCELLED | 取消记录 | 合规 |
| 新 API/表/工具 | **声明不新增** | R8 §0.2 | Temporal 为助手层内存对象，可接受；若做成 DB/API 则违规 |

**结论：** 无「已改冻结正文」级冲突；存在「为实现 R8 须改助手层 B3 筛选接口」的**兼容性设计债**，须在修订中写清且不触碰签收契约字面。

---

## 7. 问题汇总

| 级别 | 数量 | ID |
| --- | --- | --- |
| **BLOCKER** | **5** | 001, 002, 003, 004, 006 |
| **MAJOR** | **5** | 005, 007, 008, 009, 010 |
| **MINOR** | **3** | 011, 012, 013（013 为通过旁注） |

---

## 8. 建议修订顺序（R9 最小必要）

1. **先补确定性解析**：ClaimIntent / PredicateType 封闭规则表 + GOAL 字段映射（关 001/002/009）。  
2. **钉死 Scope**：单元素 + 枚举归一，或给出注册表全文（关 003）。  
3. **定义 MISSING 注解语义枚举与 B2 映射**（关 006/010）。  
4. **写清 TemporalAnswerConstraint → Facade → `GroundingFallbackFacts.build` 最小签名与过滤语义**；裁决 `CURRENT_SUBQUESTION_ONLY` 一期=P13（关 004/005）。  
5. **收紧 VALUE/VALUE 归并谓词**（关 007）。  
6. **整理伪代码**：合并冲突函数、定义 `temporalConstraintAllowsClaim`、常量与 Intent（关 011/012）。  
7. **更新场景矩阵**使与上述裁决一致；保持 B3 债开放。

---

## 9. 是否建议进入实现设计讨论

**不建议。**

当前结论：**NEEDS_REVISION**。

待 BLOCKER（001–004、006）关闭并经架构复审后，方可讨论实现设计；**即使届时 READY，也不等于编码授权**。

---

## 10. 评审执行边界确认

| 项 | 状态 |
| --- | --- |
| 修改 R8 架构文档 | **未做** |
| 修改 Java / 测试 / Prompt / 配置 / DB | **未做** |
| 修改 v1.2 / B1 / B2 / B3 签收 | **未做** |
| 实施修复 | **未做** |
| 关闭 B3 技术债 | **未做** |
| 编码授权 | **未授予** |
| 本轮唯一新增文件 | `docs/agent/HEALIX_AGENT_AD_FACT_01_R8_INDEPENDENT_REVIEW.md` |

**停止。等待后续指令。**
