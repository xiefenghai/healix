# Healix Agent Phase 1-B 产品决策补充记录

| 项 | 内容 |
| --- | --- |
| 所属项目 | Healix C 端健管助手 |
| 对应设计 | `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` **v1.2**（**保持冻结**；本文不修改该设计稿正文） |
| 决策阶段 | Phase 1-B Preflight → 产品口径确认 |
| 决策日期 | 2026-12-02 |
| 决策状态 | **P11 CONFIRMED**；**U14 CONFIRMED**；**维持 drift CONFIRMED**；**AD-1～AD-5 全部 CONFIRMED**；**P12 PENDING** |
| 决策性质 | 产品口径确认，**不是** Runtime 架构变更 |
| 代码状态 | B1/B2/B3 **已签收**；**B4 CANCELLED（不实施）** |
| 兼容核查 | `HEALIX_AGENT_PHASE1B_V9_COMPATIBILITY_AUDIT.md` |
| B2 架构决策 | **`HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md`**（AD-1～AD-5、计算/FactSheet 契约） |
| B1 签收记录 | **`HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md`**（证据补齐；状态仍为 SIGNED） |
| B2 签收记录 | **`HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`** |
| B3 架构决策 / 签收 | **`HEALIX_AGENT_PHASE1B_B3_ARCHITECTURE_DECISIONS.md`**；**`HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md`**（CONDITIONAL PASS） |
| B4 取消记录 | **`HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md`** |
| Phase 1 E2E 覆盖审计 | **`HEALIX_AGENT_PHASE1_E2E_TEST_COVERAGE_AUDIT.md`** |

---

## 0. 相对冻结 v1.2 的正式决策变更记录

> 不覆盖 v1.2 历史 PENDING 原文；实施与评审以「冻结 v1.2 + 本记录」共同为准。  
> **不**在本轮擅自升 v1.2 版本号；若架构评审要求合并进设计主文，建议另发 **v1.2.1 附录**（待批）。

| ID | v1.2 原状态 | 本记录状态 | 确认日期 | 摘要 |
| --- | --- | --- | --- | --- |
| P11 / U2 | PENDING，阻塞 1-B | **CONFIRMED** | 2026-12-02 | 减重/增重：`progressPct` + `remaining`(kg)；维持：当前/目标/偏差，**不**出 `progressPct` |
| U14 | TODO（1-B 前） | **CONFIRMED** | 2026-12-02 | 最新有效体重；>14 天不计算进度；禁止 overall latest 绕过有效期 |
| P12 / U8 | PENDING（确认前不派生） | **仍为 PENDING** | — | RANGE / 血压 / 血糖 / 腰围 / 单位换算暂不扩展 |
| 维持 drift | 核查建议钉死 C−T vs C−B | **CONFIRMED** | 2026-12-02 | `drift = abs(current − target)`；禁止用基线 B 替代 T；**属 B2** |
| direction 枚举 | 一度误写 ABOVE/BELOW/AT_TARGET | **更正 CONFIRMED** | 2026-12-02 | **不得**新增/替换 v1.2 的 `LOSE`/`GAIN`/`MAINTAIN`；高低关系由展示层比较 current/target |
| WELLNESS | 代码存在第五模板 | **文档澄清** | 2026-12-02 | 非正式产品方案；四类正式方案不变；不改代码/产品定义 |
| AD-1 最新有效体重 | 审计待决「是否跳过无效」 | **CONFIRMED** | 2026-12-02 | 14 天内倒序跳过无效/未来>5 分钟，取最新有效 WEIGHT；禁 summarizeOwned overall；详见 B2 架构决策文 |
| AD-2～AD-5 | 曾 PROPOSED | **CONFIRMED** | 2026-12-02 | 职责分离 / 候选完整性 / drift 命名 / 单位规则；详见 B2 架构决策文 |
| B2 正式验收 | 实施与最小修正后 | **PASSED** | 2026-12-02 | 见 `HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`；**不**自动批准 B3 |

**原设计中 P11 对 Phase 1-B 的阻塞条件：由本记录解除。**  

### Phase 1-B 收口（2026-12-02）

| 阶段 | 状态 |
| --- | --- |
| B1 | **SIGNED**（正式验收记录：`HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md`） |
| B2 | **SIGNED**（`HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`） |
| B3 | **SIGNED（CONDITIONAL PASS）**（`HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md`） |
| B4 | **CANCELLED**（`HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md`） |

统一状态基线：B3 已签收模型。B3/B2/B1 技术债**保持原状**，不因 B4 取消关闭。v1.2 正文仍冻结不改。

---

## 一、产品背景与助手边界

### 1.1 定位

以用户为中心，以真实健康数据为依据，以 B 端专业管理方案为指导，陪伴用户持续完成健康管理。

主要职责：

1. 分析用户自己记录的健康数据。  
2. 帮助用户理解 B 端健管师的正式评估、健康管理方案和管理报告。  
3. 结合正式管理方案和目标，分析执行情况与进展。  
4. 回答日常健康管理问题，帮助持续执行。

### 1.2 边界

- 不做疾病诊断；不替代医生和健管师。  
- 不擅自修改健康档案、正式评估和管理方案。  
- **不将 AI 生成但尚未确认的目标当作正式目标。**  
- **不得根据模型猜测或自行构造健康目标数值。**  
- 目标进度计算是**服务端确定性业务能力**，不由大模型计算。

---

## 二、P11 CONFIRMED：体重目标展示

### P11-1 减重 / 增重（体重 TARGET）

**同时展示**目标完成百分比与公斤差额。

| 字段 | 含义 |
| --- | --- |
| 当前值 / 初始基线 / 目标值 | 展示用原始事实 |
| `progressPct` | 目标完成百分比 |
| `remaining` | 距离目标还差多少公斤（**非负**） |
| `direction` | **仅** v1.2 已有枚举：`LOSE` / `GAIN` / `MAINTAIN`（B2 输出；B1 不写） |
| `reached` | 是否达到目标 |

示例：B=80，T=70，C=75 → `remaining=5`，`progressPct=50`。

约束：

1. 计算口径继续采用 v1.2 附录 D（含 ±0.05 方向阈值与精度）。  
2. 达到或超过目标：`remaining=0`，`reached=true`；不展示负差额。  
3. 单位不一致不自动换算。  
4. **必须由确定性 Java 组件计算**，不交给大模型。

产品话术：问完成情况可解释百分比；问距离可解释公斤差额。

### P11-2 维持目标（体重 TARGET）

展示：**当前值、目标值、偏差**；**不输出 `progressPct`**。

- 不制造「从基线推向目标」的百分比进度感。  
- 不得把偏差直接解释为医学正常/异常。  
- 保留单位、数据时间与有效性状态。  
- 维持时 `direction` 仍为 v1.2 的 **`MAINTAIN`**（由基线与目标 ±0.05 阈值判定，属 B2）。

#### 维持目标 drift（2026-12-02 CONFIRMED；2026-12-02 架构评审更正 direction）

> 下列为 **B2** 正式计算定义。**B1 不计算 drift，不写 direction。**

```text
drift = abs(current - target)
```

| 符号 | 含义 |
| --- | --- |
| `current` | 当前有效体重（U14） |
| `target` | 正式管理目标体重 |
| `drift` | 当前与目标的绝对差额 |

**禁止**使用基线 `baseline`（B）替代目标 `target`（T）计算维持偏差。

#### 三组语义必须区分（签收前澄清 · 2026-12-02）

| 概念 | 取值 / 公式 | 落点 | 说明 |
| --- | --- | --- | --- |
| **目标管理方向** `direction` | **仅** `LOSE` / `GAIN` / `MAINTAIN` | B2 派生事实；**B1 不写** | 沿用冻结 v1.2；由基线与目标 ±0.05 等规则判定 |
| **当前相对目标位置** | 展示层比较 `current` 与 `target`（可口语化为高于/低于/达到） | **仅展示层** | **不是**业务 `direction` 枚举；**禁止**写成 `ABOVE_TARGET` / `BELOW_TARGET` / `AT_TARGET` 覆盖或并存于 `direction` |
| **维持偏差** `drift` | `abs(current - target)` | **仅 B2** | 禁止用 baseline 替代 target；B1 不计算 |

#### `direction` 字段约束（架构评审补充 · 必须遵守）

1. **不得**新增或替换 v1.2 已有 `direction` 枚举。  
2. v1.2 `direction` **继续仅表示**：`LOSE` / `GAIN` / `MAINTAIN`。  
3. **不得**改为或并存 `ABOVE_TARGET` / `BELOW_TARGET` / `AT_TARGET` 作为业务 `direction`。  
4. 若需表达「当前高于/低于目标」，由**展示层**比较 `current` 与 `target`，**本阶段不新增业务字段**。  
5. （更正说明）此前决策稿曾误写 ABOVE/BELOW/AT_TARGET 为 direction；**以本条为准作废该误写**，保留变更痕迹于 §0 表。  
6. **B1 代码核查（2026-12-02）**：未修改任何 Java `direction` 枚举、DTO 或 FactSheet 进度字段；`fillGoalsFacts` 不写入 `direction`/`drift`/`progressPct`。

### P11-3 范围限制

本次 P11 **只确认体重 TARGET** 口径。  
不得自动扩展到血糖、血压、HbA1c、腰围、行为目标等（见 P12）。

---

## 二附、方案类型：产品正式 vs 代码现存

| 层级 | 类型 | 说明 |
| --- | --- | --- |
| **产品正式方案** | `OBESITY`（减重）、`DIABETES`（糖尿病）、`HYPERTENSION`（高血压）、`COMPREHENSIVE`（综合管理） | 产品定义四类；与 V9 目标结构解耦 |
| **代码现存** | `CarePlanTemplateKeyEnum.WELLNESS`（及旧键 `GENERAL`→WELLNESS） | 生成/Resolver 链路存在；**产品定位暂不新增或确认**；**不**纳入正式四类 |

**B1 读取约束：**

- 必须以 V9 `healthGoals.items` 为事实读取入口。  
- **不得**按方案类型限制目标读取。  
- **不得**因 WELLNESS 存在而新增产品方案定义、改枚举语义或改 V9 Schema。

---

## 三、U14 CONFIRMED：当前体重取值

**采用最新有效记录；超过 14 天不计算目标进度。**

1. 使用当前就诊人最新有效体重记录。  
2. **不得**因最近 7 天无记录而忽略 7～14 天内仍有效的记录。  
3. 最新有效记录超过 14 天 → 过期，不计算进度。  
4. **不允许**用 overall latest 绕过 14 天有效期。  
5. 未来时间（晚于当前超过 5 分钟）、单位不一致等继续遵守 v1.2。  
6. 14 天限制只约束**进度计算**，不删除/隐藏历史趋势展示。

### U14 算法落实：AD-1 CONFIRMED

可执行选择规则（跳过无效、14 天窗内倒序取最新有效 WEIGHT、禁止 `summarizeOwned` overall）见：

**`HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md` §1**

B2 已于 2026-12-02 **正式签收**（见 `HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`）；签收**不等于**批准 B3。

---

## 四、P12 PENDING：暂不扩展

| 目标类型 | Phase 1-B 第一阶段 |
| --- | --- |
| 体重 TARGET：减重/增重 | **完整进度计算**（P11-1） |
| 体重 TARGET：维持 | 当前值、目标值、偏差，**无** `progressPct`（P11-2） |
| 血糖 / HbA1c / 血压 TARGET | 可读真实数据与趋势，**不**算目标进度 |
| RANGE | 展示区间与当前值，不派生进度 |
| BEHAVIOR | 展示名称（及已有事实），不派生数值进度 |
| `pendingDoctorConfirm` | **不**作为正式数值目标输出，**不**参与进度计算 |

其他指标不计算进度 ≠ 助手不能解释真实历史记录；但不得把未确认管理目标当正式靶值。

---

## 五、方案类型与目标类型解耦（产品原则）

管理方案类型与健康目标类型**必须解耦**。

- **产品正式四类**方案共用 V9 `healthGoals` 结构；代码中的 WELLNESS **不**升格为产品正式方案。  
- 一个方案可含多种目标；**不得**按方案类型分别实现进度计算器。  
- 处理策略由 **结构化目标类型 / 指标类型 / display** 决定。  
- B1 只认 `healthGoals.items`，不按模板键过滤。

---

## 六、B1～B4 实施约束（摘要）

原计划顺序：`B1 → B2 → B3 → B4`。实施结果：**B1～B3 已签收；B4 已 CANCELLED**（见 B4 取消记录）。

### 6.1 B1 严格范围（架构评审补充）

只修复 `AssistantContextBuilder.addPlan` / `fillGoalsFacts`：

- 读取 `healthGoals.items`；稳定 `goalId` / `goalMatchKey`；按真实结构读字段。  
- 区分 TARGET / RANGE / BEHAVIOR；尊重 `pendingDoctorConfirm`；保留 G25/G26/G27。  

**B1 禁止：**

- 任何进度计算（`progressPct` / `remaining` / `drift` / `reached`）。  
- 新增或改写 `direction` 枚举；写入 `LOSE`/`GAIN`/`MAINTAIN` 亦属 B2，B1 不写。  
- 新增业务状态字段。  
- 修改 V9 Schema、目标 ID 生成规则、B 端方案生成逻辑、前端、DB/API/DTO。

| 阶段 | 约束要点 |
| --- | --- |
| B1 | 仅上列原始目标事实 |
| B2 | 仅体重 TARGET；契约见 `HEALIX_AGENT_PHASE1B_B2_ARCHITECTURE_DECISIONS.md`；**正式签收（2026-12-02）** |
| B3 | 仅 GROUNDING_FAIL 体验降级；不改 A6；**正式签收（CONDITIONAL PASS）**；状态模型为 Phase 1-B 统一基线 |
| B4 | 旧 FAILED 兼容原计划 → **CANCELLED**；D10 由现有 C 端 FAILED 通用文案覆盖；不实施 |

与 Runtime：不改 Harness 架构、FactSheet 基础结构、Budget、A6 分类。

### 6.2 B1 FactSheet 样例数据来源说明

下列样例来自单测 **构造的 V9 JSON 夹具**（`AssistantPhaseB1GoalFactsTest`），经 `fillGoalsFacts` 真实代码路径产出。  
**不是**预发/生产库中的真实患者方案快照；**不得**表述为已用真实业务数据联调验证。

---

## 七、最终状态

| 项 | 状态 |
| --- | --- |
| P11 | **CONFIRMED（2026-12-02）** → **解除对 1-B 的产品阻塞** |
| U14 | **CONFIRMED（2026-12-02）** |
| 维持 drift | **CONFIRMED**：`abs(current−target)`（**仅 B2**）；字段名统一见 AD-4 **CONFIRMED** |
| `direction` | **仍为** `LOSE`/`GAIN`/`MAINTAIN`；禁止 ABOVE/BELOW/AT_TARGET |
| AD-1 | **CONFIRMED**（最新有效体重选择） |
| AD-2～AD-5 | **CONFIRMED**（职责分离 / 候选完整性 / drift / 单位） |
| P12 | **PENDING** |
| WELLNESS | 代码类型，非正式产品方案；含义待确认 |
| B1 | **SIGNED**；见 `HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md` |
| B2 | **SIGNED（2026-12-02）** |
| B3 | **SIGNED（CONDITIONAL PASS）**；债见 B3 验收记录 §4（**不**因取消 B4 自动关闭） |
| B4 | **CANCELLED**；见 `HEALIX_AGENT_PHASE1B_B4_CANCELLATION_RECORD.md` |
