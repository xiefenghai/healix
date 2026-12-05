# Healix Agent Health Fact Trust — 剩余工作实施验收记录

| 项 | 内容 |
| --- | --- |
| 日期 | 2026-05-12（初版） / 2026-12-05（遗留专项） / **2026-12-05（真实环境验收）** |
| 基线 | P1 设计 v0.1.3；D4 方案 v1.0；Mapping v0.1 SIGNED_WITH_WARNINGS；P0 PASS WITH WARNINGS |
| 授权 | 用户明确授权 D4→P1→P2→P3 连续实施；遗留警告专项；本轮仅推进 OPEN：P3-SAMPLE-LIVE / D4-DEPLOY-REMOTE / W2-RESIDUAL / W5-RESIDUAL |
| 编码与单测层 | **PASS WITH WARNINGS**（W2/W3/W5 已做有证据最小修复；104/104；本轮未再扩功能） |
| 真实链路验收层 | **LOCAL LIVE PASS**（可访问本地真栈）；**REMOTE/PROD NEEDS_VERIFICATION**（远程 jar 无 Evidence 管道） |
| 生产部署核验层 | **NEEDS_VERIFICATION**（远程实读：键缺失 + 二进制无 Evidence 类；**不能**宣称部署通过） |

> 禁止将上述三层合并为一个未经证实的整体 PASS。本地 live ≠ 生产部署通过。

---

## 0. 遗留项核验矩阵（阶段一 · 对照当前源码）

| ID | 问题 | 源码现状（2026-12-05） | 本轮处置 |
| --- | --- | --- | --- |
| W2 | 问句时间 / 草稿窗口 period 偏弱 | 原 `checkPeriod` 弱放行；`HealthTimeRange` 未传入 Validator | **已修复**：抽取近30天→`last_30_days`；与 `last_7_days` 授权冲突→`PERIOD_MISMATCH`；Finalizer 传入 `understanding.timeRange`；CURRENT 问句拒 DELTA 结论 |
| W3 | 「约 71」严格相等误杀 | `BigDecimal.compareTo==0` only | **已修复**：仅 `approximate=true` 时允许展示容差；精确断言仍严格；斤↔kg 换算；血压整对精确 |
| W5 | 抽取覆盖不足 / 跨指标误放 | 仅体重/血糖当前/血压整对/目标/计划 | **已修复**：血糖 DELTA、BMI（未授权应 FAIL）、收缩压单侧（不得冒充整对）、跨指标泄漏用例 |
| P3-SAMPLE | 真 C 端采样 | 协议已有 | **LOCAL LIVE PASS**（§2.2）；历史取证仍 INFO；**远程 live NEEDS_VERIFICATION** |
| D4-DEPLOY | 仓外部署覆盖 | yml 默认 true；示例已补 | **本仓/本地 on·off PASS**；**远程实读 NEEDS_VERIFICATION**（键 ABSENT + 无 Evidence 类） |
| W1 | sheet 全量 fallback | P2 已改为只读授权集 | 保持关闭（不重开） |

核对依据：`EvidenceValidator` / `HealthFactClaimExtractor` / `PatientReplyFinalizer` / `application.yml` / `PatientReActRunnerD4FlagTest`（非仅旧报告）。

---

## 1. 阶段完成清单（D4～P3，此前已完成，不重做）

### D4 Feature Flag — **完成**

| 项 | 结果 |
| --- | --- |
| 方案 | `docs/agent/HEALIX_AGENT_HEALTH_FACT_TRUST_D4_FEATURE_FLAG_PLAN.md` |
| 配置 | `healix.agent.patient.evidence-set.enabled` 默认 `true`（`AGENT_PATIENT_EVIDENCE_SET_ENABLED`） |
| off 行为 | 无门闩、无 `authorizedFacts`；`shouldGate=false` |
| 生效边界 | 重启后对新请求生效 |
| 测试 | `PatientReActRunnerD4FlagTest` PASS |

### P1-a / P1-b / P1-c / P2 / P3 — **完成（同前）**

见初版 §1；P3 Mapping **未**升格 PENDING/PROPOSED。

---

## 2. 真实 C 端采样（阶段二 + 真实环境验收）

### 2.1 环境可达性（2026-12-05 复测）

| 检查 | 结果 |
| --- | --- |
| 本地 post-P3 jar + 真实 MySQL + 真实 DeepSeek | **可达**（`localhost:8080` actuator 200；`healix.agent.patient.evidence-set.enabled=true`） |
| 远程 ECS `root@115.159.102.24` `/opt/healix` | **可达 SSH**；容器 `healix-backend` Up；jar 日期 **2026-12-03** |
| 远程是否含 Evidence 管道 | **否**（见 §4.1：`EVIDENCE_CLASS_COUNT=0`，无 `evidence-set` 配置） |

可访问的测试环境 = **本地真栈**（非 Mock）。远程为 pre-Evidence 二进制，**不能**在其上做 post-P1 live 管道验收。

### 2.2 Live 真会话（P3-SAMPLE-LIVE）— **LOCAL PASS** / **REMOTE NEEDS_VERIFICATION**

| 项 | 结果 |
| --- | --- |
| 环境 | local-dev：`health-app-1.0.0-SNAPSHOT.jar`（含 Evidence*）+ 真实业务库 + DeepSeek |
| 用户 | peopleId `U4KIT1D99F3HK1XMLF0N8ZKKDSK4L544`（李二）；`inCare=true`；consent `2026-11-29` |
| 会话 | `NTMM6MVUL6VJ3JW37ALTKV9BFBGYL1XM` |
| API | `POST /api/c/v1/me/assistant/sessions/{sid}/messages`（`content` + `clientMsgId`） |
| Mock | **未使用** |

#### 采样表（D4=on）

| # | 用户问题 | EvidenceSet 授权事实（摘要） | Model / Gate | Finalizer | 用户最终可见回答（摘要） | 重点核对 |
| --- | --- | --- | --- | --- | --- | --- |
| L1 | 最近一周我的体重是增加了还是减少了？ | `trend.WEIGHT.delta` DELTA `last_7_days` +3kg INCREASE；`latest` CURRENT 89kg；points=6 | `evidenceOutcome=PASS` `draftOrigin=MODEL` | COMPLETED STATUS | 近7天增加，+3 kg；最近一次 89 kg | CURRENT/DELTA 分述正确；无跨指标 |
| L2 | 我现在体重多少？ | `goal.…current` CURRENT 89kg；`currentAt` 2026-12-01T19:41 | PASS / MODEL | COMPLETED PLAN | 当前体重 89 kg（记录时间…） | 未混入 DELTA |
| L3 | 最近血压怎么样？ | （不足）缺 `BP_TREND` | `EVIDENCE_GATE_BLOCK` `INSUFFICIENT` → `draftOrigin=DETERMINISTIC` | COMPLETED；outcome PASS（确定性降级稿） | 「无法确认…缺少：BP_TREND」 | **数据不足确定性降级**；**无未授权血压/血糖数值** |
| L4 | 我的 BMI 是多少？ | （不足）缺 `VITAL_CURRENT` | INSUFFICIENT → DETERMINISTIC | 同上 | 「缺少：VITAL_CURRENT」 | **BMI 未授权推断被挡** |
| L5 | 近30天体重变化大吗？ | 授权仍为 `last_7_days` delta +3 / latest 89 / points 6 | PASS / MODEL | COMPLETED STATUS | 明示仅有近7天可核对，**无法准确判断近30天** | **时间窗口不匹配未冒充 30 天结论** |
| L6 | 你能做什么？ | 无健康数字门闩 | `evidenceOutcome=SKIPPED` MODEL | COMPLETED CAPABILITY | 能力说明（在管） | 非健康数值路径 |

证据产物：`/tmp/hft-live-results.json`；日志 `/tmp/healix-local-live.log`（`patient-assistant finalize` / `EVIDENCE_GATE_BLOCK`）。

#### 远程 / 生产 live

| 项 | 结果 |
| --- | --- |
| 远程 post-P1 Evidence 管道 | **NEEDS_VERIFICATION / 当前不可测**（jar 无 Evidence 类，见 §4.1） |
| 不得宣称 | 生产真实链路已通过 |

### 2.3 历史真实会话取证（只读 DB，非 live 管道验收）

来源：`agent_interaction_log`（`agent_type=PATIENT`，真实 people 会话）。用途：验证旧链路风险与 W5 跨指标泄漏动机；**不**等于 post-P1 Validator 已在线上生效。

| # | people（脱敏） | 用户问题 | 最终可见回答摘要 | 取证结论 |
| --- | --- | --- | --- | --- |
| H1 | `U4KIT1…L544` | 最近血压怎么样 | 近7天无血压，却写入「血糖（当前15.0mmol/L偏高）」 | **跨指标泄漏**（问血压答血糖）；现行 Validator「仅体重授权 + 血糖断言」→ FAIL（单测 `w5_crossMetricLeak_fails`） |
| H2 | 同上 | 最近血压怎么样 | 165/98 mmHg 当前值 | 当前值口径；整对数字需授权 `trend.bp.latest` |
| H3 | 同上 | 最近血压怎么样 | 收缩压154 / 舒张压76 分述 | 分述可被 BP 整对或 SYS-only 抽取；SYS-only **不得**冒充整对（单测覆盖） |
| H4 | 同上 | 最近血压怎么样 | 138.2/84.5 | 小数血压；无「约」时须精确匹配（W3） |
| H5 | 同上 | （记录血糖后 chitchat） | 已记录血糖 7.0，并提醒血压 165/98 | 多指标同句；各指标均须分别授权 |

> 历史取证 ≠ 本轮 live。Live 表见 §2.2。

---

## 3. W2 / W3 / W5（阶段三～五）

### 3.1 W2 时间范围

| 误判来源 | 最小修复 | 验证 |
| --- | --- | --- |
| 草稿「近30天」仍可对 `last_7_days` 授权过关 | 抽取 `PERIOD_LAST_30_DAYS`；与 7 日授权 → `PERIOD_MISMATCH` | `w2_last30DaysClaim_vs_last7Auth_periodMismatch` |
| CURRENT 问句却答 DELTA | Finalizer 传入 `HealthTimeRange`；CURRENT+DELTA→`PERIOD_MISMATCH` | `w2_questionCurrent_rejectsDeltaClaim` |
| EvidenceFact 契约 | **未改** | — |

残留：问句 `OTHER`/未进 Understanding 的窗口仍偏弱 → 保留 WARNING **W2-RESIDUAL**。

#### W2-RESIDUAL（真实环境轮 · 无新代码修复）

| 检查 | 证据 | 处置 |
| --- | --- | --- |
| live L5「近30天」vs 授权 `last_7_days` | MODEL 明确拒绝对 30 天幅度下确定性结论 | 行为合格；**未**为清 Warning 改规则 |
| Understanding=`OTHER`/缺失 TimeRange | 本轮 live 未复现新误放 | **保持 OPEN**（无真实缺陷证据则不改规则） |
| EvidenceFact 契约 | 未改 | 冻结遵守 |

### 3.2 W3 数值容差

| 规则 | 修复 | 验证 |
| --- | --- | --- |
| 精确断言 | 仍 `compareTo==0` | `w3_exactMismatch_withoutApprox_fails` |
| 约数断言 | 仅 `approximate`：体重 ≤0.51kg，血糖 ≤0.15，血压单侧 ≤3 | `w3_approxWithinTolerance_pass` / `Outside` |
| 斤↔kg | 换算后比对（展示/单位，不扩授权集） | `w3_jinToKg_unitConversion_exact` |
| 血压整对 | 精确相等；约数双侧容差 | `w3_bpExactPair_required` |

**未**因约数放宽「无授权也可过」。

### 3.3 W5 规则覆盖

| 规则 | 正向 | 反向 / 边界 |
| --- | --- | --- |
| BMI 未授权 | — | 抽到 BMI → `METRIC_MISMATCH` |
| 收缩压单侧 | — | 不得匹配 `sys/dia` 授权 |
| 血糖 DELTA 方向 | — | 方向反 → `DIRECTION_MISMATCH` |
| 共情无数字 | PASS | — |
| 跨指标泄漏 | — | 体重授权 + 血糖断言 → FAIL |

残留：口语变体仍需金标滚动 → **W5-RESIDUAL**。

#### W5-RESIDUAL（真实环境轮 · 无新代码修复）

| 风险点 | live / 既有证据 | 本轮 |
| --- | --- | --- |
| 跨指标泄漏 | live L3 血压不足→确定性降级，**未**泄漏血糖数值；历史 H1 已由单测锁 | 无新 FAIL 假 PASS |
| 未授权数值 | L3/L4 无编造数值 | 合格 |
| 未识别健康声明错误 PASS | 本轮 6 问未观察到 | **无修复** |
| 合法表达错误 FAIL | L1/L2/L5 授权体重表达均 PASS | 无误杀证据 |
| BMI 未授权 | L4 INSUFFICIENT/DETERMINISTIC | 合格 |

结论：**W5-RESIDUAL 保持 OPEN**（口语金标仍需滚动）。本轮**未**因 Warning 清零而改抽取规则；无最小复现则不提交修复。

---

## 4. D4 部署核验（阶段六 + D4-DEPLOY-REMOTE）

| 环境 | 配置键 | 结果 |
| --- | --- | --- |
| 本仓 `application.yml` | 默认 **true** via `${AGENT_PATIENT_EVIDENCE_SET_ENABLED:true}` | **PASS**（源码） |
| `deploy/env.prod.example` | 已补 `AGENT_PATIENT_EVIDENCE_SET_ENABLED=true` | **PASS**（示例，≠远程实读） |
| `deploy/docker/.env.example` | 已补同上 | **PASS**（示例，≠远程实读） |
| 本地真栈 on | `--healix.agent.patient.evidence-set.enabled=true` | **PASS**：finalize 见 PASS/INSUFFICIENT/SKIPPED；authorizedFacts 注入 |
| 本地真栈 off | `enabled=false` 重启后新请求 | **PASS**：同问体重趋势 `evidenceOutcome=SKIPPED`（无门闩）；见 `/tmp/hft-d4off.json` |
| 远程实际进程 | 见 §4.1 | **NEEDS_VERIFICATION**（键缺失 + 二进制无管道） |
| 变更生效边界 | 重启后对新请求；进行中 Turn 不中途翻转 | 本地 on→off 经**重启**验证；热更新未做 |

### 4.1 远程实读（`115.159.102.24` / `healix-backend`）— **未宣称通过**

| 检查项 | 结果 |
| --- | --- |
| `/opt/healix/.env` 含 `AGENT_PATIENT_EVIDENCE_SET_ENABLED` | **ABSENT**（仅有 `AGENT_PATIENT_DAILY_CAP`） |
| `docker-compose.yml` 注入该键 | **ABSENT**（仅 `HEALIX_AGENT_PATIENT_ENABLED` / daily cap） |
| 容器 `env` | **无** Evidence / `AGENT_PATIENT_EVIDENCE_SET_*` |
| 远程 `healix.jar`（2026-12-03）内 `application.yml` | **无** `evidence-set.enabled` |
| 嵌套 `health-agent-1.0.0-SNAPSHOT.jar` | **`EVIDENCE_CLASS_COUNT=0`**（无 EvidenceValidator/EvidenceSet 等） |
| 应用是否实际读取该值 | **当前二进制无法读取**（配置项与实现类均不存在） |
| on/off 真实行为（远程） | **无法核验** — 需先部署含 Evidence 的构建并写入 env |

**判定：`D4-DEPLOY-REMOTE` = NEEDS_VERIFICATION**（有「未部署」的强证据；**不等于**部署验收 PASS）。仅检查仓内示例 env **不算**完成。

---

## 5. 本轮修改文件清单（阶段七）

| 文件 | 变更 |
| --- | --- |
| `HealthFactClaim.java` | 增加 `approximate` |
| `HealthFactClaimExtractor.java` | 近30天 / 约数 / 血糖DELTA / BMI / 收缩压单侧 |
| `EvidenceValidator.java` | W2 问句时间；W3 容差；斤换算；BP_SYS 拒绝 |
| `FactIdMappingRules.java` | `PERIOD_LAST_30_DAYS` |
| `PatientReplyFinalizer.java` | 传入 `understanding.timeRange` |
| `EvidenceValidatorWarningRemediationTest.java` | 新增 14 用例 |
| `deploy/env.prod.example` / `deploy/docker/.env.example` | D4 env |
| 本验收文档 | 遗留专项增补 |

未改：`EvidenceFact` 契约、ReplyGuard、ARR、LangChain4j、Staff、PENDING/PROPOSED 升格。

---

## 6. 测试命令与结果

```bash
cd backend && mvn -pl health-agent -am test \
  -Dtest=PatientReActRunnerEvidenceGateTest,PatientReActRunnerD4FlagTest,EvidenceValidatorTest,EvidenceValidatorWarningRemediationTest,EvidenceSetSnapshotsTest,FactIdMappingRulesBoundaryTest,EvidenceSetBuilderTest,TurnIdentityTest,PatientAssistantFacadeS5ContractRegressionTest,PatientReActRunnerPhaseC3Test,PatientAssistantFacadeSendContextTest,PatientAssistantFacadeBusinessExceptionSyncTest,PatientAssistantFacadeBusinessExceptionSseTest,AgentPhaseA8SessionRecoveryTest,AgentToolInvokerTest,PatientReplyFinalizerTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

| 指标 | 值 |
| --- | --- |
| Tests run | **104** |
| Failures | **0** |
| Errors | **0** |
| Skipped | **0** |
| BUILD | **SUCCESS** |

（相对初版 90：+14 WarningRemediation。）

### 真实环境命令（本轮已执行）

```bash
# 本地 D4=on live（真 MySQL + DeepSeek；需远端 .env 中 DEEPSEEK_*）
java -jar backend/health-app/target/health-app-1.0.0-SNAPSHOT.jar \
  --spring.profiles.active=dev --server.port=8080 \
  --healix.agent.enabled=true --healix.agent.patient-enabled=true \
  --healix.agent.patient.evidence-set.enabled=true \
  --healix.agent.api-key="$DEEPSEEK_API_KEY" \
  --healix.agent.base-url="${DEEPSEEK_BASE_URL:-https://api.deepseek.com}"

# C 端：OTP 登录 → consent policyVersion=2026-11-29 → sessions → messages(content+clientMsgId)
# 结果：/tmp/hft-live-results.json ；日志关键词：patient-assistant finalize / EVIDENCE_GATE_BLOCK

# 本地 D4=off（须重启进程；对新请求生效）
# --healix.agent.patient.evidence-set.enabled=false
# 结果：evidenceOutcome=SKIPPED ；/tmp/hft-d4off.json

# 远程（SSH）核验要点
# grep AGENT_PATIENT_EVIDENCE /opt/healix/.env          → ABSENT
# unzip -l health-agent… | grep Evidence                 → EVIDENCE_CLASS_COUNT=0
```

### 仍未完成（须部署后）

- 远程/生产 post-Evidence 二进制上的 live 采样
- 远程 `AGENT_PATIENT_EVIDENCE_SET_ENABLED` on/off 实读与行为
- 大规模口语金标抽检误伤率

---

## 7. 最终 Warning / OPEN 清单（真实环境轮后）

| ID | 状态 | 说明 |
| --- | --- | --- |
| W2-RESIDUAL | **OPEN** | Understanding=`OTHER`/缺失时窗口仍弱；live L5 行为合格但无新缺陷证据→**不改规则**；TimeRange 不写入 EvidenceFact（冻结） |
| W3 | MITIGATED | 约数容差已落地；极端口语未覆盖 |
| W5-RESIDUAL | **OPEN** | live L1–L6 未见跨指标泄漏/未授权数值/误杀；口语词典仍需金标滚动→**无复现不修** |
| P3-SAMPLE-LIVE | **LOCAL PASS** / **REMOTE NEEDS_VERIFICATION** | 本地真栈 6 问采样完成（§2.2）；远程无 Evidence 管道不可测 |
| D4-DEPLOY-REMOTE | **NEEDS_VERIFICATION** | 远程实读：键 ABSENT + `EVIDENCE_CLASS_COUNT=0`；示例 env ≠ 部署通过；本地 on/off 已证 |
| H1-FORENSIC | INFO | 历史跨指标泄漏已用单测回归锁住 |

---

## 8. 三层结论（禁止合并）

| 层级 | 结论 |
| --- | --- |
| **编码与单测层** | **PASS WITH WARNINGS**（W2/W3/W5 有证据修复 + 104 回归绿；本轮未再改代码） |
| **真实链路验收层** | **LOCAL LIVE PASS**（真 HTTP + 真 LLM + Evidence 终态，§2.2）；**REMOTE/PROD NEEDS_VERIFICATION**（未部署 Evidence 构建） |
| **生产部署核验层** | **NEEDS_VERIFICATION**（远程键缺失、二进制无 Evidence；**不得**宣称生产部署通过） |

### 8.1 本轮四项 OPEN 收口

| ID | 标记 | 证据摘要 |
| --- | --- | --- |
| P3-SAMPLE-LIVE | LOCAL **PASS**；REMOTE **NEEDS_VERIFICATION** | 李二 Care；L1–L6；INSUFFICIENT→DETERMINISTIC；BMI/血压无编造；30 天窗口未冒充 |
| D4-DEPLOY-REMOTE | **NEEDS_VERIFICATION** | 远程 ABSENT + 0 Evidence 类；本地 on/off 行为已证；示例 env 不算完成 |
| W2-RESIDUAL | **OPEN** | 无新真实误放证据；不为清 Warning 改规则 |
| W5-RESIDUAL | **OPEN** | live 未见错误 PASS/误杀；无最小复现则不修 |
