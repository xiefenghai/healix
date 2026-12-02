# Healix Agent Phase 1 v1.2 最终修订记录

> 对应文档：`HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2（原地更新）  
> 上一轮记录：`HEALIX_AGENT_PHASE1_REVIEW.md`  
> 日期：2026-12-02  
> 本轮只改文档：没有修改 Java、Vue、TypeScript、配置、数据库或依赖。PoC 新增的 R18 仍在仓库外的 `/tmp/healix-poc`。

## 1. 必须修订项

### 1.1 隐藏工具拒绝机制

| 项 | 内容 |
| --- | --- |
| 原问题 | v1.2 初稿依赖 LangChain4j 查表时的 NPE 来识别未提供的工具 |
| 修订 | 设计文档 4.6、4.7、5.3：`AgentToolPolicy` 在上下文创建时计算 `allowedTools` / `allowedDirect` 快照；`PlannerChatModelGuard` 在模型响应交回 LangChain4j 之前逐个检查工具名，不在注册表中抛 `TOOL_NOT_FOUND`，不在白名单中抛 `TOOL_NOT_ALLOWED`；执行器复核白名单；前置条件不满足时不抛异常，返回原文提示。三种情况的处理分别列出 |
| 依据 | **VERIFIED（PoC R18）**：隐藏工具与未知工具都被包装拦下，异常类型为自定义异常而非 NPE，工具执行次数为 0；允许的工具正常执行。F11：包装抛出的异常原样穿出，LangChain4j 不再查表 |

### 1.2 自定义 ToolExecutor

| 项 | 内容 |
| --- | --- |
| 修订 | 4.1 签名扫描；V10 扩充为「无参、返回 String、public、非 static」，启动时校验；7.2 执行步骤；7.3 把异常分为中断（含预算）、权限、业务、未知四类，分别写明传播方式、给模型的文本、给用户的文本和日志级别；「消息安全」词表补充 SQL、路径、堆栈片段 |
| 依据 | VERIFIED（阅读）：19 个方法全部为 `public String xxx()`，**无参 19 个，有参 0 个**；权限异常的三种形态（`BusinessException` 401 / 403、`UnauthorizedException`、`AccessDeniedException`）来自 `GlobalExceptionHandler` 与 `ArchiveAccessService`；PoC R4d、R8 |
| 新发现 | `ReportSummaryHandler` 124 行在进度事件中拼接了 `e.getMessage()`，已加入修改清单 |

### 1.3 模型请求预算

| 项 | 内容 |
| --- | --- |
| 修订 | 5.1 列出四个模型调用入口。AiServices 只使用非流式模型，全部经过 Planner 包装。流式模型只在 `LlmClient.streamChat` 中使用。识图走直连客户端，监听器看不到。`LlmClient` 是工具内部 LLM 与识图的唯一计数入口（软限制）。最终回答计入 `plannerRequests`。监听器只观测。新增 V15（Agent 接口不得使用流式）和 V16（AiServices 必须使用包装） |
| 依据 | VERIFIED（阅读）：两个 Agent 接口返回 `Result<String>`；配置类只设置 `chatLanguageModel`；注入模型的类只有两个。PoC R11b、R12、R13、R17 |

### 1.4 超时与取消

| 项 | 内容 |
| --- | --- |
| 修订 | 6.3 区分 Runtime deadline、单工具超时（Phase 1 没有能打断工具的硬超时，并说明原因）、HTTP / SSE 超时。6.4 写明工具执行期间到达截止时间时的行为。6.5 给出 `clientGone` 的完整传递路径，区分 `SSE_TIMEOUT` 与 `CLIENT_GONE`，以及写入无法撤销时的审计字段和结果处理。6.6 重新评估 B 端 120s，比较五个方案，推荐方案 R，明确不采用单纯延长超时 |
| 依据 | VERIFIED（阅读）：`AgentSseSupport` 46～72 行；`AgentDrawer.vue` 440～453 行。SSE 结束但没有结果时，前端只停止加载状态，不显示任何提示；对非方案类回复，`result.reply` 会覆盖流式文字（230～231 行） |
| 未验证 | Tomcat 异步超时的计时方式；`CockpitView.vue` 的处理方式；工具耗时分布 |

### 1.5 工具去重

| 项 | 内容 |
| --- | --- |
| 修订 | 8.1 指纹为 `agentType | executionId | tenantId | peopleId | toolCode | canonicalArgs`，缓存只在一次执行内有效。8.2 写明并发请求、同一执行内并发、执行中、失败、命中、命中与预算的规则。只有 `READ_ONLY` 且 `READ` 的 7 个工具启用 `SAME_TURN`；V8 禁止写类和 LLM 类工具启用去重；V9 禁止 `IDEMPOTENT` |

### 1.6 B 端输出安全

| 项 | 内容 |
| --- | --- |
| 修订 | 7.5 新增 `StaffReplyStatusRule`：只对模型自由生成的两类文本（没有结构化结果时的 Planner 最终文本、业务问答回复）检查第一人称的「已完成」声明，命中则整体替换为固定文案。handler 模板回复不经过规则，只加回归单测，断言其中含状态词 |
| 依据 | VERIFIED（阅读）：handler 模板已写明草稿、核对、不会自动落库等状态（`OcrLabHandler` 87、`OcrExamHandler` 91、`ReportSummaryHandler` 277～305、`ChatExtractHandler` 28 等）；成功的写类工具一定留下结构化结果（`runPrimary` 213） |
| 风险 | 词表存在误判或漏判（R6），样例集在 A6 前定稿 |

## 2. 决策落实

| # | 决策 | 文档位置 | 落实方式 |
| --- | --- | --- | --- |
| P1 | 不并行 | 1.3、12、13 | 先 A0～A8；1-B 在 1-A 回归后单独审批 |
| P2 | 采用初值并明确口径 | 6.2 | 每项都写明控制点与统计口径；`toolCalls` 只计进入 `method.invoke` 的次数 |
| P4 | 截止时间后不再发 Planner 请求 | 5.3、6.4 | 包装请求前检查；最终回答也被拦截；B 端返回结构化结果 |
| P5 | 注解 + 动态策略 | 2.2、4.5、4.6 | 静态元数据用 `@AgentToolMeta`；动态可见性由 `AgentToolPolicy` 决定 |
| P9 | 两个工具不启用 `SAME_TURN` | 4.4、8.2 | 两者都为 `NONE` |
| P10 | 不用图片哈希幂等 | 8.4 | 不启用；V9 禁止 `IDEMPOTENT` |
| P13 | `COMPLETED` + 安全文案 | 10.4 | 状态机终态 `CompletedSafe` |
| P15 | 可按角色收敛，不代替鉴权 | 4.6 | 角色表放在配置中，默认全开；列出必须保留的业务鉴权 |
| P3 | 暂不选择 | 6.6 | 给出完整分析与推荐方案 R，待你确认（阻塞 A7） |

## 3. 证据变化

- PoC 由 28 项增至 31 项（新增 R18 三项），全部通过。原有的 R1～R17 结果没有改动。
- 新增的源码阅读依据：
  - 19 个方法签名；
  - Agent 接口与配置类；
  - `RequestContext.getRoles` 与 `wrapAsync`；
  - `StaffRoleEnum`；
  - 权限异常的形态；
  - `AgentSseSupport` 的完整代码；
  - `AgentDrawer.vue` / `agent-stream.ts` 对结果与流结束的处理；
  - handler 回复模板。

## 4. 尚未解决

| # | 项 | 阻塞编码 |
| --- | --- | --- |
| U1 | P3 是否采用方案 R | **是（仅 A7）** |
| U2 | P11 公斤差额的措辞 | **是（仅 1-B）** |
| U3～U9 | 词表、`ACTION_CLAIM` 样例、角色收敛表、识单文案、日志格式、1-B 口径、`safetyAction` 命名 | 否 |
| U10～U16 | 读服务内部写入、报告参数与配额、`CockpitView.vue`、Tomcat 超时、7 天窗口、识图超时、耗时分布 | 否 |
| R1～R6 | 软限制、写入不可撤销、断开检测延迟、跨执行重复生成、依赖版本差异、规则误判 | 否 |

详见设计文档第 14 节。
