# Healix Agent Phase 1-A 实施记录与签收冻结

> 设计依据：`HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2**（冻结，本文不修改该设计稿）  
> 记录日期：2026-12-02  
> 分支：`20260830_feature_v0.01`  
> 冻结基准提交（分支 tip，含既有业务提交）：`9785fc9a596dddd89506f5b13cd3ac0786d06c14`  
> 说明：A0～A8 实现与测试当时多为工作区变更，尚未单独打 tag；**本文件即为 Phase 1-A 验收结论与代码/测试冻结声明**。  
> 状态：**建议正式签收 Phase 1-A**。暂不启动 Phase 1-B（B1～B4）。

---

## 0. 结论先行

1. A0～A8 已按 v1.2 落地；A8 完整回归 **BUILD SUCCESS**，无 BLOCKER。
2. Runtime 控制链（DIRECT / MODEL / PLANNER / SSE 生命周期）完整，架构审计通过。
3. A7 终审 WARN 对应的并发预算、去重、SSE 晚绑定、会话找回专项测试已补齐并通过。
4. 残余项均为**部署核验与真机端到端**，不阻塞 1-A 签收；清单见  
   `HEALIX_AGENT_PHASE1A_RELEASE_ACCEPTANCE_CHECKLIST.md`。
5. **自本记录起冻结 A0～A8 生产语义与测试基线**：未获架构评审批准，不得改 A0～A7 已签收语义，不得进入 1-B。

---

## 1. 冻结范围

### 1.1 设计

| 文档 | 冻结要求 |
| --- | --- |
| `docs/agent/HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2 | 禁止修改 |
| `HEALIX_AGENT_PHASE1_REVISION_R3.md` / `R4.md` / `REVIEW.md` | 只读参考 |

### 1.2 生产代码（Harness 与接入面）

**Harness 包（21 个生产类）** — `backend/health-agent/src/main/java/com/healix/agent/harness/`：

- 上下文与预算：`AgentExecutionContext`、`AgentExecutionBudget`、`AgentExecutionLog`、`AgentHarnessProperties`
- 工具：`AgentToolMeta`、`AgentToolDefinition`、`AgentToolRegistry`、`AgentToolPolicy`、`AgentToolSnapshot`、`AgentToolCategory`、`AgentToolEffect`、`AgentToolDedupe`
- 调用边界：`AgentToolInvoker`、`AgentRuntimeToolProvider`、`PlannerChatModelGuard`
- 异常与输出：`AgentErrors`、`AgentAbortReason`、`AgentExecutionAbortedException`、`StaffReplyStatusRule`、`AgentModelSource`、`AgentModelTraceListener`

**接入与 SSE（语义已签收，本轮起视为 1-A 冻结面）**：

- Runner / Agent / Config：`StaffReActRunner`、`PatientReActRunner`、`StaffCockpitAgent`、`PatientAssistantAgent`、`StaffCockpitAgentConfig`、`StaffAgentTools`、`PatientAssistantTools`
- Gateway / Facade / Guard：`StaffAgentGateway`、`PatientAssistantFacade`、`AssistantReplyGuard`
- Web：`BAgentController`、`CAssistantController`、`AgentSseSupport`
- LLM：`LlmClient`（专项 LLM 与 Planner 计数区分）、相关 `AgentLlmConfig` / `ReportSummaryHandler` 接入点
- 配置：`application.yml` / `application-dev.yml` 中 `healix.agent.harness.*`、`healix.agent.llm.log-request`
- 前端方案 R：`agent-stream.ts`、`AgentDrawer.vue`、`CockpitView.vue`（及 C 端相关收尾，若已合入）

### 1.3 测试基线（冻结命令与数字）

**环境**

| 项 | 值 |
| --- | --- |
| 日期 | 2026-12-02 19:09:40 +08:00 |
| 工作目录 | `/Users/mac/healix/backend` |
| Maven | 3.9.12 |
| JDK（Maven） | 21.0.5（`/Library/Java/JavaVirtualMachines/jdk-21.jdk`） |
| OS | macOS aarch64 |

**命令**

```bash
mvn -pl health-agent,health-app -am test \
  -Dtest='com.healix.agent.harness.**,com.healix.agent.assistant.**,com.healix.agent.llm.LlmClientLogSafetyTest,com.healix.web.support.AgentSseChannelTest' \
  -DfailIfNoTests=false \
  -Dsurefire.failIfNoSpecifiedTests=false
```

**结果（冻结数字；禁止把多模块重复运行简单相加后冒充扩大覆盖）**

| 模块 | Tests | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| health-agent（单次 surefire） | 172 | 0 | 0 | 0 |
| health-app（`AgentSseChannelTest`） | 8 | 0 | 0 | 0 |
| **合计（无重复）** | **180** | **0** | **0** | **0** |

`BUILD SUCCESS`，退出码 **0**。

### 1.4 按步骤测试分组（单次运行内 class 计数）

| 组 | 主要类 | Tests |
| --- | --- | ---: |
| A0 契约 | `contract/LangChain4j*ContractTest` | 24 |
| A1 Context | `AgentExecutionContextTest` | 10 |
| A2 Registry / Policy | `AgentToolRegistryValidationTest` + `AgentToolPolicyTest` | 22 |
| A3/A4 Invoker + Runtime | `AgentToolInvokerTest`、`AgentPhaseA4*`、`AgentHarnessArchitectureTest`、`AgentBudgetEnforceTest` | 30 |
| A5 Budget / Dedupe | `AgentPhaseA5BudgetDedupeTest` | 25 |
| A6 Errors / Output / Log | `AgentErrorsTest`、`AgentPhaseA6AbortAndOutputTest`、`StaffReplyStatusRuleTest`、`AssistantReplyGuardPhraseTest`、`LlmClientLogSafetyTest` | 30 |
| A7 Lifecycle（agent 模块） | `AgentPhaseA7LifecycleAuthorizeTest`、`AgentPhaseA7InvokerAndPlannerTest` | 14 |
| A8 专项 | `AgentPhaseA8LifecycleBudgetDedupeTest`、`AgentPhaseA8SessionRecoveryTest`、`AgentPhaseA8ConfigDefaultsTest` | 14 |
| 既有 Facade 等 | `PatientAssistantFacadeSendContextTest` | 3 |
| **health-agent 小计** | | **172** |
| A7 SSE（app 模块） | `AgentSseChannelTest` | **8** |

> 说明：A3/A4 行含架构与 enforce 观测类，与 A5 强制语义测试分开计数；上表仅为冻结清点，不以分组之和替代模块 surefire 官方总数。`172 + 8 = 180`。

---

## 2. A0～A8 签收结论

| 步骤 | 内容 | 结论 |
| --- | --- | --- |
| A0 | LangChain4j 0.35.0 契约 | **已签收** |
| A1 | 执行上下文与可观测性 | **已签收** |
| A2 | 工具注册与策略 | **已签收** |
| A3 | DIRECT 工具调用统一纳管 | **已签收** |
| A4 | MODEL + Planner Guard | **已签收** |
| A5 | 预算与 SAME_TURN 去重 | **已签收** |
| A6 | 异常分类与输出安全 | **已签收**（含撤销 B3 `GROUNDING_FAIL` 降级） |
| A7 | SSE 生命周期与原子启动授权 | **已签收** |
| A8 | 完整回归与验收 | **通过；建议正式签收 Phase 1-A** |

---

## 3. 架构完整性审计摘要（A8）

| 检查项 | 结论 |
| --- | --- |
| 所有 DIRECT 经 `AgentToolInvoker` | PASS |
| 所有 MODEL 经 `AgentRuntimeToolProvider` → Invoker | PASS |
| 所有 Planner 经 `PlannerChatModelGuard` | PASS |
| 无绕过白名单 / 权限 / 预算 / 生命周期的生产默认路径 | PASS |
| A4 `executionId` / current 双重校验 | PASS |
| ThreadLocal fallback 不破坏 execution 隔离 | PASS |
| 旧 `.tools(bean)` 仅 `tool-provider=false` 回滚分支 | PASS |
| 专项 LLM ≠ `AGENT_PLANNER` | PASS |

入口：

- B：`/api/b/v1/agent/chat`、`/api/b/v1/agent/chat/stream`
- C：`/api/c/v1/me/assistant/sessions/{id}/messages`、`.../messages/stream`

---

## 4. 配置冻结（仓库默认）

| 配置项 | 仓库默认 | 备注 |
| --- | --- | --- |
| `healix.agent.harness.enforce` | `false`（`AGENT_HARNESS_ENFORCE`） | 与 v1.2 一致；生产是否打开属发布验收 |
| `healix.agent.harness.client-gone-guard` | `true`（`AGENT_HARNESS_CLIENT_GONE_GUARD`） | 可回滚 |
| `healix.agent.harness.tool-provider` | Java 默认 `true`（`AgentHarnessProperties`） | 关闭仅作回滚到 `.tools(bean)` |
| `healix.agent.harness.registry-validate` | Java 默认 `true` | `false` 时校验只记日志不阻启动 |
| `healix.agent.llm.log-request` | `false`（含 dev） | 即使 true 也不应打原始业务正文（测已覆盖） |
| diag logger | `com.healix.agent.harness.diag` | **生产 appender 隔离属发布验收** |

---

## 5. BLOCKER / WARN（冻结时点）

| 级别 | 项 |
| --- | --- |
| **BLOCKER** | **无** |
| WARN | 无 Spring MVC + 真实 DB 的 B/C SSE→GET session 端到端 |
| WARN | C 会话专项部分用 mock Runner 驱动 Facade（落库链真实） |
| WARN | 生产 diag 隔离与配置生效未在部署环境核实 |
| WARN | 业务真机能力（方案 / OCR / 入组等）本轮未联调 |

未验证项的可执行清单见发布验收文档，不在此重复展开。

---

## 6. 明确不做（本冻结边界）

1. 不修改 v1.2 设计文档。  
2. 不启动 Phase 1-B（B1～B4）。  
3. 不引入新后台任务 / 并行调度器。  
4. 不修改数据库结构。  
5. 不大范围重构 Runner。  
6. 不改变已签收的 A5/A6/A7 语义。  
7. 不为通过测试而 Mock 掉关键 Runtime 控制。  
8. **本记录落档后暂不修改生产代码**（除非架构评审另有指令）。

---

## 7. 是否建议正式签收 Phase 1-A？

**是。建议正式签收 Phase 1-A（A0～A8）。**

依据：控制链完整、A8 回归 180/0、无 BLOCKER；残余为发布前部署与真机验收 WARN。

下一步：架构评审确认签收后，再单独审批是否启动 1-B；发布前执行  
`HEALIX_AGENT_PHASE1A_RELEASE_ACCEPTANCE_CHECKLIST.md`。
