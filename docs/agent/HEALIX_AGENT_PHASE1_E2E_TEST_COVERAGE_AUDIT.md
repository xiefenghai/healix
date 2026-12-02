# Healix Agent Phase 1 · 全链路测试覆盖审计

| 项 | 内容 |
| --- | --- |
| 日期 | **2026-12-02** |
| 范围 | C 端健管助手 Phase 1（1-A Runtime + 1-B B1～B3；B4 CANCELLED） |
| 性质 | **只读审计**；不改业务/测试/配置；不启动生产模型；不写真实业务数据 |
| 问题 | 是否具备「真实用户请求 → 真实业务数据 → 安全回复 → 会话持久化」的完整验证证据？ |

### 状态定义

| 状态 | 含义 |
| --- | --- |
| VERIFIED | 有真实测试证据，且执行成功（以 surefire / 冻结实施记录为准） |
| PARTIAL | 仅部分链路或场景验证 |
| MOCK_ONLY | 仅 Mock / 内存假服务验证 |
| NOT_TESTED | 未发现测试证据 |
| NOT_VERIFIED | 有相关测试或运行环境迹象，但无法确认真实执行或覆盖完整 |

### 执行证据基线

| 来源 | 内容 |
| --- | --- |
| Phase 1-A 冻结 | `HEALIX_AGENT_PHASE1A_IMPLEMENTATION_RECORD.md`：health-agent **172** + AgentSseChannelTest **8** = **180**，0 failure（2026-12-02） |
| Phase 1-A 发布清单 | `HEALIX_AGENT_PHASE1A_RELEASE_ACCEPTANCE_CHECKLIST.md`：C/B 端 E2E 多项 **未验证** |
| 本地 surefire（现存 XML） | `backend/health-agent/target/surefire-reports/`、`health-app/.../AgentSseChannelTest`；含 B1/B2/B3 与 harness 报告，**failures=0** |
| Spring MVC / DB 集成测 | **未发现** `@SpringBootTest`+`MockMvc`/`WebTestClient` 的 C 端助手测试；health-app 仅见运维向 `HealthReportRebuildTask` |

---

## 1. 模块覆盖矩阵

### 1.1 请求入口与身份

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CAssistantController | JWT→accountId/peopleId；禁止 body 指定他人 | — | 生产代码注释/实现 | 无自动化测 | **NOT_TESTED** | 无 MockMvc/安全过滤器集成测 | 优先 `@WebMvcTest`/`MockMvc`：非法 peopleId、未登录 |
| 登录身份解析 | SecurityUtils / JwtFilter | — | — | 无助手专项测 | **NOT_TESTED** | 与助手链路未联测 | 与上合并 |
| 会话创建/恢复 API | createSession / openLatest / listMessages | — | Controller→Facade | 无 HTTP 测 | **NOT_TESTED** | 参数校验边界 | Spring 切片测 + 固定夹具账号 |
| tenant 隔离 | resolveTenantId / 会话归属 | — | Facade 调用链 | 无专项测 | **NOT_TESTED** | 跨 tenant 断言缺失 | 权限专项用例 |

### 1.2 Facade 编排

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| PatientAssistantFacade | ExecutionContext 异常关闭 / MDC | Mockito | `PatientAssistantFacadeSendContextTest` | surefire tests=3, 0 fail | **MOCK_ONLY** | 未跑 Runner/Guard/SSE 全路径 | 保留；另建编排测 |
| PatientAssistantFacade | B3 GROUNDING 降级编排 | Mockito | `AssistantPhaseB3GroundingDegradeTest` | surefire tests=4, 0 fail | **MOCK_ONLY** | Runner/DB/SSE 均为 stub | 见 E4 |
| PatientAssistantFacade | 身份校验 / Session / 消息保存 / 审计 | Mockito 片段 | A8 `AgentPhaseA8SessionRecoveryTest` C 端用例 | surefire tests 含 2 条 C 路径 | **PARTIAL** | 非真实 DB；非 HTTP | 真实会话表集成 |
| PatientAssistantFacade | 完整 send→Runner→Guard→SSE | — | — | 无 | **NOT_TESTED** | 端到端编排 | 有限范围 Spring+Mock LLM |

### 1.3 Agent / LangChain4j

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| LangChain4j 契约 | ToolProvider / 并发 / Listener / PlannerGuard | Unit+本地 Mock HTTP | `contract/LangChain4j*ContractTest` | surefire 合计 24（1-A 冻结）/ 现存 XML 0 fail | **MOCK_ONLY** | **非**真实 DeepSeek/OpenAI | 契约保持；真模型另开闸 |
| A4 Runtime 集成 | 模型路径工具执行、多 tool callId | 内存 + `OpenAiCompatibleMockServer` | `AgentPhaseA4*IntegrationTest` | surefire 0 fail | **MOCK_ONLY** | 非 Patient 业务 Tool+真实数据 | 业务 Tool 夹具 |
| 真实模型 Tool Calling | 生产 ChatModel | — | — | 本轮禁止启动；无自动化证据 | **NOT_TESTED** | 稳定性/费用 | 预发人工/金丝雀 |
| @MemoryId / 多轮 ReAct | 错 MemoryId 拒绝等 | Mock 集成 | A4 / contract | surefire 0 fail | **PARTIAL** | 无长多轮业务会话 | 2～3 轮脚本 |

### 1.4 Runtime / Harness（A0–A8）

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Registry / Policy / Invoker / Budget / Dedupe | 强制语义 | Unit | `AgentTool*`、`AgentPhaseA5*` 等 | 1-A 冻结 + surefire 0 fail | **VERIFIED**（组件级） | ≠ 真实应用集成 | 保持回归门禁 |
| Lifecycle / CLIENT_GONE / SSE_TIMEOUT / 异常分类 | 上下文与 abort | Unit + Mockito | `AgentPhaseA6*`、`A7*`、`A8*` | surefire 0 fail | **VERIFIED**（组件级） | 未绑真实 HTTP 断开 | HTTP 断流专项 |
| 日志脱敏 | LlmClient | Unit | `LlmClientLogSafetyTest` | surefire tests=4, 0 fail | **VERIFIED**（组件级） | 部署抽检未验证 | 预发抽检（1-A 清单 D-06） |
| Runtime ↔ Facade/DB | 同进程真实装配 | — | — | 无 Spring Boot 测 | **NOT_TESTED** | 组件绿 ≠ 应用绿 | `@SpringBootTest` 切片 |

### 1.5 Tools / Domain / Database

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| PatientAssistantTools contribution | 成功才 register | Mockito | `PatientAssistantToolsContributionTest` | surefire tests=5, 0 fail | **MOCK_ONLY** | Domain/SQL 未执行 | Tool+内存 Mapper 或 Testcontainers |
| B1 目标事实 | fillGoalsFacts | Unit | `AssistantPhaseB1GoalFactsTest` | surefire 11/0 | **VERIFIED**（纯函数） | 无 DB 方案 JSON | 见 B1 验收记录 |
| B2 进度事实 | append + calculator + selector | Unit | `AssistantPhaseB2GoalProgressTest` 等 | surefire 14+13+14 / 0 | **VERIFIED**（纯函数/内存候选） | **无** VitalRecord Mapper SQL 测（B2 债） | Mapper `@MybatisTest` 或 Testcontainers |
| B3 贡献/主题 | GroundingFallback / TurnContext | Unit | `GroundingFallbackFactsTest` 等 | surefire 15+7 / 0 | **VERIFIED**（纯函数） | 未接真实 Tool 输出 | 编排测复用夹具 |
| tenant/people 数据隔离（SQL） | Mapper WHERE | — | — | 无助手专项 | **NOT_TESTED** | 越权读风险未测 | P0 优先 |
| 大数据量无 LIMIT | B2 债 | — | — | 无 | **NOT_TESTED** | 内存风险 | 观察/LIMIT |

### 1.6 FactSheet / EvidenceFact / Contribution

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Slice / factId / B1·B2 | 生成与边界 | Unit | B1/B2 测试 | surefire 0 fail | **VERIFIED** | 真实 merge 全切片 | 可选 |
| I1–I5 / 多 call 隔离 | register 不变量 | Unit | `PatientAssistantTurnContextContributionTest`、GroundingFallback | surefire 0 fail | **VERIFIED** | 真实 Invoker DEDUPED E2E（B3 债） | 补 DEDUPED |
| merge 后无 contribution | 残留 FactSheet | 文档债 | B3 §4 | — | **NOT_TESTED**（行为债） | 白名单副作用 | 设计用例 |

### 1.7 ReplyGuard / 安全

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 短语 / 禁用表达 | 局部 | Unit | `AssistantReplyGuardPhraseTest` | surefire 4/0 | **PARTIAL** | 非完整数字接地矩阵 | 扩展数值夹具 |
| GROUNDING_FAIL→B3 | Facade 降级 | Mockito | `AssistantPhaseB3GroundingDegradeTest` | surefire 4/0 | **MOCK_ONLY** | 非真实模型输出 | 固定「脏数字」夹具打通 SSE |
| ALWAYS_OK / 0%·100% | 已知债 | — | B3 架构 §6.3 | — | **NOT_TESTED**（风险债） | 可能放行无事实数字 | 单独风险用例 |
| 非 GROUNDING 异常分类 | 文档+部分 harness | Unit/Mockito | A6 / B3 范围外 | 部分 | **PARTIAL** | 业务 Tool 失败全表 | E7 |

### 1.8 SSE / 会话持久化 / 历史

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| SseChannel closeReason / bind | Unit | `AgentSseChannelTest` | surefire 8/0 | **VERIFIED**（通道语义） | 非真实 HTTP SSE | OkHttp SSE 客户端测 |
| CLIENT_GONE 后会话找回 | Mockito | `AgentPhaseA8SessionRecoveryTest` | surefire 5/0 | **MOCK_ONLY** | 非真实会话存储 | DB 集成 |
| HTTP SSE progress/replace/done/error | — | — | 无 | **NOT_TESTED** | 全链路无证据 | 最小 HTTP E2E |
| 历史消息状态映射（含 B3 safety） | 前端映射存在 | 生产 `assistant-api.ts` | 无自动化 | **NOT_TESTED** | FALLBACK/SAFE_REPLY UI | 前端用例或契约测 |

### 1.9 前端链路（C 端）

| 模块 | 场景 | 测试类型 | 测试位置 | 执行证据 | 当前状态 | 缺口 | 后续建议 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| assistant-api / ChatView SSE | 提问与消费 | 实现存在 | `frontend-user/src/shared/assistant/*` | **无** `*.spec.ts` / vitest / playwright | **NOT_TESTED** | 断网、重提、刷新恢复 | 先契约测 SSE 事件；UI 可暂缓 |
| package.json | 测试脚本 | — | 仅 `dev/build/check:words` | — | **NOT_TESTED** | 无前端测试基建 | 按需引入 |

---

## 2. 端到端业务场景 E1–E9

| 场景 | 期望摘要 | 现有证据 | 状态 | 说明 |
| --- | --- | --- | --- | --- |
| **E1** 正常健康数据问答 | 身份→Tool→事实→Guard→SSE→落库→可恢复 | 组件/Mock 分散；无 HTTP+DB+模型 | **NOT_TESTED**（整链） | 1-A 清单 C-E2E 亦未验证 |
| **E2** 减重目标进度 | B1+B2 协同 | B1/B2 **单元** VERIFIED；无真实体重行 | **PARTIAL** | 缺 Mapper/会话链 |
| **E3** 无有效体重 | 非 0；missing | B2 单测 `missingCurrent_writesMissingNotZero` 等 | **PARTIAL** | 缺 SQL 边界 |
| **E4** 数字不接地 | B3 降级 | Facade Mockito + Grounding 单测 | **MOCK_ONLY** | 缺真实 SSE 终态 |
| **E5** 复合主题 | UNKNOWN→P13 | `GroundingFallbackFactsTest` 复合用例 | **PARTIAL** | 缺 Facade+SSE |
| **E6** 权限隔离 | 不泄露他人数据 | 代码：JWT peopleId；**无**自动化越权测 | **NOT_TESTED** | **P0** |
| **E7** 工具失败 | 不误标 GROUNDING_FAIL | harness 部分；业务 Tool 不足 | **PARTIAL** | 需业务失败夹具 |
| **E8** SSE 中断 | CLIENT_GONE / TIMEOUT | 通道 Unit + A8 Mockito | **PARTIAL** | 缺真断开 |
| **E9** 历史恢复 | COMPLETED/FAILED/FALLBACK/SAFE_REPLY | A8 Mock 持久化片段；前端 FAILED 通用文案 | **PARTIAL** | B3 新状态历史映射未测 |

---

## 3. 真实测试环境盘点（无密钥/无 PHI）

| # | 问题 | 结论 | 备注 |
| --- | --- | --- | --- |
| 1 | 真实 MySQL？ | **可用迹象**：本机 `3306` **open** | 未验证库名/schema/权限；**未**执行写查询 |
| 2 | 测试账号/就诊人？ | **NOT_VERIFIED** | 仓库无签入的标准测试账号清单 |
| 3 | 启动 Spring Boot？ | **可用迹象**：`8080` 有 Java 监听 | **未**证明即为 healix 当前分支健康助手 |
| 4 | 真实 LLM 配置？ | **PARTIAL**：`application.yml` 支持 env 占位；`application-local.yml` **存在** | 环境变量 `DEEPSEEK_API_KEY`/`OPENAI_API_KEY` 当前 shell **unset**；**不披露**任何密钥值 |
| 5 | 真实 LC4j Tool Calling？ | **配置可能**；自动化测均为 MockServer | 本轮禁止启动生产模型调用 |
| 6 | HTTP 客户端测 SSE？ | **能力上可以**（依赖已有 okhttp-sse）；**无**现成测试 | NOT_TESTED |
| 7 | 前后端联调？ | **可用迹象**：`5173` 有 node；后端 8080 | **无**自动化联调证据 |
| 8 | 外部依赖不稳？ | **是（潜在）** | LLM / Vision / 代理；单测用 Mock 规避 |
| 9 | 隔离数据与清理？ | **NOT_VERIFIED** | 未见助手 E2E 专用 fixture/cleanup |

Docker：`docker ps` 本环境返回非 0，**未**依赖容器清单作就绪证明。

---

## 4. 状态计数（基于本文件矩阵行，不含重复叙述）

按 **§1 矩阵行** + **§2 E1–E9 行** 去重统计主状态（每行一个主状态）：

| 状态 | 约计行数 | 说明 |
| --- | --- | --- |
| VERIFIED | **8** | 主要为 Runtime 组件、B1/B2/B3 纯函数、SseChannel、日志脱敏 |
| PARTIAL | **12** | Facade 片段、多轮、Guard、E2/E3/E5/E7/E8/E9、LLM 配置等 |
| MOCK_ONLY | **8** | Facade/B3 编排、A4/契约 MockServer、Tools Mockito、A8 会话 |
| NOT_TESTED | **14** | Controller/MVC、HTTP SSE、前端、E1 整链、E6、SQL 隔离、Spring 装配等 |
| NOT_VERIFIED | **3** | 测试账号、进程是否为目标应用、数据清理机制 |

> 计数以本审计表行为准；**不允许**把「单元全绿」计为 E2E VERIFIED。

---

## 5. 全链路风险清单

### P0

1. **跨 peopleId / tenant 越权读**：无自动化证据（E6）。  
2. **虚假健康事实进入回复**：ALWAYS_OK 等 Guard 风险债 + 缺真链路接地验证。  

### P1

1. **无 HTTP SSE + 会话落库 + 历史恢复** 的 C 端证据（E1/E8/E9）。  
2. **B2 体重 Mapper/SQL 未测**（签收债）。  
3. **Facade 全编排**仅 Mockito。  
4. **真实模型 Tool Calling** 无自动化。  
5. **前端 SSE/历史**零自动化。  

### P2

1. B3 有界词表外主题、DEDUPED E2E、PLAN 细过滤、事实前缀等签收债。  
2. 无 LIMIT 大数据量。  
3. 发布清单部署项（enforce、client-gone-guard 等）未验证。  

---

## 6. 下一轮测试建议（最小可行顺序）

**优先（授权后实施）：**

1. **P0 权限**：MockMvc/Spring Security——JWT peopleId 与资源归属；非法注入。  
2. **C 端有限 E2E（Mock LLM）**：HTTP SSE；固定 Tool stub 或录制；断言 progress→replace→done；消息表 COMPLETED。  
3. **E4/E5（Mock LLM）**：脏数字 / 复合主题 → B3 状态与文案。  
4. **B2 Mapper**：14 天窗 / 无效单位 / 不写 0（Testcontainers 或专用测库）。  

**可暂缓：**

- 真实收费模型全量回归  
- 前端 Playwright 全套  
- Phase 2 能力  
- B4（已 CANCELLED）  

---

## 7. 总体结论（审计）

**CONDITIONAL READY**

组件级与 1-B 单元证据充分，可先实施**有限范围** E2E（Mock LLM + 测库 + HTTP SSE + 权限）。  
**不具备**「真实用户请求到真实业务数据再到持久化」的完整现成证据；在补齐 P0 权限与最小 HTTP 链路前，不宜宣称 Phase 1 E2E 已就绪。

---

## 8. 关联文档

- `HEALIX_AGENT_PHASE1A_IMPLEMENTATION_RECORD.md`  
- `HEALIX_AGENT_PHASE1A_RELEASE_ACCEPTANCE_CHECKLIST.md`  
- `HEALIX_AGENT_PHASE1B_B1_ACCEPTANCE_RECORD.md`  
- `HEALIX_AGENT_PHASE1B_B2_ACCEPTANCE_RECORD.md`  
- `HEALIX_AGENT_PHASE1B_B3_ACCEPTANCE_RECORD.md`  
- `HEALIX_AGENT_PHASE1_DETAILED_DESIGN.md` v1.2（冻结，未改）  
