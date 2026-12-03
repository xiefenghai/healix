# Healix Agent Phase 2-E：业务场景验收最终归档记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_PHASE2E_FINAL_ACCEPTANCE_RECORD` |
| 阶段 | Healix Agent Phase 2-E |
| 名称 | 业务场景验收 |
| 版本 | **v1.0** |
| **最终状态** | **SIGNED_WITH_WARNINGS** |
| 包含批次 | E1、E2、E3、E4 |
| 归档日期 | 2026-12-03 |
| 归档性质 | 仅汇总已正式签收批次；**不**新增架构决策、**不**关闭历史 WARNING / DEFERRED |

---

## 1. 阶段基本信息

- **阶段**：Healix Agent Phase 2-E  
- **名称**：业务场景验收  
- **最终状态**：**SIGNED_WITH_WARNINGS**  
- **包含批次**：E1、E2、E3、E4  
- **签收说明**：四个批次均已由用户正式签收；各批结论均为 **SIGNED_WITH_WARNINGS**；阶段整体同为 **SIGNED_WITH_WARNINGS**。  
- **上游基线（不变）**：Phase 1 Runtime **FROZEN**；Phase 2-B / 2-C / 2-D 已签收契约；Prompt **2.3.0**。

### 1.1 原始验收记录核对

| 批次 | 路径 | 文件存在 | 原文文档状态字段 | 原文建议结论 | 用户正式签收（本归档） |
| --- | --- | --- | --- | --- | --- |
| E1 | `docs/agent/HEALIX_AGENT_PHASE2E_E1_WEIGHT_BUSINESS_ACCEPTANCE_RECORD.md` | **是** | READY_FOR_SIGN（原文未改） | PASS WITH WARNINGS | **SIGNED_WITH_WARNINGS** |
| E2 | `docs/agent/HEALIX_AGENT_PHASE2E_E2_COMPOUND_ACCEPTANCE_RECORD.md` | **是** | READY_FOR_SIGN（原文未改） | PASS WITH WARNINGS | **SIGNED_WITH_WARNINGS** |
| E3 | `docs/agent/HEALIX_AGENT_PHASE2E_E3_TERMINAL_ACCEPTANCE_RECORD.md` | **是** | READY_FOR_SIGN（原文未改） | PASS WITH WARNINGS | **SIGNED_WITH_WARNINGS** |
| E4 | `docs/agent/HEALIX_AGENT_PHASE2E_E4_COMPLEX_INTERACTION_ACCEPTANCE_RECORD.md` | **是** | READY_FOR_SIGN（原文未改） | PASS WITH WARNINGS | **SIGNED_WITH_WARNINGS** |

本归档**不修改**上述四份原始记录正文；正式签收状态以本最终归档为准记录。

---

## 2. 分批验收汇总

> 下列测试统计均摘自各批原始记录；**新增测试**与**指定相关回归合计**分开保留，不得混为一谈。各批均声明为指定子集，**非**整仓测试。

### 2.1 E1：体重业务闭环

| 项 | 内容（摘自 E1 原文） |
| --- | --- |
| 验收主题 | 体重业务场景 1～7、9 测试补强 |
| 核心业务场景 | 目标进度；无目标当前值 B-compat→P13；有 delta 趋势；无有效当前/过期/斤单位/点不足/MAINTAIN → P13；超范围伪造进度失败 |
| 新增测试 | `PatientPhaseE1WeightBusinessAcceptanceTest`：**9 / 0 / 0 / 0** |
| 指定相关回归合计 | **117 / 0 / 0 / 0**（含 B2、Selector、Calculator、Guard、B3 Gate、Grounding、ARR、C4 等） |
| 构建结果 | `BUILD SUCCESS` |
| 生产代码 | **零修改** |
| Prompt 2.3.0 | **未改** |
| 冻结契约 | ARR/Guard/Theme/soft prove/P13、B1/B2/B3、AD-FACT-01、Runtime/A6/SSE：**未改** |
| WARNING / DEFERRED | 见 §4；原文含：mock Runner；E1-07 未重复 TrendSummary 集成；库存 2-B/2-C/2-D OPEN |

### 2.2 E2：多指标与复合问题

| 项 | 内容（摘自 E2 原文） |
| --- | --- |
| 验收主题 | 多指标趋势并列、趋势+目标混合降级、Tool 去重、因果边界 |
| 核心业务场景 | 双 `trend.*.delta` 并列；混合问句整句 ARR=`UNKNOWN`→P13；Planner/Runner/Registry 去重分层；因果 Prompt 软约束 |
| 新增测试 | `PatientPhaseE2CompoundBusinessAcceptanceTest`：**6 / 0 / 0 / 0** |
| 指定相关回归合计 | **113 / 0 / 0 / 0** |
| 构建结果 | `BUILD SUCCESS` |
| 生产代码 | **零修改** |
| Prompt 2.3.0 | **未改** |
| 冻结契约 | ARR/Guard/Theme/soft prove/P13、Resolver/Planner/Invoker、Runtime：**未改、未放宽** |
| WARNING / DEFERRED | 见 §4；原文含：多主题 soft prove PARTIAL；Invoker 真实 Patient Tool 去重 PARTIAL；因果 NOT VERIFIED |

### 2.3 E3：异常终态

| 项 | 内容（摘自 E3 原文） |
| --- | --- |
| 验收主题 | A6 四态（ABORT / PERMISSION / UNKNOWN / BUSINESS）+ SSE 终态 |
| 核心业务场景 | ABORT/PERMISSION 停预拉；UNKNOWN→FAILED/`LLM_ERROR`/`PATIENT_UNAVAILABLE`/`finalText=""`；BUSINESS 续跑且不升格；SSE 单次 error、无泄露、终态后无业务事件 |
| 新增测试 | `PatientPhaseE3TerminalAcceptanceTest`：**10 / 0 / 0 / 0** |
| 指定相关回归合计 | **72 / 0 / 0 / 0** |
| 构建结果 | `BUILD SUCCESS`（指定子集） |
| 生产代码 | **本批零修改** |
| Prompt 2.3.0 | **未改** |
| 冻结契约 | Runtime/A6/SSE、ARR/Guard/Theme/P13、异常分类与 Facade 终态：**未改** |
| WARNING / DEFERRED | 见 §4；原文含：Facade mock Runner；真实 MVC SSE 未集成；JWT 隔离 OPEN |

### 2.4 E4：复杂业务交互

| 项 | 内容（摘自 E4 原文） |
| --- | --- |
| 验收主题 | 方案解释/执行率、历史上下文、省略追问、话题切换、医疗安全、Free 模式 |
| 核心业务场景 | Care 方案无数字说明；执行率不可接地→P13；历史数字不可升格；「那血压呢？」空预拉；话题切换不带旧数；InputGuard/Phrase；Free 不预拉 plan |
| 新增测试 | `PatientPhaseE4ComplexInteractionAcceptanceTest`：**7 / 0 / 0 / 0** |
| 指定相关回归合计 | **131 / 0 / 0 / 0** |
| 构建结果 | `BUILD SUCCESS`（指定子集；**未**整仓） |
| 生产代码 | **本批零修改** |
| Prompt 2.3.0 | **未改** |
| 冻结契约 | Runtime/ARR/Guard/Theme/P13、Resolver/Planner/Invoker、Tool/事实/SSE：**未改**；历史 WARNING **未关闭** |
| WARNING / DEFERRED | 见 §4；原文含：Prompt 软约束；「执行得怎么样？」词表 LIMITATION；执行率另 AD DEFERRED |

### 2.5 新增测试合计（仅新增类，不含各批回归合计相加）

| 批次 | 新增测试类 | 新增用例数 | 失败/错误/跳过 |
| --- | --- | --- | --- |
| E1 | `PatientPhaseE1WeightBusinessAcceptanceTest` | 9 | 0 / 0 / 0 |
| E2 | `PatientPhaseE2CompoundBusinessAcceptanceTest` | 6 | 0 / 0 / 0 |
| E3 | `PatientPhaseE3TerminalAcceptanceTest` | 10 | 0 / 0 / 0 |
| E4 | `PatientPhaseE4ComplexInteractionAcceptanceTest` | 7 | 0 / 0 / 0 |
| **合计（新增）** | — | **32** | **0 / 0 / 0** |

各批「指定相关回归合计」（117 / 113 / 72 / 131）**不得**相加后宣称整仓或统一回归规模——命令范围不同、用例有重叠。

---

## 3. 阶段整体能力覆盖

### 3.1 已通过测试验证（硬路径：Resolver/ARR/Guard/Planner/Runner/Facade/InputGuard 等）

| 能力 | 主要批次 | 证据性质 |
| --- | --- | --- |
| 体重当前值、趋势与目标进度（含 P13 边界） | E1 | 真实 ARR/Guard/Facade；B2/Selector；mock Runner 草稿 |
| 多指标趋势并列；复合问句 UNKNOWN→P13 | E2 | 真实 ARR/Guard/Facade |
| Tool 预拉合并与 Runner 调用次数；Registry SAME_TURN 注册 | E2 | Planner/Runner/注册表分层；Invoker 实跑 Patient Tool 去重为 PARTIAL |
| 健康事实接地与 P13 降级 | E1、E2、E4 | Guard + Facade 终态 |
| ABORT / PERMISSION / BUSINESS / UNKNOWN 异常终态 | E3 | Runner + Facade；UNKNOWN 锁定 2-C.3 契约 |
| SSE 终态行为（单次 error、消毒、无 done/replace 续发） | E3 | Facade 单元层 SSE 事件断言 |
| 健康管理方案解释（无数字任务文案；进度另走 GOAL_PROGRESS） | E4 | Intent/Planner + Guard |
| 执行率不可接地时拒绝报数字 → P13 | E4 | `plan.*` 非允许 factId + Facade P13 |
| 历史上下文不得冒充本轮事实 | E4 | Guard + Facade（mock 草稿） |
| 省略追问不自动继承规划/预拉 | E4 | Resolver/Planner/Runner 空预拉 + Guard |
| 话题切换重识别、旧主题数字不可带入 | E4 | Resolver + Guard |
| 医疗安全边界（诊断/改药输入短路、输出禁词） | E4 | **真实** InputGuard + Phrase + Facade BLOCKED |
| Free / Care 模式差异（Free 不预拉 plan、固定文案） | E4（+C3 回归） | Planner/Runner + Guard |

### 3.2 仅有静态 Prompt / Mock 证据（不得写成真实模型已验证）

| 能力 / 约束 | 主要批次 | 证据性质 |
| --- | --- | --- |
| 无依据因果措辞禁令 | E2、E4 | Prompt 静态金标；Guard **不**硬拦因果句；真模型 **NOT VERIFIED** |
| stale 必须出现在用户话术 | E1 | Prompt 软约束；硬路径仅证不得用过期值作当前值→P13 |
| 省略追问 / 指代澄清话术是否由模型主动说出 | E4 | Prompt `d3_*` + 规划层 UNKNOWN；真模型澄清 **NOT VERIFIED** |
| 历史引用纪律的模型遵从 | E4 | Prompt 静态 + 硬 Guard/P13；真模型 **NOT VERIFIED** |
| 多主题 soft prove 并列解释后备 | E2 | Theme=`UNKNOWN` → 不可 prove（PARTIAL）；成功靠 Guard 草稿 |
| Facade 侧大量路径 | E1～E4 | mock Runner 草稿 / 抛错；非真 LLM、非真库一体链 |

---

## 4. 未关闭 WARNING / DEFERRED（完整保留，不关闭）

以下汇总自 E1～E4 原文；**全部保持 OPEN**。归档不得因汇总方便而关闭任一项。

### 4.1 WARNING（跨批）

| 来源 | 内容 |
| --- | --- |
| E1 | 闭环依赖 mock Runner 草稿；正式产品体验仍依赖模型遵从 Prompt |
| E1 | E1-07 未在本类内重复 TrendSummaryService 集成拉数 |
| E2 | 多指标并列成功路径依赖模型草稿过 Guard；多主题 soft prove 为 Theme UNKNOWN，不能作为并列解释的后备证明 |
| E2 | E2-03 Invoker 层真实 Patient Tool 双次执行去重未在本类闭环；与 Planner/Runner 证据分层 |
| E2 | 因果禁令仅为 Prompt 软约束；静态金标不证明真实模型输出 |
| E3 | Facade 层异常终态测试仍 mock Runner 抛错；真实 Tool→Runner→Facade 一体链未在本类重复拉起 |
| E3 | PERMISSION 同步重抛契约复用 C4/SyncTest；本批主补 SSE 路径 |
| E3 | JWT / peopleId 端到端隔离仍属历史 DEFERRED，本批不关闭 |
| E3 | Controller / 真实 Spring MVC SSE 推流未集成（与既有 SseTest 同层限制） |
| E4 | 澄清话术、因果禁令、历史引用纪律等依赖 Prompt：静态金标 / Mock 草稿，**不**证明真实模型遵从 |
| E4 | E4-01/02/03 Facade 路径仍 mock Runner 草稿与 Contribution；非真库/真 LLM 链 |
| E4 | 「执行得怎么样？」无「方案」前缀时 Intent 不命中 PLAN_EXECUTION（现网词表 LIMITATION） |

### 4.2 DEFERRED / 历史 OPEN（跨批）

| 来源 | 内容 |
| --- | --- |
| E1 | 库存所列 2-B/2-C/2-D 项保持 OPEN（原文写于 E2～E4 未授权时；其后批次未关闭这些项） |
| E2 | 库存 2-B/2-C/2-D/E1 WARNING 保持 OPEN |
| E3 | 库存 2-B/2-C.4：真 LLM/真库、跨会话污染、F2 隐藏 plan 等保持 OPEN |
| E4 | 急症词表；JWT 端到端隔离；真多轮 ChatMemory；P2D-D-03 规划层追问状态机 |
| E4 | 若产品将来要求报执行率数字 → 需另 AD，与现网 Guard **冲突**（库存 BLOCKER 口径；E4 按「不可报」验收） |

### 4.3 归档指令要求显式保留的已知限制（与原文一致）

1. **真实模型遵从率尚未验证**（E1～E4 多处 NOT VERIFIED / WARNING）。  
2. **多主题 soft prove** 与 **Tool 实际去重** 仍有部分验证限制（E2 PARTIAL）。  
3. **Facade Mock Runner**、**真实 MVC SSE** 未完整覆盖（E1～E4 / E3 WARNING）。  
4. **JWT 隔离仍 OPEN**（E3 WARNING；E4 DEFERRED）。  
5. **急症词表**和**真实多轮场景**未完整验证（E4 DEFERRED / NOT VERIFIED）。  
6. **「执行得怎么样？」**不带「方案」前缀时，当前词表存在识别限制（E4 WARNING / LIMITATION）。  
7. **执行率**若要成为正式产品能力，必须另行进行架构决策（E4 DEFERRED；不得借本阶段放宽 Guard）。

### 4.4 PARTIAL / NOT VERIFIED / LIMITATION（原文摘录，保持 OPEN）

| 来源 | 标记 | 内容摘要 |
| --- | --- | --- |
| E1 | PARTIAL | E1-06 Facade 全文路径；E1-07 TrendSummary 直接调用 |
| E1 | NOT VERIFIED | 无依据因果 NLP；stale 最终话术；真 LLM/真库 |
| E2 | PARTIAL | soft prove 多主题；TrendSummary 拉数；Invoker Patient Tool dedupeHits |
| E2 | NOT VERIFIED | 因果真模型；真 LLM/真库 E2E |
| E3 | NOT VERIFIED | 真实浏览器/客户端消费 SSE 事件序 |
| E3 | LIMITATION | `budgetAbort`（TOOL_CALLS）Runner 可回落无模型结果——沿用 C3 |
| E4 | NOT VERIFIED | 真实连续对话；模型是否主动澄清；Controller SSE 消费端 |
| E4 | LIMITATION | `plan.*` 计数不可作 ARR 允许字段；SafetyValidator 不承担诊断拦截 |

---

## 5. 最终结论

1. **E1～E4 全部正式签收。**  
2. **四批均为 SIGNED_WITH_WARNINGS。**  
3. **Phase 2-E 整体状态为 SIGNED_WITH_WARNINGS。**  
4. 该结论**不代表**整仓测试全部通过（各批均为指定子集）。  
5. 该结论**不代表**真实模型全部行为已验证（Prompt 软约束与 Mock 草稿边界见 §3.2 / §4）。  
6. **不改变** Phase 1 Runtime **FROZEN** 及 Phase 2-B / 2-C / 2-D 已签收契约。  
7. **不自动授权**任何后续阶段（含 Phase 3）；不新增整改任务或架构决策。  
8. 四批执行过程中各原文均记录：**本批生产代码零修改、Prompt 2.3.0 未改**；历史 WARNING / DEFERRED **完整保留为 OPEN**。

---

## 6. 签收栏（阶段级）

| 角色 | 姓名 | 日期 | 结论 | 备注 |
| --- | --- | --- | --- | --- |
| 用户正式签收 | （用户已正式签收 E1～E4） | 2026-12-03 | **SIGNED_WITH_WARNINGS** | 阶段最终归档 |
| 技术确认 | | | | 可选 |

---

## 7. 引用索引

| 文档 |
| --- |
| `docs/agent/HEALIX_AGENT_PHASE2E_E1_WEIGHT_BUSINESS_ACCEPTANCE_RECORD.md` |
| `docs/agent/HEALIX_AGENT_PHASE2E_E2_COMPOUND_ACCEPTANCE_RECORD.md` |
| `docs/agent/HEALIX_AGENT_PHASE2E_E3_TERMINAL_ACCEPTANCE_RECORD.md` |
| `docs/agent/HEALIX_AGENT_PHASE2E_E4_COMPLEX_INTERACTION_ACCEPTANCE_RECORD.md` |
| `docs/agent/HEALIX_AGENT_PHASE2E_BUSINESS_ACCEPTANCE_INVENTORY.md`（库存依据；本归档未修改） |

---

> **SUPERSEDED / 部分能力已废弃（2026-12-03）**  
> 本文档保留为历史设计与验收记录，**不再代表当前完整生产架构**。  
> - **继续保留**：HealthUnderstandingService / Planner / 健康数据 Tool / Patient ReAct。  
> - **已废弃**：AnswerRequirement（ARR）、复杂 AssistantReplyGuard 数字/语义接地、soft prove、GroundingFallback 语义降级。  
> - 历史验收记录仍然有效，但不代表当前代码仍保留全部已验收能力。  
> - 见：`docs/agent/HEALIX_AGENT_ARR_GROUNDING_REMOVAL_RECORD.md`

