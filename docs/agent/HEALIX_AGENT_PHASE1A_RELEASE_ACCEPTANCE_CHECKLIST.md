# Healix Agent Phase 1-A 后续发布验收清单

> 来源：A8 验收 WARN / 未验证项整理  
> 对应实施记录：`HEALIX_AGENT_PHASE1A_IMPLEMENTATION_RECORD.md`  
> 用途：**Phase 1-A 代码签收之后、生产或预发正式放量之前**执行  
> 说明：本清单**不是** 1-B 开工条件；1-B 仍需单独架构审批。  
> 状态约定：`未验证` → `通过` / `失败` / `不适用`；不得把仓库默认配置写成「生产已生效」。

---

## 0. 使用方式

1. 在目标环境（建议顺序：本地带库 → 预发 → 生产只读核验）逐项勾选。  
2. 每项区分三态证据：
   - **代码已实现**
   - **配置已实现（仓库 / 环境变量）**
   - **部署已验证（运行中进程实际值）**
3. 任一项「失败」且影响安全控制或会话找回时，**阻断放量**，回开架构评审。  
4. 本轮 A8 已证明的单测 / 集成测**不再重复作为发布门槛**；发布门槛聚焦部署与端到端。

---

## 1. 部署与配置核验

| ID | 验收项 | 代码 | 仓库配置 | 部署验证 | 方法 / 期望 | 结果 | 证据 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| D-01 | `healix.agent.harness.enforce` 实际值符合发布策略 | 已实现 | 默认 `false` | 未验证 | 查运行配置 / actuator / 启动日志；确认是否故意打开强制预算 | 未验证 | |
| D-02 | `healix.agent.harness.client-gone-guard` 生产为 `true`（除非有书面回滚） | 已实现 | 默认 `true` | 未验证 | 环境变量 `AGENT_HARNESS_CLIENT_GONE_GUARD` 未误关 | 未验证 | |
| D-03 | Runtime `tool-provider` 生产启用；未意外落回 `.tools(bean)` | 已实现 | 默认启用 | 未验证 | 启动日志 / Config 条件；回滚开关仅演练环境可关 | 未验证 | |
| D-04 | `registry-validate`（或等价启动校验）行为符合预期 | 已实现 | 以代码为准 | 未验证 | 错误注解工具能在启动失败或按设计告警 | 未验证 | |
| D-05 | `healix.agent.llm.log-request` 生产为 `false` | 已实现 | 默认 `false` | 未验证 | 生产 / 预发均不得长期打开原文日志 | 未验证 | |
| D-06 | 即使误开 `log-request=true`，日志仍无 Prompt / 健康原文 / 证件手机号 | 测已覆盖 | — | 未验证 | 预发开开关抽样 ListAppender 或日志平台检索 | 未验证 | |
| D-07 | `com.healix.agent.harness.diag` 与普通业务日志隔离 | 代码已实现 | 视 logback 部署 | 未验证 | 生产 logback：diag 独立 appender、权限收紧、不进普通聚合 | 未验证 | |
| D-08 | 普通 harness 日志无完整模型回复 / 身份证 / 手机号 | 测已覆盖 | — | 未验证 | 预发压一轮真实会话后检索脱敏 | 未验证 | |
| D-09 | B/C 生产未关闭关键安全控制（ReplyGuard / 权限服务二次鉴权） | 已实现 | — | 未验证 | 确认无环境开关误关；抽检越权 | 未验证 | |
| D-10 | JVM / 镜像版本与构建一致（JDK 21） | — | — | 未验证 | 部署镜像 `java -version` | 未验证 | |

---

## 2. B 端端到端（会话持久化与找回）

前置：真实 Gateway + 会话存储（DB），真实 SSE 客户端可断开。

| ID | 验收项 | 结果 | 证据 |
| --- | --- | --- | --- |
| B-E2E-01 | 工具成功并产生 structured；SSE 客户端断开；后续 Planner 被 `CLIENT_GONE` 拦截 | 未验证 | |
| B-E2E-02 | Gateway 仍持久化本轮助手结果（含结构化卡片文案） | 未验证 | |
| B-E2E-03 | `GET session` 能取回已完成结构化结果 | 未验证 | |
| B-E2E-04 | 刷新后不重复执行原工具、不覆盖已有 structured | 未验证 | |
| B-E2E-05 | 工具成功但无 structured 且 reply 为空时，行为与现网语义一致（不伪造成功） | 未验证 | |
| B-E2E-06 | 方案 R：长耗时 `DRAFT_WRITE` 有启动前提示；异常结束后前端可刷新找回 | 未验证 | |
| B-E2E-07 | SSE `onTimeout` / `onError` / 正常完成关闭幂等，不串 execution | 未验证 | |

---

## 3. C 端端到端（Facade / 会话）

| ID | 验收项 | 结果 | 证据 |
| --- | --- | --- | --- |
| C-E2E-01 | 健康事实工具已读成功后 SSE 断开，Runner 走设计内 fallback | 未验证 | |
| C-E2E-02 | Facade 持久化助手消息；再查会话可见 fallback 或最终正文 | 未验证 | |
| C-E2E-03 | `CONTEXT_*` 仍为 `FAILED` + 既有错误语义（不误标 COMPLETED） | 未验证 | |
| C-E2E-04 | 空 reply 边界不伪造业务成功状态 | 未验证 | |

---

## 4. B 端业务回归（真机 / 预发）

> A8 仅代码审计「返回结构未被 Runtime 改坏」；下列均为**未验证**，须真人账号联调。

| ID | 场景 | 结果 | 证据 |
| --- | --- | --- | --- |
| B-BUS-01 | 普通业务问答 | 未验证 | |
| B-BUS-02 | 患者上下文获取 | 未验证 | |
| B-BUS-03 | 方案创建 | 未验证 | |
| B-BUS-04 | 方案调整 | 未验证 | |
| B-BUS-05 | 报告解读 | 未验证 | |
| B-BUS-06 | OCR / 图片识别 | 未验证 | |
| B-BUS-07 | 芯片入口 | 未验证 | |
| B-BUS-08 | 结构化结果输出 | 未验证 | |
| B-BUS-09 | 模型无法绕过服务端身份上下文 | 未验证 | |
| B-BUS-10 | 失败不伪造业务成功 | 未验证 | |

---

## 5. C 端业务回归（真机 / 预发）

| ID | 场景 | 结果 | 证据 |
| --- | --- | --- | --- |
| C-BUS-01 | 普通健康问答 | 未验证 | |
| C-BUS-02 | 健康记录趋势查询 | 未验证 | |
| C-BUS-03 | 健康管理方案和目标查询 | 未验证 | |
| C-BUS-04 | 服务态查询 | 未验证 | |
| C-BUS-05 | 未入组状态 | 未验证 | |
| C-BUS-06 | 已入组状态 | 未验证 | |
| C-BUS-07 | 健康数据解释 | 未验证 | |
| C-BUS-08 | 越权访问拦截 | 未验证 | |
| C-BUS-09 | 安全拒绝与异常处理 | 未验证 | |
| C-BUS-10 | 不将健康建议表述成医疗诊断 | 未验证 | |

---

## 6. 回归测试门槛（发布构建）

在发布候选构建上重跑冻结命令，数字不得劣于冻结基线：

```bash
cd backend
mvn -pl health-agent,health-app -am test \
  -Dtest='com.healix.agent.harness.**,com.healix.agent.assistant.**,com.healix.agent.llm.LlmClientLogSafetyTest,com.healix.web.support.AgentSseChannelTest' \
  -DfailIfNoTests=false \
  -Dsurefire.failIfNoSpecifiedTests=false
```

| 项 | 冻结基线（2026-12-02） | 本发布候选 | 结果 |
| --- | --- | --- | --- |
| health-agent Tests | 172 / 0 / 0 / 0 | | |
| health-app Tests | 8 / 0 / 0 / 0 | | |
| BUILD | SUCCESS | | |

---

## 7. 放量签字

| 角色 | 姓名 | 日期 | 意见 |
| --- | --- | --- | --- |
| 架构 | | | 同意 / 有条件同意 / 驳回 |
| 后端 | | | |
| 前端 | | | |
| 运维 / 发布 | | | |
| 质量 | | | |

**有条件同意时必须写明：未闭环项 ID、风险接受人、补验截止日期。**

---

## 8. 与 Phase 1-B 的边界

- 完成本清单 **不等于** 批准 1-B。  
- 1-B（`addPlan` 目标事实、`GoalProgressCalculator`、`GROUNDING_FAIL` 降级状态机、历史文案兼容）须在 1-A 签收后**单独审批**。  
- 发布验收中若发现需改 Runtime 语义，先开评审，**禁止**借发布窗口静默改 A5/A6/A7。
