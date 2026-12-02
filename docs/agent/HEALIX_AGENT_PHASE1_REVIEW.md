# Healix Agent Phase 1 详细设计 · 第二轮评审记录

> 对应文档：`HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2（原地更新，未另建版本）  
> 日期：2026-12-02  
> 本轮只改文档：没有修改 Java、Vue、TypeScript、配置、数据库或依赖。PoC 放在仓库外的 `/tmp/healix-poc`，未合入。

## 1. 逐项记录

### 1.1 ToolProvider 并发与上下文隔离

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.1 依赖 ThreadLocal 传上下文，没有验证 `provideTools` 的调用时机、是否缓存、单例下是否串用、异步线程表现 |
| 本轮修订 | 新增 3.1 节，列出 10 条实测结论；上下文主通道改为 `@MemoryId String executionId`（显式传递），ThreadLocal 只保留给拿不到参数的组件；执行器同时校验 memoryId 与 `current()`；规定线程边界（3.2）；契约与并发测试 K1～K18 |
| 验证依据 | LangChain4j 0.35.0 源码 `DefaultAiServices` 176～187（每次调用、局部变量）、125（`@MemoryId`）。PoC：R5（每次 1 次、在调用线程、早于模型）；R6（执行器每次新建、可回收）；R7（单例 B / C，32 线程 400 次，四种身份，串号 0、残留 0）；R7b（显式 executionId 通道并发 0 错）；R11c（流式回调在 OkHttp 线程，ThreadLocal 为空）；R16（不跨 `CompletableFuture`） |
| 未解决 | PoC 的 jackson 版本可能与项目不同（RISK T7），A0 在仓库内重跑即可消除 |
| 待决策 | 无 |

### 1.2 模型请求统计

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.1 让监听器既计数又控制预算，但没有验证监听器能否关联请求上下文、能否拦截；最后一次纯文本请求如何计数也不清楚 |
| 本轮修订 | 5.1 定义四类计数，写明各自的识别方式、计数位置、是否参与预算。监听器降为只观测（附带计数比对告警）。Planner 请求由新的 `PlannerChatModelGuard` 在请求发出前计数，并分两层强制（5.2）。最终回答计入 `plannerRequests`。工具内部 LLM 标 `TOOL_LLM_TEXT` / `TOOL_LLM_VISION`，不计入轮数 |
| 验证依据 | PoC R11a（`onRequest` 在调用线程，`attributes` 可传到 `onResponse`）；R11b（监听器异常被吞，无法拦截）；R12（重试只触发一次 `onRequest`）；R13 / R13b（标注来源后可区分，不标注则无法区分）；R17a～c（包装能强制；只有第 1 层时第 N+1 次请求的工具仍会执行；缺上下文时失败关闭）。识图走 `DeepSeekChatCompletionsClient` 直连，监听器看不到（源码阅读） |
| 未解决 | 包装与真实 `OpenAiChatModel` 组合使用，在 A0 中确认（T6） |
| 待决策 | 截止时间后是否允许一次最终回答（P4，阻塞 A4） |

### 1.3 预算与超时

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.1 把 100s / 120s 写得像硬上限；没有说明截止后哪些操作被阻止、已开始的工具如何处理、SSE 断开后会怎样 |
| 本轮修订 | 6.1 定义强制限制 / 软限制 / 观测指标三类，并明确强制只发生在「启动新工具」「发出新 Planner 请求」两个边界。6.3 列出真实的硬超时（HTTP 90s / 120s，`LlmClient` 等待 180s），推算 B 端最坏耗时可能超过 360s。6.4 逐条回答截止后的行为。6.5 设计 `clientGone` 信号：断开后不再启动新工具与 Planner 请求，已开始的写入无法撤回 |
| 验证依据 | 源码阅读：`AgentLlmConfig` 超时、`LlmClient` 174 行、`BAgentController` 120s、`CAssistantController` 180s、`AgentSseSupport` 的 closed 语义与注释、`runPlanner` 优先取结构化结果 |
| 未解决 | 驾驶舱前端对「SSE 结束但未收到 done」的展示（T12，TODO）；已开始的草稿写入无法撤回（RISK T10）；工具内部 LLM 只能软限制（RISK T9） |
| 待决策 | 预算初值（P2，阻塞 A5）；SSE 与业务时长不一致的处理选 a / b / c（P3） |

### 1.4 effect 与去重

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.1 的 effect 判定没有逐工具核到写入语句；去重缺少失败、进行中、命中计数等规则 |
| 本轮修订 | 4.4 给出 19 个工具的 effect，并逐条写明副作用依据。改判：`createArchiveDraft` 为 READ_ONLY（不写库）；`extractChatRecords` 为 TEMPORARY_WRITE（网关保存待确认的抽取卡）；OCR 4 个为 TEMPORARY_WRITE（扣配额，写 `stored_object`）；芯片 2 个与对应工具相同。8.2 补充去重规则；只读工具用 `SAME_TURN`，其余用 `NONE`，`IDEMPOTENT` 暂不启用 |
| 验证依据 | 源码阅读：`CreateArchiveHandler`、`OrgWorkspaceService`（只有 find / list）、`ChatExtractService`、`StaffAgentGateway.appendChatExtract`、`OcrRunner` → `AiUsageGuard.consume`、`ImageFileService.save`、`ObservationReportIngestService`、`CarePlanAgentService` / `persistGenerated`、`ReportSummaryHandler`、`StaffBizTools`。PoC R10（工具依次执行，正常情况不会出现并发重入） |
| 未解决 | `CockpitService`、`getPatientToday`、`summarizeOwned` 内部没有逐层核查（T15）；报告生成参数与配额（T16）；图片清理（T17） |
| 待决策 | `extractChatRecords` / `answerGeneralChat` 是否允许 `SAME_TURN`（P9）；识单用图片哈希做幂等（P10） |

### 1.5 `DefaultToolExecutor` 异常

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.1 假设能在外层捕获工具异常 |
| 本轮修订 | 7.1 写明真实行为：异常消息被当作工具结果直接给模型，外层拦不到。7.2 设计自定义执行器，模型路径不再用 `DefaultToolExecutor`：只支持无参工具，自己反射、解包、分类，中断类异常原样抛出。7.3 给出分类规则与流程图，并逐个列出要修改的泄漏点，包括 C 端 `BusinessException` 分支，以及识单错误的消息源头 `LlmClient.toVisionBusinessException` |
| 验证依据 | 源码 `DefaultToolExecutor` 71～79、96；PoC R4a～d（空参数、吞异常）、R8（自定义执行器的异常原样穿出）；源码阅读：`BusinessException` 字段、各泄漏点的行号 |
| 未解决 | 无 |
| 待决策 | 内部信息词表、是否附 traceId 短编号（P6）；修改识单失败文案（P7） |

### 1.6 工具清单与校验

| 项 | 内容 |
| --- | --- |
| 原问题 | 需确认每个 `@Tool` 都有元数据、芯片方法已注册、隐藏工具不可调用、两端不交叉、机构会话、自用与服务态的判定、权限不被可见性替代 |
| 本轮修订 | 4.1 / 4.2 重新扫描：17 个 `@Tool` + 2 个芯片方法，共 19 个，逐条列出全部调用路径。4.5 写明可见性规则，`inCare` 由服务端判定。4.6 校验规则扩为 V1～V14，新增源码扫描测试：Runner 不得绕过执行器；只有两个类可以注入模型 Bean |
| 验证依据 | Grep 计数；Runner 调用点行号；`AssistantAccessGuard.isInCare` → `hasActiveMembership`（源码阅读）；PoC R9（隐藏工具被请求时抛 NPE）、R3（规格名称 = 方法名） |
| 未解决 | NPE 的识别依赖实现细节（RISK T8） |
| 待决策 | 是否按角色过滤 B 端工具（P15） |

### 1.7 上下文缺失时失败关闭

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.1 在上下文缺失时返回空工具集，模型仍然会被调用 |
| 本轮修订 | 3.3 区分「上下文丢失」（抛 `CONTEXT_MISSING` / `CONTEXT_MISMATCH`）与「业务上没有工具」。B 端丢失时不回落问答，返回固定文案；C 端丢失时 FAILED，不调模型。C 端工具集为空时也不调 Planner，改走确定性回落 |
| 验证依据 | PoC R9b（ToolProvider 抛错时模型调用数为 0）、R17c（包装缺上下文时模型调用数为 0）；源码阅读：`runPlanner` 的 `catch` 会回落问答 |
| 未解决 | 无 |
| 待决策 | 无 |

### 1.8 P0-1 目标进度

| 项 | 内容 |
| --- | --- |
| 原问题 | 用序号做事实 ID；差额符号含义不清；没有对照前端实际代码；没有处理过期、单位、状态等问题 |
| 本轮修订 | 移到 Phase 1-B（9.1～9.3、9.5）。事实 ID 改为 `goal.{goalId}.{field}`，没有 goalId 时用 `goalMatchKey`。差额改为非负的 `remaining`，加 `direction`、`reached`。补充当前值来源、14 天过期、未来时间、单位、精度、缺失原因、状态规则、计算依据。明确服务端为最终口径。用例 27 条，逐条标出与前端的差异 |
| 验证依据 | 源码阅读：`planProgress.ts` 全文、`HealthDataHubView.vue` 中当前值取法（最后一条体重记录，不检查时效）、goalId 的生成与沿用（`CarePlanHealthGoalsSupport` 174～180、`CarePlanHealthGoalsIdSupport`）、`stripForPatient`、`freezeBaselinesAtPublish`、审计 `contextJson` |
| 未解决 | `summarizeOwned` 的 latest 是否受 7 天窗口限制（T14）；`addPlan` 现状待单测确认（T13） |
| 待决策 | 公斤差额的措辞、维持目标是否展示（P11，阻塞 1-B）；区间与其他指标的口径、单位换算（P12）；1-B 是否并行（P1） |

### 1.9 GROUNDING_FAIL 降级

| 项 | 内容 |
| --- | --- |
| 原问题 | 降级条件、空事实、安全检查、记录方式、状态与 SSE 顺序都没有说清 |
| 本轮修订 | 9.4 给出状态机：只有本轮实际调用的工具对应的切片中有 OK 事实时，才输出事实罗列；否则输出固定安全文案。所有兜底文本（包括现有的能力兜底文案）都完整经过 `AssistantReplyGuard`。写明 `draftReply` / `finalReply` / `safetyAction` 的记录方式、SSE 顺序 replace → done、旧 FAILED 消息与新 COMPLETED 消息的兼容方式。测试 D1～D11 |
| 验证依据 | 源码阅读：`PatientAssistantFacade` 现有 GROUNDING_FAIL 分支与能力兜底分支、`fallbackText` 格式、审计字段 |
| 未解决 | 无 |
| 待决策 | 无相关事实时用 COMPLETED 还是 FAILED（P13，阻塞 1-B）；新 `safetyAction` 命名（P14） |

## 2. 结构调整

| 项 | 内容 |
| --- | --- |
| Phase 拆分 | 拆为 1-A（Harness，A0～A8）与 1-B（C 端事实与降级，B1～B4）。1-B 需单独批准；两者有文件重叠，并行时建议 1-B 先合入 |
| 新增类 | 1-A 新增 10 个，比 v1.1 多 `PlannerChatModelGuard`、`AgentExecutionAbortedException`；1-B 新增 1 个。没有引入额外的接口层 |
| 13 项交付物 | 都已带状态标记：架构图 2.1；类职责 2.2；时序 2.3 / 2.4；并发验证 3.1 + K6～K8；工具元数据 4.4；预算 6.2；effect / 去重 4.4 + 8；异常流程 7.3；日志 10；测试 11；顺序 12；回滚 12；未决项 13 |

## 3. 需要你决策（按是否阻塞排序）

| # | 决策 | 阻塞 |
| --- | --- | --- |
| P2 | 预算初值：B 4 轮、4 次工具、100s；C 3 轮、4 次工具、120s | A5 |
| P4 | 截止时间后是否允许一次最终回答（建议不允许） | A4 |
| P5 | 工具元数据用方法注解（建议）还是集中登记 | A2 |
| P11 | 公斤差额的患者措辞；维持目标是否展示 | 1-B |
| P13 | 降级无相关事实时用 COMPLETED + 安全文案（建议），还是保留 FAILED | 1-B |
| P1 | 1-A 与 1-B 是否并行 | — |
| P3 | B 端 SSE 120s 与最坏耗时不一致：a 维持（建议）/ b 调到 300s / c 异步 | A7 前 |
| P6～P10、P12、P14、P15 | 见设计文档 13.2 | 不阻塞 |
