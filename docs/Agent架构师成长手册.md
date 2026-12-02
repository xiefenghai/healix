# Agent 架构师成长手册
## 第一阶段：Agent Runtime 核心机制

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.0 |
| 学习方向 | Java 架构师 → Agent 架构师 |
| 实践项目 | Healix Agent |
| 学习方式 | 导师讲解 → 架构思考 → 场景推演 → 代码实现 → 架构评审 |
| 当前阶段 | Agent Runtime 基础机制与多工具执行 |

---

# 一、学习目标

本阶段的核心目标不是学会调用大模型 API，也不是简单掌握 LangChain4j 的使用，而是建立独立设计 Agent Runtime 的能力。

完成本阶段后，应该能够：

1. 理解 Agent 的基本运行机制，掌握 ReAct 和 Tool Calling 的执行流程。
2. 理解 LLM、LangChain4j、Agent Runtime、Tool Executor、业务 Service 之间的职责边界。
3. 能够独立设计一次 Agent Execution 的完整生命周期。
4. 理解工具注册、动态白名单、权限校验和执行预算。
5. 掌握单工具、多工具调用的执行流程。
6. 能够设计串行、并行和依赖型工具调度。
7. 理解部分失败、异常分类、重试和执行恢复。
8. 能够结合 Healix 的业务场景设计一套安全、可控、可观测的 Agent Runtime。

最终希望达到的能力：

**不依赖 Cursor 或 AI 编程工具，也能够独立画出 Agent Runtime 架构图，解释每个模块为什么存在、如何协作，以及发生异常时系统应该如何处理。**

# 二、学习目录

## 第一章：Agent 基础架构与核心概念

### 1.1 什么是 Agent
- 普通 LLM 对话与 Agent 的区别
- Agent 的核心组成
- Agent 如何根据任务自主选择工具
- Agent 与传统业务流程的区别

### 1.2 什么是 ReAct
- Reasoning 与 Acting 的基本概念
- Thought、Action、Observation 的执行循环
- ReAct 如何驱动多轮工具调用
- 什么时候应该继续调用工具，什么时候应该生成最终回答

### 1.3 什么是 Tool Calling
- Function Calling / Tool Calling 的概念
- 工具定义如何交给模型
- 模型如何返回工具调用请求
- Tool Call 与真正的 Java 方法执行有什么区别
- 为什么模型返回工具调用不代表工具已经执行

### 1.4 Agent、Runtime、Harness、Framework 的区别
- Agent：负责理解任务和决定行动
- Agent Runtime：负责控制和管理执行过程
- Harness：运行时行为约束及其执行机制
- LangChain4j：提供 Java AI 开发框架能力
- Business Service：负责真实业务逻辑和数据操作

### 1.5 Healix 架构映射
- StaffAgent 与 PatientAssistantAgent
- StaffReActRunner 与 PatientReActRunner
- StaffAgentTools 与 PatientAssistantTools
- AgentExecutionContext
- AgentToolRegistry
- AgentToolPolicy
- AgentToolInvoker

**本章学习成果：** 能够清楚说明一个 Agent 系统中每个角色的职责，避免将模型、框架和 Runtime 混为一谈。

---

## 第二章：Agent Execution 完整执行生命周期

### 2.1 用户请求进入系统
- Controller 接收请求
- Facade 负责入口编排
- 创建 Agent Execution
- Execution 与 Conversation 的区别

### 2.2 Runtime Context 构建
- accountId
- peopleId
- tenantId
- agentType
- executionId
- allowedTools
- executionBudget
- deadline
- clientGone

### 2.3 服务端 Context 与模型 Context
- 哪些上下文只能保留在服务端
- 哪些信息可以提供给 LLM
- 为什么不能直接相信用户传入的 peopleId
- 如何避免历史对话污染当前上下文
- 如何控制上下文长度和数据新鲜度

### 2.4 第一次 Planner 请求
- System Prompt
- Context Message
- Tool Definitions
- User Message
- 模型参数
- tool_choice

### 2.5 模型如何选择工具
- 模型理解用户意图
- 模型选择工具
- 模型生成工具参数
- 模型返回 Tool Call
- Runtime 接收模型结果

### 2.6 工具执行与 Observation
- LangChain4j 接收 Tool Call
- ToolProvider 与 ToolExecutor
- Runtime Policy 校验
- Invoker 执行 Java 方法
- Business Service 查询数据库
- 工具结果返回模型

### 2.7 ReAct 多轮执行
- Planner → Tool Call → Observation
- Observation 如何进入下一轮 Planner
- 模型如何决定继续调用工具
- 最终回答如何生成
- 如何限制最大执行轮次

**本章学习成果：** 能够完整模拟用户从发送请求到获得最终回答的全部执行过程。

---

## 第三章：Tool Registry 与执行权限控制

### 3.1 工具定义与注册
- Tool Definition
- Tool Registry
- Tool Provider
- Tool Executor
- 工具名称与工具编码
- 工具参数定义

### 3.2 静态工具属性与动态执行策略
- 工具静态元数据
- 当前用户可用工具
- 当前 Agent 类型可用工具
- 当前用户服务状态
- 当前执行允许的工具集合

### 3.3 动态工具白名单
- allowedTools
- allowedDirect
- 工具注册与工具暴露的区别
- 如何隐藏不允许使用的工具
- 为什么模型不能决定自己的权限

### 3.4 多层权限校验
- 模型请求前的工具暴露控制
- Planner 响应后的工具名检查
- Tool Executor 执行前复核
- Business Service 数据权限校验
- 防止 peopleId 越权访问

### 3.5 Healix 实践
- C 端助手只读工具
- B 端健管师工具
- 不同角色的工具权限
- 已入组与未入组用户的工具差异

**本章学习成果：** 能够设计一套由服务端控制、模型无法绕过的工具权限体系。

---

## 第四章：Agent Runtime 执行控制与预算管理

### 4.1 为什么需要 Execution Budget
- Agent 可能无限调用工具
- 模型可能重复调用同一工具
- 工具执行可能消耗大量资源
- 多轮 Planner 请求可能导致成本失控

### 4.2 预算设计
- plannerRequests
- toolCalls
- maxToolCalls
- maxPlannerRequests
- executionDeadline
- 单工具超时
- 并发额度

### 4.3 预算检查时机
- 发出新 Planner 请求之前
- 启动新工具之前
- 工具执行过程中
- 最终回答生成之前

### 4.4 超时与取消
- Runtime Deadline
- Tool Timeout
- HTTP Timeout
- SSE Timeout
- Client Gone
- 已启动工具与尚未启动工具的区别

### 4.5 去重策略
- 为什么 Agent 可能重复调用工具
- SAME_TURN
- IDEMPOTENT
- 工具调用指纹
- 只读工具与写入工具的去重差异

### 4.6 Healix 实践
- PlannerChatModelGuard
- AgentExecutionBudget
- AgentToolPolicy
- LlmClient 内部 LLM 调用计数
- SSE 断开后的执行控制

**本章学习成果：** 能够给 Agent 设计明确的执行边界，避免无限循环、预算失控和重复操作。

---

## 第五章：多工具调用与 Runtime 调度设计

### 5.1 什么是多工具调用
- 单次模型响应包含多个 Tool Call
- Tool Call Batch
- Tool Call ID
- 工具调用与工具执行的区别

### 5.2 多工具执行策略
- 串行执行
- 并行执行
- 根据依赖关系调度
- 为什么不能让 LLM 直接决定 Runtime 并发策略

### 5.3 工具依赖关系
- 相互独立的工具
- 有数据依赖的工具
- 有执行顺序要求的工具
- 共享资源的工具
- 写操作与只读操作的区别

### 5.4 Tool Execution Scheduler
- ToolCallBatchValidator
- 工具依赖分析
- 执行策略选择
- 并发额度检查
- 工具任务启动
- 结果汇总

### 5.5 并行执行的工程问题
- CompletableFuture
- ExecutorService
- ThreadLocal 上下文传播
- 线程安全
- 数据库连接池
- 并发限流
- 资源竞争

### 5.6 多工具结果汇总
- 每个 Tool Call 独立记录状态
- Tool Call ID 与结果对应
- 等待批次完成
- 成功与失败结果的分别处理
- 如何把结果重新交给 LLM

### 5.7 Healix 实践
- getWeightRecords
- getHealthPlan
- getHealthReport
- 哪些工具可以并行
- 哪些工具必须串行
- 如何逐步引入并行调度

**本章学习成果：** 能够设计一个安全的多工具调度器，理解并行执行的收益、风险和边界。

---

## 第六章：Agent 异常处理、失败隔离与重试策略

### 6.1 Agent 为什么容易发生异常
- 模型请求失败
- 模型返回异常 Tool Call
- 工具不存在
- 工具没有权限
- 工具执行失败
- 业务服务异常
- 数据为空
- Runtime 超时
- 用户中途断开

### 6.2 异常分类
- 模型异常
- 参数异常
- 权限异常
- 业务异常
- 系统异常
- 超时异常
- 预算耗尽
- 用户取消

### 6.3 多工具部分失败
- 一个工具成功、另一个工具失败
- Failure Isolation
- Partial Success
- 为什么不能因为一个工具失败就丢弃所有成功结果
- 如何将成功和失败结果分别交给 LLM

### 6.4 Retry Policy
- 哪些异常可以重试
- 哪些异常不能重试
- 最大重试次数
- 重试间隔
- 指数退避
- 随机抖动
- 总 Deadline 约束

### 6.5 重试与幂等
- 只读工具重试
- 写操作重试风险
- 请求超时但服务端可能已经执行成功
- 幂等键
- 防止重复创建草稿或重复写入

### 6.6 ReAct Recovery
- 工具失败后模型如何继续
- 模型是否应该更换工具
- 是否需要补充查询
- 部分数据是否足够回答
- 如何避免模型编造缺失数据

### 6.7 错误结果与用户提示
- 给 LLM 的工具错误信息
- 给用户的安全提示
- 内部日志错误信息
- 异常堆栈与敏感信息隔离

### 6.8 Healix 实践
- getWeightRecords 成功
- getHealthPlan 失败
- 部分结果交给模型
- 模型决定是否继续执行
- 最终回答的安全降级

**本章学习成果：** 能够设计 Agent 的异常处理状态机，掌握部分成功、失败隔离、受控重试与恢复机制。

---

## 第七章：Agent 输出安全与事实可信

### 7.1 为什么模型回答不能直接相信
- 模型幻觉
- 事实错误
- 过期数据
- 历史上下文污染
- 工具失败后的错误推断

### 7.2 FactSet 事实模型
- 事实 ID
- 事实值
- 事实来源
- 事实状态
- 数据时间
- 事实有效性

### 7.3 工具结果与业务计算
- 原始数据由业务服务查询
- 确定性指标由业务服务计算
- LLM 负责解释和表达
- 空数据与异常数据的区别

### 7.4 ReplyGuard
- 输出安全校验
- 事实引用检查
- 未完成操作的状态约束
- B 端操作声明检查
- C 端健康回答边界

### 7.5 GROUNDING_FAIL 降级
- 事实缺失
- 工具失败
- 事实不完整
- 固定安全文案
- SSE replace 与 done

### 7.6 Healix 实践
- 体重变化趋势
- 体重目标差额
- 健康方案执行情况
- 评估报告解释
- 不做诊断、不擅自修改正式业务数据

**本章学习成果：** 能够建立 Agent 输出的事实约束和安全降级机制。

---

## 第八章：Agent Runtime 可观测性与评估

### 8.1 为什么 Agent 需要可观测性
- 一次请求可能经过多轮模型调用
- 一次请求可能执行多个工具
- 工具执行顺序可能不同
- 失败可能发生在任意环节

### 8.2 Execution Trace
- traceId
- executionId
- conversationId
- plannerRequestId
- toolCallId
- toolCode

### 8.3 执行过程记录
- Planner 请求次数
- Tool Call 次数
- 工具执行耗时
- 工具成功率
- 模型响应耗时
- 最终回答状态

### 8.4 日志与审计
- 普通运行日志
- 安全审计日志
- 敏感信息脱敏
- 异常堆栈隔离
- 写操作审计

### 8.5 Agent Evaluation
- 工具选择准确率
- 工具参数正确率
- 任务完成率
- 事实准确率
- 安全违规率
- 平均执行耗时
- Token 与调用成本

**本章学习成果：** 能够分析一次 Agent Execution 为什么成功、为什么失败，以及如何持续评估和改进。

---

## 第九章：Healix Agent Runtime 综合架构设计

### 9.1 整体架构
- Agent Layer
- Prompt / Skill Layer
- Runtime Layer
- Tool Layer
- Business Service Layer
- Model Provider Layer

### 9.2 核心模块设计
- AgentExecutionContext
- AgentExecutionBudget
- AgentToolRegistry
- AgentToolPolicy
- AgentToolInvoker
- ToolExecutionScheduler
- PlannerChatModelGuard
- FactSet
- ReplyGuard
- AgentObservability

### 9.3 C 端与 B 端 Agent
- PatientAssistantAgent
- StaffCockpitAgent
- 共用 Runtime 基础能力
- 独立 Agent Prompt
- 独立工具注册表
- 独立权限策略

### 9.4 LangChain4j 集成边界
- AiServices
- ToolProvider
- ToolExecutor
- ChatModel
- ChatMemory
- Listener
- 哪些能力交给框架
- 哪些能力必须由 Healix 自己实现

### 9.5 架构演进
- Phase 1：基础 Runtime 治理
- Phase 2：事实管理与输出安全增强
- Phase 3：多工具调度与复杂任务
- Phase 4：Evaluation 与 Agent Platform

**本章学习成果：** 能够独立设计一套面向企业业务的 Agent Runtime 架构，并说明各模块的职责和演进路线。

---

# 三、当前已经学习的知识点

以下内容是目前已经讨论过的，不代表所有章节已经学完。

| 知识点 | 当前掌握情况 | 核心结论 |
|---|---|---|
| Agent 与 Runtime 职责 | 已学习 | 模型提出行动，Runtime 管控执行 |
| Harness 与 LangChain4j | 已学习 | Harness 是治理体系，LangChain4j 是底层框架 |
| ReAct 执行循环 | 已学习 | Planner → Tool → Observation → Planner |
| Runtime Context | 已学习 | 服务端构建可信执行上下文 |
| Tool Calling | 已学习 | 模型返回调用意图，不等于已经执行 |
| 工具权限校验 | 已学习 | Runtime 和业务服务共同控制权限 |
| 多工具调用 | 已学习 | 一次模型响应可以包含多个 Tool Call |
| 串行与并行调度 | 已学习 | Runtime 根据依赖和策略决定 |
| 部分失败 | 已学习 | 保留成功结果，同时保留失败信息 |
| 异常与重试策略 | 待深入 | 需要进一步建立异常分类和恢复状态机 |

---

# 四、学习方式与每章验收标准

每一章采用统一的学习闭环：

1. **概念学习**：理解概念、职责边界和设计原因。
2. **场景推演**：结合 Healix 真实业务模拟执行路径。
3. **架构判断**：通过具体问题训练设计能力。
4. **方案设计**：自己提出模块、接口和执行策略。
5. **Cursor 实现**：让 Cursor 根据已确认的设计实现。
6. **代码 Review**：审查实现是否符合架构设计。
7. **总结沉淀**：记录设计原则、踩坑和技术决策。

每章至少需要完成：

- 能够不用看资料解释核心概念。
- 能够画出相关执行流程。
- 能够解释关键模块为什么存在。
- 能够分析至少一个失败场景。
- 能够结合 Healix 设计一个实际解决方案。

---

# 五、第一阶段重点实践场景

以 Healix C 端健康管理助手为统一案例。

### 场景一：查询体重趋势

用户：

> 帮我查看最近一个月的体重变化趋势。

涉及知识：
- Agent Execution
- Runtime Context
- Planner
- Tool Calling
- Tool Execution
- Business Service
- FactSet
- ReplyGuard

### 场景二：查询体重并结合健康方案分析

用户：

> 帮我看看最近体重变化，并结合我的健康管理方案分析一下。

涉及知识：
- 多工具调用
- Tool Call Batch
- 串行与并行
- 依赖关系
- 工具结果汇总

### 场景三：多工具部分失败

假设：
- getWeightRecords 执行成功，耗时 800ms。
- getHealthPlan 执行失败，耗时 1200ms。
- Runtime Deadline 还有 10 秒。
- 用户没有断开连接。

需要设计：
- 失败隔离
- 部分成功
- 是否重试
- 是否继续 Planner
- 最终回答如何降级

### 场景四：执行过程中用户断开连接

假设：
- 两个只读工具已经启动。
- 第一个工具已经执行完成。
- 第二个工具仍在执行。
- SSE 连接断开。

需要设计：
- clientGone 传播
- 是否允许继续启动工具
- 已启动工具如何处理
- 写操作如何审计
- 是否继续发起 Planner 请求

### 场景五：模型重复调用工具

假设：
- 模型连续两轮调用 getWeightRecords。
- 两次参数完全相同。

需要设计：
- SAME_TURN
- 工具执行指纹
- 是否复用结果
- 如何避免不必要的数据库查询

---

# 六、阶段性最终目标

完成第一阶段后，应该具备以下能力：

- 能够从零设计 Agent Runtime 的核心架构。
- 能够设计完整的 ReAct 执行生命周期。
- 能够控制 Agent 的工具权限和执行预算。
- 能够设计多工具调度机制。
- 能够处理部分失败、异常和重试。
- 能够建立可信事实和输出安全机制。
- 能够使用 LangChain4j 落地实现，而不是被框架限制架构设计。
- 能够通过 Cursor 完成代码实现，同时自己具备独立 Review 能力。

**学习原则：先理解架构，再让 AI 编码；先明确控制边界，再考虑自动化；先保证正确性，再追求执行效率。**

这份文档作为后续 Agent 架构师学习的主目录。每完成一个章节，就在对应章节补充原理、案例、架构图、代码实现和评审记录。