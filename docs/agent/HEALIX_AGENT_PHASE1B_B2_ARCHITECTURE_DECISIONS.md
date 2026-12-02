# Healix Agent Phase 1-B · B2 架构决策记录

| 项 | 内容 |
| --- | --- |
| 所属 | Healix C 端健管助手 · Phase 1-B |
| 依据 | 冻结 `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2**；产品补充 `HEALIX_AGENT_PHASE1B_PRODUCT_DECISIONS.md`；B2 前置只读审计 |
| 落档 / 最终确认日期 | 2026-12-02 |
| 决策状态 | **AD-1～AD-5 全部 CONFIRMED** |
| 代码状态 | **B2 正式验收通过（2026-12-02）**；本文件仍为决策准绳 |
| 签收记录 | **`HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`** |
| v1.2 主文 | **不修改** |

> **B2 已正式签收。** Phase 1-B 收口后：B3 已 SIGNED（CONDITIONAL PASS）；B4 已 CANCELLED。B2 技术债仍见签收记录 §3，**未**宣称已解决。

---

## 0. 变更记录

| 日期 | 项 | 状态 | 摘要 |
| --- | --- | --- | --- |
| 2026-12-02 | AD-1 | **CONFIRMED** | 14 天内倒序跳过无效，取最新有效 WEIGHT；禁 summarizeOwned overall |
| 2026-12-02 | AD-2 | 曾 PROPOSED → **CONFIRMED** | MetricService / 获取层 / 纯 Calculator / ContextBuilder 追加 FactSheet；不强制独立 Provider |
| 2026-12-02 | AD-3 | 曾 PROPOSED → **CONFIRMED** | `recorded_at DESC, 主键 DESC`；14 天候选不得因固定 LIMIT 截断丢失有效记录 |
| 2026-12-02 | AD-4 | 曾 PROPOSED → **CONFIRMED** | 维持偏差字段统一 `drift`；不用 deviation；direction 仅 LOSE/GAIN/MAINTAIN |
| 2026-12-02 | AD-5 | 曾 PROPOSED → **CONFIRMED** | kg/公斤/斤/空/未知单位规则；空单位不得默认 kg |
| 2026-12-02 | 数据契约 | 落档 | 有效性在计算前完成；Calculator 只收已校验输入 |
| 2026-12-02 | 计算/FactSheet 契约 | 落档 | 沿用 v1.2 公式；B1 增量边界 |
| 2026-12-02 | B2 正式验收 | **PASSED** | 见 `HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`；不自动批准 B3 |

---

## 1. AD-1 CONFIRMED：最新有效体重选择规则

**状态：CONFIRMED**

在**最近 14 天内**，按 `recorded_at` 倒序跳过无效记录，选择最新有效体重记录。

1. 只查询当前就诊人的 **WEIGHT** 记录。  
2. 只考虑最近 **14 天内**的记录。  
3. 按 `recorded_at` **倒序**检查。  
4. **无效记录跳过**，继续检查更早的候选。  
5. 记录时间**晚于当前超过 5 分钟**视为异常，**跳过**（严格遵循 v1.2；不得自行扩大未来容忍）。  
6. 找到**第一条有效**记录后，作为本次进度计算的 `current`。  
7. 最近 14 天**没有**有效记录 → **不计算**进度。  
8. **严禁**使用 `TrendSummaryService.summarizeOwned(7)` 的 overall latest 回退作为进度 `current`。  
9. **不允许**使用 14 天以外的数据绕过有效期。  
10. **最新记录无效时，允许向前寻找 14 天内最新有效记录**（与第 4～6 条同一算法）。

**示例**

| 记录 | 时间 | 数值 | 结果 |
| --- | --- | --- | --- |
| A | 今天（未来异常） | 75kg | 跳过 |
| B | 昨天 | null | 跳过 |
| C | 前天 | 76kg | **采用** |
| D | 15 天前 | 77kg | 超出 14 天，不在候选窗 |

最终使用 **C**。

时区：进度「当前」对齐 `AssistantConstants.ZONE`（`Asia/Shanghai`）。

---

## 2. AD-2 CONFIRMED：取数与纯计算分离

**状态：CONFIRMED**

| 组件 | 职责 |
| --- | --- |
| `MetricService` | 体重数据查询与就诊人归属校验 |
| **体重数据获取层** | 14 天窗口、有效性、未来时间、单位校验（AD-1 / AD-5）；可在现有结构内薄封装，**不强制**新增独立 Provider 类 |
| `GoalProgressCalculator` | **纯计算**：不查库、不调用外部服务；只接收已校验的目标快照与体重读数 |
| `AssistantContextBuilder` | 将计算结果**追加**到 FactSheet |

优先复用现有代码结构，避免过度设计。

---

## 3. AD-3 CONFIRMED：相同 `recorded_at` 排序与候选完整性

**状态：CONFIRMED**

进度专用查询采用：

```text
ORDER BY recorded_at DESC, <表主键> DESC
```

主键以实际库表为准（如 `vital_record.pk_id` / `id`）。

**必须**保证 14 天候选范围内能够完整找到最新有效记录：

- **不得**因任意固定 `LIMIT` 截断候选，导致遗漏更早但仍在 14 天内的有效记录。  
- 可采用数据库时间窗过滤、分页或其他有明确边界的查询方式。  
- **不得**修改无关查询接口（仅进度路径）。

编码批准前仍**不**改 SQL；本条为实施契约。

---

## 4. AD-4 CONFIRMED：维持偏差字段 `drift`

**状态：CONFIRMED**

```text
drift = abs(current - target)
```

- **不再**新增 `deviation` 同义字段。  
- **不**使用 baseline 计算维持偏差。  
- `direction` 继续仅：`LOSE` / `GAIN` / `MAINTAIN`。  
- `progressPct` **仅**用于减重和增重目标。  

**文档债：** 冻结 v1.2 §10.3 仍写 `abs(C−B)`；**实施以本决策与产品补充为准**（`current−target`）。

---

## 5. AD-5 CONFIRMED：单位规则

**状态：CONFIRMED**

| unit | 处理 |
| --- | --- |
| `kg` | 接受 |
| `公斤` | 规范化为 kg |
| `斤` | 不自动换算 → missing |
| null / 空字符串 | missing，不计算 |
| 未知单位 | missing，不计算 |

**禁止**将空单位默认当成 kg。

---

## 6. B2 数据契约（CONFIRMED 配套）

1. 体重数据**有效性筛选在计算前完成**（获取层，对齐 AD-1 / AD-3 / AD-5）。  
2. `GoalProgressCalculator` **不承担**数据有效性判断。  
3. Calculator **只接收**已经校验的目标快照和体重读数。  
4. 查询必须保证 **14 天候选范围内不因固定 LIMIT 丢失有效记录**（AD-3）。  
5. 最新记录无效时，允许向前寻找 14 天内最新有效记录（AD-1）。  
6. 14 天内没有有效记录则**不计算**。  
7. **不使用**趋势摘要中的 overall latest 回退。  
8. **B1 原始事实结构不变**；B2 只追加派生事实。

---

## 7. B2 计算契约

### 7.1 目标范围

同时满足才计算：

- V9 `healthGoals.items`  
- `goalType = OUTCOME`  
- `display = TARGET`  
- 类别 **WEIGHT**  
- `pendingDoctorConfirm` 不为 true  
- `baseline`、`target` 有效；单位按 AD-5 通过  

不按管理方案类型拆分计算器。  
RANGE / BEHAVIOR / 非体重 / 待确认 → **不**参与本轮体重进度。

### 7.2 `direction`（B、T 派生，非 LLM）

- `B − T > 0.05` → `LOSE`  
- `T − B > 0.05` → `GAIN`  
- `abs(B − T) ≤ 0.05` → `MAINTAIN`  

缺 baseline 或 target → 不计算。

### 7.3 减重 / 增重

**严格保留**冻结 v1.2 已有 `progressPct` 公式、±0.05、精度与 clamp 0～100（§10.2 / 附录 D）；**不自行重定义**。

输出：`baseline`、`current`、`target`、`direction`、`progressPct`、`remaining`、`reached`。

`remaining`（v1.2 §10.3，保留）：

- LOSE：`max(0, current − target)`  
- GAIN：`max(0, target − current)`  
- `reached` ⇔ `remaining == 0`

### 7.4 维持

输出：`current`、`target`、`direction=MAINTAIN`、`drift`。  
**不**输出 `progressPct`；**不**输出减/增重意义上的 `remaining`。

### 7.5 缺失与异常

不生成 `progressPct` / `remaining` / `drift` / `reached`；可输出 `missing`；保留 B1 原始事实；禁止模型补算。

---

## 8. B2 FactSheet 增量原则

追加示例：`goal.{stableKey}.current` / `currentAt` / `direction` / `progressPct` / `remaining` / `reached` / `drift` / `missing`（按 LOSE·GAIN·MAINTAIN 分支）。

`sourceTable=derived:GoalProgressCalculator:v1`。

稳定 key：与 B1 相同——`goalId` → 否则 `matchKey`/`goalMatchKey` → 皆无则跳过+WARN；禁止下标与伪造 ID。

**不得修改** B1：factId 规则、TARGET/RANGE/BEHAVIOR、pending 隔离、原始 baseline/target。

---

## 9. B1 与 B2 职责边界

| | B1（已签收） | B2（决策已齐，编码未批） |
| --- | --- | --- |
| 职责 | V9 原始目标事实 | AD-1 有效 current + 纯计算派生 |
| 不变 | 稳定 factId 等 | 不重做 B1；不改 V9 Schema / goalId·matchKey 规则 |

---

## 10. 严格保留的现有约束

- 不修改冻结 v1.2 主文。  
- 不修改 B1 已签收代码（直至另批 B2 实施）。  
- 不改变 V9 Schema、goalId / matchKey 规则。  
- 不改变减重、增重 `progressPct` 原公式与 `remaining` 规则。  
- 维持不输出 `progressPct`。  
- `pendingDoctorConfirm` / RANGE / BEHAVIOR 不参与本轮体重进度。

---

## 11. B2 签收后状态

| 项 | 状态 |
| --- | --- |
| AD-1～AD-5 | **全部 CONFIRMED** |
| 数据契约 / 计算契约 / FactSheet 增量 | **已落档完整** |
| v1.2 公式与 B1/B2 边界 | **已保留** |
| B2 **正式验收** | **PASSED（2026-12-02）** |
| B3 | **SIGNED（CONDITIONAL PASS）**（后续已完成；见 B3 验收记录） |
| B4 | **CANCELLED**（见 `HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md`） |

**已知技术债（不阻塞 B2 签收，未宣称已解决）：** 见签收记录 §3（Mapper 集成测、无 LIMIT 极端负载、B1 同 key 治理、前后端进度规则对齐、生产时区）。

---

## 12. 最终状态一览

| 项 | 状态 |
| --- | --- |
| AD-1 | **CONFIRMED** |
| AD-2 | **CONFIRMED** |
| AD-3 | **CONFIRMED** |
| AD-4 | **CONFIRMED** |
| AD-5 | **CONFIRMED** |
| B2 | **正式签收** |
| B3 | **SIGNED（CONDITIONAL PASS）** |
| B4 | **CANCELLED** |
