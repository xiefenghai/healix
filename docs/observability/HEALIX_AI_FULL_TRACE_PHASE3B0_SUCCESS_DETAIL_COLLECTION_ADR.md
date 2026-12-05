# Healix AI Full Trace — Phase 3-B.0 ADR 补充：成功明细采集策略

| 项 | 内容 |
| --- | --- |
| 文档 | Phase 3-B.0-ADR（独立补充 ADR） |
| 版本 | **v0.1-DRAFT** |
| 状态 | **PHASE_3B0_ADR_DRAFT_COMPLETE — AWAITING_REVIEW** |
| 决策编号 | **D12～D16**（补充；**不**覆盖 ADR v0.1 已签收的 D1～D11） |
| 日期 | 2026-12-04 |
| 决策状态 | 全部 **DRAFT**（不得自行标为 SIGNED / ACCEPTED） |
| 实现状态 | **未实施** |

**ADR 草案完成 ≠ ADR 签收 ≠ 压测授权 ≠ 生产实施授权。**

### 与 ADR v0.1 的关系

- **新增独立文档**，不修改、不覆盖 `HEALIX_AI_FULL_TRACE_ARCHITECTURE_ADR_V01.md` 中已签收正文。  
- D12～D16 **细化并实施对齐** D1（采集意图）、D2（完整性）、D9（`detail_sampled`）、D11（容量/压测原则）；若未来签收，以「补充决策」形式挂靠，而非重写 D1～D11。  
- 现网 `NeverSampleSuccessDetails` 与 D1 的冲突记为**尚未解决的契约性技术债**，**不得**在本 ADR 中描述为已修复。

---

## 1. 背景与决策问题

### 1.1 问题

D1 要求白名单事件**尝试**进入观测链路，且不主动对成功/失败请求做降采样式丢弃；D2 要求适用预期的成功明细须有可靠持久化 Evidence 方可 COMPLETE。生产 Runtime 仍硬编码 `NeverSampleSuccessDetails`（成功明细 `NOT_SAMPLED`、不入队）。Phase 3-B.0 策略设计（SIGNED_WITH_WARNINGS）选定方案 **B（Bounded Full Attempt）**，并完成 C1～C3 澄清。

本 ADR 将方案 B 及相关门禁、开关、字段语义、丢弃分类**固化为正式架构决策草案**，供评审签收；**不**授权改代码或压测。

### 1.2 非目标

- 不实施策略、不改 `NeverSampleSuccessDetails` / Limits / Schema。  
- 不冻结队列容量数字。  
- 不关闭任何 PV。  
- 不启动 3-B.0-PERF / IMPL / 3-B.1 / 3-B.7。

---

## 2. 已签收基线（必须继承）

| 基线 | 状态 |
| --- | --- |
| ADR v0.1 D1～D11 | ACCEPTED（架构）；实现未完成 |
| Phase 3-A Batch 1-A～1-D | 签收 |
| Phase 3-B Survey | SIGNED_WITH_WARNINGS |
| Phase 3-B.0 策略设计 | SIGNED_WITH_WARNINGS |
| Phase 3-B.0 定向修订 C1～C3 | 已接受 |
| 方案 B | 原则认可 |

### 2.1 C1～C3（必须原样保留为约束）

**C1 Registry：** 仅按本次 `detailId` 清理；`clear` 幂等；`ACCEPTED` 后不得 clear；与 `take` 竞争不得伪造 WRITTEN；禁止按 `traceId` 盲目清理；迟到已清理 `detailId` 不得复活成功。

**C2 Writer 批写 Evidence：** 粒度 `(traceId, detailId)`；一批可多 Trace；一 Trace 可跨多批；`writeAll == batch.size()` 只证明本批内全部明细成功；禁止用批次 ID 集合等同某 Trace 全部 Expect。

**C3 Ledger 满：** Drop 登记失败 → 独立 Orphan/Aggregate；不得挂其它 Trace；双容器任一侧丢失 fail-closed；L2 禁止 COMPLETE。

---

## 3. 决策正文

### D12：成功明细采集策略（Bounded Full Attempt）

**决策状态：DRAFT**  
**实现状态：未实施（生产仍为 NeverSample）**

**采用名称：Bounded Full Attempt（有界全量尝试入队）。**

1. 成功 Model / Tool 明细均**尝试**进入有界观测链路（sample 队列路径或经 ADR 实施时明确的等价有界路径）。  
2. **不主动**对成功明细做降采样式拒绝（相对现网 `NeverSampleSuccessDetails` 的行为变更意图）。  
3. 有界内存**不承诺**物理零丢失（继承 D1）。  
4. 队列满、暂存溢出、Shutdown 丢弃必须留下**明确、可测试**证据（Trace-attributed 或 Orphan/Aggregate，见 D16 / C3）。  
5. **不引入** WAL、Spool、Kafka 或其它消息中间件（继承 D11 首期手段）。  
6. **入队成功（ACCEPTED）≠ 明细持久化成功（WRITTEN）。**  
7. **策略实施**与 **持久化 Evidence 闭环（3-B.7）** 是两个独立条件；缺一不可打成成功路径 Full Trace COMPLETE。  
8. 现网 `NeverSampleSuccessDetails` 与 D1 的冲突是**尚待解决的契约性技术债**，直至 3-B.0-IMPL 落地；本决策**不**声称已修复。

**替代方案（已在策略设计中否决为默认路径）：**

| 方案 | 结论 |
| --- | --- |
| A 全量尝试但不强制丢弃归属 | 弱于 B |
| C 保留采样并缩窄 Full Trace 定义 | **仅**明确降级备选，非默认 |
| D 成功改走 KEEP | KEEP 容量过小，不推荐 |

---

### D13：成功明细采集开关

**决策状态：DRAFT**  
**实现状态：未实施（无生产开关）**

1. **职责：** 控制成功 Model/Tool 明细是否执行 Bounded Full Attempt；**不**改变业务 Agent 结果；**不**单独充当完整性结论。  
2. **作用范围：** 观测旁路（Runtime 策略 / Sidecar offer 路径）；不影响 Phase 1 Runtime FROZEN 业务语义。  
3. **开启（ON）：** 成功明细尝试入队；保留 QueueOfferResult；拒绝入队时按 C1 清理 Registry；丢弃按 D16。  
4. **关闭（OFF）：** 行为回到与现网等价的成功明细不入 sample（NeverSample 或显式等价）；**L2 publishedStatus 禁止**因「无成功明细适用 Expect / 缺少成功明细」而变为 COMPLETE（fail-closed 门禁，见 D15）。  
5. **队列满 / Writer 异常 / Shutdown：** 不阻断业务；记 Drop / DEFINITE_FAILURE / SHUTDOWN_DISCARD（或仅白名单 WRITE_UNCERTAIN）；L2 ≠ COMPLETE。  
6. **历史 Trace：** 开关变更**不得**追溯提升历史 Trace 为 COMPLETE；不回刷历史行完整性。

#### 默认开关值（推荐，未验证为生产配置）

| 选项 | 风险 |
| --- | --- |
| **推荐默认 OFF** | 在 D11 压测完成前避免突然放大 SAMPLE/Writer 压力；与「技术债保留至 IMPL」一致 |
| 默认 ON | 未压测即可能队满、耗时上升、静默压力；**不可接受为当前未压测环境下的已验证默认值** |

**推荐值：默认 OFF。**  
**生效前置条件（全部满足后方可考虑默认改 ON 或生产打开）：**

1. 本 ADR（D12～D16）**签收**；  
2. **3-B.0-PERF**（D11 压测）结果签收且容量/耗时可接受；  
3. **3-B.0-IMPL** 单独授权并完成（含 C1～C3 行为）；  
4. L2 门禁（D15）已接线，保证 OFF/ON 均不能误 COMPLETE。

**本 ADR 不得将「推荐默认 OFF」写成已经过生产验证的配置事实。**

---

### D14：`detail_sampled` 字段语义（继承 D9）

**决策状态：DRAFT（补充 D9，不修改 D9 已签收条文）**  
**实现状态：无 Schema 变更（本批禁止 DDL）**

1. **保留**既有字段及历史语义（D9）。  
2. **不得**将 `detail_sampled` 重新解释为 Trace 完整性状态（完整性以独立字段/L2 为准；头表 completeness 列仍属后续 Schema 批次）。  
3. Bounded Full Attempt 落地后：若成功明细几乎总是「尝试入队」，则 `detail_sampled=true` **不再**表达「稀有采样命中」的旧产品直觉；实施时须：  
   - 文档/Ops 说明：该字段≠完整性、≠「明细已写全」；  
   - 查询门闸不得只依赖该字段（D9）；  
   - 避免调用方把 `detail_sampled` 当作 Full Trace 完成标志。  
4. **本批不删除字段、不改 Schema**；删除/迁移/兼容期仍须**独立决策**（D9 已留口）。  
5. 历史行不自动 COMPLETE、不回刷（D9）。

---

### D15：CollectionProfile 与 L2 publishedStatus

**决策状态：DRAFT**  
**实现状态：未实施（Bridge 门禁为设计）**

1. **`collectionProfile`：** 采集能力声明与适用范围版本；**不是**完整性结论。  
2. **分层：**  
   - **L0** — `CompletenessLedger` 原始 reconcile/query 结果；  
   - **L1** — Bridge Gate（Profile、策略是否实施、Evidence 是否闭环等）；  
   - **L2 `publishedStatus`** — **唯一对外权威**完整性状态（查询/事件/后续处理只读 L2）。  
3. Profile **不具备**成功明细全量尝试能力时 → **不得**发布 Full Trace COMPLETE。  
4. 成功明细采集策略**未实施**时 → **不得** COMPLETE。  
5. 成功明细持久化 Evidence **不完整**时 → **不得** COMPLETE。  
6. **Queue ACCEPTED、Header COMMITTED、Span CLOSED 均不得代替 Detail WRITTEN。**  
7. Ledger 或 Full Trace TraceBuffer 状态丢失 → R7 fail-closed；L2 禁止 COMPLETE；遵守 `LEDGER_LOST` / UNKNOWN 语义（D2）。  
8. 3-B.1 骨架即便先行，L2 仍禁止 COMPLETE，直至 D12 实施且 3-B.7 Evidence 闭环满足。

---

### D16：丢弃与结果分类

**决策状态：DRAFT**  
**实现状态：分类为架构语义；生产接线未完成**

以下状态**不可混淆**：

| 状态 | 含义 |
| --- | --- |
| **SUCCESS** | 确认持久化成功（含经确认的幂等成功）；粒度见 C2 |
| **DEFINITE_FAILURE** | 确认失败 |
| **NOT_EXECUTED** | 从未进入写路径 |
| **NOT_SAMPLED** | 策略拒绝进入 sample 队列 |
| **SHUTDOWN_DISCARD** | 关闭时丢弃未刷缓冲 |
| **WRITE_UNCERTAIN** | 提交结果不确定 |

强制规则：

1. `NOT_SAMPLED` **不是** `NOT_EXECUTED`。  
2. `NOT_SAMPLED` **不是**成功 Evidence。  
3. `WRITE_UNCERTAIN` **只能**来自经过验证的真实提交不确定路径（PV-2）；**禁止启发式**。  
4. Trace 可关联 → Trace-attributed Drop（如 `QUEUE_DROPPED`）。  
5. 无法关联或 Ledger 拒绝登记 → **Orphan/Aggregate**（C3）；**不得**归属任意 Trace。  
6. Orphan/Aggregate **独立于** Ledger 条目是否存在。

---

## 4. 决策依据与替代方案摘要

- **依据：** Phase 3-B.0 策略设计对比 A/B/C/D；D1「尝试进入 + 不承诺零丢失」；D2 Evidence 纪律；Survey FINAL（L2、禁止启发式、双容器）。  
- **默认选 B：** 对齐 D1/D2，强制可识别丢弃，不引入 MQ。  
- **C 降级：** 仅当产品明确放弃「成功路径 Full Trace COMPLETE」叙事时启用，须另签。  
- **NeverSample：** 保留为 OFF 等价行为与技术债，直至 IMPL。

---

## 5. 状态与证据语义（验收用）

| 断言 | 要求 |
| --- | --- |
| ACCEPTED ⇒ WRITTEN | **假** |
| COMMITTED ⇒ 明细完整 | **假** |
| Span CLOSED ⇒ Detail WRITTEN | **假** |
| NOT_SAMPLED ⇒ 成功 Evidence | **假** |
| writeAll==size ⇒ 某 Trace 全部 Expect 满足 | **假**（仅本批各 detail） |
| L0 COMPLETE ⇒ 可对外发布 | **假**（须过 L2） |
| Ledger 满仍可 Trace Drop | **不保证** → Orphan/Aggregate |
| 开关 OFF ⇒ 可 COMPLETE（缺成功明细） | **假** |

C1～C3 为实施验收硬条件。

---

## 6. 开关与回滚约束

见 D13。回滚到 OFF 后：

- 成功明细不再尝试入队（或等价 NeverSample）；  
- L2 门禁仍禁止误 COMPLETE；  
- 不追溯提升历史 Trace；  
- 内存账本丢失按 `LEDGER_LOST`。

---

## 7. CollectionProfile / L2 门禁

见 D15。成功路径 published COMPLETE 的**最小必要条件**（逻辑与）：

1. D12 策略已实施且 Profile 声明具备成功明细全量尝试能力；  
2. 3-B.7 持久化 Evidence 按 `(traceId, detailId)` 闭环；  
3. 无未解决 DROP / WRITE_FAILED / UNCERTAIN / SPAN_NOT_CLOSED / LEDGER_LOST / CONTEXT_LOST 等（D2）；  
4. L1 Gate 通过 → L2=COMPLETE。

---

## 8. D11 压测依赖（本批只定约束，不执行压测）

1. **容量数值不在本批冻结。**  
2. 队列、暂存、Registry、Ledger、Full Trace TraceBuffer、Writer 须**联合**验证。  
3. 业务线程额外耗时必须**实测**。  
4. 至少覆盖：正常、峰值、突发、队满、DB 不可用、持续积压、Shutdown。  
5. **分开统计：** 入队成功率、明细持久化成功率、Trace 完整率（L2）、丢弃率（分类型）。  
6. **3-B.0-IMPL 前置：** 本 ADR **签收** + **D11 压测结果签收**。

---

## 9. 风险与未决事项

| 项 | 说明 |
| --- | --- |
| 契约债 | 生产 NeverSample 直至 IMPL |
| 容量未知 | D11 / PV-4 开放 |
| Registry 滞留 | F7；C1 设计已澄清，未编码 |
| Sink 忽略 writeAll | 阻塞 Evidence 闭环 → 3-B.7 |
| PV-1～4、PV-R2-1～3 | **全部保持开放** |
| WRITE_UNCERTAIN | PV-2；无白名单前禁止使用 |
| `detail_sampled` 产品误解 | D14；须文档/查询门闸 |
| 开关命名/配置键 | 实施设计待定 |

---

## 10. 依赖与实施边界

```text
3-B.0-ADR（本批 DRAFT）──审阅签收──► 仍不实施
         │
         ▼
3-B.0-PERF（D11 压测）──单独授权──► 报告签收
         │
         ▼
3-B.0-IMPL（策略+开关+C1 等）──单独授权──► 默认仍建议 OFF 直至压测允许
         │
3-B.1（骨架）──可另授；L2 禁 COMPLETE 直至 D12 实施 ∧ 3-B.7
         │
3-B.7（Writer Evidence）──成功路径 L2 COMPLETE 必要闭环
```

**本批 ADR 设计授权 ≠ 上述任一实施授权。**

---

## 11. 评审与签收清单

请确认：

- [ ] D12 Bounded Full Attempt 作为正式策略方向  
- [ ] D13 开关职责、OFF 防误 COMPLETE、推荐默认 OFF + 前置条件  
- [ ] D14 继承 D9，不 overload 完整性，本批不改 Schema  
- [ ] D15 L0/L1/L2 与 COMPLETE 门禁  
- [ ] D16 六类结果不可混淆；Orphan 规则  
- [ ] C1～C3 作为硬约束写入实施验收  
- [ ] D11 压测为 IMPL 前置；本批不压测、不定容  
- [ ] NeverSample vs D1 仍为未修复技术债  
- [ ] 不关闭任何 PV  
- [ ] 签收本 ADR **不等于**授权 PERF/IMPL/3-B.1  

签收后决策状态由人工改为 **ACCEPTED**；实现状态仍为未完成直至 IMPL。

---

## 12. 声明与 STOP

| 项 | 结果 |
| --- | --- |
| 新增文件 | `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_SUCCESS_DETAIL_COLLECTION_ADR.md` |
| 修改 ADR v0.1 | **否**（独立补充，不覆盖已签收 D1～D11） |
| 修改代码/测试/Schema/DB/配置 | **否** |
| NeverSample 行为 | **未改** |
| 压测 / IMPL / 3-B.1 | **未启动** |

### D12～D16 摘要

| ID | 一句话 |
| --- | --- |
| D12 | Bounded Full Attempt；入队≠落库；NeverSample 冲突仍为技术债 |
| D13 | 开关控制尝试入队；OFF 也禁误 COMPLETE；推荐默认 OFF，ON 须 ADR+压测+IMPL |
| D14 | `detail_sampled` 保留历史义，≠完整性；不改 Schema |
| D15 | Profile≠结论；L2 唯一对外权威；多重门禁禁 COMPLETE |
| D16 | 六态分立；UNCERTAIN 禁启发式；Orphan 不挂 Trace |

### 与 D1～D11 兼容性

- **对齐** D1 意图（待 IMPL）、D2 Evidence、D9 字段纪律、D11 压测原则。  
- **不重开** D1～D11 表决。  
- **现存冲突**（NeverSample）诚实保留至实施。

### 后续批次建议

1. 人工评审签收本 ADR 草案。  
2. 单独授权 **3-B.0-PERF**。  
3. 再单独授权 **3-B.0-IMPL**。  
4. 3-B.1 / 3-B.7 按 Survey 依赖另授。

---

**PHASE_3B0_ADR_DRAFT_COMPLETE — AWAITING_REVIEW**

**STOP。** 等待人工评审。不得将本草案视为 SIGNED/ACCEPTED。
