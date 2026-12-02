# Healix Agent Runtime Architecture Frozen Record

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_RUNTIME_ARCHITECTURE_FROZEN_RECORD` |
| 落档日期 | **2026-12-02** |
| 冻结状态 | **FROZEN（已签收 Runtime 契约与行为）** |
| 所属 | Healix C 端健管助手 · Phase 1 / Phase 1-B Runtime |
| 设计基线 | `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2** |
| 本记录性质 | **架构基线落档**；不修改业务代码、测试、配置、SQL、Schema 或前端；**≠** 下一阶段编码授权；**≠** 整仓发布完成声明 |

---

## 1. 文档元信息与冻结状态

本记录冻结截至签署时**已经正式签收**的 Healix Agent Phase 1 / Phase 1-B Runtime **架构契约和行为**。

冻结意味着：

- 已签收契约不得被普通需求或顺手重构直接改写；
- 经明确授权的 Bug 修复仍可进行；
- **不**声称工作区全部未提交代码、演进文档或前端改动均已验收。

---

## 2. 冻结目的与适用范围

### 2.1 目的

为后续开发、评审与发布提供唯一可引用的 Runtime 架构冻结基线，避免把未签收演进稿、工作区脏文件或会话草稿误当作已冻结契约。

### 2.2 适用范围（纳入冻结）

| 范围 | 说明 |
| --- | --- |
| Phase 1 设计主文 | **仅** v1.2 |
| Phase 1-A | A0–A8 已签收 Runtime / Harness 语义 |
| Phase 1-B | B1 / B2 / B3 已签收产品与技术契约；B4 **CANCELLED** |
| AD-FACT-01 | Round 1、Round 2 已签收事实有效性与接地闸门 |
| BusinessException × SSE | 两轮最小修复 + 最终只读复核 **ACCEPTED** |

### 2.3 不适用（见 §11）

未提交工作区全体、未签收 `docs/design/*`、前端 UI、未授权 Runtime 重构、AD-FACT-01 第三轮等。

---

## 3. 冻结基线总表

| 基线项 | 状态 | 主要证据 |
| --- | --- | --- |
| Phase 1 详细设计 **v1.2** | **FROZEN** | `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` |
| A0–A8 | **已签收** | `HEALIX_AGENT_PHASE1A_IMPLEMENTATION_RECORD.md`；后续 1-B/AD-FACT 签收表一致记「Phase 1-A 正式签收」 |
| A6 Exception Taxonomy | **唯一异常分类基线** | v1.2 §7.3；`AgentErrors`；A6 回归测试 |
| `healix.agent.harness.enforce` | **默认 `false`** | v1.2；`AgentHarnessProperties`；`application.yml`；1-A 实施记录 |
| B1 | **SIGNED** | `HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md` |
| B2 | **SIGNED** | `HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`；`…_B2_ARCHITECTURE_DECISIONS.md` |
| B3 | **SIGNED（CONDITIONAL PASS）** | `HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md`；`…_B3_ARCHITECTURE_DECISIONS.md` |
| B4 | **CANCELLED** | `HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md` |
| AD-FACT-01 Round 1 | **已签收**（无独立 ACCEPTANCE_RECORD 文件） | Round 2 签收记录 §1 / §8 转记；实现与 Guard/Resolver 测试 |
| AD-FACT-01 Round 2 | **ACCEPTED（PASS WITH WARNINGS）** | `HEALIX_AGENT_AD_FACT_01_ROUND2_ACCEPTANCE_RECORD.md` |
| BusinessException × SSE | **ACCEPTED（PASS WITH WARNINGS）** | 本记录 §9；仓库内**无**独立同名 ACCEPTANCE_RECORD 文件 |

---

## 4. Phase 1 v1.2

| 项 | 内容 |
| --- | --- |
| 文件 | `docs/agent/HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` |
| 版本 | **v1.2**（文首标注：2026-12-02 最终评审小修订；修订见 `HEALIX_AGENT_PHASE1_REVISION_R4.md`） |
| 角色 | **Phase 1 设计基线**；本冻结记录的唯一设计主文版本 |

**明确：**

- **不得**把 R3/R4/REVIEW、`docs/design/*` 或其他演进稿自动升级为冻结基线。
- 产品补充与 1-B 决策见 `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` 等；实施以「冻结 v1.2 + 已签收决策/签收记录」共同为准，**不**因此改写 v1.2 正文。

---

## 5. A0–A8

### 5.1 签收状态

依据 `HEALIX_AGENT_PHASE1A_IMPLEMENTATION_RECORD.md`（2026-12-02）：

| 步骤 | 内容 | 结论（实施记录） |
| --- | --- | --- |
| A0 | LangChain4j 0.35.0 契约 | **已签收** |
| A1 | 执行上下文与可观测性 | **已签收** |
| A2 | 工具注册与策略 | **已签收** |
| A3 | DIRECT 工具调用统一纳管 | **已签收** |
| A4 | MODEL + Planner Guard | **已签收** |
| A5 | 预算与 SAME_TURN 去重 | **已签收** |
| A6 | 异常分类与输出安全 | **已签收** |
| A7 | SSE 生命周期与原子启动授权 | **已签收** |
| A8 | 完整回归与验收 | **通过；建议正式签收 Phase 1-A** |

后续 Phase 1-B / AD-FACT 签收记录阶段表均将 **Phase 1-A** 记为 **正式签收**（例：B1/B2/B3/B4/Round2 签收文）。

**时间线说明（不得混读）：** 1-A 实施记录写明 A6「含撤销 B3 `GROUNDING_FAIL` 降级」。其后 Phase 1-B **B3** 经独立授权重新签收确定性降级；现行体验以降级以 **B3 签收契约**为准，**不**回退 A6 Exception Taxonomy，也**不**把 Grounding 变成 Exception Kind。

### 5.2 A6 Exception Taxonomy（唯一异常分类基线）

依据 v1.2 §7.3 与 A6 已签收实现 / 回归（含 Round 2 签收记录 §4.4）：

| 规则 | 冻结内容 |
| --- | --- |
| DB / SQLException 等非业务根因 | **UNKNOWN** |
| Permission / 401 / 403（及 Unauthorized / AccessDenied） | **PERMISSION** |
| Planner DEADLINE / Budget abort 等 `AgentExecutionAbortedException` | **ABORT** |
| Tool 业务 `BusinessException`（非 401/403） | **BUSINESS** |
| Tool 未知异常 | **UNKNOWN** |
| Grounding | **Guard Outcome**，**不是** Exception Kind |

### 5.3 硬拦截与预算开关

| 规则 | 冻结内容 | 证据 |
| --- | --- | --- |
| `CLIENT_GONE` / `SSE_TIMEOUT` | 阻止新操作；控制效果相同，日志字段区分 | v1.2 §6.5 |
| `CONTEXT_MISSING` / `CONTEXT_MISMATCH` | 上下文硬失败关闭 | v1.2 §3.3 / §7.3 |
| `healix.agent.harness.enforce` | **默认 `false`**；A3 观测 → A5 强制须遵守 v1.2，**不得提前默认启用** | v1.2 §6.2 / §12；`AgentHarnessProperties.enforce=false`；`application.yml`：`${AGENT_HARNESS_ENFORCE:false}`；1-A 实施记录 |

---

## 6. B1–B3

### 6.1 B1（SIGNED）

证据：`HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md`；产品口径 `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md`。

| 契约 | 内容 |
| --- | --- |
| `healthGoals` 形状 | **object**，内部包含 **`items`**；读取入口为 `healthGoals.items` |
| 职责边界 | 只写原始目标事实；**禁止**进度派生（`progressPct` / `remaining` / `drift` / `reached` 等属 B2） |

### 6.2 B2（SIGNED）

证据：`HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`；`HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md`（AD-1～AD-5 CONFIRMED）。

| 契约 | 内容 |
| --- | --- |
| 有效窗口 | **14 天**内最新有效体重 |
| 排序 | `recorded_at DESC, pk_id DESC`（主键以实际表为准） |
| 跳过 | 无效记录；未来时间 **>5 分钟** |
| 单位 | `kg` / `公斤`→kg；**`斤` 不自动换算**（missing）；空/未知单位不计算 |
| 无有效记录 | **不计算**进度 |
| 三分量（减重/增重） | **`progressPct`、`remaining`（kg）、`reached`**（维持另有 drift 等规则，见 B2 决策文） |

### 6.3 B3（SIGNED · CONDITIONAL PASS）

证据：`HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md`；`HEALIX_AGENT_PHASE1B_B3_ARCHITECTURE_DECISIONS.md`。

| 契约 | 内容 |
| --- | --- |
| GROUNDING_FAIL 降级 | **deterministic factual list only**（只罗列、不做解释） |
| 条数上限 | **最多 6 条** |
| 证据范围 | **仅本轮成功 Tool contributions** |
| P13 固定文案 | `这个问题我暂时没法结合你的记录准确回答，可以换个问法，或到健康页查看具体数据。`（`AssistantConstants.P13_SAFE_REPLY`） |
| 不得擅自修改 | 已签收四路径、SSE 生命周期、异常分类边界、Guard、`draftReply` / `finalReply` / `safetyAction` 语义 |

非阻塞技术债仍以 B3 验收记录 §4 为准，**不得**在本冻结记录中描述为已解决。

---

## 7. B4 CANCELLED

证据：`HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md`（2026-12-02）。

| 项 | 内容 |
| --- | --- |
| 状态 | **CANCELLED（不实施）** |
| 含义 | **不得**将 B4 列为待实施阶段 |
| 统一状态基线 | 以 B3 已签收模型为准（`COMPLETED` / `COMPLETED+GROUNDING_FALLBACK` / `COMPLETED+GROUNDING_SAFE_REPLY` / `FAILED+GROUNDING_FAIL`） |

---

## 8. AD-FACT-01 Round 1 / Round 2

### 8.1 Round 1（已签收 · 无独立 ACCEPTANCE_RECORD）

仓库内**不存在**独立的 `AD-FACT-01 Round 1 ACCEPTANCE_RECORD` 文件。  
正式转记见 `HEALIX_AGENT_AD_FACT_01_ROUND2_ACCEPTANCE_RECORD.md` §1 / §8：Round 1（Requirement + Guard 字段匹配）**已签收**并落地。

冻结行为摘要（与设计稿 `HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` / Round 2 转记一致）：

| 项 | 内容 |
| --- | --- |
| Requirement Resolver | `AnswerRequirementResolver` |
| Requirement 枚举 | `CURRENT_VALUE`、`TREND`、`GOAL_PROGRESS`、`GOAL_REMAINING`、`STATUS`、`UNKNOWN` |
| Guard | 字段级 Requirement 接地校验 |
| 证据 | **仅允许本轮成功 contribution** 的事实作为接地证据 |

### 8.2 Round 2（ACCEPTED · PASS WITH WARNINGS）

证据：`HEALIX_AGENT_AD_FACT_01_ROUND2_ACCEPTANCE_RECORD.md`。

| 项 | 内容 |
| --- | --- |
| 闸门 | Requirement × Theme **最终事实集合**匹配 |
| 共享管道 | `collectFinalFacts`（Theme → 排序 → `MAX_FACTS`）供 prove 与 build 共用 |
| 无法证明 | **跳过 `build`**，返回 **P13** |
| 证明语义 | **soft prove**（非 ⊆）；已接受 WARNING 见该签收记录 §6 |

**明确：**

- Round 2 签收 **≠** 第三轮授权。
- **不**引入未批准的 FactIdentity、ClaimBindingContext、通用语义框架或其他抽象。

---

## 9. BusinessException × SSE ACCEPTED

> **证据说明：** 仓库内截至本记录落档时，**无**独立文件名形如 `…BusinessException…ACCEPTANCE_RECORD.md` 的签收文。本 §9 依据两轮授权修复、相关测试类及 **2026-12-02 最终只读专项复核（PASS WITH WARNINGS）**，将该项正式归档为 **ACCEPTED**。

### 9.1 第一轮（流式双 error / 文案泄露）

| 决策 | 内容 |
| --- | --- |
| 流式 BE | Facade **只发送一次** A6 安全 `error`（`AgentErrors.userText`） |
| 传播 | **不再**向 Controller 重新 throw（避免二次 error） |
| 收尾 | 进入统一 `finishAssistant` / `saveAudit` / `closePatientExecution` |
| Controller 兜底 | 流式外层 catch 使用 `AgentErrors.userText`，禁止原始 `getMessage()` |

### 9.2 第二轮（同步 HTTP 契约恢复）

| 决策 | 内容 |
| --- | --- |
| 分流 | 按已有通道参数 **`sse`** 区分传播（不引入新状态机） |
| 流式 `sse != null` | 一次安全 error；统一收尾；**不 throw**；FAILED **不发 done** |
| 同步 `sse == null` | **不发 SSE**；统一收尾后 **重新 throw 原 `BusinessException`** |
| HTTP | 恢复 `GlobalExceptionHandler` 既有 HTTP status 映射与 `ApiResult.fail` 结构 |

### 9.3 最终只读复核

| 项 | 结论 |
| --- | --- |
| 复核结论 | **PASS WITH WARNINGS** |
| 原 BLOCKER | **关闭** |
| 新 BLOCKER | **无** |
| 状态 | **建议并据此标记 ACCEPTED** |

相关测试类（仓库现存；层级为单元 / Facade mock，**非**完整 MVC E2E）：

- `PatientAssistantFacadeBusinessExceptionSseTest`
- `PatientAssistantFacadeBusinessExceptionSyncTest`
- `CAssistantStreamCatchErrorSafeTest`
- `GlobalExceptionHandlerBusinessExceptionMappingTest`
- 以及授权回归清单中的 B3 / A6 / SendContext 等类

### 9.4 本项保留 WARNING（不得描述为已解决）

见 §10 中 W-BE-1～W-BE-3。

---

## 10. 已接受 WARNING 清单

下列 WARNING **仍开放**；冻结本基线 **不**等于已关闭。

### 10.1 BusinessException × SSE（最终复核）

| ID | WARNING |
| --- | --- |
| **W-BE-1** | 无完整 Spring MVC + `SseEmitter` 的 Facade→Controller→Handler E2E |
| **W-BE-2** | 同步 HTTP 异常仍沿用既有 `GlobalExceptionHandler` 的 `ex.getMessage()` 行为；本项修复**未**改变该既有契约 |
| **W-BE-3** | 若 `finishAssistant` / `saveAudit` 自身抛出非 `BusinessException`，流式请求仍可能进入 Controller 兜底 `error` 路径 |

### 10.2 其他已签收切片中仍开放的 WARNING（索引，不扩大本记录关闭范围）

| 来源 | 摘要 |
| --- | --- |
| B1 签收 §7 | 同 key 重复原始事实等技术债 |
| B2 签收 §3 | 真实 Mapper 集成测、LIMIT/内存、前后端进度卡一致性等 |
| B3 签收 §4 | 有界词表、merge 残留、DEDUPED E2E、ALWAYS_OK、PLAN 细过滤、事实前缀等 |
| AD-FACT-01 Round 2 §6 | soft prove 下 Theme 旁路元数据；A6 Facade SSE 终态测面仍可增强；双重 `collectFinalFacts`（INFO） |

处理原则：需后续处理时 **单独立项授权**，不自动纳入本冻结关闭清单。

---

## 11. 明确排除范围

本冻结记录**不包含**且**不签收**：

1. 工作区**所有未提交**文件及其隐含行为。  
2. 未签收的 `docs/design/*` 及其他演进文档。  
3. 前端 UI 改动（含未合入或未单独签收的 C/B 端界面）。  
4. 其他未完成的业务需求。  
5. **B4** 已取消工作（不得复活为待办实施项）。  
6. **AD-FACT-01 第三轮**及未来事实模型扩展。  
7. 尚未获得授权的 **Runtime / Harness / Runner 重构**。  

**本记录不声称整个 Git 工作区已达到可发布状态。**

---

## 12. 后续变更与授权规则

1. **已冻结契约**不得被普通需求或顺手重构直接改变。  
2. **Bug 修复**可以进行，但必须有**明确授权和范围**。  
3. 修改冻结契约必须形成**新的架构决策记录**，并写明兼容性影响。  
4. **新阶段必须独立授权**；不因上一阶段签收自动获得编码权限。  
5. 历史 WARNING 需后续处理时 **单独立项**，不自动扩大本次冻结范围。  
6. 冻结的是**已签收架构行为**，不是禁止修改实现代码；实现变更不得偷偷改写契约语义。

---

## 13. 验收证据与引用索引

### 13.1 已核实存在的签收 / 决策文件

| 文件 | 用途 |
| --- | --- |
| `docs/agent/HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` | Phase 1 **v1.2** 设计主文 |
| `docs/agent/HEALIX_AGENT_PHASE1_REVISION_R4.md` | v1.2 修订说明（只读参考，非升版基线） |
| `docs/agent/HEALIX_AGENT_PHASE1A_IMPLEMENTATION_RECORD.md` | A0–A8 实施与签收冻结声明 |
| `docs/agent/HEALIX_AGENT_PHASE1A_RELEASE_ACCEPTANCE_CHECKLIST.md` | 1-A 放量前核验清单 |
| `docs/agent/HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` | 1-B 产品决策与阶段索引 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md` | B1 SIGNED |
| `docs/agent/HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md` | B2 AD-1～AD-5 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md` | B2 SIGNED |
| `docs/agent/HEALIX_AGENT_PHASE1B_B3_ARCHITECTURE_DECISIONS.md` | B3 架构决策 |
| `docs/agent/HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md` | B3 CONDITIONAL PASS |
| `docs/agent/HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md` | B4 CANCELLED |
| `docs/agent/HEALIX_AGENT_AD_FACT_01_FACT_VALIDITY_AND_GROUNDING.md` | AD-FACT-01 设计稿 |
| `docs/agent/HEALIX_AGENT_AD_FACT_01_ROUND2_ACCEPTANCE_RECORD.md` | Round 2 ACCEPTED；Round 1 转记 |
| `docs/agent/HEALIX_AGENT_PHASE1_E2E_TEST_COVERAGE_AUDIT.md` | E2E 覆盖审计（只读参考） |

### 13.2 缺失或需转记的证据（如实）

| 项 | 状态 |
| --- | --- |
| AD-FACT-01 Round 1 独立 `ACCEPTANCE_RECORD` | **无文件**；以 Round 2 签收记录正式转记「已签收」为准 |
| BusinessException × SSE 独立 `ACCEPTANCE_RECORD` | **无文件**；以本记录 §9 + 最终只读复核 + 现存测试类为准归档 ACCEPTED |
| Phase 1-A 实施记录措辞 | 文内为「**建议**正式签收」；后续 1-B/AD-FACT 签收表统一写作「Phase 1-A **正式签收**」——二者并存，不伪造单独会议纪要 |

### 13.3 配置核验（落档时）

| 项 | 核实结果 |
| --- | --- |
| `healix.agent.harness.enforce` 默认 | **`false`**（`AgentHarnessProperties`；`application.yml` 默认 `${AGENT_HARNESS_ENFORCE:false}`） |
| P13 文案常量 | 与 B3 / v1.2 一致（`AssistantConstants.P13_SAFE_REPLY`） |

---

## 14. 最终冻结声明

**本记录仅冻结截至本记录签署时已经正式签收的 Healix Agent Phase 1 / Phase 1-B Runtime 架构契约和行为，不代表工作区全部代码、文档或未签收演进稿均已验收。**

冻结状态：**FROZEN（已签收契约）**。  
下一步须由架构方确认本落档文；**不**因本文自动授权下一阶段开发或宣布产品发布完成。
