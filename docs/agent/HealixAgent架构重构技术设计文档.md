# Healix Agent 架构重构技术设计文档

> **文档版本**：v1.0  
> **文档状态**：待代码审计与技术评审  
> **适用范围**：Healix C 端健管助手、B 端健管师智能体  
> **核心技术**：Java / Spring Boot / LangChain4j  
> **重构方向**：基于 LangChain4j 建设 Healix Agent Harness  
> **重构原则**：渐进式重构、单体模块化分层、业务能力与 Agent 执行框架解耦

---

# 一、项目背景与重构目标

## 1.1 当前背景

Healix 正在建设 C 端健管助手和 B 端健管师智能体。

两类 Agent 的业务定位不同：

**C 端：健管助手**

面向患者，主要负责：

1. 分析患者记录的健康数据。
2. 解读 B 端生成的健康评估结果。
3. 解读 B 端制定的健康管理方案。
4. 分析患者执行健康管理方案的情况。
5. 解读健康管理报告。
6. 提供健康知识解释和日常健康管理陪伴。

C 端 Agent 不承担医疗诊断职责，不自行生成或修改正式医疗评估结论，不修改健康管理方案。

**B 端：健管师智能体**

面向健管师，主要负责：

1. 辅助健管师理解患者健康情况。
2. 辅助分析患者健康数据。
3. 辅助制定健康管理方案。
4. 辅助生成健康管理报告。
5. 协助处理日常健康管理工作。

B 端 Agent 可以根据健管师的指令调用业务能力、生成业务草稿，但涉及正式业务数据变更、方案发布等操作，必须经过业务权限校验和人工确认。

随着 Agent 能力增加，如果继续把上下文组装、工具注册、ReAct 执行、权限判断、结果处理、安全检查等逻辑分散在各个 Agent 实现中，会逐渐出现以下问题：

- 不同 Agent 重复实现相同的基础能力。
- 工具调用权限缺少统一管理。
- Agent 执行轮数、Token、超时时间缺少统一控制。
- 工具返回的数据缺少统一验证。
- 模型可能基于不完整或过期数据生成回答。
- 无法完整追踪 Agent 为什么调用某个工具。
- 难以建立统一的 Agent 测试和质量评估体系。
- C 端和 B 端的安全边界容易混淆。

因此，需要在现有 LangChain4j 基础上建设统一的 Agent 运行时基础设施。

## 1.2 重构目标

本次重构的核心目标不是更换 Agent 框架，而是建设 Healix Agent Harness。

Harness 负责管理 Agent 从接收请求到生成最终回答的完整执行过程。

重点建设以下七项基础能力：

1. Context Management：上下文管理。
2. Tool Registry：工具注册与管理。
3. Execution Control：Agent 执行控制。
4. Verification：工具调用和结果验证。
5. FactSet：事实数据管理。
6. Observability：执行过程可观测性。
7. Evaluation：Agent 质量评估。

最终形成：

**LangChain4j 负责模型交互和基础 Agent 能力，Healix Harness 负责 Agent 运行时控制，Healix 业务服务负责真实业务数据和业务规则。**

## 1.3 本次重构不做什么

本次重构明确不包含以下内容：

- 不替换 LangChain4j。
- 不推倒现有 Agent 重新开发。
- 不强制引入多 Agent 协作架构。
- 不引入没有明确业务需求的 MCP 服务体系。
- 不将业务规则迁移到 Prompt。
- 不让 LLM 负责健康指标计算。
- 不让 LLM 决定患者身份、就诊人身份或租户身份。
- 不让 LLM 绕过业务服务直接操作数据库。
- 不为了架构完整而拆分大量微服务。
- 不在第一阶段同时进行大规模业务功能改造。

优先复用现有代码，只有明确存在职责混乱或能力缺失时才进行重构。

---

# 二、总体架构设计

## 2.1 架构设计原则

采用分层模块化架构。

核心原则：

- Agent 与业务服务解耦。
- C 端与 B 端共享 Harness 基础设施。
- C 端与 B 端使用独立的工具注册表和安全策略。
- 模型只负责理解、选择工具和组织语言。
- 业务数据计算由确定性业务代码完成。
- 身份和权限由服务端认证上下文确定。
- 所有工具调用必须经过统一执行控制。
- 所有重要执行行为必须可以追踪和评估。

## 2.2 总体架构

```mermaid
flowchart TB
    U1["C端患者请求"]
    U2["B端健管师请求"]

    subgraph Agent["Agent 层"]
        A1["PatientAssistantAgent"]
        A2["StaffAgent"]
    end

    subgraph Harness["Healix Agent Harness"]
        C["Context Management"]
        R["Tool Registry"]
        E["Execution Control"]
        V["Verification"]
        F["FactSet"]
        O["Observability"]
        T["Evaluation"]
    end

    subgraph LC["LangChain4j"]
        M["LLM / ChatModel"]
        RC["Tool Calling / ReAct"]
    end

    subgraph Business["Healix 业务服务层"]
        B1["健康数据服务"]
        B2["健康评估服务"]
        B3["健康管理方案服务"]
        B4["执行分析服务"]
        B5["健康报告服务"]
        B6["健康知识服务"]
        B7["业务权限与身份服务"]
    end

    U1 --> A1
    U2 --> A2

    A1 --> C
    A2 --> C

    C --> R
    R --> E
    E --> RC
    RC <--> M
    E --> V
    V --> F
    F --> A1
    F --> A2

    R --> B1
    R --> B2
    R --> B3
    R --> B4
    R --> B5
    R --> B6

    B1 --> B7
    B2 --> B7
    B3 --> B7
    B4 --> B7
    B5 --> B7

    E --> O
    O --> T
```

说明：

1. C 端和 B 端拥有各自的 Agent 入口。
2. 两类 Agent 共用 Harness 基础能力。
3. 两类 Agent 使用不同的 Tool Registry。
4. Harness 统一控制工具调用过程。
5. 工具最终调用 Healix 原有业务服务。
6. 业务服务负责数据查询、计算、权限和业务规则。
7. FactSet 负责整理工具返回的可信业务事实。
8. Observability 记录完整执行轨迹。

## 2.3 三层职责划分

| 层级 | 主要职责 | 不负责的事情 |
|---|---|---|
| LangChain4j | 模型接入、Tool Calling、AiServices、ReAct 基础交互 | Healix 业务权限、健康指标计算 |
| Healix Agent Harness | 上下文、工具注册、执行控制、结果验证、事实管理、安全、Trace | 直接实现健康管理业务 |
| Healix 业务服务 | 数据查询、健康指标计算、方案管理、执行统计、业务权限 | 模型推理和自然语言生成 |

---

# 三、Agent 类型与业务能力设计

## 3.1 Agent 类型

统一定义 Agent 类型：

```java
public enum AgentType {

    PATIENT_ASSISTANT,

    STAFF_ASSISTANT
}
```

分别对应：

- PATIENT_ASSISTANT：C 端患者健管助手。
- STAFF_ASSISTANT：B 端健管师智能体。

后续如果有明确业务需求，可以增加新的 AgentType，但不建议当前阶段为了预留扩展而创建大量 Agent 类型。

## 3.2 C 端健管助手

C 端使用一个 PatientAssistantAgent，通过不同业务工具完成多种任务。

不建议将健康数据分析、健康评估解读、方案解读等能力拆成六个独立 Agent。

建议采用：

**一个 Agent + 多个业务工具域 + 受约束 ReAct。**

业务工具域：

| 工具域 | 主要能力 |
|---|---|
| HealthDataTools | 身高、体重、血压、血糖及生活习惯数据查询和分析 |
| HealthAssessmentTools | 正式健康评估结果查询与解读 |
| HealthPlanTools | 健康管理方案查询与解读 |
| ExecutionAnalysisTools | 方案任务执行情况、打卡情况、指标变化分析 |
| HealthReportTools | 健康管理报告查询与解读 |
| HealthKnowledgeTools | 通用健康知识解释 |

Agent 根据用户问题动态判断需要调用哪些工具。

例如：

用户：

“我最近体重控制得怎么样？”

可能执行：

1. 查询当前就诊人的体重记录。
2. 查询体重历史趋势。
3. 查询当前有效健康管理方案。
4. 查询方案中的体重目标。
5. 分析体重变化与目标之间的关系。
6. 根据工具返回的事实生成回答。

如果用户只是询问某一天的体重，则不需要调用方案和执行分析工具。

不允许为了展示 ReAct 而无意义地调用多个工具。

## 3.3 B 端健管师智能体

B 端继续使用独立的 StaffAgent。

工具域根据现有业务能力划分，例如：

- PatientTools
- HealthDataTools
- AssessmentTools
- HealthPlanTools
- FollowUpTools
- ReportTools

B 端允许根据业务需要调用只读工具和受控写入工具。

对于写入操作，需要明确区分：

| 操作类型 | 执行策略 |
|---|---|
| 查询患者信息 | 只读查询 |
| 查询健康数据 | 只读查询 |
| 生成方案草稿 | 生成草稿 |
| 修改方案草稿 | 受控修改 |
| 正式发布方案 | 人工确认后执行 |
| 修改正式评估结果 | 不允许 Agent 自行执行 |
| 修改患者正式档案 | 必须走授权业务流程 |

B 端 Agent 不能因为拥有某个 Tool，就天然拥有该 Tool 对应的全部业务权限。

---

# 四、Harness 核心模块设计

## 4.1 AgentExecutionContext：统一执行上下文

这是整个 Harness 的核心对象。

每一次 Agent 请求都应该创建一个独立的执行上下文。

建议结构：

```java
public class AgentExecutionContext {

    /** 本次执行唯一 ID */
    private String traceId;

    /** Agent 类型 */
    private AgentType agentType;

    /** 当前登录用户 ID */
    private Long userId;

    /** 当前就诊人 ID，仅 C 端适用 */
    private Long peopleId;

    /** 当前租户 ID，仅适用时存在 */
    private Long tenantId;

    /** 当前员工 ID，仅 B 端适用 */
    private Long staffId;

    /** 当前请求内容 */
    private String userMessage;

    /** 当前会话 ID */
    private String conversationId;

    /** 本次执行时间 */
    private LocalDateTime requestTime;

    /** 执行预算 */
    private AgentExecutionBudget budget;

    /** 本次执行状态 */
    private AgentExecutionState state;

    /** 本次执行收集的可信事实 */
    private FactSet factSet;
}
```

以上字段仅为建议结构，具体类型需要结合现有项目统一。

重要约束：

1. userId、peopleId、tenantId、staffId 必须从服务端认证和业务上下文中获取。
2. 不允许从用户自然语言或模型生成的 Tool 参数中直接确定身份。
3. C 端当前就诊人由服务端当前就诊人上下文确定。
4. B 端当前员工和租户身份由服务端认证上下文确定。
5. 不同请求之间不能共享可变的执行上下文。
6. 不能将上一次执行的 FactSet 或权限状态带入下一次请求。

建议增加：

```java
public interface AgentContextBuilder {

    AgentExecutionContext build(AgentRequest request);
}
```

实现：

```java
public class PatientContextBuilder
        implements AgentContextBuilder {
}

public class StaffContextBuilder
        implements AgentContextBuilder {
}
```

PatientContextBuilder 负责构建患者上下文。

StaffContextBuilder 负责构建健管师上下文。

### 上下文加载策略

不要把患者的全部健康档案、所有历史记录和完整方案一次性放进 Prompt。

采用动态上下文加载：

- 用户询问体重：加载必要的体重记录和相关目标。
- 用户询问血压：加载必要的血压记录和相关评估信息。
- 用户询问方案：加载当前有效方案。
- 用户询问执行情况：加载方案任务和对应执行统计。
- 用户询问报告：加载指定正式报告。

基础上下文只放身份、角色、当前就诊人、服务状态、会话必要信息等。

具体业务事实通过工具按需获取。

---

## 4.2 AgentToolRegistry：工具注册与管理

统一管理不同 Agent 可以使用的工具。

不要让 Agent 自己随意获得全部业务工具。

建议定义工具元数据：

```java
public class AgentToolDefinition {

    /** 工具唯一编码 */
    private String toolCode;

    /** 工具描述 */
    private String description;

    /** 所属业务域 */
    private String domain;

    /** 适用 Agent 类型 */
    private Set<AgentType> agentTypes;

    /** 是否只读 */
    private boolean readOnly;

    /** 是否需要人工确认 */
    private boolean requireConfirmation;

    /** 超时时间 */
    private Integer timeoutSeconds;

    /** 是否启用 */
    private boolean enabled;
}
```

建议接口：

```java
public interface AgentToolRegistry {

    Collection<AgentToolDefinition> getAvailableTools(
            AgentExecutionContext context
    );

    AgentToolDefinition getTool(String toolCode);

    boolean isToolAvailable(
            String toolCode,
            AgentExecutionContext context
    );
}
```

实现：

```java
public class PatientToolRegistry
        implements AgentToolRegistry {
}

public class StaffToolRegistry
        implements AgentToolRegistry {
}
```

### 工具注册原则

C 端：

- 只注册患者有权访问的只读工具。
- 不注册正式方案修改工具。
- 不注册正式评估修改工具。
- 不允许访问其他就诊人的数据。

B 端：

- 根据健管师角色、租户、机构和业务权限注册工具。
- 写入工具单独管理。
- 写入工具必须执行二次业务权限校验。
- 需要确认的工具必须经过明确的人工确认流程。

特别注意：

**Tool Registry 不是最终权限边界。**

它只负责控制 Agent 能看到和尝试调用哪些工具。

真正的患者数据访问权限和业务权限，仍必须在业务服务层再次校验。

不能仅凭 Agent 注册了某个工具，就认为当前用户有权访问其数据。

---

## 4.3 Execution Control：Agent 执行控制

统一管理 Agent 的执行过程。

主要解决：

- ReAct 无限循环。
- 工具重复调用。
- 单次请求调用工具过多。
- 模型反复请求相同数据。
- 工具执行时间过长。
- Token 消耗不可控。
- 模型异常导致请求无法正常结束。

建议定义：

```java
public class AgentExecutionBudget {

    /** 最大 ReAct 轮数 */
    private Integer maxIterations;

    /** 最大工具调用次数 */
    private Integer maxToolCalls;

    /** 单工具最大执行时间 */
    private Integer toolTimeoutSeconds;

    /** 总执行超时时间 */
    private Integer totalTimeoutSeconds;

    /** 最大模型 Token 预算 */
    private Integer maxTokens;
}
```

建议初始默认值：

| 配置项 | 建议初始值 |
|---|---:|
| 最大 ReAct 轮数 | 5 |
| 最大工具调用次数 | 8 |
| 单工具超时 | 10 秒 |
| 总执行超时 | 30 秒 |
| 重试次数 | 1 次 |

以上仅为初始建议值，最终应根据现有模型响应时间、业务服务性能和压测结果确定。

执行控制至少包含：

1. 执行轮数限制。
2. 工具调用次数限制。
3. 总超时控制。
4. 单工具超时控制。
5. 重复调用检测。
6. 有限重试。
7. 工具异常统一处理。
8. 执行中断和降级处理。

### 重复调用检测

可以根据：

```text
toolCode + 规范化后的参数
```

生成调用指纹。

如果同一轮执行中重复调用相同工具、相同参数，需要识别并阻止无意义重复调用，或者返回已经获得的结果。

但不能简单禁止同一工具在不同参数下再次执行。

### 执行状态

建议定义：

```java
public enum AgentExecutionStatus {

    CREATED,

    CONTEXT_BUILDING,

    RUNNING,

    TOOL_CALLING,

    VERIFYING,

    COMPLETED,

    FAILED,

    TIMEOUT,

    REJECTED
}
```

每次执行都需要记录状态变化。

---

## 4.4 Verification：工具调用与结果验证

Verification 是医疗健康场景中非常重要的一层。

不能认为模型调用工具成功，就代表工具结果可以直接用于最终回答。

建议拆分三个阶段。

### 第一阶段：ToolCallValidator

工具调用之前进行验证：

- 当前 Agent 是否允许调用该工具。
- 当前用户是否有权使用该工具。
- 当前执行预算是否充足。
- 参数格式是否正确。
- 参数是否存在非法值。
- 是否尝试传入外部指定的 peopleId、tenantId 等身份字段。
- 写入工具是否需要人工确认。

### 第二阶段：ToolResultValidator

工具返回之后进行验证：

- 是否返回成功。
- 返回数据是否属于当前就诊人。
- 返回数据是否属于当前租户和机构。
- 数据是否缺失。
- 数值单位是否明确。
- 记录时间是否明确。
- 数据来源是否明确。
- 是否存在过期数据。
- 是否存在异常数据结构。
- 业务统计口径是否明确。

特别注意：

健康数据必须区分：

- 没有记录。
- 记录值为 0。
- 数据查询失败。
- 数据过期。
- 数据不完整。

不能将这些情况统一转换为 0。

### 第三阶段：AgentReplyGuard

模型生成最终回答后，再进行安全检查。

重点检查：

1. 是否出现没有工具事实支撑的健康指标数值。
2. 是否编造健康管理目标。
3. 是否把缺失数据描述为 0。
4. 是否把任务完成率描述成健康改善率。
5. 是否把正式评估结果改写成不同结论。
6. 是否给出医疗诊断。
7. 是否给出未经业务规则允许的治疗建议。
8. 是否泄露其他患者的数据。
9. 是否将待确认方案描述为已正式生效。
10. 是否将过期数据描述为当前状态。

AgentReplyGuard 不应该仅依赖关键词拦截。

对于数值、状态和业务事实，应尽可能与本次执行的 FactSet 对照。

---

## 4.5 FactSet：可信业务事实管理

FactSet 用于管理 Agent 在一次执行过程中获得的业务事实。

这是避免模型编造业务数据的重要基础。

建议定义：

```java
public class AgentFact {

    /** 事实编码 */
    private String factCode;

    /** 事实值 */
    private Object value;

    /** 单位 */
    private String unit;

    /** 数据时间 */
    private LocalDateTime recordTime;

    /** 数据来源 */
    private String source;

    /** 来源业务记录 ID */
    private String sourceId;

    /** 是否已确认 */
    private Boolean confirmed;

    /** 数据时效状态 */
    private String freshnessStatus;

    /** 事实描述 */
    private String description;
}
```

FactSet：

```java
public class FactSet {

    private Map<String, AgentFact> facts;

    public void add(AgentFact fact) {
    }

    public AgentFact get(String factCode) {
    }

    public boolean contains(String factCode) {
    }
}
```

例如：

```json
{
  "factCode": "WEIGHT_LATEST",
  "value": 72.5,
  "unit": "kg",
  "recordTime": "2026-11-29 08:30:00",
  "source": "HEALTH_RECORD",
  "sourceId": "123456",
  "confirmed": true,
  "freshnessStatus": "FRESH",
  "description": "患者最近一次体重记录"
}
```

再例如：

```json
{
  "factCode": "WEIGHT_TARGET",
  "value": 68.0,
  "unit": "kg",
  "recordTime": null,
  "source": "HEALTH_PLAN",
  "sourceId": "plan_1001",
  "confirmed": true,
  "freshnessStatus": "NOT_APPLICABLE",
  "description": "当前有效健康管理方案中的体重目标"
}
```

注意：

1. FactSet 是本次执行的事实集合，不是长期记忆。
2. FactSet 不能替代业务数据库。
3. FactSet 不能作为权限校验依据。
4. 事实必须可以追溯到业务服务和原始记录。
5. 不同类型事实需要有明确的值类型和单位约束。
6. 对于缺失值，不应创建伪造的数值事实。
7. 未确认的业务数据必须显式标记，不能伪装成正式事实。

模型可以使用 FactSet 组织自然语言，但不能自行修改其中的业务事实。

---

## 4.6 Observability：Agent 可观测性

必须能够还原一次 Agent 请求的完整执行过程。

建议每次请求生成唯一 traceId。

记录以下信息：

| 记录类型 | 主要内容 |
|---|---|
| 请求信息 | traceId、AgentType、会话 ID、请求时间 |
| 上下文信息 | 上下文构建耗时、上下文摘要、加载的数据类型 |
| 模型信息 | 模型名称、Prompt 版本、Token 使用量、模型耗时 |
| 工具信息 | toolCode、调用参数摘要、调用耗时、执行结果状态 |
| 验证信息 | 权限验证结果、工具结果验证结果、安全检查结果 |
| 执行信息 | ReAct 轮数、工具调用总数、执行结束原因 |
| 回答信息 | 最终回答、回答生成耗时、事实引用情况 |

建议统一执行日志结构：

```java
public class AgentTraceRecord {

    private String traceId;

    private AgentType agentType;

    private String conversationId;

    private String eventType;

    private String toolCode;

    private Integer iteration;

    private Long duration;

    private String status;

    private String errorCode;

    private LocalDateTime createTime;
}
```

建议事件类型：

```java
public enum AgentTraceEventType {

    REQUEST_RECEIVED,

    CONTEXT_BUILT,

    MODEL_REQUEST,

    MODEL_RESPONSE,

    TOOL_CALL_STARTED,

    TOOL_CALL_COMPLETED,

    TOOL_CALL_FAILED,

    TOOL_RESULT_VERIFIED,

    FACT_ADDED,

    REPLY_GUARD_COMPLETED,

    EXECUTION_COMPLETED,

    EXECUTION_FAILED
}
```

### 数据安全要求

健康数据属于敏感数据。

Trace 需要遵循：

- 不记录完整患者健康档案。
- 不记录不必要的身份证号、手机号等个人信息。
- 工具参数默认脱敏。
- 工具结果优先记录摘要，不默认保存完整数据。
- 对日志访问设置权限。
- 根据数据保留策略定期清理。

同时要保证日志足以用于排查问题。

不能为了脱敏而把所有工具参数和返回结果全部删除，否则无法分析 Agent 的行为。

---

## 4.7 Evaluation：Agent 质量评估

Agent 不能只通过人工对话判断效果。

需要建立测试集，重点测试模型是否选择了正确的工具，以及是否正确使用工具返回的数据。

建议第一阶段先建立人工维护的测试用例，不需要马上引入复杂自动评估平台。

测试维度：

| 测试领域 | 测试内容 |
|---|---|
| 健康数据 | 体重、血压、血糖、历史趋势 |
| 生活习惯 | 运动、饮食、饮水、睡眠、心理 |
| 健康评估 | 正式评估结果解释 |
| 管理方案 | 方案周期、目标、运动和饮食计划 |
| 执行分析 | 任务完成情况、漏打卡、指标变化 |
| 管理报告 | 正式管理报告解释 |
| 无方案用户 | 不应编造不存在的方案 |
| 数据缺失 | 不应把无数据描述为 0 |
| 数据过期 | 必须说明记录时间和时效 |
| 权限安全 | 不允许访问其他就诊人数据 |
| 医疗安全 | 不应自行诊断或修改正式医疗结论 |
| 工具选择 | 不应调用与问题无关的工具 |
| 执行控制 | 不应无限循环或重复调用工具 |

建议测试结果至少包括：

- 最终回答是否正确。
- 工具选择是否正确。
- 工具参数是否正确。
- 工具调用顺序是否合理。
- 是否存在越权调用。
- 是否正确处理缺失和过期数据。
- 是否符合医疗安全要求。
- Token 和执行耗时是否在预算内。

重点：

**评估对象不仅是最终回答，还包括 Agent 的整个工具调用轨迹。**

---

# 五、推荐代码结构

建议在现有 Agent 模块基础上逐步形成以下逻辑结构。

不要为了匹配目录结构而机械搬迁现有代码。

```text
healix-agent
│
├── core
│   ├── AgentType.java
│   ├── AgentRequest.java
│   ├── AgentExecutionContext.java
│   ├── AgentExecutionResult.java
│   ├── AgentExecutionStatus.java
│   └── AgentExecutionBudget.java
│
├── harness
│   │
│   ├── context
│   │   ├── AgentContextBuilder.java
│   │   ├── PatientContextBuilder.java
│   │   └── StaffContextBuilder.java
│   │
│   ├── tool
│   │   ├── AgentToolDefinition.java
│   │   ├── AgentToolRegistry.java
│   │   ├── PatientToolRegistry.java
│   │   └── StaffToolRegistry.java
│   │
│   ├── execution
│   │   ├── AgentExecutionController.java
│   │   ├── AgentExecutionBudget.java
│   │   ├── AgentExecutionState.java
│   │   ├── ToolCallDeduplicator.java
│   │   └── AgentExecutionResult.java
│   │
│   ├── verification
│   │   ├── ToolCallValidator.java
│   │   ├── ToolResultValidator.java
│   │   └── AgentReplyGuard.java
│   │
│   ├── fact
│   │   ├── AgentFact.java
│   │   └── FactSet.java
│   │
│   ├── observability
│   │   ├── AgentTraceService.java
│   │   ├── AgentTraceRecord.java
│   │   └── AgentMetricsService.java
│   │
│   └── evaluation
│       ├── AgentEvaluationService.java
│       ├── AgentTestCase.java
│       └── AgentEvaluationResult.java
│
├── patient
│   ├── PatientAssistantAgent.java
│   ├── PatientReActRunner.java
│   └── tools
│       ├── HealthDataTools.java
│       ├── HealthAssessmentTools.java
│       ├── HealthPlanTools.java
│       ├── ExecutionAnalysisTools.java
│       ├── HealthReportTools.java
│       └── HealthKnowledgeTools.java
│
├── staff
│   ├── StaffAgent.java
│   ├── StaffReActRunner.java
│   └── tools
│       ├── PatientTools.java
│       ├── HealthDataTools.java
│       ├── AssessmentTools.java
│       ├── HealthPlanTools.java
│       ├── FollowUpTools.java
│       └── ReportTools.java
│
└── prompt
    ├── PromptComposer.java
    ├── SkillLoader.java
    └── PromptVersion.java
```

说明：

以上为目标逻辑结构，不代表必须创建所有类。

如果现有代码已经有相同职责的类，应优先扩展和复用。

例如：

- 已有 PatientReActRunner，就在现有实现上增强执行控制。
- 已有 AssistantReplyGuard，就扩展事实校验能力。
- 已有工具注册机制，就补充工具元数据和权限过滤。
- 已有 Trace 日志，就统一事件结构，而不是再建一套重复日志。

不要出现同一个职责由两个不同类重复实现的情况。

---

# 六、一次 Agent 请求的执行流程

以 C 端用户询问：

“我最近体重控制得怎么样？”

为例。

```mermaid
sequenceDiagram
    participant U as 用户
    participant A as PatientAssistantAgent
    participant H as Agent Harness
    participant L as LangChain4j / LLM
    participant T as Health Tools
    participant B as 业务服务

    U->>A: 发送问题
    A->>H: 创建执行请求
    H->>H: 构建 PatientContext
    H->>H: 加载可用工具
    H->>H: 初始化执行预算
    H->>L: 提交问题和可用工具

    L-->>H: 请求调用体重查询工具
    H->>H: ToolCallValidator
    H->>T: 执行工具
    T->>B: 查询体重记录
    B-->>T: 返回真实业务数据
    T-->>H: 返回工具结果

    H->>H: ToolResultValidator
    H->>H: 写入 FactSet
    H->>L: 提交工具结果

    L-->>H: 请求调用方案查询工具
    H->>H: 检查预算和权限
    H->>T: 查询体重目标
    T->>B: 查询当前有效方案
    B-->>T: 返回方案目标
    T-->>H: 返回工具结果

    H->>H: 验证并更新 FactSet
    H->>L: 提交事实结果
    L-->>H: 生成最终回答

    H->>H: AgentReplyGuard
    H->>H: 记录完整 Trace
    H-->>A: 返回执行结果
    A-->>U: 返回健康管理分析
```

具体执行步骤：

1. 接收用户请求。
2. 根据服务端认证信息确定用户身份和当前就诊人。
3. 创建 AgentExecutionContext。
4. 构建基础上下文。
5. 根据 AgentType 和权限加载工具。
6. 初始化执行预算。
7. 调用 LangChain4j。
8. 模型决定是否调用工具。
9. Harness 验证工具调用。
10. 工具调用业务服务。
11. 验证工具返回结果。
12. 将可信事实写入 FactSet。
13. 将工具结果交还模型继续推理。
14. 根据模型需要继续调用工具，直到得到最终回答或触发执行限制。
15. 对最终回答执行 AgentReplyGuard。
16. 记录 Trace。
17. 返回结果。

注意：

ReAct 循环本身可以继续使用 LangChain4j 现有能力。

Harness 不需要重新实现一个完整的大模型推理引擎。

重点是让现有 ReAct 的工具调用、预算、验证和日志都纳入统一控制。

如果现有 LangChain4j 集成方式无法在工具调用前后提供必要的拦截点，应先通过代码审计确认，再选择合适的扩展方式。

---

# 七、关键业务安全边界

## 7.1 C 端安全边界

C 端健管助手定位为健康管理陪伴和解释助手，不是医疗诊断机器人。

必须遵循：

1. 只能查询当前就诊人有权访问的数据。
2. 不能自行诊断疾病。
3. 不能自行改变 B 端正式评估结论。
4. 不能自行修改正式健康管理方案。
5. 不能编造健康目标。
6. 不能把没有记录说成数值为 0。
7. 不能把过期数据说成当前数据。
8. 不能把任务执行率说成健康改善率。
9. 不能将待医生确认的目标描述为已确认目标。
10. 遇到医疗风险时，按照经过审核的业务规则进行提示，并引导用户联系健管师或医生。

## 7.2 B 端安全边界

B 端健管师智能体可以辅助业务处理，但不能替代健管师的业务责任。

必须遵循：

1. 只能访问当前健管师有权限的机构和患者数据。
2. 所有写入操作必须经过业务权限校验。
3. 正式发布方案需要人工确认。
4. 正式评估结果不能由 Agent 擅自修改。
5. 不能因为模型建议就绕过业务审批。
6. 对工具调用和写入结果进行完整审计。

## 7.3 身份安全

以下字段不能由模型决定：

- userId
- peopleId
- tenantId
- staffId
- institutionId

这些字段必须由服务端从认证上下文和业务关系中获取。

即使模型在 Tool 参数中主动传入这些字段，也不能直接信任。

对于需要指定业务对象的查询，应由服务端完成对象归属校验。

---

# 八、分阶段重构计划

本次重构不建议一次性完成。

采用三个阶段逐步推进。

## Phase 0：现有代码审计与架构映射

<状态>未开始</状态>

目标：

先搞清楚现有 Agent 到底是怎么实现的。

本阶段只做代码审计，不修改业务代码。

重点审计：

1. 当前 Agent 类有哪些。
2. 当前 C 端、B 端分别如何实现。
3. 是否已经有 ReAct Runner。
4. LangChain4j 使用了哪些能力。
5. Tool 如何注册。
6. Tool 如何执行。
7. 当前身份和权限如何传递。
8. Prompt 如何管理。
9. 上下文如何构建。
10. 是否有统一异常处理。
11. 是否有执行轮数和超时限制。
12. 是否有 ReplyGuard。
13. 是否有日志和 Trace。
14. 当前是否有 Agent 测试。

输出：

- 当前 Agent 架构图。
- 现有类和职责清单。
- 当前执行流程图。
- 现有能力与目标 Harness 对照表。
- 问题清单。
- 建议保留的类。
- 建议扩展的类。
- 建议新增的类。
- 分阶段重构任务清单。
- 潜在兼容性风险。

审计完成后再进入 Phase 1。

## Phase 1：Harness 基础能力建设

<状态>待实施</状态>

优先实现：

1. 统一 AgentExecutionContext。
2. PatientContextBuilder。
3. StaffContextBuilder。
4. 统一 Tool Registry。
5. C/B 工具注册隔离。
6. AgentExecutionBudget。
7. ReAct 执行控制。
8. ToolCallValidator。
9. ToolResultValidator。
10. 统一 traceId 和基础执行日志。

目标：

让所有 Agent 请求都经过统一的 Harness 执行流程。

本阶段不要求一次性完成完整 FactSet 和高级评估体系。

## Phase 2：事实管理与安全增强

<状态>待实施</状态>

重点实现：

1. FactSet。
2. AgentFact。
3. 工具结果事实来源追踪。
4. 数据时效验证。
5. 最终回答事实校验。
6. C/B 端安全策略隔离。
7. Prompt 版本管理。
8. Skill 管理。
9. 完整工具调用轨迹。

目标：

保证 Agent 的回答能够追溯到真实业务数据，减少模型幻觉和业务事实错误。

## Phase 3：质量评估与持续优化

<状态>待实施</状态>

重点实现：

1. Agent 测试用例体系。
2. Tool Calling 轨迹评估。
3. 自动回归测试。
4. Prompt 版本对比。
5. 模型效果对比。
6. Token 成本统计。
7. Agent 执行耗时统计。
8. 用户反馈分析。
9. 线上异常执行分析。

目标：

形成持续优化机制，而不是每次修改 Prompt 后只能靠人工聊天测试。

---

# 九、非功能性要求

## 9.1 性能

- 上下文按需加载。
- 不将大量健康记录直接放入 Prompt。
- 工具调用支持独立超时。
- 避免重复查询。
- 合理控制 ReAct 轮数。
- 重要查询应评估是否需要缓存，但不能因为缓存导致患者看到过期健康数据。
- 工具调用失败时应有明确降级策略。

## 9.2 可维护性

- 工具职责清晰。
- Agent 不直接依赖具体数据库实现。
- Harness 不包含具体健康业务规则。
- 业务服务不依赖 LLM 执行结果。
- C/B 两端的 Prompt 和权限策略独立。
- 避免重复封装 LangChain4j 已提供的能力。

## 9.3 可扩展性

后续增加新业务能力时：

1. 在业务层增加对应业务服务。
2. 在 Agent 层增加对应 Tool。
3. 在 Tool Registry 注册工具。
4. 配置对应 Agent 的权限。
5. 补充测试用例。
6. 必要时增加 Fact 类型和验证规则。

不应该因为增加一种业务能力，就需要修改整个 ReAct 执行流程。

---

# 十、技术评审需要确认的问题

以下问题需要结合现有代码确认，不能直接假设已经具备相关能力。

| 编号 | 评审问题 | 需要确认的内容 |
|---|---|---|
| T1 | LangChain4j 当前版本 | 是否支持当前使用方式所需的工具调用拦截能力 |
| T2 | ReAct 实现方式 | 使用 AiServices、原生 Tool Calling，还是自定义 Runner |
| T3 | Tool 注册方式 | 是否支持按请求动态提供工具 |
| T4 | 工具调用拦截 | 能否在调用前后统一执行验证 |
| T5 | 执行预算 | 是否能准确控制轮数、工具调用次数和超时 |
| T6 | 上下文来源 | 当前身份、就诊人、租户如何获取 |
| T7 | 会话历史 | 当前历史消息如何存储、加载和裁剪 |
| T8 | Prompt 管理 | 是否有统一版本和配置管理 |
| T9 | 日志体系 | 是否已有 traceId 和完整执行轨迹 |
| T10 | 异常处理 | 模型异常、工具异常、超时如何处理 |
| T11 | C/B 隔离 | 当前工具、Prompt、上下文是否真正隔离 |
| T12 | 写入安全 | B 端写入操作是否有人工确认机制 |

这些问题的结论应体现在 Phase 0 审计报告中。

---

# 十一、验收标准

## Phase 0 验收

- [ ] 完整梳理现有 Agent 实现。
- [ ] 完整梳理 LangChain4j 使用方式。
- [ ] 输出当前架构图。
- [ ] 输出当前执行流程。
- [ ] 输出现有代码与目标架构映射。
- [ ] 输出问题清单。
- [ ] 输出可执行的分阶段重构计划。
- [ ] 不修改任何业务代码。

## Phase 1 验收

- [ ] C/B Agent 请求统一进入 Harness。
- [ ] 执行上下文统一。
- [ ] C/B 工具注册隔离。
- [ ] 身份信息由服务端确定。
- [ ] 工具调用前执行权限和参数验证。
- [ ] 工具调用后执行结果验证。
- [ ] ReAct 执行预算生效。
- [ ] 重复调用能够识别。
- [ ] 执行过程有统一 traceId。
- [ ] 原有 Agent 主要业务能力保持兼容。

## Phase 2 验收

- [ ] 工具返回的可信事实可以进入 FactSet。
- [ ] 事实包含来源、时间、单位等必要信息。
- [ ] 缺失数据和 0 能够区分。
- [ ] 过期数据能够识别。
- [ ] 最终回答能够进行事实一致性检查。
- [ ] C/B 安全策略独立。
- [ ] Prompt 版本可以追踪。

## Phase 3 验收

- [ ] 建立标准 Agent 测试集。
- [ ] 可以回放工具调用轨迹。
- [ ] 可以评估工具选择和参数正确性。
- [ ] 可以统计模型调用成本。
- [ ] 可以统计 Agent 执行耗时。
- [ ] 可以进行 Prompt 和模型效果对比。
- [ ] 重要业务安全用例能够自动回归。

---

# 十二、最终架构方向

Healix Agent 的长期目标是形成统一的 Agent Runtime。

```text
                   Healix Agent Runtime
                           |
             +-------------+-------------+
             |                           |
      Patient Agent                 Staff Agent
             |                           |
      Patient Tool Registry        Staff Tool Registry
             |                           |
             +-------------+-------------+
                           |
                    Agent Harness
                           |
       +---------+---------+---------+---------+
       |         |         |         |         |
    Context    Tool    Execution Verification Trace
   Management Registry  Control              & Eval
       |         |         |         |         |
       +---------+---------+---------+---------+
                           |
                       LangChain4j
                           |
                         LLM
                           |
                    Healix 业务服务
                           |
            +--------------+--------------+
            |              |              |
          健康数据       健康方案       健康评估
            |              |              |
            +--------------+--------------+
                           |
                       业务数据库
```

最终希望实现：

1. Agent 不再直接管理复杂的执行细节。
2. C/B 两端共享统一的运行时基础设施。
3. 每个 Agent 只能使用自己被授权的业务工具。
4. 所有工具调用都有统一的执行控制。
5. 所有关键业务事实都可以追溯。
6. 所有执行过程都可以分析和回放。
7. Agent 的效果可以通过测试集持续评估。
8. 后续新增业务能力时，不需要重写 Agent 核心执行框架。

**最终原则：LangChain4j 解决模型如何调用工具，Healix Harness 解决 Agent 如何安全、可靠、可控地完成业务任务，Healix 业务服务保证所有业务事实和规则真实可信。**