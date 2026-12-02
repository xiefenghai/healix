# Healix Agent Phase 1-B · B1 正式验收签收记录

| 项 | 内容 |
| --- | --- |
| 日期 | **2026-12-02**（历史签收；本文件为证据补齐，**非**重新评审） |
| 状态 | **SIGNED** |
| 所属 | Healix C 端健管助手 · Phase 1-B |
| 范围 | V9 `healthGoals` → GOALS 原始目标事实（不算进度） |
| 本记录性质 | **验收证据落档**；不修改业务代码、测试、SQL、Schema、配置或前端 |
| 签收保持 | 本文件**不改变**既有 B1 SIGNED 结论 |

---

## 1. 验收背景

Phase 1-B 收口审计发现：B1 已在产品索引与后续 B2/B3 签收记录中标记为 **SIGNED**，但缺少独立 `B1_ACCEPTANCE_RECORD.md`。

本记录整理分散证据，形成与 B2/B3 同级的正式验收文档。  
**不是**重新实施、重新设计或重新打开 B1 评审。

历史签收依据（补档前）：

- `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md`（B1 范围、样例说明、阶段状态 SIGNED）
- `HEALIX_AGENT_PHASE1B_V9_COMPATIBILITY_AUDIT.md`（V9 结构与 G25/G26/G27 约束）
- `HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md` / B2 签收（B1/B2 边界与「B1 已签收」引用）
- 实现：`AssistantContextBuilder.fillGoalsFacts` / `resolveHealthGoalItems` / `resolveStableGoalKey`
- 单测：`AssistantPhaseB1GoalFactsTest`

---

## 2. 验收范围

**纳入：**

1. V9 `healthGoals` 为 **object**，读取内部 `items` 数组。  
2. TARGET / RANGE / BEHAVIOR 原始事实生成。  
3. `pendingDoctorConfirm=true` 时不输出 baseline/target 数值。  
4. 稳定 factId（`goal.{goalId|matchKey}.{field}`）；无稳定 key 不造下标 ID。  
5. 空 items 回退 `goals.summary`（G27）；仅 pending 且无稳定 key 时可写 `goals.pending`。  
6. **不**计算 `progressPct` / `remaining` / `drift` / `reached` / `direction`（属 B2）。

**不纳入：**

- 体重进度、最新有效体重查询（B2）  
- GROUNDING_FAIL 降级（B3）  
- V9 Schema / B 端方案生成 / 前端 / DB 迁移  

---

## 3. 产品规则（核对摘要）

| 规则 | 产品口径 | 实现核对 |
| --- | --- | --- |
| 读取入口 | 必须以 `healthGoals.items` 为入口；不得把顶层当数组误用为唯一形状 | `resolveHealthGoalItems`：object→`items`；兼容误传顶层数组 |
| 方案解耦 | 不按方案模板键过滤目标 | `fillGoalsFacts` 不读模板键过滤 |
| TARGET | 写 baseline / target（及单位等原始字段） | OUTCOME + 非 RANGE 分支 |
| RANGE | 写 min / max；不写 target 进度 | `display=RANGE` 分支 |
| BEHAVIOR | 写 behaviorSpec 字段；不写 baseline/target | `goalType=BEHAVIOR` 分支 |
| pending | 不输出 baseline/target；可写 pending/name；可聚合 `goals.pending` | pending 分支 + 聚合事实 |
| 稳定 ID | goalId → matchKey → 派生 matchKey；皆无则跳过+WARN | `resolveStableGoalKey`；禁止下标 ID |
| 进度 | B1 禁止一切进度派生 | `assertNoProgressFields` 单测覆盖 |

依据：`HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` §6.1 / §6.2；冻结 v1.2（正文未改）。

---

## 4. 架构决策 / 边界

| 边界 | 说明 |
| --- | --- |
| B1 vs B2 | B1 只写原始事实；B2 追加派生事实且不得覆盖 B1 |
| factId | 由 ContextBuilder 在 build 时写入；后续阶段不重算 factId |
| 同 key 冲突 | **已知技术债**：B1 原始事实层缺少与 B2 同级的 duplicate 跳过治理（见 §7） |
| 真实数据 | 产品决策明确：单测夹具 **不是** 预发/生产真实方案快照 |

---

## 5. 实现文件

| 路径 | 角色 |
| --- | --- |
| `backend/health-agent/.../AssistantContextBuilder.java` | `fillGoalsFacts` / `resolveHealthGoalItems` / `resolveStableGoalKey` / `addGoalFact` |
| `backend/health-core/.../EvidenceFact`（及 FactSheet 切片） | 事实载体 |
| `backend/health-core/.../AssistantConstants.java` | 状态常量等（B1 不改 P13） |

---

## 6. 测试证据

### 6.1 测试类

`backend/health-agent/src/test/java/com/healix/agent/assistant/AssistantPhaseB1GoalFactsTest.java`

性质：**Unit**（直接调用静态 `fillGoalsFacts`；**无** Spring / DB / Mapper / HTTP）。

### 6.2 用例清单（与源码方法名一致）

| 方法 | 覆盖点 |
| --- | --- |
| `readsV9ObjectItems_notTopLevelArray` | object.items；baseline/target/unit；display 不当数值 |
| `g25_itemOrderDoesNotChangeFactIds` | 顺序无关稳定 factId |
| `g26_matchKeyFallbackWhenNoGoalId` | matchKey 回退 |
| `g26_derivedMatchKeyWhenMatchKeyFieldAbsent` | 派生 matchKey |
| `g27_emptyItemsFallsBackToGoalSummary` | 空 items → `goals.summary` |
| `rangeReadsMinMaxUnit` | RANGE min/max；无 target |
| `behaviorReadsBehaviorSpec` | BEHAVIOR；无 baseline/target |
| `pendingDoctorConfirmDoesNotEmitTargetNumbers` | pending 无 baseline/target；有 pending/name |
| `pendingOnlyWithoutStableKey_emitsAggregatePending` | 无稳定 key → 仅 `goals.pending` |
| `multiPlanLikeMix_weightGlucoseBpBehavior` | 多指标混合原始事实 |
| `resolveHealthGoalItems_fromObjectAndLegacyArray` | object 与误传数组解析 |

共 **11** 个 `@Test` 方法。

### 6.3 执行证据（本地 surefire）

| 项 | 值 |
| --- | --- |
| 报告文件 | `backend/health-agent/target/surefire-reports/TEST-com.healix.agent.assistant.AssistantPhaseB1GoalFactsTest.xml` |
| 结果 | **tests=11, failures=0, errors=0, skipped=0** |
| 报告时间属性 | surefire 启动时间戳含 **2026-12-02T20:29**（与同批 B3/B2 回归同一 JVM 运行） |

> 说明：本数字来自仓库内现存 surefire XML，**非**本轮重新执行 Maven 所编造。本轮任务禁止改测试代码；亦未重新跑全量以「制造」新报告。

### 6.4 证据缺口（必须标明）

| 缺口 | 状态 |
| --- | --- |
| 真实 care_plan / healthGoals JSON 联调 | **NOT VERIFIED**（产品文档已声明夹具非真实快照） |
| Spring / MyBatis 加载方案后调用 `fillGoalsFacts` | **NOT_TESTED** |
| B1 同 key 重复 items 行为专项断言 | **NOT_TESTED**（记技术债） |
| 独立「B1 正式验收会议纪要」文件 | **无**；以产品索引 + 本记录补档为准 |

---

## 7. 已知技术债

以下**不阻塞** B1 SIGNED，且**不得**描述为已解决：

1. **同 key 重复原始事实风险**（B2 签收记录 §3 转记）：B1 `addGoalFact` 未见与 B2 同级的 duplicate factId / duplicate stable key 跳过治理。  
2. **无真实业务数据联调**：夹具验证 ≠ 生产方案结构全覆盖。  
3. `plan.task.{n}` 等非 GOALS 序号型 factId 稳定性问题属跨切片既有债（B3 签收亦记载），**非**本轮关闭项。

---

## 8. 验收结论

**B1 健康目标原始事实生成：SIGNED（证据补齐完成）。**

- 产品规则与实现核对一致。  
- 11 项单元测试方法与 surefire **0 failure** 报告对齐。  
- 证据缺口与技术债已显式列出，**未**伪造 E2E / DB 覆盖。

---

## 9. 签收状态与阶段表

| 阶段 | 状态 |
| --- | --- |
| Phase 1-A | 正式签收 |
| Phase 1-B / B1 | **SIGNED**（本文） |
| Phase 1-B / B2 | SIGNED |
| Phase 1-B / B3 | SIGNED（CONDITIONAL PASS） |
| Phase 1-B / B4 | CANCELLED |

---

## 10. 关联文档

| 文档 | 角色 |
| --- | --- |
| `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2 | 冻结主文（未改） |
| `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md` | 产品口径与历史 SIGNED 索引 |
| `HEALIX_AGENT_PHASE1B_V9_COMPATIBILITY_AUDIT.md` | V9 / G25–G27 |
| `HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md` | B1/B2 边界与同 key 债转记 |
| 本文 | B1 正式验收证据准绳 |
