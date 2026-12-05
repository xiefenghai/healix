# Healix Agent 健康数据事实可信 — P0 实施验收记录

| 项 | 内容 |
| --- | --- |
| 文档 ID | `HEALIX_AGENT_HEALTH_FACT_TRUST_P0_ACCEPTANCE_RECORD` |
| 阶段 | Health Fact Trust **P0**（S0–S6） |
| 版本 | **v1.0** |
| 状态 | **READY_FOR_SIGN** |
| 验收结论建议 | **PASS WITH WARNINGS** |
| 验收性质 | 实施归档 + 评审检查单 + 回滚演练说明（**非**生产回滚实测） |
| 执行日期 | 2026-12-05 |
| 本批（S6）生产代码修改 | **无** |
| P1 / P2 / P3 授权 | **无** |

---

## 1. 基线与授权

### 1.1 已签收 / 已评审输入

| 基线 | 文档 | 状态 |
| --- | --- | --- |
| v0.2 详细设计 | `docs/agent/HEALIX_AGENT_HEALTH_FACT_TRUST_DETAILED_DESIGN_V0.2.md`（签收快照 `…V0.2.SIGNED_WITH_WARNINGS.md`） | **SIGNED_WITH_WARNINGS** |
| Fact ID Mapping v0.1 | `docs/agent/HEALIX_AGENT_HEALTH_FACT_ID_MAPPING_V0.1.md` | **SIGNED_WITH_WARNINGS** |
| P0 实施方案 | `docs/agent/HEALIX_AGENT_HEALTH_FACT_TRUST_P0_IMPLEMENTATION_PLAN.md` | 评审 **PASS WITH WARNINGS**（编码须另授权；本记录确认已获编码授权并完成 S0–S6） |
| 架构说明（背景） | `docs/agent/HEALIX_AGENT_HEALTH_FACT_TRUST_ARCHITECTURE_V0.1.md` | 背景材料 |

### 1.2 编码授权

用户已正式授权 **P0 S0–S6** 编码实施。分批执行：

| 批次 | 范围 | 性质 |
| --- | --- | --- |
| Batch 1 | S0–S3 | 生产代码 + 单测 |
| Batch 2 | S4 | 生产代码 + Runner 门闩/Envelope 单测 |
| Batch 3 | S5 | **仅测试回归**（无生产代码修改） |
| Batch 4 | S6 | **仅文档归档**（本记录；无生产代码、无部署） |

### 1.3 P0 范围与明确排除

**纳入 P0：**

- `EvidenceSet` / `EvidenceSetBuilder` / `FactIdMappingRules` / `TurnIdentity`
- `PatientAssistantTurnContext` 挂载与 Turn 结束清理
- `PatientReActRunner`：prefetch 后构建 EvidenceSet → 门闩 → `authorizedFacts` Envelope / 跳过 `handle`
- 不足时确定性降级（复用现有 `fallbackText` / `runFallback` 能力）
- Patient 同步/SSE 契约回归；Staff **冒烟不变性**（不改 Staff 生产代码）

**明确排除（禁止本 P0 顺手做）：**

- EvidenceValidator / Facade 发布前 Validator（**P1**）
- 统一 FallbackAnswerBuilder / Validator FAIL → `degradedFromModel` 终态契约（**P2**）
- Mapping 扩权、真实 C 端抽样（**P3**）
- Staff 生产路径改造；ARR 恢复；`EvidenceFact` 契约变更；`AssistantReplyGuard` 职责变更；LangChain4j 升级；数据库迁移

---

## 2. 分批实施记录

> **测试口径说明：** 下列各批数字为**该批当次执行命令的结果**。批次之间用例有重叠（例如 S4 的 Runner 测试在 S5 回归套件中再次执行）。**不得将各批数字简单相加后宣称为互不重复的总测试数。**

### 2.1 Batch 1 — S0–S3

| 项 | 内容 |
| --- | --- |
| 交付 | `com.healix.agent.assistant.evidence.*`：`EvidenceSet`、`EvidenceSetBuilder`、`FactIdMappingRules`、`AuthorizedFact`、`MissingFact`、`QueryFailure`、`TurnIdentity`、枚举等 |
| Turn 挂载 | `PatientAssistantTurnContext`：`attachEvidenceSet` / `requireEvidenceSetMatchingTurn` / `close` 清理 |
| 初始单测 | `EvidenceSetBuilderTest`：**20/20 PASS**（Batch 1 交付口径） |
| 后续扩展 | Batch 2 前置核验后增补 blank `executionId` 等用例 → **21/21**（见 2.2） |

### 2.2 Batch 2 — S4（含 TurnIdentity 前置修正）

**TurnIdentity 前置核验（S4 前必修）：**

| 问题 | 修正 |
| --- | --- |
| `matchesStrict` 双方 `executionId` 皆空返回 true | fail-closed：双方必须非空且相等 |
| 核心字段 blank 可「相等」 | `accountId` / `peopleId` / `tenantId` 缺失 → 不匹配 |
| `turnIdentity()` 固定空 executionId | 从当前 `AgentExecutionContext.executionId` 取值 |
| 挂载/读取 | 要求 `isComplete()`，否则拒绝或清空 |

**S4 Runner：**

- 接入点：`planAndPrefetch` → `prefetchByPlan` 之后、`PatientAssistantAgent.handle` 之前
- `requiresHealthFactGate && !sufficientForAnswer` → `degradeWithoutModel`（**零 handle**）
- `sufficient` → Envelope 注入 `authorizedFacts`（与 `planningSummary` 分节；不注入完整 Sheet）
- fallback / 门闩降级路径**不**再次调用回答模型

**当次测试口径：**

| 套件 | 结果 |
| --- | --- |
| `TurnIdentityTest` + `EvidenceSetBuilderTest` + `PatientReActRunnerEvidenceGateTest` + `PatientReActRunnerPhaseC3Test` | **52/52 PASS** |
| 同步/SSE 相关指定 Facade/Invoker 子集 | **23/23 PASS** |
| `mvn -pl health-agent -am package -DskipTests` | **BUILD SUCCESS**（编译打包，非测试通过依据） |

### 2.3 Batch 3 — S5 契约回归

| 项 | 内容 |
| --- | --- |
| 生产代码 | **无修改** |
| 本批新增测试文件 | `PatientAssistantFacadeS5ContractRegressionTest.java`；`AssistantInputGuardTest.java` |
| 指定回归套件 | **172/172 PASS**（含 S4 相关类的再次执行 + S5 新增 8 用例；**非**与 Batch 2 的 52 互不重叠之和） |

**覆盖结论（均以实际执行为据）：**

| 主题 | 结果摘要 |
| --- | --- |
| Patient 同步成功 / SSE 事件序 | PASS（含 ack→progress→replace→done；门闩降级仍走 ReplyGuard→COMPLETED） |
| FAILED / BLOCKED | PASS |
| Input Guard / ReplyGuard | PASS（行为未改职责） |
| DIRECT 预拉 / SAME_TURN dedupe | PASS |
| Free / Care Planner | PASS |
| 无 health fact gate 的 CAPABILITIES | PASS |
| Staff 冒烟 | PASS（未改 Staff 生产代码） |

**S5 未覆盖 / 风险边界（原样保留）：**

- 未跑整仓测试
- 未做 health-app Web 层真实 HTTP/SSE
- 未接真实 LLM；Facade 成功路径部分用例为 mock Runner
- EvidenceValidator / `degradedFromModel` / 真用户抽样 → P1–P3
- 门闩降级文案仍依赖现有 `fallbackText`

### 2.4 Batch 4 — S6（本批）

| 项 | 内容 |
| --- | --- |
| 交付 | 本验收记录 |
| 生产代码 / 测试代码 | **均未修改** |
| 部署 / 合并 / 线上回滚 | **未执行** |

---

## 3. S0–S6 完成状态表

| 步骤 | 内容 | 状态 |
| --- | --- | --- |
| S0 | 冻结输入（v0.2 §1–§3、§6.2；Mapping 授权子集） | **完成** |
| S1 | `FactIdMappingRules`（VERIFIED 可授权子集） | **完成** |
| S2 | `EvidenceSet` + Builder（投影、PENDING、字面匹配） | **完成** |
| S3 | TurnContext 挂载 + 单测矩阵 | **完成** |
| S4 | Runner 门闩 + Envelope 授权块 | **完成** |
| S5 | Patient 契约回归 + Staff 冒烟 | **完成** |
| S6 | 评审检查单 + 验收归档 + 回滚演练说明 | **完成**（本记录） |

---

## 4. S6 评审检查单

| # | 检查项 | 标记 | 说明 |
| --- | --- | --- | --- |
| 1 | P0 范围未扩大 | **PASS** | 未实现 Validator / FallbackBuilder 重构 / Mapping 扩权 / Staff 改造 |
| 2 | Mapping 授权边界遵守 | **PASS** | 仅 VERIFIED 可授权子集投影 |
| 3 | PENDING_MAPPING / PROPOSED 未授权 | **PASS** | 如 `BP_TREND` / `BMI_TREND` → `!sufficient`；PROPOSED 未升格 |
| 4 | Turn 身份 fail-closed | **PASS** | 空核心字段 / 空 `executionId` / 双方皆空均不得证明同 Turn |
| 5 | insufficient 门闩位于回答模型调用之前 | **PASS** | `mountEvidenceAndAllowHandle` → 阻断后再无 `handle` |
| 6 | Envelope 只注入 authorizedFacts | **PASS** | 不注入完整 Sheet；BMI/insight 未授权泄漏用例 PASS |
| 7 | fallback 不再次调用回答模型 | **PASS** | `degradeWithoutModel` / `runFallback` 不调用 `agent.handle` |
| 8 | 同步/SSE 契约回归通过 | **PASS** | S5 指定套件（见 §2.3）；非整仓 |
| 9 | Staff 生产路径未修改 | **PASS** | 仅冒烟；无 Staff 生产 diff |
| 10 | EvidenceFact / ReplyGuard / ARR 等冻结契约未修改 | **PASS** | 未改 `EvidenceFact`；未改 ReplyGuard 职责；未恢复 ARR |
| 11 | 无数据库迁移 | **PASS** | P0 无 schema 变更 |
| 12 | 无整仓测试或真实 LLM 验收的虚假声明 | **PASS** | 本记录明确限定指定套件口径；未宣称整仓/真 LLM |

---

## 5. 回滚演练说明（文档级；未连接生产）

> **本批只编写可执行说明，不部署、不连接生产、不执行线上回滚。**  
> 下列「核实」步骤指回滚操作时应执行的检查清单，**不是**本批已完成的生产实测记录。

### 5.1 回滚能力核验（源码事实）

| 项 | 核验结果 |
| --- | --- |
| 方案建议开关 | P0 方案曾建议 `healix.agent.patient.evidence-set.enabled`（默认 false） |
| **源码是否实现** | **未实现**。全仓 Java / `application*.yml` / properties **无**该配置项；`PatientReActRunner` 门闩为代码路径常开（有健康事实闸门时始终生效） |
| 开关回滚 | **不可用**。不得声称「关闭开关已验证」；配置关闭路径为 **待补**（若后续需要热关断，须另授权补开关） |
| 当前推荐回滚手段 | **代码 revert**（见 5.2） |

### 5.2 可执行回滚步骤（演练剧本）

1. **定位变更**：识别 P0 相关提交或 PR（`evidence` 包、`PatientAssistantTurnContext` EvidenceSet 挂载、`PatientReActRunner` 门闩与 `authorizedFacts`、以及相关测试）。工作区若尚未提交，以未合并分支 / 工作区 diff 为准。
2. **功能开关**：**跳过**（当前实现不提供 `healix.agent.patient.evidence-set.enabled`）。若未来补开关：关闭后应恢复「无强制 EvidenceSet 门闩、无授权事实块注入」的现网行为，并另做验收。
3. **代码回滚**：`git revert`（或等效）回退 P0 对应提交；或在未合并前丢弃/回退该分支上的 P0 diff。勿改无关 obs/job 等脏文件。
4. **重新编译**：`JAVA_HOME` 指向 JDK 21；`mvn -pl health-agent -am package`（或项目惯用模块集）。
5. **指定 Patient 回归**（示例，非整仓）：
   - Runner / Facade：`PatientReActRunnerPhaseC3Test`、`PatientAssistantFacadeSendContextTest`、`PatientAssistantFacadeBusinessExceptionSyncTest`、`PatientAssistantFacadeBusinessExceptionSseTest`
   - 预拉与 dedupe：`AgentPhaseA5BudgetDedupeTest`、`HealthDataRequirementPlannerTest`
6. **检查同步/SSE、DIRECT 预拉、SAME_TURN dedupe** 行为与回滚前基线一致（无强制门闩、Envelope 无 `authorizedFacts:` 块）。
7. **确认无数据库迁移需回滚**（P0 无 schema 变更）。

### 5.3 回滚验收期望（目标态）

- 体重等健康问句回到「预拉 + 软约束 Tool / 既有 envelope 条数摘要」路径；**无**强制因 EvidenceSet 不足而跳过回答模型。
- 客户端不依赖新字段；审计可不含 EvidenceSet。

---

## 6. 最终测试统计（分批口径，禁止混加）

| 批次 | 命令口径 | 结果 | 备注 |
| --- | --- | --- | --- |
| Batch 1 | Builder 初始矩阵 | **20/20** | 随后扩展为 21，见 Batch 2 |
| Batch 2 | TurnIdentity + Builder + EvidenceGate + PhaseC3 | **52/52** | 含 fail-closed 修正后 Builder **21/21** |
| Batch 2 | 同步/SSE 相关子集 | **23/23** | 与上行 52 **有重叠可能**，勿相加 |
| Batch 3 | S5 指定回归套件（含新增 8 用例） | **172/172** | **复跑**含 S4 相关类；≠ 52+172 |
| Batch 4 | — | 无新测 | 仅文档 |

构建：`health-agent` 模块在各批均有 `package -DskipTests` **BUILD SUCCESS** 记录；**不以 skipTests 代替测试通过。**

---

## 7. 剩余 WARNING / DEFERRED

| ID | 类型 | 说明 |
| --- | --- | --- |
| W1 | WARNING | 未跑整仓测试；结论限于指定套件 |
| W2 | WARNING | 未进行 Web 层真实 HTTP/SSE 验收 |
| W3 | WARNING | 未接真实 LLM；部分 Facade 路径为 mock Runner |
| W4 | WARNING | 未进行真实用户抽样（属 P3） |
| W5 | WARNING | fallback 文案仍沿用现有 `fallbackText`；体验打磨不阻 P0 门闩正确性 |
| W6 | WARNING | 方案建议的 evidence-set 功能开关**未落地**；热关断仅能靠 revert（见 §5.1） |
| D1 | DEFERRED | P1 EvidenceValidator |
| D2 | DEFERRED | P2 FallbackBuilder / Validator FAIL 终态语义 |
| D3 | DEFERRED | P3 Mapping 扩展与 C 端抽样 |
| D4 | DEFERRED | （可选）补 `healix.agent.patient.evidence-set.enabled` 热关断 — **须另授权** |

---

## 8. 最终状态

**建议结论：PASS WITH WARNINGS。**

含义：P0 S0–S6 在已授权范围内完成实施与指定回归；检查单关键项通过；回滚以代码 revert 为主并已如实记录开关缺失。  
**不代表：** 整仓可发布、真模型线上效果、P1–P3 已完成、生产回滚已演练。

**停止条件：** 本记录完成后停止；等待用户正式验收。不自动合并、不部署、不进入 P1/P2/P3。

---

## 9. 签收栏（人工填写）

| 角色 | 姓名 | 日期 | 结论（PASS / PASS WITH WARNINGS / FAIL） | 备注 |
| --- | --- | --- | --- | --- |
| 技术验收 | | | | |
| 产品 / Owner | | | | |
