# Healix Agent：移除 ARR 与复杂回答语义接地

| 项 | 内容 |
| --- | --- |
| 日期 | 2026-12-03 |
| 性质 | 架构定向简化记录（非新设计体系） |
| 替代指令 | 本记录替代「彻底删除健康数据理解与解释体系」；**保留** Understanding / Planner |

---

## 1. 为什么整体废弃 ARR / 复杂接地

ARR（AnswerRequirement）投影、AssistantReplyGuard 数字/语义匹配、soft prove 与 GroundingFallback 降级在联调中频繁误伤合法回答（例如 CURRENT_VALUE 附带 BMI/delta → NUMBER_MISMATCH → P13），维护成本高且与「模型化理解 + Planner 取数 + ReAct 组织回答」主链路重复裁决。

本次决策：**保留一次 LLM 理解与数据规划，删除回答阶段语义接地裁决**。

---

## 2. 删除的生产能力

- `AnswerRequirement` / `AnswerRequirementResolver` 及投影、传递字段（含 `RunResult.answerRequirement`）
- `HealthUnderstanding.answerRequirements` 字段与理解 Prompt 中的 ARR 输出要求
- `AssistantReplyGuard` 数字接地、Requirement-Fact 匹配、字段级证明
- `GroundingFallbackFacts`（含 soft prove / Theme 罗列 / P13 降级路径）
- Facade `applyGroundingDegrade` 及依赖上述体系的专属验收测试

## 3. 保留的底座与业务能力

- Phase 1 Runtime：`AgentExecutionContext` / ToolProvider / ToolInvoker / A6 Taxonomy / SSE 生命周期 / 预算与去重
- 权限与安全：身份、就诊人隔离、Tool 权限、写操作安全、禁词 / SafetyValidator（ReplyGuard 精简后仍保留）
- HealthUnderstandingService + Prompt + Parser + 模型化结构化结果
- HealthDataRequirementPlanner 预取与 Free/Care 规划
- Patient ReAct Runner / Agent / 健康数据 Tool（listCapabilities、getVitalTrends、getPlanAndGoals、getServiceMode）
- ToolCallFactContribution 登记（观测/审计；不再服务语义证明）

## 4. 回退后 Patient Agent 主链路

1. 接收用户问题  
2. HealthUnderstandingService（一次 LLM）  
3. Planner 生成 HealthDataRequirementPlan  
4. 必要时 ToolInvoker 预取  
5. Patient ReAct 调 Tool 并组织回答  
6. AssistantReplyGuard 仅禁词 / SafetyValidator  
7. 正常 SSE / 同步输出返回  

## 5. 尚存风险与验证限制

删除数字接地后，**模型可能把用户随口提供的数字写进回答**，或把工具摘要外字段当作事实；当前依赖 Prompt 约束 + Tool 返回边界，**没有运行时数字闸门**。

仍依赖既有机制保证：当前用户 / 当前就诊人授权查询；历史对话不得冒充本轮查询结果（Prompt 约束，非强制校验）。

权限隔离、工具执行安全与 A6 分类不在本次删除范围；若发现权限边界回归，不得用新复杂语义 Guard 填补，应修 Runtime / Tool 边界。

## 6. 文档状态

Phase 2-B/C/D/E 相关设计与验收文档已标注 **SUPERSEDED / 部分能力已废弃**，保留历史记录。  
Phase 1 Runtime 冻结记录本身未改写；其中 AD-FACT-01 / B3 回答接地产品契约由本记录显式废止生产实现。
