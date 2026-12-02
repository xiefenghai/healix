# AD-FACT-01：事实有效性与回答接地（R10-Lite）

| 项 | 内容 |
| --- | --- |
| 决策 ID | AD-FACT-01 |
| 轮次 | **R10-Lite**（编码前最后修订） |
| 状态 | **READY_FOR_IMPLEMENTATION**（≠ 已批准随意扩 scope；≠ 已实现；下一阶段仅最小 Guard，须另授权） |
| 性质 | 只设计；本轮未改 Java / 测试 / Prompt / 配置 / DB / v1.2 / 签收记录 |

---

## 1. 目标与冻结

保证健康数字可信、与问题相关；失败走既有 B3/P13。不搞通用语义/身份/绑定框架。

**冻结：** v1.2；A0–A8/A6；B1；B2；B3 四路径/P13/SSE/≤6/只罗列/本轮 contribution/技术债开放；B4 CANCELLED。

P13 原文不变。

---

## 2. 四个核心概念（不变）

| 概念 | 落点 |
| --- | --- |
| **Fact** | 现有 `EvidenceFact` + `ToolCallFactContribution` |
| **Requirement** | 单一枚举（见 §5） |
| **Validator** | 复用 `AssistantReplyGuard`（加强字段匹配为**下一阶段实现**，非当前能力） |
| **Fallback** | 复用 B3；无法证明与 Requirement 匹配 → **P13**（不扩过滤框架） |

**禁止恢复：** FactIdentity、ClaimBindingContext、ReplyAssertion、FactTag、TrustedFact 类型体系、Scope Registry、通用语义解析、自动归并。

---

## 3. Guard：当前能力 ≠ 目标能力（BLOCKER 修正）

### 3.1 现码实际做什么

`AssistantReplyGuard.groundingOk`：

- 从 **`AssistantFactSheet.groundingNumbers()`** 收集数字；
- 并上 **`ALWAYS_OK`** 小整数集合；
- 检查 draft 中数字是否落在该集合（血压对等特例）。

**结论：数字「出现在 FactSheet」≠「属于当前问题所需业务字段」≠「来自本轮成功 contribution」。**

历史助手回复中的数字：**现 Guard 未专门排除**（若未进入 sheet 则通常不在白名单，但**不得**据此宣称已完整隔离）。

### 3.2 必须区分的四层

| 问题 | 现码 |
| --- | --- |
| 数字是否出现在本轮事实/sheet？ | 部分（整表扫描，含 merge 后累计） |
| 数字是否属于当前 Requirement 对应字段？ | **否，未实现** |
| 数字是否来自本轮成功 Tool contribution？ | **否，Guard 读的是 sheet，不是 contribution 表** |
| 历史助手数字是否排除？ | **未完整保证** |

### 3.3 反例（字段串用）

- **问：** 减重目标完成多少了？（Requirement = `GOAL_PROGRESS` → 仅 `progressPct`）  
- **事实：** `progressPct=60`，`remaining=5`，`currentWeight=75`  
- **答：** 「你的目标完成了 **5%**。」  
- **现 Guard：** `5` 可因 `remaining=5` 出现在 sheet 数字集而 **PASS**。  
- **正确：** **FAIL** / 降级——`5` 属于 remaining，**不能**证明可用于 progressPct。

**明确结论：** 在「本轮 contribution + Requirement→factId 字段」校验落地并测通前，**不得宣称**问题与事实的精确匹配已经实现。  
解决路径：**最小加强现有 Guard**（见 §9），**不**引入 ClaimBinding 等复杂抽象。

---

## 4. 三条安全底线（修正后状态）

| 安全底线 | 当前状态 |
| --- | --- |
| 异常不转成 GROUNDING_FAIL | **已有代码路径**；须保留证据并做回归（`PatientAssistantFacade`：abort/BusinessException/Exception ≠ Guard 的 GROUNDING_FAIL） |
| 不使用无关事实 | **当前未完整保障**；依赖下一阶段最小 Guard（Requirement→字段） |
| 健康数字有依据 | **部分保障**；ALWAYS_OK 与历史数字隔离、contribution 限定仍有缺口（ALWAYS_OK 债保持开放） |

**禁止**把设计目标写成现有代码能力。

---

## 5. Requirement 与一期问句

| 值 | 绑定 | 一期 |
| --- | --- | --- |
| CURRENT_VALUE | 当前有效体重等（B2 已选） | 支持 |
| TREND | 见 §6 | **有数据则可支持；无 delta 则不可答** |
| GOAL_PROGRESS | **仅** `goal.*.progressPct` | 支持 |
| GOAL_REMAINING | **仅** `goal.*.remaining` | 支持 |
| STATUS | **仅** `goal.*.reached` | 支持 |
| UNKNOWN | — | 降级 |

封闭问句示例：现在体重多少 → CURRENT_VALUE；完成多少 → GOAL_PROGRESS；还差多少公斤 → GOAL_REMAINING；达标了吗 → STATUS；最近体重有什么变化 → TREND（须有趋势 Fact）。  
模糊/历史比较等 → UNKNOWN → 降级。禁止 LLM 猜 Requirement。

---

## 6. TREND 一期范围（收紧）

**代码证据（有趋势类 Fact）：**

- `AssistantContextBuilder.addTrends`：写入 `trend.{metric}.latest` / `.delta` / `.points` / `.stale`（及血压 `trend.bp.latest`）。  
- `.delta` 仅在 `c.isSufficient() && c.getDelta() != null` 时写入。  
- 工具：`PatientAssistantTools.getVitalTrends` → build 含 TREND 切片 → 成功路径 `registerFactContribution`。

**一期规则：**

- 枚举保留 TREND。  
- 回答趋势须绑定本轮已有 **`trend.*.delta`（或等价变化事实）**，不得只用 `.latest` 声称「变化」。  
- **禁止**在 Guard/助手层用两条体重记录**自行计算**趋势。  
- **不改** B2；**不新增**趋势计算模块。  
- 本轮 contribution 无可用 delta → 该问 **不可答** → GROUNDING_FAIL → 按 §7 走 P13（若 B3 无法证明匹配）。

---

## 7. Fallback（B3）

现码仅 Theme 过滤，**不能**按 Requirement 区分 progressPct/remaining/reached。  
**策略不变：** 无法证明罗列与当前 Requirement 匹配 → Facade 在 `build` 前跳过 → **P13**。不放宽 B3、不改四路径/P13/SSE/≤6。

---

## 8. MISSING 代码证据

| 项 | 证据 |
| --- | --- |
| 生成位置 | `AssistantContextBuilder` 进度分支：缺基线/单位不一致/无近期体重/无法计算时调用 `addDerivedFact(..., "missing", "进度缺失原因", 〈原因文案〉, ...)` |
| factId | `"goal." + key + ".missing"`（`addDerivedFact` 内拼接） |
| DTO | 仍为 `EvidenceFact`（value=原因字符串，如「近期没有体重记录」）；**无**独立 presence 字段 |
| 登记 | `PatientAssistantTools.loadAndSummarize`：build → `tryBuildContribution` → **成功返回前** `registerFactContribution`；异常路径**不登记** |
| 测试 | `AssistantPhaseB2GoalProgressTest.missingCurrent_writesMissingNotZero` 等；`GroundingFallbackFactsTest.missingAndPendingExcluded`（B3 罗列排除 `.missing`） |
| ≠ MISSING | 空 contribution、切片 EMPTY、工具 ERROR/超时/未登记 |

非 goal 域显式 MISSING：**未在本轮核实为通用机制** → 标 **未验证**；不得臆造。

---

## 9. 主流程（现码 + 目标）

```text
【现码】try ReAct → Guard(sheet∪ALWAYS_OK) → 或 B3；catch abort/业务/系统 ≠ GROUNDING_FAIL
【目标·最小实现】Guard 额外：按 Requirement 只允许对应 factId 的数字；白名单优先本轮 contribution
B3：不能证明 Requirement 匹配 → P13
```

---

## 10. 下一阶段最小 Java 范围建议（不授权本轮）

仅建议、待编码授权：

1. `AssistantReplyGuard`：在现有校验上增加「当前 Requirement → 允许 factId 后缀/集合」；数字须命中**允许字段**的 value（堵住 5%←remaining 反例）。  
2. 白名单来源收紧为**本轮 success contributions**（可与 sheet 交叉验证）；测量数字不依赖 ALWAYS_OK（债条目不关，行为可收紧）。  
3. Facade：`applyGroundingDegrade` 在 Requirement 无法被 Theme 罗列证明时跳过 `build`。  
4. 单测：§3.3 反例；abort≠GROUNDING_FAIL 回归；TREND 无 delta 不可用 latest 冒充。

**不改：** B1/B2 计算、B3 契约字面、Harness/A6、新模块/新 DTO 体系。

---

## 11. 最终结论

| 检查 | 结果 |
| --- | --- |
| Guard 与「精确匹配」虚假等同 | **已纠正** |
| 三底线状态表 | **已改为诚实分级** |
| MISSING 证据 | **已补代码锚点** |
| TREND | **有 delta 等 Fact；禁止自算；无 delta 不答** |
| 未解释安全设计空洞 | **无**（缺口已标为实现项） |

**READY_FOR_IMPLEMENTATION**

含义：文档可作为**最小 Guard 实现**的编码依据；仍须**单独编码授权**；≠ 已上线；≠ 可扩大架构。

**停止。等待架构评审与编码授权。**
