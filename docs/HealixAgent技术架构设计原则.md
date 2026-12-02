# Healix Agent 技术架构认知与设计原则

> 版本：v1.0  
> 日期：2026-12-02  
> 定位：Healix Agent Platform 架构基础认知  
> 适用范围：C端健康管理助手、B端健管师智能体，以及后续扩展的专业 Agent

---

# 一、整体架构认知

Healix 不应该只是开发几个独立的 AI Agent，而应该逐步建设一套统一的 Agent Platform。

这套平台需要解决几个核心问题：

1. Agent 如何理解用户任务并完成业务工作？
2. Agent 如何获得专业知识和业务能力？
3. Agent 如何安全地使用业务工具？
4. Agent 的运行过程如何控制、约束和审计？
5. 后续新增 Agent 时，如何复用已有基础设施？

首先明确三个最核心的概念：

| 概念 | 定位 | 核心职责 |
|---|---|---|
| Agent | 业务智能体 | 理解任务、推理、选择能力、完成业务任务 |
| Harness / Agent Runtime | Agent 运行时控制体系 | 管理和约束 Agent 的执行过程 |
| LangChain4j | Java AI 开发框架 | 提供模型调用、Tool Calling、AiServices 等底层开发能力 |

一句话理解：

- Agent 负责干活。
- Harness 负责管理和约束干活的过程。
- LangChain4j 提供干活所需的 AI 技术框架。

**核心原则：LangChain4j 负责底层 AI 能力，Agent 负责业务智能，Harness 负责运行时控制。**

# 二、Agent：负责完成具体业务任务

Agent 是面向具体业务目标的智能体。

它通常由以下内容组成：

- 角色定义
- System Prompt
- 可使用的 Skills
- 可使用的 Tools
- 当前执行上下文
- 模型推理能力
- 任务执行策略

Agent 需要能够理解用户意图，根据当前任务选择适当的专业能力和工具，并根据工具返回结果继续推理，最终组织回答。

## 2.1 Healix 中的 Agent

### C端：PatientAssistant

定位：个人健康管理助手。

核心职责：

- 陪伴用户进行日常健康管理。
- 分析用户记录的健康数据。
- 解释血压、血糖、体重、睡眠、运动、饮食等记录。
- 帮助用户理解 B 端正式健康评估。
- 解释健康管理方案和管理报告。
- 结合方案目标分析执行情况。
- 回答用户日常健康管理问题。

业务边界：

- 不做医学诊断。
- 不擅自修改正式评估和健康管理方案。
- 不编造健康数据。
- 不将缺少数据的推测描述成事实。
- 不替代医生或健管师作出专业医疗决策。

### B端：StaffAgent

定位：机构健管师智能体。

核心职责：

- 辅助健管师理解患者健康情况。
- 汇总和分析患者健康数据。
- 辅助制定健康管理方案。
- 辅助生成随访内容。
- 辅助解释健康评估和管理报告。
- 辅助整理患者管理过程中的信息。

业务边界：

- 区分 AI 建议、业务草稿、待确认内容和正式生效结果。
- 不将尚未执行的业务操作描述为已经完成。
- 不绕过业务权限和业务流程。
- 不擅自将 AI 生成内容写成正式业务结论。

B端和C端可以共享底层 Runtime，但必须拥有独立的业务角色、Prompt、Skill、工具注册表和权限策略。

# 三、System Prompt：定义 Agent 的身份与行为原则

System Prompt 是 Agent 的全局行为规范。

它主要回答：

- 我是谁？
- 我的服务对象是谁？
- 我的职责是什么？
- 我不应该做什么？
- 我应该遵循哪些行为原则？
- 我应该如何与用户沟通？

例如 C端健康管理助手：

```text
你是 Healix 健康管理助手。

你的职责：
1. 陪伴用户进行日常健康管理。
2. 分析用户记录的健康数据。
3. 帮助用户理解健康管理方案和评估报告。
4. 结合健康管理目标解释执行情况。

行为原则：
1. 使用温暖、自然、容易理解的语言。
2. 不进行医学诊断。
3. 不擅自修改正式健康管理方案。
4. 不得编造用户健康数据。
5. 对缺少的数据明确说明。
6. 涉及医学风险时，建议咨询医生或健管师。
```

设计原则：

1. System Prompt 应保持相对稳定。
2. 不要把所有专业任务流程都塞进 System Prompt。
3. 不要把业务权限控制交给 Prompt。
4. 不要让 System Prompt 代替后端业务校验。
5. C端和B端应该有独立的 System Prompt。

System Prompt 负责告诉模型应该遵循什么原则，但不能保证模型一定遵守。真正的权限控制必须由 Runtime 和业务服务执行。

# 四、Skill：定义 Agent 的专业能力与任务方法

Skill 是 Agent 在特定业务场景下使用的专业知识、任务方法和操作流程。

它主要回答：

- 遇到某类任务应该如何处理？
- 应该按照什么步骤分析？
- 需要关注哪些业务规则？
- 应该如何组织分析结果？
- 有哪些注意事项和限制？

例如：

`blood-glucose-analysis`

一个血糖分析 Skill 可以包含：

```markdown
# 血糖数据分析 Skill

## 适用场景
用户询问近期血糖记录、变化趋势和管理情况。

## 分析步骤
1. 确认当前就诊人。
2. 查询近期血糖记录。
3. 检查数据完整性和时间范围。
4. 区分空腹、餐后等测量场景。
5. 分析数据变化趋势。
6. 结合正式健康管理目标进行解释。
7. 对缺失数据和异常情况明确说明。

## 输出要求
1. 先总结整体情况。
2. 再解释关键数据。
3. 指出值得关注的变化。
4. 给出合理的日常管理建议。
5. 不进行医学诊断。
6. 不擅自调整医生制定的方案。
```

Healix 后续可以建设以下 Skills：

| Skill | 主要职责 |
|---|---|
| blood-glucose-analysis | 血糖记录分析 |
| blood-pressure-analysis | 血压记录分析 |
| weight-management | 体重变化分析 |
| sleep-analysis | 睡眠情况分析 |
| exercise-analysis | 运动记录分析 |
| diet-analysis | 饮食记录分析 |
| care-plan-explanation | 健康管理方案解读 |
| health-report-explanation | 健康评估报告解读 |

设计原则：

1. Skill 应该按业务场景拆分，避免一个 Skill 过于庞大。
2. Skill 可以包含专业知识、分析步骤、输出规范和注意事项。
3. Skill 不应该直接绕过业务服务访问数据库。
4. Skill 不应该拥有真正的业务权限。
5. Skill 的加载应根据 Agent 类型、任务类型和业务场景决定。
6. Skill 应支持版本管理和持续迭代。

System Prompt 定义通用行为原则，Skill 定义专业任务的处理方法。

# 五、Tool：提供 Agent 可以调用的实际能力

Tool 是 Agent 与 Healix 业务系统交互的能力入口。

它解决的问题是：

**Agent 可以通过什么方式获取数据、执行操作或调用业务服务？**

例如：

| Tool | 业务能力 |
|---|---|
| getHealthRecords | 查询健康记录 |
| getVitalTrends | 查询健康指标趋势 |
| getCarePlan | 查询健康管理方案 |
| getHealthGoals | 查询健康目标 |
| getAssessmentReport | 查询健康评估报告 |
| getExerciseRecords | 查询运动记录 |
| getDietRecords | 查询饮食记录 |
| getSleepRecords | 查询睡眠记录 |

Skill 和 Tool 的区别：

- Skill 告诉 Agent 应该怎么做。
- Tool 让 Agent 真正具备执行能力。

例如用户询问最近一个月血糖情况：

1. Skill 告诉 Agent 如何分析血糖。
2. Agent 判断需要查询血糖数据。
3. Tool 调用业务服务获取数据。
4. Agent 结合 Skill 分析返回结果。
5. Runtime 检查执行权限和预算。
6. Agent 组织最终回复。

Tool 设计原则：

1. 工具只暴露必要的业务能力。
2. Tool 不直接绕过业务服务操作数据库。
3. Tool 必须经过服务端身份和权限校验。
4. Tool 的副作用必须明确标记。
5. Tool 需要有明确的异常分类和安全返回机制。
6. 工具可见性不能替代实际执行权限。

# 六、Context：提供 Agent 当前执行所需的信息

Context 是 Agent 在本次任务中可以使用的上下文信息。

例如 C端助手：

- 当前 accountId。
- 当前 peopleId。
- 当前就诊人信息。
- 当前服务状态。
- 当前健康管理方案。
- 当前健康目标。
- 当前可用健康数据。
- 历史对话信息。
- 本轮工具调用结果。

Context 不是简单地把所有数据库内容拼接进 Prompt。

需要根据任务进行组织和筛选。

设计原则：

1. 身份信息必须由服务端构建。
2. 用户输入不能覆盖服务端身份。
3. 只提供当前任务需要的信息。
4. 明确事实来源、时间和可信状态。
5. 区分正式业务事实、草稿和执行状态。
6. 不把未确认目标或未授权数据暴露给模型。

# 七、Harness / Agent Runtime：统一控制 Agent 的运行过程

Harness 是一套 Agent 运行时控制体系。

它不仅定义运行规则，还负责通过代码机制真正执行这些规则。

Harness 主要解决：

- Agent 能不能调用某个工具？
- 当前 Agent 可以调用多少次工具？
- 模型最多可以请求多少次？
- 执行超时怎么办？
- 上下文丢失怎么办？
- 工具执行异常怎么办？
- 模型回复是否符合安全要求？
- 如何记录一次完整执行过程？

建议 Healix Agent Runtime 逐步建设以下能力：

| 模块 | 职责 |
|---|---|
| AgentExecutionContext | 管理本次执行上下文 |
| AgentExecutionBudget | 管理执行预算 |
| AgentToolPolicy | 决定工具使用策略 |
| AgentToolRegistry | 管理可用工具 |
| AgentToolInvoker | 控制工具执行 |
| PlannerChatModelGuard | 控制 Planner 模型请求 |
| ReplyGuard | 检查模型最终回复 |
| AgentTrace / Audit | 记录执行过程和审计信息 |

Runtime 的核心职责包括：

### 7.1 身份和上下文控制

- 从服务端获取身份。
- 构建本次执行上下文。
- 校验 executionId。
- 隔离不同用户和不同请求。
- 管理执行期间的上下文传递。

### 7.2 工具权限控制

- 按 Agent 类型注册工具。
- 按用户状态和业务场景过滤工具。
- 按角色和机构权限控制工具可见性。
- 执行前进行二次权限校验。
- 阻止未授权工具调用。

### 7.3 执行预算控制

- 限制 Planner 请求次数。
- 限制工具调用次数。
- 限制整体执行时间。
- 限制单工具执行时间。
- 控制工具内部 LLM 调用。
- 对超预算执行进行中断或降级。

### 7.4 执行安全控制

- 上下文缺失时失败关闭。
- 异常分类和安全错误处理。
- 识别工具副作用。
- 控制去重策略。
- 检查模型输出。
- 防止业务状态被模型错误描述。

### 7.5 可观测性

- 记录 Agent 类型。
- 记录 executionId。
- 记录模型请求次数。
- 记录工具调用情况。
- 记录执行耗时。
- 记录异常和安全降级。
- 支持问题排查和效果评估。

核心原则：

**Prompt 和 Skill 不能代替 Harness 的安全控制。**

例如 Skill 写着只能查询当前用户的数据，不代表模型一定遵守。真正的权限校验必须由 Runtime 和业务服务执行。

# 八、LangChain4j：提供 Java AI 开发框架

LangChain4j 是 Healix 当前使用的 Java AI 开发框架。

当前项目使用 LangChain4j 0.35.0。

它提供的能力包括：

- ChatModel：模型调用。
- AiServices：基于接口构建 AI 服务。
- Tool Calling：工具调用机制。
- ToolProvider：动态提供工具定义。
- ChatMemory：对话记忆能力。
- Listener：模型调用观测。
- 其他模型和工具集成能力。

LangChain4j 解决的是 AI 应用开发中的基础技术问题。

它不应该成为 Healix 全部业务权限和运行安全规则的唯一承载者。

例如：

| 能力 | 负责方 |
|---|---|
| 调用 DeepSeek 模型 | LangChain4j |
| 提供 Tool Calling 能力 | LangChain4j |
| 管理当前 Agent 的工具白名单 | Healix Runtime |
| 判断当前用户能否查询某个患者 | Healix Runtime + 业务服务 |
| 限制 Agent 工具调用次数 | Healix Runtime |
| 限制 Planner 模型请求次数 | Healix Runtime |
| 查询血糖数据 | Healix 业务服务 |
| 分析血糖数据 | Agent + Skill |

核心原则：

**LangChain4j 是可替换的底层技术实现，Healix Runtime 的核心业务控制能力不应该依赖某一个 AI 框架。**

未来即使从 LangChain4j 换成 Spring AI，或者自行实现模型调用和工具调度，身份权限、预算、工具策略和审计能力仍然应该保留。

# 九、整体架构关系

建议 Healix 逐步形成以下架构：

```text
                  Healix Agent Platform
                           |
             +-------------+-------------+
             |                           |
        B端 StaffAgent             C端 PatientAssistant
             |                           |
       System Prompt              System Prompt
             |                           |
           Skills                      Skills
             |                           |
           Tools                       Tools
             |                           |
             +-------------+-------------+
                           |
                  Healix Agent Runtime
                           |
       +-------------------+-------------------+
       |                   |                   |
  Context管理          Tool管理             Budget控制
       |                   |                   |
  Execution管理       Permission控制        ReplyGuard
       |                   |                   |
       +-------------------+-------------------+
                           |
                      LangChain4j
                           |
             ChatModel / AiServices / Tool Calling
                           |
                 Healix 业务服务层
                           |
        PatientService / HealthDataService
        CarePlanService / ArchiveAccessService
                           |
                    MySQL / Redis
```

说明：

这是一张逻辑职责图，不代表必须按照图中顺序构建对象，也不意味着必须拆分成多个微服务。

优先采用模块化单体架构，先把模块职责和依赖关系划分清楚。

# 十、Healix Agent Platform 的建设边界

需要区分当前 Phase 1 和未来 Agent Platform 的长期目标。

## Phase 1：Agent Runtime 基础设施

当前重点：

- AgentExecutionContext。
- ToolProvider 动态工具注册。
- ToolRegistry。
- ToolPolicy。
- ToolInvoker。
- PlannerChatModelGuard。
- AgentExecutionBudget。
- 异常分类。
- 上下文隔离。
- 执行日志和审计。
- B/C Agent 接入。

当前不应该顺手实现：

- 完整 Skill 管理平台。
- 完整 Prompt 管理后台。
- Agent 可视化编排平台。
- 多 Agent 自主协作系统。
- 复杂长期记忆平台。
- 不必要的微服务拆分。

## 后续 Phase：Agent Platform 能力

当 Runtime 稳定后，可以逐步建设：

| 能力 | 目标 |
|---|---|
| AgentDefinition | Agent 定义、类型和配置管理 |
| PromptManager | System Prompt 管理、版本管理 |
| SkillRegistry | Skill 注册、加载和版本管理 |
| SkillResolver | 根据任务选择合适的 Skill |
| ToolRegistry | 工具注册和元数据管理 |
| AgentTrace | 完整执行链路追踪 |
| AgentEvaluation | Agent 效果评估和回归测试 |
| AgentConfiguration | 模型、预算和策略配置 |

这些属于平台长期演进方向，不要求全部进入 Phase 1。

# 十一、架构设计必须遵循的原则

1. Agent 与 Runtime 分离：业务智能和运行时控制不能混为一谈。
2. Harness 与 LangChain4j 分离：运行时控制不依赖单一 AI 框架。
3. System Prompt 与 Skill 分离：全局角色原则和专业任务方法分别管理。
4. Skill 与 Tool 分离：专业方法不能代替实际业务能力。
5. Prompt 不承担权限：权限必须在服务端执行。
6. 工具必须二次鉴权：工具注册白名单不代表业务服务可以省略权限校验。
7. 身份由服务端构建：模型和用户输入不能决定 accountId、peopleId、tenantId。
8. B/C 独立：共用 Runtime，不共用业务权限、Prompt 和工具策略。
9. 事实与推断分离：模型不能把推断当成真实业务事实。
10. 副作用可控：写操作必须有明确的状态、审计和失败处理。
11. 执行预算明确：模型请求、工具调用、执行时间必须有清晰边界。
12. 渐进式建设：先做好 Runtime，不要一次性建设过度复杂的 Agent Platform。

# 十二、最终总结

Healix Agent 架构中各个概念的职责可以用下面这张表概括：

| 概念 | 核心问题 | 主要职责 |
|---|---|---|
| Agent | 谁来干活？ | 完成具体业务任务 |
| System Prompt | 这个 Agent 是谁？ | 定义身份和全局行为原则 |
| Skill | 遇到某类任务怎么做？ | 提供专业知识和处理方法 |
| Tool | 有哪些实际能力？ | 提供业务数据和操作能力 |
| Context | 当前掌握什么信息？ | 提供执行所需的上下文 |
| Harness | 如何管理和约束执行？ | 统一运行时控制 |
| LangChain4j | 如何实现 AI 能力？ | 提供 Java AI 开发框架 |

最终架构定位：

**Healix Agent Platform = Agent + Prompt + Skill + Tool + Context + Agent Runtime + AI Framework。**

其中，Agent Runtime 是平台的运行控制底座，LangChain4j 是底层技术框架，Agent、Prompt、Skill 和 Tool 是面向具体业务智能能力的组成部分。

Healix 的目标不是简单地让模型能够调用工具，而是建设一套安全、可靠、可扩展、可观测的企业级 Agent 运行平台。