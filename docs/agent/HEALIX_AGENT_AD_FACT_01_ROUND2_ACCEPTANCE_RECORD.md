# Healix Agent · AD-FACT-01 第二轮正式验收签收记录

| 项 | 内容 |
| --- | --- |
| 日期 | **2026-12-02** |
| 决策 ID | **AD-FACT-01** |
| 阶段 | **Round 2** |
| 状态 | **ACCEPTED** |
| 审查结论 | **PASS WITH WARNINGS** |
| 所属 | Healix C 端健管助手 · Phase 1-B / AD-FACT-01 |
| 范围 | B3 Requirement×Theme 闸门；`collectFinalFacts` 统一最终事实集合；Facade 跳过 `build`→P13；A6 分类回归 |
| 本记录性质 | **验收签收归档**；不修改业务代码、测试、SQL、Schema、配置或前端；**≠** 下一阶段编码授权 |

---

## 1. 验收结论

**AD-FACT-01 第二轮正式签收（ACCEPTED / PASS WITH WARNINGS）。**

本次签收表示：第二轮目标范围内无剩余 BLOCKER；存在已确认、不阻塞签收的 WARNING / INFO。  
**不**表示关闭历史技术债，**不**授权第三轮或 Runtime 重构，**不**改写冻结 v1.2 / B3 / A6 / 第一轮 Guard·Resolver。

验收依据：

1. AD-FACT-01 R10-Lite 设计（`HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md`）  
2. 第二轮实施及 BLOCKER-1/2 最小修复  
3. 第二轮最终只读复审报告：**PASS WITH WARNINGS**（无剩余 BLOCKER）  
4. 冻结 `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2**；B3 / A6 已签收契约  
5. 定向测试 **20** 项通过；回归测试 **106** 项通过（Failures 0 / Errors 0 / Skipped 0）

> **说明（第一轮签收记录）：** 仓库内未发现独立的 `AD-FACT-01 Round 1 ACCEPTANCE_RECORD` 文件。第一轮（Requirement + Guard 字段匹配）已在会话中正式签收并落地为现网代码；本记录不改写、不补造第一轮签收正文。

---

## 2. 签收范围（仅 Round 2）

1. `PatientAssistantFacade.applyGroundingDegrade`：在 `GroundingFallbackFacts.build` **之前**按 Requirement 做匹配证明。  
2. `GroundingFallbackFacts.canProveRequirementMatch`：对**最终事实集合**做 soft prove。  
3. `GroundingFallbackFacts.collectFinalFacts`：Theme 过滤 → factId 排序 → `MAX_FACTS=6`；供 `canProve` 与 `build` 共用。  
4. `Requirement=UNKNOWN` / `null`：永不证明；跳过 `build` → 既有 P13。  
5. 无法证明时不调用 `build`，沿用既有 `P13_SAFE_REPLY` / `SAFETY_GROUNDING_SAFE_REPLY` / SSE。  
6. A6 异常分类专项回归（确认未被本轮改写）。  
7. 相关单元 / Facade 闸门 / B3 degrade / Round1 Guard 回归测试。

**不在本轮签收范围：** ALWAYS_OK 收紧、历史 FactSheet 污染关闭、元数据过滤增强、A6 Facade SSE 终态测扩面、第三轮架构、Runtime/Harness/Runner 重构。

---

## 3. BLOCKER 关闭依据

### 3.1 BLOCKER-1（判断集合 ≠ 输出集合 / 截断后仍放行）

**状态：已关闭。**

- 根因：`canProve` 曾对**未截断** Theme 列表证明，而 `build` 排序后截断至 6 条，可出现所需字段被截断仍放行。  
- 修复：抽取 `collectFinalFacts`；`canProveRequirementMatch` 与 `build` **共用**同一管道（Theme → 排序 → `MAX_FACTS`），证明发生在截断之后。  
- 复审：参数一致；调用后无再过滤/追加；截断场景 Facade `buildCallCount==0` 并进入 P13。  
- 测试：`requiredFieldTruncatedOut_cannotProve`；`requiredFieldTruncated_skipsBuild_returnsP13`；`requiredFieldRetainedInFinalSix_allowsBuild_andTextContainsValue`（正文含事实值，非仅条数）。

### 3.2 BLOCKER-2（Javadoc 声称 ⊆ 与 soft prove 实现不一致）

**状态：已关闭。**

- 修复：Javadoc 明确 **soft prove，非 ⊆**：最终集合 ≥1 条命中当前 Requirement 允许字段，且无其他 Requirement 独占字段；非独占元数据可随 B3 Theme 罗列。  
- 复审：与代码行为一致；与 B3 §8.6.3 Theme 全量相关罗列及「不改 B3 元数据输出规则」授权一致；源码中无残留 ⊆ 绝对化声称。

---

## 4. 实现与路径验收结论

### 4.1 Requirement × Theme 闸门

- Requirement 来自 `AnswerRequirementResolver.resolve`（第一轮已签收，本轮未改规则）。  
- Theme / 排序 / ≤6 / 本轮成功 contributions：沿用 B3，本轮未改定义。  
- soft prove 针对 `collectFinalFacts` 结果；无法证明 → 不调用 `build`。

### 4.2 `collectFinalFacts` 统一最终事实集合

- 管道：`collectValidFacts` → `filterByTheme` → `factId` 字典序 → `MAX_FACTS`。  
- `build` / `canProve` 均消费该最终集合；B3 过滤、排序、截断、输出格式未改字面规则。

### 4.3 Facade / P13 / SSE

- 顺序：`canProve` → true 才 `build`；false → `factsText` 保持 null → 既有 P13。  
- P13 原文不变：「这个问题我暂时没法结合你的记录准确回答，可以换个问法，或到健康页查看具体数据。」  
- `SAFETY_GROUNDING_SAFE_REPLY`；成功路径 `replace`+`done`；P13 二次失败仍 `error` 无 `done`（B3 既有语义）。  
- 截断 / 缺失所需字段 / UNKNOWN：Facade `buildCallCountForTest()==0` 且进入 P13（复审已核对断言）。

### 4.4 A6 分类回归

- 本轮未改 `AgentErrors` 分类逻辑。  
- DB→UNKNOWN、Permission→PERMISSION、DEADLINE/abort→ABORT、Tool 业务/未知→BUSINESS/UNKNOWN、Grounding→Guard Outcome（非 Kind）仍符合 A6。  
- `AgentErrorsA6TaxonomyRegressionTest` 等回归通过。

---

## 5. 测试结果（复审时重跑）

| 套件 | 结果 |
| --- | --- |
| 定向：`GroundingFallbackFactsRequirementGateTest`,`AssistantPhaseB3RequirementGateTest`,`AssistantPhaseB3GroundingDegradeTest` | **Tests run: 20**；Failures 0；Errors 0；Skipped 0；**BUILD SUCCESS** |
| 回归：含 Round1 Guard/Resolver/B2、B3 Facts、闸门、A6 Errors 等指定类 | **Tests run: 106**；Failures 0；Errors 0；Skipped 0；**BUILD SUCCESS** |

---

## 6. 非阻塞项（必须留档 · 不得描述为已解决）

### WARNING-1

**soft prove 下，非独占元数据 / Theme 旁路事实仍可能进入 fallback 正文。**  
例如最终集合同时含 `progressPct` 与 `trend.*.latest` / `category` / `name` 等时，B3 Theme 全量罗列仍会输出后者。  
依据：B3 §8.6.3；本轮授权不另造元数据过滤。  
处理：记录债；**不阻塞** Round 2 签收。

### WARNING-2

**A6 Facade SSE 终态测试覆盖仍有增强空间。**  
现有回归偏 `AgentErrors.classify` / `toolResult` 直调；Facade 层 abort/DB≠`GROUNDING_FAIL` 的 SSE 终态断言仍可加强。  
本轮未扩大 A6 测面；分类未被改坏。  
处理：记录；**不阻塞**。

### INFO-1

**`canProve` 与 `build` 各自调用一次 `collectFinalFacts`（双重计算）。**  
纯函数、Facade 参数相同 → 内容一致；属实现细节，非功能缺陷。

### INFO-2

**工作区存在第二轮以外的未提交改动**（如 Phase 1-B 其它模块脏文件）。  
本签收对象为 AD-FACT-01 Round 2 闸门 / Facts 切片，**不**等同于整仓 Frozen 或其它模块一并签收。

---

## 7. 基线约束（签收后仍有效）

- 不修改冻结的 `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2**。  
- 不改变 A6 Exception Taxonomy。  
- 不改变 B1 / B2 已签收计算与窗口规则。  
- 不改变 B3 Theme 定义、排序、最多 6 条、本轮成功 contributions、P13 文案、SSE 生命周期。  
- 不改变 AD-FACT-01 **第一轮** Guard / Resolver 规则。  
- 不因本次签收自动开展第三轮、不重构 Agent Runtime / Harness / PatientReActRunner。  
- 不关闭 ALWAYS_OK、历史 FactSheet 污染等既有技术债。  
- **本次签收 ≠ 下一阶段编码授权。**

---

## 8. 阶段状态

| 阶段 | 状态 |
| --- | --- |
| Phase 1-A | 正式签收 |
| Phase 1-B / B1–B3 | 已签收（B3 CONDITIONAL PASS）；B4 CANCELLED |
| AD-FACT-01 Round 1 | 已签收（Guard + Requirement；无独立 ACCEPTANCE_RECORD 文件） |
| AD-FACT-01 Round 2 | **ACCEPTED（PASS WITH WARNINGS）** |
| AD-FACT-01 Round 3+ | **未授权** |

---

## 9. 关联文档

| 文档 | 角色 |
| --- | --- |
| `HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` | R10-Lite 设计基线 |
| `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2 | 冻结设计主文 |
| `HEALIX_AGENT_PHASE1B_B3_ARCHITECTURE_DECISIONS.md` / B3 验收记录 | B3 Theme / P13 / SSE |
| Phase 1-A / A6 相关签收与实现记录 | 异常分类 |
| 本文 | Round 2 正式签收准绳 |

---

**归档完成。等待架构审查指令；不得自行启动下一阶段。**
