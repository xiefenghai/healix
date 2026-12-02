# Healix C 端 AI 健康管理助手 · 技术方案

| 项 | 内容 |
|---|---|
| 版本 | **v0.1.1**（v0.1 审计稿 + 评审定案；仍未实施业务代码） |
| 日期 | 2026-11-29（定案同日） |
| 状态 | **一期边界已定案**（见 §0）。本文仍只描述方案，不改业务代码 |
| 读者 | C 端 / 后端 / 医疗与产品评审 |
| 依据 | 当前仓库代码、`docs/Healix-整体技术实现方案.md`、`docs/PRD-C端首页双态重构.md`、`docs/C端健康管家-升级方案.md`；§0 覆盖原文「待确认」中已拍板项 |

阅读约定：

- **现状**：仓库里已经落地、本文核对过的行为。
- **目标**：建议后续按此实现的设计。
- **待新增**：今天不存在，需要新做。
- **待确认**：规则还不能由研发擅自定死。
- **已定案**：§0 表格优先于后文同题的「待确认 / 默认」表述；冲突时以 §0 为准。

本文不把 AI 助手当成从零项目。所有复用点都指向现有类、接口和表。

---

## 0. 评审定案（v0.1.1）

来源：2026-11-29 对本文的 grill 评审；选项均为推荐项，已口头确认。

### 0.1 一期交付形态

| 项 | 定案 |
|---|---|
| 一期范围 | `/assistant` 首页 + `/assistant/chat` **真流式有据对话**；平台级洞察 **Job 后置** |
| 首页「今日建议」 | 打开首页时 **同步**跑轻量规则（≤3 条，可落库）；与日后 Job 共用计算；模型关闭时仍展示规则/模板 |
| 助手名称 | **健康助手** |
| 主入口 | `/home` 增加「健康助手」入口；**不改底栏五项** |
| 深链 | `/ai`、`/agent`、`/discover` **改 redirect 到 `/assistant`** |
| 沟通页 Free 假 AI | **保留**本地占位回复，并加横幅引导去 `/assistant`；不在 `/chat` 内接真模型 |

### 0.2 Free / Care

| 项 | 定案 |
|---|---|
| Free 能否用助手 | **能对话**；方案 / 目标 / 健管师相关切片恒为 `EMPTY` / `SKIPPED`，话术诚实说明没有生效方案或目标 |
| 快捷提问 | 五个入口 Free/Care 都展示；点 GOAL 等无数据主题仍发送用户消息，由助手说明缺失 |
| Care 转人工 | 走现有 `POST .../care-chat/contact` → `/chat`；**不**附带 AI 原文、不自动写入 `care_chat_message` |

### 0.3 安全、通知、合规

| 项 | 定案 |
|---|---|
| 急症词表 / 危急值 P0 | **一期不上**；不自造临床词表 |
| 输入拦截（一期必做） | 停药 / 换药 / 调量、索取诊断句式 → 固定拒绝，不调模型 |
| 参考范围 | H/L 最高 **P1**，文案「高于/低于参考范围…」，不写诊断、不写「危急」 |
| 洞察 / 建议触达 | **纯端内**；不写 `notify_message`；不注入 `care_chat` |
| 数字接地失败 | 整轮助手消息 **FAILED**，不展示半截「像成功」的正文；可用同一 `clientMsgId` 重试 |
| SSE 断流 | 同 FAILED；半截不当最终医疗建议展示 |
| `pendingDoctorConfirm` 话术 | 「目标还在确认中，先按监测/打卡任务执行」；**不提「医生」、不透露拟定靶**（读 C 端已 strip 的 DTO） |
| 同意 | 首次进入 `/assistant` **弹一次**「将用你的指标与方案作答」；同意后再调模型；审计记 `policyVersion` |

### 0.4 配额与旧系统

| 项 | 定案 |
|---|---|
| 新助手配额 | `healix.agent.patient-daily-cap`，按 **accountId**、上海自然日，默认 **20**；与租户月配额独立 |
| 旧 `/api/c/v1/agent/chat` + 确认卡 | **行为与入组门槛保持不动**；新助手不接写入类确认卡 |

### 0.5 会话与趋势

| 项 | 定案 |
|---|---|
| 会话 | 每就诊人可多会话；默认复用最近 `ACTIVE`；可新开；同 people 下 `ACTIVE` 超过 **50** 时自动 `ARCHIVE` 最旧 |
| 趋势窗 | 近 **7** 天（上海日历）；不足 2 点不画方向 |
| 陈旧 | 最近一条观测早于 **14** 天 → 标「较早的记录」，不称「近期变化」 |

### 0.6 一期明确不做（相对原文的砍/延后）

- 平台洞察定时 Job（计算函数可先做，批跑后置）
- 洞察/建议写入 notify 或 care_chat
- 急症词表、危急值 P0、「自动判定危险并推动就医」流程
- 对话内记指标 / 打卡 / 接确认卡写入
- 改底栏；把 `ChatHubView` 改成真 AI 首页
- 改旧 Agent「必须有 `people.tenant_id`」门槛
- `AssistantNarrativeService` 洞察润色（默认关，一期不做）

### 0.7 与后文冲突时

后文章节若仍写「不要改 `/ai` redirect」「无租户只用模板且无日限额」「入口等产品再定」等，**以本节为准**。§23.2 / §23.3 分别列出已定案与仍待确认/延后项。

---

## 1. 项目背景与建设目标

Healix 是「个人健康管理 + 机构健管服务」平台。C 端面向患者和家属，一个账号下可以有多张就诊人卡片（本人、父母、配偶、子女）。B 端面向机构和健管师，负责方案、目标、随访和人工沟通。

C 端没有租户选择入口。当前就诊人写在 C 端 JWT 的 `patientId` 里，切换卡片会换发 Token。健康数据、方案、目标和后续 AI 内容都必须绑这一个 `people_id`。

产品要的 AI 健康管理助手不是再做一个聊天窗，而是围绕**当前就诊人**的个人健康管理助手，包含两类能力：

1. **主动服务**：用真实健康数据、目标和已发布方案发现变化，生成洞察和今日建议。
2. **主动提问**：用户用自然语言提问时，回答必须引用该就诊人的真实数据，缺数据就说明不足。

AI 是辅助，不替代健管师和医生，不改已发布方案，不改医生确认状态。

### 1.1 建设目标

| 目标 | 说明 |
|---|---|
| 就诊人隔离 | 会话、消息、洞察、建议、上下文全部按 `people_id` 隔离，并由账号—卡片关系鉴权 |
| 有据回答 | 指标、趋势、方案执行率由后端计算；模型只解释这些事实 |
| 双态真实 | Free（未入组）和 Care（已入组）由 `membership/status.inCare` 驱动 |
| 与人工沟通分离 | AI 会话不写入 `care_chat_*`，也不复用 `ChatHubView` 的人工会话 |
| 贴合现有单体 | 放在现有 Modulith 内分层，不新起微服务 |
| 可降级 | 模型关闭时仍能展示规则算出的事实和模板文案 |

### 1.2 明确不做（本方案范围内）

- 不把 `ChatHubView` 改成 AI 首页，不改底栏五个入口。
- 不把 AI 对话写入健管师会话。
- 不让模型直接 publish / 改写 `care_plan_version`。
- 不在助手里直接记指标、打卡、改药。现有确认卡能力保留在旧接口，新助手前几期只读。是否以后接回确认卡，见第 23 章。
- 不新建第二套体征、饮食、运动、睡眠、方案存储。

---

## 2. 当前项目架构审计结果

### 2.1 仓库与运行时

| 路径 | 现状 |
|---|---|
| `backend/health-common` | JWT 无关的通用模型、`ApiResult`、`IntentType`、`HealthConstants` |
| `backend/health-core` | 领域服务与 MyBatis。患者、指标、方案、沟通、定时任务都在这里 |
| `backend/health-agent` | 大模型、B 端驾驶舱 Agent、C 端旧助手 `HealthAgentService` |
| `backend/health-app` | Boot 入口，Controller 前缀 `/api/c|b|ops/v1`，`schema.sql` + `SchemaEnsureRunner` |
| `frontend-user` | C 端 H5：Vue 3、Vue Router、Vant 4、Vite。无 Pinia |
| `frontend-admin` | B / Ops |

技术栈现状：Java 21、Spring Boot 3.3、MyBatis、JWT（`aud=c|b|ops`）、LangChain4j + DeepSeek、Redis、MySQL 8。

响应包装一律为 `ApiResult`：`{ code, message, data }`，成功 `code=0`。

表结构约定：`pk_id` 自增物理主键，`id` VARCHAR(32) 雪花业务主键，`is_deleted` + `gmt_deleted` 逻辑删除，时间字段 `gmt_created` / `gmt_modified`。外联用对方业务 `id`。

没有 Flyway。新表应同时写入 `backend/health-app/src/main/resources/schema.sql`，并按现有 `SchemaEnsureRunner` 的 `CREATE TABLE IF NOT EXISTS` 方式保障已有库。

模块依赖：`health-app` → `health-agent` → `health-core` → `health-common`。`health-core` 不能反向依赖 `health-agent`。因此确定性规则和持久化放 core，模型调用放 agent。

### 2.2 C 端页面与路由（现状）

路由文件：`frontend-user/src/router/index.ts`。

底栏在 `frontend-user/src/App.vue`，五项为：首页 `/home`、沟通 `/chat`、记录 `+` → `/record-hub`、健康 `/health`、我的 `/me`。

与本方案直接相关的现状：

| 路由 | 现状 | 和 AI 助手的关系 |
|---|---|---|
| `/home` | `HomeView.vue`，按 `inCare` 分 Free / Care | 已有方案、目标进度、健管师卡片、记录入口。不是 AI 首页 |
| `/chat` | `ChatHubView.vue` | Care：人工沟通。Free：浏览器内存里的假 AI |
| `/ai`、`/agent`、`/discover` | 全部 `redirect: '/chat'`（现状） | **定案目标**：redirect → `/assistant` |
| `/care-chat/:threadId` | 重定向回 `/chat?threadId=` | 旧深链 |
| `/health`、`/health-data` | 同一 `HealthDataHubView.vue` | 指标、检验、检查的正式查询页 |
| `/care-plan` | `CarePlanView.vue` | 已发布方案、今日任务、运动、饮食 |
| `/patient-cards` | `PatientCardsView.vue` | 切换就诊人并换 Token |

`PatientCapsuleBar.vue` 只展示当前姓名、在管/自用徽章和通知入口，本身不切换就诊人。切换发生在就诊人卡片页：`POST /api/c/v1/patient-cards/{cardId}/select`。

### 2.3 认证与当前就诊人（现状）

| 类 / 文件 | 作用 |
|---|---|
| `JwtTokenProvider.createPatientToken` | claims：`sub=accountId`，`aud=c`，可选 `patientId`、`activePatientCardId`、`homeTenantId` |
| `SecurityUtils.requirePatientId()` | 无 `patientId` 则 400「请先添加或选择就诊人」 |
| `SecurityUtils.requireTenantId()` | JWT 无家庭租户则 400。很多 C 接口都调用它 |
| `PatientCardService.requireOwnedCard` | 卡片必须属于当前 `accountId` |
| `CareChatFacade.contactCareTeam` | 再用 `account_patient` 核对 account 与 people，失败 403 |
| `frontend-user/src/shared/patient-context.ts` | 前端从 JWT 读 `patientId`；`ensureActivePeople` 先 select 再继续 |
| `frontend-user/src/shared/patient-store.ts` | 轻量 store：`peopleId`、`name`、`gender`、`inCare`。切换后必须 `refresh()` |

登录时若账号已有卡片，Token 带第一张卡的 `peopleId`。注册成功时 `patientId` 为空。

家庭租户解析：`PeopleHomeContextService.resolveHomeTenantId` 的顺序是 ACTIVE `people_org_membership` → `people_profile.tenant_id` → 卡片上的过渡 `tenant_id`。

**在管与有租户不是一回事。**

- `inCare` = `PeopleHomeContextService.hasActiveMembership(peopleId)`，接口 `GET /api/c/v1/membership/status`。
- 自建就诊人仍可能带存储用 `tenant_id`（`PeopleLinkService` 写卡时 `setTenantId`）。这时 JWT 有 `homeTenantId`，指标接口能用，但 `inCare=false`，没有机构方案和健管师。

### 2.4 大模型与 C 端旧助手（现状）

已接入，不是待建基础设施。

| 组件 | 现状 |
|---|---|
| `LlmClient` | LangChain4j 同步 `chat` 与 `streamChat`；识图走 `DeepSeekChatCompletionsClient`。开关 `healix.agent.enabled`，默认 false |
| `BAgentController` | `POST /api/b/v1/agent/chat/stream`，`SseEmitter`，服务 B 端驾驶舱 |
| `AgentConversationService` | 只服务 `AgentTypeEnum.CARE_COPILOT`，按 staff 归属，写入 `agent_session` / `agent_message` |
| `HealthAgentService` | C 端旧助手。`POST /api/c/v1/agent/chat` 同步 JSON，**没有 SSE** |
| `IntentRouter` | 关键词意图，注释写明以后可换成模型路由 |
| `PatientBizTools` | 只读：今日方案、用药、近 7/30 天指标、随访、已发布报告、饮食、运动。失败降级为空块 |
| `ChatMemoryStore` | Redis，key = `healix:agent:lc4j-memory:patient:{peopleId}`，窗口约 6 条消息（`DEFAULT_CHAT_MEMORY_TURNS=3`），TTL 24 小时。**不落库，无会话列表** |
| `SafetyValidator` | 链上只有运动+高血糖、过敏原，然后 `ComplianceText.filter` 替换诊疗用词 |
| `AgentConfirmCardService` | 确认后才记血压/血糖/体重。表 `agent_confirm_card` |
| `agent_interaction_log` | C 端每轮一条，`agent_type=PATIENT`。`session_id` 字段存在但 C 端当前不填 |
| `AiUsageGuard` | 先占 `AI_PATIENT_AGENT` 开关和 `AI_CALL_MONTHLY` 配额。租户为空则跳过租户闸门 |
| `FeatureFlagKeyEnum.AI_PATIENT_AGENT` | 默认开。另有 `healix.agent.patient-enabled` |

`HealthAgentService.chat` 还有一道硬门槛：`people_profile.tenant_id == null` 时直接拒绝，「请先加入机构后再使用 Agent」。这和产品「未入组也能用 AI」不一致。

前端并没有接上这个接口。`ChatHubView.sendFreeText` 在浏览器里 `setTimeout` 后调用 `buildFreeReply`：体重会请求 `GET /api/c/v1/me/metrics`，血糖用当页已加载的最新值，其余返回「AI 问答能力还在完善中」。气泡存在 `localBubbles`，刷新即失。Care 用户在同一页走 `care_chat`，根本不进这段逻辑。

结论：模型网关、安全链、只读工具、审计日志、确认卡都是可复用零件。C 端可见的「AI」目前是前端占位，不能当成已上线的助手。

### 2.5 人工沟通（现状，保持不动）

| 项 | 现状 |
|---|---|
| 表 | `care_chat_thread`、`care_chat_message`。唯一线程：租户 + 机构 + 就诊人 |
| C 接口 | `CCareChatController`，`/api/c/v1/care-chat/**` |
| 联系团队 | `POST /contact` → `CareChatFacade.contactCareTeam`，校验卡片归属后按主管/入组机构 get-or-create |
| 实时 | `GET /events` SSE + 30 秒轮询。事件类型是健管师消息，不是模型 token |
| 发送者 | `STAFF` / `PATIENT`。没有 `ASSISTANT` |
| 首页健管师姓名 | `HomeView.loadCareCompanion`：优先已发布方案版本上的 `staffName`，否则从会话里最近一条 STAFF 消息取名。没有单独的「当前健管师」C 接口 |

`people_care_assignment` 存 `primary_org_id`、`primary_care_manager_staff_id`。C 端首页没有直接读这张表。

### 2.6 定时任务（现状）

框架已落地：`sys_job_def`、`sys_job_run`、`JobCatalog`、`JobSchedulerTick`、`JobLockService`。任务是平台级，不是按租户配 Cron。

已有任务包括用药过期、工作台扫描、管理报告、09:00/20:00 健康待办提醒（`NOTIFY_REMINDER_SCAN`）、随访排期、依从日快照、激励、服药提醒、疾病评估。

**没有**健康洞察或今日建议任务。`docs/C端健康管家-升级方案.md` 也明确不再加一条推送，沿用 `DAILY_HEALTH_TODO`。新洞察默认只在助手内展示，不新开站内信，除非产品另定。

---

## 3. 现有业务能力和代码复用分析

### 3.1 能力矩阵

| 能力 | 现状 | 助手怎么用 |
|---|---|---|
| 多就诊人 | `account_patient` + select 换 JWT | 复用。AI 不另做一套当前就诊人 |
| 在管判定 | `GET /membership/status` | 复用，禁止前端写死 Free/Care |
| 体征 | `vital_record`，`MetricTypeEnum`，`MetricService`，`VitalValueRules` | 只读复用。不新建指标表 |
| 参考范围 | `frontend-user/src/shared/metric-ranges.ts` 与后端生理范围 | 趋势「偏高/偏低」以后端同一套规则输出，前端不再各自判 |
| 检验 / 检查 | `lab_report`、`lab_result_item`、`exam_report` | 问检验时按需读取，不进首页默认上下文 |
| 已发布方案 | `care_plan` + `care_plan_version`（不可变）+ `care_plan_task` + `care_plan_task_checkin` | 只读 `CarePlanService.getPublishedForPatient`、`CarePlanCheckinService.getPatientToday`。不读草稿 |
| 健康目标 | `people_health_goal`；C 端可见形态在 `CarePlanTodayDto.healthGoals`，注释写明已去掉未确认靶 | 只用患者可见 DTO。不改 `doctor_advised`、不改确认态 |
| 运动 / 饮食记录 | `exercise_session`、`diet_meal`、`diet_goal` | 复用 `ExerciseRecordService`、`DietRecordService` |
| 睡眠 / 饮水 / 心情 | `sleep_log`、`water_intake_log`、`mood_log` | 睡眠趋势以 `sleep_log` 为准。`SLEEP_HOURS` 指标若存在只作补充，不双计 |
| 用药 | `people_medication*` | 可陈述「今日应服进度」。禁止停药、换药、调量建议 |
| 随访 | `followup_record` | Care 且用户问及时读取 |
| 已发布管理报告 | `health_report` | 只讲已发布章节，沿用旧管家方案口径 |
| 过敏 | `people_allergy`、`AllergenSafetyHandler` | 复用安全链 |
| 通用科普 | `science_daily`，`CScienceController` | 仅作「通用建议」且必须标明不是个人数据 |
| 通知 | `notify_message` | **v0.1.1**：洞察不写入；高风险也不推送 |
| 审计 | `agent_interaction_log`、`audit_log` | 旧日志保留。新回合另表，避免和 B 端驾驶舱混查 |
| 配额 | `AiUsageGuard` + `tenant_quota_usage` | 复用；新助手另加账号日限额默认 20（§0.4） |

### 3.2 明确不复用为 AI 会话的对象

| 对象 | 原因 |
|---|---|
| `care_chat_thread` / `care_chat_message` | 机构可见的人工沟通。角色只有 STAFF/PATIENT。唯一键是机构+就诊人，塞不下多个 AI 会话 |
| `ChatHubView` 的 `localBubbles` | 不持久、不鉴权、Care 用户不可用，且和人工消息组件绑在一起 |
| `agent_session` / `agent_message` 直接当 C 会话 | `AgentConversationService` 硬编码 `CARE_COPILOT`，按 `staff_id` 归属。C 端需要 `account_id`、消息状态、引用事实、流式失败。改这套表会碰到 B 端驾驶舱 |
| `ChatMemoryStore` 作为历史真相 | 24 小时、约 3 轮、key 只有 `peopleId`，换设备或过期即丢，也无法按会话撤回 |
| `HealthAgentService` 整类原样当新入口 | 同步、强依赖 `people.tenant_id`、把工具原文塞进 system prompt、无首页聚合。零件可留，编排要换 |

`agent_type=PATIENT` 这个枚举值保留，表示「患者侧模型调用」。它不等于把 C 会话写进驾驶舱表。

### 3.3 旧管家升级方案如何对待

`docs/C端健康管家-升级方案.md` 描述的是在 `HealthAgentService` 上加确认卡、打卡和短讯。其中一期确认卡代码已经在 `CPortalController` 的 `/agent/cards/**`。该文档的安全口径继续有效：

- 数字用规则抽取，模型不能改数。
- 不诊断、不改剂量、不改已发布方案。
- 机构看不到 AI 原文。
- 写入必须人确认。

新助手首页和对话是另一条产品线。前四个实施阶段不做对话写入。旧 `/api/c/v1/agent/chat` 保持现状，避免未评审就改掉确认卡行为。

---

## 4. 产品页面结构与功能拆解

新增两个页面，不替换沟通 Tab。

| 页面 | 建议路由 | 定位 |
|---|---|---|
| AI 助手首页 | `/assistant` | 欢迎、今日建议、快捷提问、趋势、专属服务、底部输入 |
| AI 对话 | `/assistant/chat` | 当前就诊人的 AI 会话。可从首页输入或快捷提问进入 |
| 人工沟通 | 维持 `/chat` | 健管师会话，不承载模型回复 |

`/ai`（以及 `/agent`、`/discover`）今天跳到 `/chat`。**v0.1.1 定案**：上述路径改 redirect 到 `/assistant`；人工沟通仍用 `/chat`。新页面用 `/assistant`。

首页六个区域：

### 4.1 欢迎区

展示助手名称、现有形象资源、当前就诊人、一句问候。

形象复用已有资源，不新造一套：`frontend-user/src/assets/avatars/healix-coach-default.png`（沟通页 Free 态已在用）。助手名称定案为「健康助手」，与沟通页标题「健康沟通 / AI 助手」区分。

问候**不每次调模型**。打开首页用模板：

- 时段（上海时区：凌晨 / 上午 / 下午 / 晚上）。
- `people_profile.display_name`，没有则「家人」。
- `inCare` 只影响是否提及「在管服务」，不编造健管师名字。
- 若当天有未读 P1 洞察，问候可以点到洞察标题（标题来自规则模板，不是模型现编）。

同一就诊人、同一天、同一洞察指纹的问候可缓存。切换就诊人后缓存键失效。

### 4.2 今日健康小建议

见第 9 章。首页展示当天最多 3 条已持久化建议。没有个人数据时只显示「去记录」空状态，或一条标明来源为科普的通用建议。禁止用假体重、假血压把卡片填满。

### 4.3 快捷提问

五个入口：健康状况、健康目标、运动、饮食、睡眠。

点击后携带 `topic` 进入 `/assistant/chat`，并由前端把对应预设句作为**用户消息**发送，而不是只填进输入框。这样上下文构建器一定按主题取数。

| topic | 预设句 | 上下文切片 |
|---|---|---|
| `STATUS` | 我最近的健康状况怎么样？ | 档案摘要 + 近 7 天指标 + 有效洞察 |
| `GOAL` | 我的健康目标距离完成还有多远？ | 患者可见目标 + 相关指标进度。无目标则明确说没有 |
| `EXERCISE` | 今天适合做什么运动？ | 近 7 天运动、方案运动节、血糖安全事实 |
| `DIET` | 晚餐应该怎么吃？ | 今日饮食、方案饮食节、过敏原、饮食目标 |
| `SLEEP` | 最近睡眠不太好，有什么建议？ | 近 7 天 `sleep_log`。没有记录则先说明没数据 |

预设句是用户消息，会进会话历史。用户随后可以改口追问。

### 4.4 健康趋势

首页只做摘要，详细图仍走现有健康页和记录页。

适合出现在首页的指标，按「C 端已经在记、且适合看变化」筛选：

| 卡片 | 读取 | 不新建 |
|---|---|---|
| 体重 | `MetricService` / `WEIGHT` | 已有 `/health`、`/health/record` |
| 血压 | `BLOOD_PRESSURE_SYS` + `DIA`，按 `group_id` 成对 | 同上 |
| 血糖 | `BLOOD_GLUCOSE`，保留 `mealContext` | 同上 |
| BMI | 最近 `WEIGHT` 与 `HEIGHT` 在服务端计算 | `MetricTypeEnum` 没有 BMI，不要新指标类型 |
| 睡眠 | `SleepLogService` 近 7 个起床日的主睡眠分钟 | 不与 `SLEEP_HOURS` 指标混成两条曲线 |
| 运动 | `ExerciseRecordService` 近 7 天分钟或次数 | 步数 `STEPS` 单独，不和运动分钟相加 |

统计周期默认近 7 天（含今天，上海日历）。点数少于 2 时不画趋势箭头，文案为「再记一次就能看变化」。最近一条早于 **14 天**标「较早的记录」，不称为近期变化（v0.1.1 已定案）。

点击卡片进入已有页面，并带上指标类型，例如 `/health` 或 `/health/record`。睡眠去 `/sleep`，运动去 `/exercise`。助手不复制 `DailyTrendChart` 的全量历史能力。

「让 AI 解释这条趋势」跳到对话，topic 对应指标，上下文只带该指标的事实表。

### 4.5 专属服务入口

这是人工服务入口，不是 AI 会话的一种皮肤。

| 状态 | 展示 | 动作 |
|---|---|---|
| `inCare=true` 且能解析到健管师或机构 | 姓名、机构、未读数 | `POST /api/c/v1/care-chat/contact` 后 `router.push('/chat')`。不附带 AI 原文 |
| `inCare=true` 但没有主管健管师姓名 | 「健康管理团队」+ 机构名 | 仍走 `contact`。`contactCareTeam` 已能按入组机构建会话 |
| `inCare=false` | 介绍机构健管服务 | 去现有 `/join`。不显示虚构健管师 |
| 高风险且在管 | 在上述入口上加「建议尽快联系健管师或就医」 | 同上，不自动把 AI 内容发进线程 |
| 高风险且未入组 | 「请尽快线下就医」。急症文案给出急救指引，不引导去不存在的健管师 | 不调用 `contact` |

健管师展示数据应新增一个只读聚合，内部复用 `people_care_assignment`、入组机构和现有线程未读，避免首页再扫一遍方案版本和聊天记录去猜名字。见第 12 章。

### 4.6 底部输入框

首页输入框不在首页里长出完整聊天气泡。用户发送后进入 `/assistant/chat` 并发送该句。对话页输入框负责继续同一会话。

关系：

```text
助手首页  = 当前就诊人的今日面板 + 入口
对话页    = 当前就诊人的一个 AI 会话
沟通页    = 当前就诊人与机构的人工线程
```

从首页进入对话时，若该就诊人已有 `ACTIVE` 会话，默认打开最近一条；用户也可以另开新会话。旧会话仍只能读它绑定的那个 `people_id`。

---

## 5. 整体技术架构设计

选择：**单体模块内分层**。不拆独立 AI 微服务。理由与 `docs/Healix-整体技术实现方案.md` 第 1.8 节一致：助手强依赖领域只读服务，事务和鉴权已经在 `health-app`，单独部署只会复制一套患者权限。

异步用现有 `JobCatalog`，不用新的 MQ。

```text
frontend-user
  AssistantHomeView / AssistantChatView
        │  JWT aud=c，不传 patientId 作为鉴权依据
        ▼
health-app
  CAssistantController          /api/c/v1/me/assistant/**
        │
        ▼
health-agent
  PatientAssistantFacade        编排，不写 SQL
    ├─ AssistantContextBuilder  按主题向 core 取结构化事实
    ├─ LlmClient                已有网关，不另写一个 LLM SDK
    ├─ SafetyValidator          扩展链，输入和输出都过
    └─ 短窗记忆                  Redis key 改为 sessionId，仅作模型窗口
        │
        ▼
health-core
  AssistantAccessGuard          account_patient 归属
  AssistantConversationService  会话与消息
  InsightRuleService            确定性计算与生命周期
  已有领域服务                   Metric / CarePlan / Diet / Exercise / Sleep / Medication / Followup
        │
        ▼
MySQL 新表 + 已有业务表（只读）
Redis  会话短窗、首页包缓存
DeepSeek  仅解释与归纳
```

候选类名对照，避免为了架构图机械建 8 个空服务：

| 候选 | 决定 |
|---|---|
| AI Assistant Facade | **要**。`PatientAssistantFacade`，放 health-agent |
| Context Builder | **要**。`AssistantContextBuilder` |
| LLM Gateway | **不新建**。继续用 `LlmClient` |
| Prompt Manager | **不新建运行时服务**。提示词放 `health-agent/src/main/resources/skills/patient-assistant/`，与现有 Skill 目录一致。版本号写进审计 |
| Insight Engine | **要，但拆开**。规则与落库在 core 的 `InsightRuleService`；模型润色是 agent 的可选步骤 |
| Safety Guard | **扩展现有** `SafetyValidator`，加输入分类器 `AssistantInputGuard` |
| Conversation Service | **要**，放 core，因为 core 不能依赖 agent，且 Job 不碰会话 |
| AI Audit Service | **不单独做一类业务服务**。写消息时同步写 `c_ai_turn_audit`。查询给后续运营用即可 |

B 端 `StaffAgentGateway`、方案生成 `CarePlanLlmGenerator`、OCR 保持原路径。C 端新助手不调用它们，避免草稿方案或驾驶舱工具被患者触发。

---

## 6. 前端页面及组件设计

技术栈保持 Vue 3 + Vue Router + Vant 4 + Vite。不引入 Pinia，延续 `patient-store.ts`。

### 6.1 建议文件

| 文件 | 职责 |
|---|---|
| `frontend-user/src/views/assistant/AssistantHomeView.vue` | 首页六个区域的容器 |
| `frontend-user/src/views/assistant/AssistantChatView.vue` | 对话。新组件，不改 `ChatHubView.vue` |
| `frontend-user/src/shared/assistant/AssistantWelcome.vue` | 欢迎 |
| `frontend-user/src/shared/assistant/AdviceList.vue` | 今日建议 |
| `frontend-user/src/shared/assistant/QuickTopics.vue` | 五个快捷入口 |
| `frontend-user/src/shared/assistant/TrendStrip.vue` | 趋势摘要。图可复用 `DailyTrendChart.vue` 的展示，数据来自新的摘要接口 |
| `frontend-user/src/shared/assistant/CareHandoffCard.vue` | 专属服务 / 入组引导 |
| `frontend-user/src/shared/assistant/AssistantComposer.vue` | 输入、发送中、失败重试 |
| `frontend-user/src/shared/assistant/assistant-api.ts` | 只封装本文新接口 |
| `frontend-user/src/shared/assistant/assistant-session.ts` | 内存中的当前 sessionId。切换就诊人时清空 |

路由新增（不改已有 path 的组件和 redirect）：

```text
/assistant            AssistantHomeView     meta.hideTab = true
/assistant/chat      AssistantChatView     meta.hideTab = true
```

入口定案：在 `/home` 增加「健康助手」链接；沟通页 Free 假 AI 加横幅。不改底栏 `TABS`；`/chat` 仍为人工沟通（Care）/ 假 AI+横幅（Free）。

两个新页面都放 `PatientCapsuleBar`，徽章仍用 `patientStore.inCare`。胶囊目前不能在原地切换就诊人；切换仍去 `/patient-cards`。返回助手页时必须按新 Token 重拉数据。

### 6.2 与就诊人切换的关系

`patient-store.refresh()` 已经会重读 profile 和 membership。助手页增加：

1. 记录进入页面时的 `currentPatientIdFromToken()`。
2. `watch` Token 中的 `patientId`。
3. 变化后：中止进行中的 SSE，清空 `assistant-session` 内存，丢弃上一人的建议和气泡，重新请求首页或按新 people 打开会话。
4. 不允许把上一个 `sessionId` 带到新 Token 上继续发消息。后端也会拒绝。

`ChatHubView` 的 Free 气泡逻辑保持原样，并加「去健康助手」横幅（v0.1.1）。本方案不在沟通页里补真模型，以免再次把两种服务做进同一个页面。

### 6.3 状态

| 状态 | 表现 |
|---|---|
| 加载 | 骨架。`inCare` 未知前不渲染健管师卡片，与首页 `bootReady` 同一原则 |
| 空建议 | 「还没有足够的个人记录」+ 去 `/record-hub`。不显示伪造建议 |
| 空趋势 | 单卡「去记录」，不画 0 值折线 |
| 空会话 | 欢迎语 + 快捷提问，没有假的历史气泡 |
| 发送中 | 用户气泡已出现，助手侧为进行中。禁止连点 |
| 模型失败 | 保留用户消息，助手气泡为失败态，可重试同一条。重试带原 `clientMsgId` |
| 网络断开 | 输入保留。SSE 中断则把该条标为 `FAILED`，不把半截内容当成完整医疗建议 |
| 无就诊人 | 沿用 400「请先添加或选择就诊人」，按钮去 `/patient-cards` |
| 未入组 | 助手可用。服务入口是了解服务，不是健管师头像 |
| 安全拦截 | 固定提示替换模型正文，并给出就医或联系健管师 |

对话页不要复用 `ChatMessageBubble` 的 `senderType=STAFF/PATIENT` 模型。AI 消息角色是 `USER` / `ASSISTANT`。人工沟通的健康指标卡解析（`parse-metric-summary`）只属于健管师聊天。

---

## 7. 后端模块职责设计

### 7.1 `health-app`

新增 `com.healix.web.c.assistant.CAssistantController`。

Controller 只做：取 `SecurityUtils` 上下文、校验 body、调用 Facade、把 SSE 写出。禁止在 Controller 里查指标、拼 prompt、算趋势。

### 7.2 `health-core` 新包 `com.healix.core.assistant`

| 类 | 职责 |
|---|---|
| `AssistantAccessGuard` | `assertOwned(accountId, peopleId)`，查 `account_patient`。会话读写再核对 session.peopleId |
| `AssistantConversationService` | 创建/列表/消息/幂等/状态 |
| `InsightRuleService` | 拉已有领域数据，跑规则，去重，落洞察和建议 |
| `InsightQueryService` | C 端读有效洞察。内部再次 `assertOwned` |
| `TrendSummaryService` | 7 日摘要。调用 `MetricService`、`SleepLogService`、`ExerciseRecordService` |
| `CareServiceEntryService` | 聚合在管、主管机构、主管健管师、未读。不创建聊天消息 |
| `AssistantInsightJobHandler` | 新 Job。只调 `InsightRuleService` |

规则计算需要的查询全部走现有 `forPatient` 服务，不在助手包里复制 SQL。

### 7.3 `health-agent` 新包 `com.healix.agent.assistant`

| 类 | 职责 |
|---|---|
| `PatientAssistantFacade` | 首页编排、发消息、流式、失败 |
| `AssistantContextBuilder` | 主题 → 事实表 |
| `AssistantPromptComposer` | 读 Skill 文件，把事实表格式化进系统提示。事实与指令分块 |
| `AssistantInputGuard` | 急症、用药调整、诊断索取。命中则不调模型 |
| `AssistantReplyGuard` | 数字接地、诊断/调药句式、过敏、高血糖运动。在 `SafetyValidator` 上加处理器 |
| `AssistantNarrativeService` | 可选。只根据结构化洞察写一句人话。失败则保留规则模板 |

`PatientBizTools` 继续给旧 `HealthAgentService` 用。新 Builder 不复用它的「拼成一大段中文」输出，但可以调用它背后的同一批领域服务，避免两套口径。

### 7.4 一次提问的职责切分

```text
用户原话
  → InputGuard（规则，可短路）
  → Intent：先规则关键词（扩展现有 IntentRouter），不确定时才允许一次便宜的分类调用
  → ContextBuilder 只取该意图需要的切片
  → 事实表序列化（带来源 id 和 asOf）
  → LlmClient.streamChat
  → ReplyGuard（完整文本，不逐 token 放行最终态）
  → 落消息 + 审计
```

意图分类失败时降级为 `CHITCHAT`，上下文只给档案摘要和「数据需按问题再查」的说明，不把全部历史塞进去。

---

## 8. AI 上下文构建方案

### 8.1 三类知识，禁止混用

| 类型 | 是什么 | 谁产生 | 模型能否改 |
|---|---|---|---|
| 实时事实 | 这一问要用的指标、任务、方案节选 | 领域服务，带 `factId` | 不能改数字和日期 |
| 可复用摘要 | 当天的洞察、今日建议、7 日趋势摘要 | `InsightRuleService` 已落库 | 只能引用，不能重新发明趋势 |
| 通用知识 | 模型自带的生活方式常识 | 模型 | 必须声明「一般性信息」，且不能冒充用户数据 |

没有 `factId` 的数字不得出现在最终回复里。见第 15 章接地校验。

### 8.2 事实表形状

`AssistantContextBuilder` 输出一个版本化对象，而不是字符串：

```text
contextVersion: 1
peopleId
asOf: 上海时区当前时间
serviceMode: FREE | CARE
slices[]:
  code: PROFILE | METRICS_7D | TREND | GOALS | PLAN_TODAY | EXERCISE | DIET | SLEEP | TASKS | MEDICATION | FOLLOWUP | ALLERGY | SERVICE
  status: OK | EMPTY | STALE | SKIPPED | ERROR
  asOf
  facts[]: { factId, label, value, unit, observedAt, sourceTable, sourceId }
staleAfterDays: 14
```

`SKIPPED` 用于未入组却问到方案、或本主题不需要该切片。`ERROR` 时该切片当缺失，整轮仍可回答「这部分暂时取不到」。

`contextVersion` 写入审计。以后加字段就递增，旧审计仍可读。

### 8.3 按主题取数

默认时间窗 7 天。用户明确说「这个月 / 报告」时用 30 天，与 `PatientBizTools.recentMetrics(..., 30)` 已有用法对齐。超过 90 天不进单轮上下文，引导去健康页。

| 切片 | 调用 | 窗 | 缺失时对模型的说明 |
|---|---|---|---|
| PROFILE | `IdentityService.requirePeople` | 当前 | 只有称谓。不编年龄以外的病史 |
| METRICS_7D | `MetricService.listForPatient` | 7 天 | 「近 7 天没有该指标」 |
| TREND | `TrendSummaryService` | 7 天，至少 2 点才算方向 | 不足 2 点则 `direction=UNKNOWN` |
| GOALS | `CarePlanCheckinService.getPatientToday` 的 `healthGoals` / `goalSummary` | 当前已发布 | Free 或无方案：`EMPTY`，禁止编目标 |
| PLAN_TODAY | 同上，任务完成数 | 今天 | 无生效方案：明确「没有生效的健康管理方案」 |
| EXERCISE | `ExerciseRecordService` + 已发布 `exercise_json` 的患者可见摘要 | 7 天 / 当前版本 | 无记录无方案就说没有 |
| DIET | `DietRecordService`、`diet_goal`、已发布 `diet_json`、过敏原 | 今天 + 方案 | 同上 |
| SLEEP | `SleepLogService` | 7 个起床日 | 同上 |
| TASKS | 今日 `care_plan_task` 未完成项，最多 5 条标题 | 今天 | 不把草稿任务算进去 |
| MEDICATION | `MedicationService.listForPatient` 进度 | 今天 | 只陈述进度，系统提示禁止调药 |
| FOLLOWUP | `FollowupService.listForPatient` | 待办 + 最近一次完成 | 仅 Care |
| ALLERGY | `AllergyQueryService.safetyKeywords` | 当前 | 给安全链和饮食建议 |
| SERVICE | `CareServiceEntryService` | 当前 | 只在用户问「找谁」或需要转人工时加入 |

方案 JSON 只摘患者在 `CarePlanView` 已能看到的字段：标题、目标摘要、今日任务标题与完成状态、运动和饮食的已发布要点。不把 `context_snapshot_json`、草稿、`safety_flags` 内部码整包送进模型。

未确认的健康目标：继续用 C 端已经 strip 过的 `healthGoals`。助手不得把待确认靶说成已生效，也不得写回确认状态。

### 8.4 长度、脱敏、缓存、失效

| 项 | 规则 |
|---|---|
| 长度 | 单轮事实表目标不超过 6000 个汉字。超出时按主题丢弃低优先级事实，并在表里记 `truncated=true` |
| 脱敏 | 不送证件号、手机号、详细地址、`people_identity` 密文。姓名可用展示名。过敏原用类别词，安全链仍用服务端原文匹配 |
| 缓存 | 事实表按 `peopleId + sliceCode + 日期 + 数据版本` 缓存于 Redis，TTL 10 分钟。写路径暂不逐表广播失效 |
| 数据版本 | 缓存值里带该切片最新 `gmt_modified` 或记录条数。发送前若与数据库不一致则重读 |
| 切换就诊人 | 缓存键含 `peopleId`。新请求自然不会命中上一人。进行中的构建若 people 已变，丢弃结果 |
| 短窗对话 | Redis key 改为 `healix:agent:lc4j-memory:c-session:{sessionId}`，仍 6 条消息、24 小时。历史真相在 MySQL |

首页聚合可以缓存 2 分钟，键为 `peopleId + 日期`。用户刚记一笔指标后，记录页返回助手时带 `refresh=1` 跳过缓存。不在本方案里改录入接口去主动删缓存；记录保存成功后前端调首页刷新即可。

### 8.5 为什么不把查询写进 Controller

`PatientBizTools` 已经证明只读工具适合放在领域旁边，并由异常降级保护对话。新的 Builder 延续这一点：Controller 看不到 `MetricService`。这样定时任务生成洞察时可以调用同一个 `TrendSummaryService`，不会出现首页和对话两套趋势算法。

---

## 9. 主动健康洞察引擎设计

需要独立的规则引擎，不需要独立的模型服务。

模型不负责「发现血压波动」。波动由后端用已入库数值计算。模型最多把已经算出的句子写得更顺，而且模板句子必须能在无模型时直接展示。

### 9.1 流程

```text
数据写入（已有接口，助手不拦截写入）
        │
        ▼
定时任务扫描 或 用户打开首页时的补偿计算
        │
        ▼
AssistantAccess 不在 Job 里用「当前用户」，Job 按 people 扫描
打开首页时再用 account_patient 决定这个人能不能看
        │
        ▼
有效性：条数、时间窗、生理范围（写入时已由 VitalValueRules 拒绝超范围）
        │
        ▼
指标变化：首尾差、方向、是否跨过现有参考范围
        │
        ▼
规则命中 → 优先级 → 指纹去重 → 有效期
        │
        ▼
持久化 c_ai_insight（模板标题和证据 JSON）
        │
        ▼
可选：AssistantNarrativeService 写 display_text
失败则 display_text = 模板
        │
        ▼
C 端只读 status in (NEW, ACTIVE) 且未过期
```

不在 `VitalService.record` 的事务里调模型。写入路径保持现状。洞察延迟到任务或下一次打开首页可以接受。

### 9.2 规则与模型的边界

| 步骤 | 执行者 | 例子 |
|---|---|---|
| 取数、点数、首尾差、均值 | 后端 | 7 天体重 72.4 → 71.1，差 −1.3 kg |
| 是否「连续下降」 | 后端规则 | 至少 3 个点，单调或净变化超过待确认阈值 |
| 是否碰到已有参考范围 | 后端 | 使用与 `metric-ranges.ts` 一致的收缩压 90–139、舒张压 60–89、血糖分餐次 |
| 方案执行差 | 后端 | `doneTasks/totalTasks`，来自 `CarePlanTodayDto` |
| 优先级、去重、过期 | 后端 | 见下 |
| 人话 | 模板优先，模型可选 | 「近 7 天体重下降 1.3 kg」里的 1.3 必须来自证据 |
| 诊断、风险定性如「你患了高血压」 | **禁止** | 只说「高于当前参考范围」 |

现有可引用的非诊断阈值：

- 生理拒绝范围：`VitalValueRules`（例如收缩压 60–260 以外根本不会入库）。
- 展示用参考范围：`metric-ranges.ts` 的 `REFS`。后端应把同一组数字放到 core，避免前后端漂移。这是实现时要搬的常量，不是新医学标准。
- 运动拦截：`HealthConstants.GLUCOSE_EXERCISE_BLOCK_THRESHOLD = 10.0`（近 7 天血糖均值）。继续沿用，不在助手里另设一个。

「连续下降算不算异常」「波动较大的标准差」没有现成产品规则，列在第 23 章，未确认前规则只输出描述性事实（点数、首尾、是否超出现有参考范围），不输出「异常/危险」结论。超出参考范围时用「高于/低于参考范围」，与首页 `abnormalLabel` 的「偏高/偏低」对齐。

### 9.3 建议的首批规则（描述性，阈值待确认处已标明）

| ruleCode | 数据 | 触发（保守、可实施） | 优先级 |
|---|---|---|---|
| `METRIC_SPARSE` | 某首页指标 7 天内 0 或 1 点 | 提示去记录。这是引导，不是健康判断 | P5 |
| `METRIC_VS_REF` | 最新血压、血糖、心率 | 最新值相对 `REFS` 为 H 或 L | P1 |
| `METRIC_DELTA` | 体重、血压、血糖 ≥3 点 | 只报告方向和差值。是否称「值得关注」等产品词 | P2 |
| `PLAN_PENDING` | 今日任务 | `pendingTasks>0` 且存在生效方案 | P2 |
| `PLAN_PROGRESS` | 今日任务 | 全部完成 | P3 |
| `GOAL_PROGRESS` | 患者可见目标 + 对应最新指标 | 有目标值时算差距。没有目标则不生成 | P3 |
| `EXERCISE_LOG` | 7 天运动分钟 vs 方案目标分钟 | 两边都有才比较。只有记录则只描述合计 | P3 |
| `DIET_LOG` | 今日是否有餐次 | 无餐次只提示可记录。不评价「吃得不健康」 | P4 |
| `SLEEP_LOG` | 7 天主睡眠 | ≥3 条才描述平均分钟和最短一条。质量枚举按原值 | P3 |

高风险升级不由这些趋势规则直接升到 P0。P0 只来自第 15 章的输入侧急症词，或最新值落在待医疗确认的危急值表。在危急值表确认前，**不设 P0 指标规则**，避免研发自定「180/120 就是危急」却没有产品签字。参考范围上的 H/L 最高到 P1，文案是「高于参考范围，建议按医生意见处理」，并给出人工入口。

### 9.4 生命周期

| 状态 | 含义 |
|---|---|
| `NEW` | 刚写入，尚未被首页接口返回过 |
| `ACTIVE` | 首页已返回，用户未读详情 |
| `READ` | 用户打开详情或从该洞察进入对话 |
| `DISMISSED` | 用户关闭。同指纹在有效期内不再生成 |
| `EXPIRED` | 过了 `valid_until`，或同一规则新证据已取代 |

首页列表：`NEW` 与 `ACTIVE`。返回给客户端时把 `NEW` 更新为 `ACTIVE`（表示已曝光，不一定已读）。

有效期建议：

| 种类 | valid_until |
|---|---|
| 今日任务类 | 当天 23:59:59（上海） |
| 7 日趋势类 | 生成后 48 小时，或窗内数据变化导致指纹变化 |
| 高于参考范围 | 48 小时；若新测量回到范围内则立即 `EXPIRED` |
| 去记录引导 | 24 小时，避免每天刷同一句时无法关闭 |

### 9.5 去重

指纹：

```text
sha256(peopleId + ruleCode + subjectKey + windowStart + directionBucket)
```

`subjectKey` 例如 `WEIGHT` 或 `TASK:{taskId}`。`directionBucket` 为 `UP|DOWN|FLAT|HIGH|LOW|NONE`。

同一指纹存在 `NEW|ACTIVE|READ|DISMISSED` 且未过期：不插入第二条。证据变了则更新 `evidence_json` 和 `gmt_modified`，状态若已是 `DISMISSED` 则保持，不重新弹出。

方向从 `DOWN` 变成 `UP`：旧记录 `EXPIRED`，新指纹插入。

### 9.6 今日建议

今日建议是洞察的一种投影，单独落 `c_ai_daily_advice`，避免每次打开首页现算一长段，也便于记录「当天给这个人看过什么」。

生成时机：

1. **一期（v0.1.1）**：用户打开首页时，若当天没有建议行，**同步**跑一次规则（不调模型）补齐；平台批跑 Job **后置**。
2. **二期**：每日任务 `ASSISTANT_INSIGHT_DAILY`，建议 `0 30 6 * * *`（上海，在 09:00 待办提醒之前）；与首页补偿共用 `InsightRuleService`。

选择规则：

1. 丢掉 `GENERIC` 以外、证据为空的候选。
2. 按优先级、再按 `gmt_created` 取最多 3 条。
3. 若一条个人建议都没有：要么 0 条，要么 1 条 `origin=GENERIC`，正文来自当天 `science_daily`，`personalized=false`。
4. 用户当天 `DISMISSED` 的洞察不再进入建议。
5. 同一 `advice_fingerprint` 当天唯一。

更新：当天新测量使某条 P1 出现时，允许替换尚未 `READ` 的最低优先级建议。已读建议不偷偷改写正文。

过期：建议行的 `biz_date` 不是今天就不再返回。不删除，留审计。

数据过期：证据里最新观察时间早于 14 天，则建议文案必须带「这是较早的记录」，优先级降到 P4。全无数据则不生成个人建议。

### 9.7 失败与补偿

规则查询失败：该规则跳过，任务 `detail_json` 记失败 people 数，不让整轮 Job 失败（与现有「单租户异常吞掉、整轮仅基础设施失败才 FAILED」一致）。

模型润色失败：`narrative_status=FALLBACK`，展示模板。

用户打开时补偿计算要加 Redis 锁 `assistant:insight:{peopleId}:{date}`，避免首页连点打出重复行。锁失败则只读已有行。

---

## 10. AI 会话和消息体系设计

### 10.1 决策

**新建 C 端会话表，不把 AI 写进 `care_chat_*`，也不把 C 端会话塞进驾驶舱的 `AgentConversationService`。**

原因见第 3.2 节。`agent_session.agent_type` 虽有 `PATIENT`，但现有读写代码路径全部是健管师会话。硬复用会把 `staff_id` 归属、200 条上限和驾驶舱动作卡协议带到 C 端。

旧的 Redis 记忆继续只服务 `HealthAgentService`。新会话使用新的 Redis 前缀，避免两个助手互相覆盖 `patient:{peopleId}`。

### 10.2 会话规则

- 一条会话固定一个 `people_id` 和一个 `account_id`（创建时的登录账号）。
- 会话不随切换就诊人改绑。
- 列表只返回当前 JWT `patientId` 且 `account_id` 匹配的会话。
- 默认保留该就诊人最近 50 条会话，更早的标记关闭即可，与 B 端 `MAX_SESSIONS=50` 同量级。
- 一个就诊人可以有多个会话。首页「继续问」打开最近 `ACTIVE`。快捷提问若带 `newSession=false`（默认）则追加到最近会话；用户点「新对话」才创建。
- 消息角色：`USER`、`ASSISTANT`、`SYSTEM`。`SYSTEM` 只给安全替换说明，不给模型当隐藏人设以外的用户可见内容。工具原文不单独成聊天气泡。
- 消息状态：`PENDING`（用户已入库，助手未完成）、`STREAMING`、`COMPLETED`、`FAILED`、`BLOCKED`（安全替换已完成）。
- 幂等：`(session_id, client_msg_id)` 唯一，对齐 `care_chat_message.client_msg_id`。

### 10.3 流式

复用 `LlmClient.streamChat` 和 `AgentSseSupport` 的响应头写法。C 端新接口用 `SseEmitter`，事件与 B 端类似但语义是患者助手：

| event | 含义 |
|---|---|
| `ack` | 用户消息 id、助手消息 id 已创建 |
| `token` | 增量文本。前端可展示草稿 |
| `replace` | 安全链改写了全文，前端用它覆盖草稿 |
| `done` | 最终正文、intent、actions（跳转现有页面，沿用 `AgentQuickAction` 思路） |
| `error` | 失败码。消息状态 `FAILED` |

安全策略：token 可以先显示为草稿。`done` 之前若 `ReplyGuard` 替换了全文，发 `replace`，数据库只存最终正文。不把被拦截的草稿当 `final_reply`。若连接在 `done` 前断开，消息保持 `FAILED` 或 `STREAMING` 超时后由清扫改成 `FAILED`，用户可重试。

不复用 `GET /api/c/v1/care-chat/events`。那是账号级健管师消息总线。

非流式客户端可调用同步发送接口，服务端内部仍走同一 Facade，一次性返回最终正文。

### 10.4 失败与重试

| 情况 | 行为 |
|---|---|
| 模型超时（现有 stream 等待 180 秒） | `FAILED`，不占第二次配额直到用户重试。配额已在调用前扣除，这与 `AiUsageGuard` 注释一致，重试会再次扣 |
| 模型关闭 | 用事实表模板生成 `COMPLETED` 回复，`model_used=false`。不算失败 |
| 重复 `clientMsgId` 且上一条 `COMPLETED` | 直接返回原消息 |
| 重复且上一条 `FAILED` | 允许再跑一次，更新同一助手消息 |
| 用户消息为空 | 400 |

动作按钮最多 3 个，只指向已有路由（`/health`、`/care-plan`、`/medications`、`/sleep`、`/exercise`、`/diet`、`/followups`、`/chat`、`/join`）。不新增写接口按钮。

---

## 11. 数据库设计及 ER 关系

逻辑删除与全库一致：`is_deleted`、`gmt_deleted` 默认 `9999-12-31 23:59:59`。下面每张表都有 `pk_id`、`id`、`gmt_created`、`gmt_modified`、`gmt_deleted`、`is_deleted`，不再逐字段重复解释这六项。

`people_id` 关联 `people_profile.id`。`account_id` 关联 `people_account.id`。不建物理外键，与现有表一致，由服务校验。

`tenant_id` 可空。未入组且没有存储租户时仍能建会话。有家庭租户则写入，便于按租户做配额统计。

### 11.1 `c_ai_session`（待新增）

AI 会话。一个会话绑定一个就诊人。

| 字段 | 类型 | 含义 |
|---|---|---|
| id | VARCHAR(32) | 业务主键 |
| account_id | VARCHAR(32) NOT NULL | 创建时的 C 端账号 |
| people_id | VARCHAR(32) NOT NULL | 绑定就诊人。创建后不可改 |
| tenant_id | VARCHAR(32) NULL | 家庭租户快照，可空 |
| title | VARCHAR(128) NULL | 首条用户消息截断。可空 |
| status | VARCHAR(16) NOT NULL | `ACTIVE` / `CLOSED` |
| last_message_at | DATETIME NULL | 最近消息时间 |
| context_version | INT NOT NULL DEFAULT 1 | 最近一次事实表版本 |

主键：`pk_id`。唯一：`uk_c_ai_session_id(id)`。

索引：

- `idx_c_ai_session_people (people_id, status, last_message_at)`
- `idx_c_ai_session_account (account_id, people_id, last_message_at)`

不设 `(people_id)` 单列唯一。一个就诊人多会话。

### 11.2 `c_ai_message`（待新增）

| 字段 | 类型 | 含义 |
|---|---|---|
| id | VARCHAR(32) | 业务主键 |
| session_id | VARCHAR(32) NOT NULL | 所属会话 |
| people_id | VARCHAR(32) NOT NULL | 冗余就诊人，便于按人不经会话扫描，并防止只拿 session 串数据时多一道核对 |
| role | VARCHAR(16) NOT NULL | `USER` / `ASSISTANT` / `SYSTEM` |
| status | VARCHAR(16) NOT NULL | `PENDING` / `STREAMING` / `COMPLETED` / `FAILED` / `BLOCKED` |
| content | TEXT NOT NULL | 最终可见正文。流式过程中可为空串，完成后更新 |
| client_msg_id | VARCHAR(64) NULL | 用户消息防重。助手消息为空 |
| intent | VARCHAR(64) NULL | 助手消息上的意图 |
| reply_to_message_id | VARCHAR(32) NULL | 助手消息指向用户消息 |
| model_used | TINYINT NOT NULL DEFAULT 0 | 1 表示正文来自模型 |
| token_in | INT NULL | |
| token_out | INT NULL | |
| error_code | VARCHAR(32) NULL | 失败或拦截码 |

主键：`pk_id`。唯一：`uk_c_ai_message_id(id)`，`uk_c_ai_message_client (session_id, client_msg_id, gmt_deleted)`。`client_msg_id` 为空时 MySQL 唯一索引允许多行 NULL，助手消息不受影响。

索引：`idx_c_ai_message_session (session_id, gmt_created)`，`idx_c_ai_message_people (people_id, gmt_created)`。

### 11.3 `c_ai_insight`（待新增）

主动洞察。证据与文案分开，文案可以回退模板，证据不可由模型填写。

| 字段 | 类型 | 含义 |
|---|---|---|
| id | VARCHAR(32) | 业务主键 |
| people_id | VARCHAR(32) NOT NULL | 就诊人 |
| tenant_id | VARCHAR(32) NULL | |
| rule_code | VARCHAR(64) NOT NULL | 如 `METRIC_VS_REF` |
| fingerprint | CHAR(64) NOT NULL | 去重指纹 |
| priority | VARCHAR(8) NOT NULL | `P1`–`P5`。P0 预留给已确认的急症 |
| status | VARCHAR(16) NOT NULL | `NEW` / `ACTIVE` / `READ` / `DISMISSED` / `EXPIRED` |
| title | VARCHAR(128) NOT NULL | 规则模板标题 |
| template_text | VARCHAR(500) NOT NULL | 含已代入的数字，数字来自 evidence |
| display_text | VARCHAR(500) NOT NULL | 展示文案。默认等于模板 |
| narrative_status | VARCHAR(16) NOT NULL | `TEMPLATE` / `LLM` / `FALLBACK` |
| evidence_json | JSON NOT NULL | 事实数组：factId、value、unit、observedAt、sourceTable、sourceId |
| valid_until | DATETIME NOT NULL | |
| read_at | DATETIME NULL | |
| dismissed_at | DATETIME NULL | |
| exposed_at | DATETIME NULL | 首次被首页返回 |

主键：`pk_id`。唯一：`uk_c_ai_insight_id(id)`，`uk_c_ai_insight_fp (people_id, fingerprint, gmt_deleted)`。

索引：`idx_c_ai_insight_feed (people_id, status, valid_until, priority)`。

同一指纹有效期内只有一行。过期后若再次发生，旧行已是 `EXPIRED`，新插入新 `id`。唯一键包含 `gmt_deleted`，不包含状态，因此**新事件不能复用同一 fingerprint 行**。实现上：若旧行已 `EXPIRED`，更新旧行的 fingerprint 后缀或把过期行的 fingerprint 改写为 `fingerprint + ':' + id` 后再插入。推荐后者，避免唯一键挡住合法的新周期。这是实现细节，评审时需要认。

### 11.4 `c_ai_daily_advice`（待新增）

今日建议。一天多条，但指纹在当天唯一。

| 字段 | 类型 | 含义 |
|---|---|---|
| id | VARCHAR(32) | |
| people_id | VARCHAR(32) NOT NULL | |
| tenant_id | VARCHAR(32) NULL | |
| biz_date | DATE NOT NULL | 上海日历 |
| advice_fingerprint | CHAR(64) NOT NULL | |
| origin | VARCHAR(16) NOT NULL | `PERSONAL` / `GENERIC` |
| category | VARCHAR(16) NOT NULL | `METRIC` / `GOAL` / `PLAN` / `EXERCISE` / `DIET` / `SLEEP` / `TASK` / `GENERAL` |
| priority | VARCHAR(8) NOT NULL | |
| insight_id | VARCHAR(32) NULL | 个人建议指向洞察。通用建议为空 |
| title | VARCHAR(128) NOT NULL | |
| body | VARCHAR(500) NOT NULL | |
| personalized | TINYINT NOT NULL | 1 个人 / 0 通用 |
| source_label | VARCHAR(64) NOT NULL | 如「近 7 天体重」或「今日科普」 |
| status | VARCHAR(16) NOT NULL | `ACTIVE` / `READ` / `DISMISSED` / `REPLACED` |
| sort_no | INT NOT NULL | 1–3 |

唯一：`uk_c_ai_advice_id(id)`，`uk_c_ai_advice_fp (people_id, biz_date, advice_fingerprint, gmt_deleted)`。

索引：`idx_c_ai_advice_day (people_id, biz_date, status)`。

### 11.5 `c_ai_turn_audit`（待新增）

一轮模型调用的审计。不替代 `audit_log` 的人工沟通审计，也不改 B 端写 `agent_interaction_log` 的旧助手。新助手写这张表。旧 `POST /agent/chat` 仍写 `agent_interaction_log`。

| 字段 | 类型 | 含义 |
|---|---|---|
| id | VARCHAR(32) | |
| account_id | VARCHAR(32) NOT NULL | |
| people_id | VARCHAR(32) NOT NULL | |
| tenant_id | VARCHAR(32) NULL | |
| session_id | VARCHAR(32) NOT NULL | |
| user_message_id | VARCHAR(32) NOT NULL | |
| assistant_message_id | VARCHAR(32) NULL | 短路拒绝时可能没有助手气泡 |
| intent | VARCHAR(64) NULL | |
| prompt_version | VARCHAR(32) NOT NULL | Skill 文件版本 |
| context_version | INT NOT NULL | |
| context_json | JSON NULL | 事实表。可截断，截断标记写在 JSON 内 |
| prompt_sha256 | CHAR(64) NULL | 不强制存完整 prompt，避免证件类误入；开发环境可另开日志 |
| draft_reply | TEXT NULL | 模型原稿。被拦截时保留供审计，**不对 C 端接口返回** |
| final_reply | TEXT NULL | 用户可见最终文本 |
| safety_action | VARCHAR(32) NOT NULL | `NONE` / `INPUT_BLOCK` / `OUTPUT_REPLACE` / `EMERGENCY` |
| model_name | VARCHAR(64) NULL | |
| latency_ms | INT NULL | |
| token_in / token_out | INT NULL | |

索引：`idx_c_ai_audit_people (people_id, gmt_created)`，`idx_c_ai_audit_session (session_id)`。

`draft_reply` 属于内部审计。接口和日志导出给机构的路径都不要包含它。这保持「机构看不到 AI 原文」的既有口径。B 端驾驶舱不能查这张表。

### 11.6 不新建的表

| 数据 | 决定 |
|---|---|
| 健康指标、检验、方案、任务、饮食、运动、睡眠 | 用现有表 |
| 人工消息 | 用 `care_chat_*` |
| 通用科普正文 | 用 `science_daily` |
| 模型短窗 | 继续 Redis，不落消息表之外的第二份记忆 |

### 11.7 ER

```mermaid
erDiagram
  people_account ||--o{ account_patient : owns
  account_patient }o--|| people_profile : "people_id"
  people_profile ||--o{ c_ai_session : "绑定就诊人"
  people_account ||--o{ c_ai_session : "创建账号"
  c_ai_session ||--o{ c_ai_message : contains
  c_ai_session ||--o{ c_ai_turn_audit : audits
  people_profile ||--o{ c_ai_insight : "洞察归属"
  people_profile ||--o{ c_ai_daily_advice : "建议归属"
  c_ai_insight ||--o| c_ai_daily_advice : "可投影为建议"
  people_profile ||--o{ vital_record : "只读"
  people_profile ||--o{ care_plan : "只读已发布"
  people_profile ||--o{ care_chat_thread : "人工沟通，不连接 AI 消息"
```

AI 消息和 `care_chat_message` 之间没有外键，也不做同步复制。

---

## 12. API 接口设计

统一前缀：`/api/c/v1/me/assistant`。

风格对齐现有 C 端：`ApiResult`，就诊人来自 JWT，不接受调用方指定任意 `patientId` 做查询。若 body 或 query 出现 `patientId` 且与 JWT 不一致，返回 403，不忽略后继续。这样避免「前端传了另一个人但服务端悄悄用 JWT」造成排查困难。

权限，除非另行说明：

1. `aud=c` 且已登录。
2. `SecurityUtils.requirePatientId()`。
3. `AssistantAccessGuard.assertOwned(accountId, patientId)`。
4. 家庭租户可空。有租户时写入行内，但不把「无租户」当成无权限。
5. 读方案、随访、健管师时再看 `inCare` 和领域服务结果，而不是把整组助手接口锁在入组之后。

流式接口的错误在 SSE `error` 事件里，HTTP 状态在连接建立失败时仍用 4xx。

### 12.1 获取 AI 助手首页

- Method / URL：`GET /api/c/v1/me/assistant/home`
- 请求：无 body。可选 query `refresh=1` 跳过短缓存。
- patientId：JWT。
- 流式：否。
- 权限：上述 1–4。内部并行调用建议、洞察、趋势、服务入口、档案展示名。任一子块失败时该块 `status=ERROR`，整接口仍 200，避免首页全白。
- 响应 `data`：

```text
patient: { peopleId, displayName, inCare }
welcome: { title, greeting, avatarUrl, generatedBy: TEMPLATE }
advices: DailyAdvice[]
insights: Insight[]          // 最多 5 条 NEW/ACTIVE
trends: TrendCard[]
service: ServiceEntry
```

- 异常：无就诊人 400；卡片不属于账号 403。

首页用这一支即可。下面的独立接口给下拉刷新和对话内引用，避免以后为了改一块而重算全部。

### 12.2 获取今日健康建议

- `GET /api/c/v1/me/assistant/advices?date=YYYY-MM-DD`
- `date` 省略则为上海今天。不允许查别人的日期以外的未来日期，未来日期 400。
- 响应：`{ bizDate, items: [{ id, category, priority, origin, personalized, title, body, sourceLabel, insightId, status }] }`
- 无数据：`items=[]`，不是错误。
- 流式：否。

### 12.3 获取主动健康洞察

- `GET /api/c/v1/me/assistant/insights?status=ACTIVE&limit=20`
- `status` 可选，默认 `NEW,ACTIVE`。`limit` 最大 50。
- 响应项含 `id, ruleCode, priority, status, title, displayText, evidence, validUntil, personalized=true`。
- `evidence` 是已存储的事实，不是模型自由文本。
- 流式：否。

### 12.4 获取健康趋势摘要

- `GET /api/c/v1/me/assistant/trends?windowDays=7`
- `windowDays` 只允许 7 或 30，默认 7。
- 响应项：`{ metric, title, unit, points: [{ at, value }], latest, delta, direction, pointCount, sufficient, stale, refFlag, linkPath }`
- `direction`：`UP|DOWN|FLAT|UNKNOWN`。`sufficient=false` 时 `direction=UNKNOWN`，`delta=null`。
- 血压一条里带 `systolic` 与 `diastolic`。
- BMI 无独立点列时返回 `latest` 与使用的身高、体重观察时间。
- 流式：否。
- 本接口不返回原始全量历史。全量仍是 `GET /api/c/v1/me/metrics`。

### 12.5 创建 AI 会话

- `POST /api/c/v1/me/assistant/sessions`
- Body：`{ title?: string }`。标题可空，首条消息时再写。
- 响应：`{ sessionId, peopleId, status }`。`peopleId` 回显 JWT，便于前端断言没有串人。
- 异常：该账号在此就诊人下 ACTIVE 会话已达 50，关闭最旧一条再创建，不报错（**v0.1.1 已定案**：自动 ARCHIVE 最旧，不硬拒绝）。
- 流式：否。

### 12.6 获取会话列表

- `GET /api/c/v1/me/assistant/sessions?limit=20`
- 只含当前就诊人。响应：`{ items: [{ sessionId, title, lastMessageAt, preview }] }`
- 流式：否。

### 12.7 获取历史消息

- `GET /api/c/v1/me/assistant/sessions/{sessionId}/messages?before=&limit=30`
- `before` 为消息 id，对齐 care-chat 的翻页参数。
- 服务端：session 必须属于当前 account **且** `session.people_id` 等于 JWT `patientId`。否则 403。这样切换就诊人后，旧会话 id 即使还在前端内存里也不能读。
- 响应消息：`{ id, role, status, content, intent, gmtCreated, actions }`
- 不返回 `draft_reply`、prompt、证据内部 id 以外的审计字段。`actions` 仅 `COMPLETED` 的助手消息有。
- 流式：否。

### 12.8 发送 AI 消息（同步）

- `POST /api/c/v1/me/assistant/sessions/{sessionId}/messages`
- Body：`{ content, clientMsgId, topic? }`
- `content` 1–2000 字，与人工消息上限同量级（人工表是 VARCHAR(2000)）。
- 响应：`{ userMessage, assistantMessage }`，助手消息已是最终态。
- 流式：否。内部超时与 `LlmClient` 一致。
- 异常：会话不属于当前就诊人 403；内容为空 400；助手关闭 `patient-enabled=false` 时 403，文案沿用「健康助手暂未开放」；配额不足返回现有配额异常。

`topic` 只影响上下文切片，不替换用户原文。

### 12.9 获取 AI 流式响应

- `POST /api/c/v1/me/assistant/sessions/{sessionId}/messages/stream`
- `Accept: text/event-stream`
- Body 与 12.8 相同。
- 流式：是。事件见第 10.3 节。
- 权限与 12.8 相同。连接建立后在异步线程里重新读取 JWT 中的 account 与 patient，不能使用线程切换后被清掉的 `RequestContext`。实现时应在请求线程里把 `accountId/peopleId/tenantId` 拷进命令对象，再交给流式任务。这是现有 `RequestContextHolder` 的实际约束。
- 客户端断开：停止向该 emitter 写，模型调用若已发出则让它结束并落库，不中途杀掉后丢审计。

同步与流式共用 `PatientAssistantFacade.send`。禁止复制两套上下文逻辑。

### 12.10 标记洞察已读

- `POST /api/c/v1/me/assistant/insights/{id}/read`
- 无 body。
- 仅当洞察 `people_id` 等于当前就诊人。成功后状态 `READ`，写 `read_at`。
- 已 `DISMISSED` 或 `EXPIRED`：返回当前状态，不改回 `READ`。
- 流式：否。

### 12.11 忽略洞察

- `POST /api/c/v1/me/assistant/insights/{id}/dismiss`
- 状态 `DISMISSED`。同指纹有效期内不再生成。
- 若有关联当天建议，建议置 `DISMISSED`。
- 流式：否。

### 12.12 获取专属健管师信息

- `GET /api/c/v1/me/assistant/service-entry`
- patientId：JWT。
- 响应：

```text
{
  inCare: boolean,
  mode: "CARE" | "FREE",
  orgId, orgName,
  staffId, staffName, staffTitle,
  unreadCount,
  handoff: "CARE_CHAT" | "JOIN" | "NONE",
  ctaLabel
}
```

- `inCare=false`：`handoff=JOIN`，`staffName` 为空，`ctaLabel` 为了解服务。不返回假名字。
- `inCare=true`：`staffName` 来自 `people_care_assignment.primary_care_manager_staff_id` 对应 `staff_profile`。没有主管时 `staffName` 为空，`orgName` 仍来自入组或主管机构，`handoff=CARE_CHAT`，文案用「健康管理团队」。
- `unreadCount` 只统计该 `people_id` 的线程，复用首页 `loadCareCompanion` 已做的过滤，避免家庭账号把其他就诊人未读算进来。
- 本接口**不**创建会话。进入人工沟通仍调用现有 `POST /api/c/v1/care-chat/contact`。
- 无租户且未入组：200 + `mode=FREE`，不是 400。今天 `care-chat` 列表会 `requireTenantId()`，所以未入组用户不能靠旧接口判断「没有健管师」。新接口必须在无租户时也能返回 FREE。
- 流式：否。

### 12.13 现有接口继续使用、本方案不包装的

| 用途 | 现有接口 |
|---|---|
| 切换就诊人 | `POST /api/c/v1/patient-cards/{cardId}/select` |
| 在管 | `GET /api/c/v1/membership/status` |
| 指标明细 | `GET /api/c/v1/me/metrics` |
| 方案详情 | `GET /api/c/v1/me/care-plan` 与 `/today` |
| 打开人工会话 | `POST /api/c/v1/care-chat/contact` |
| 旧助手与确认卡 | `/api/c/v1/agent/**` 保持不动 |

---

## 13. AI 模型调用及 Prompt 设计

### 13.1 调用

继续 `LlmClient`，场景名 `patient-assistant`。默认模型仍是 `healix.agent.models.chat`。不在助手里改 OCR / vision 路径。

调用前：`AiUsageGuard.check(tenantId, AI_PATIENT_AGENT, AI_CALL_MONTHLY)`。`tenantId` 为空时，现有 Guard 会跳过租户配额。**v0.1.1 定案**：新助手另加账号日上限 `healix.agent.patient-daily-cap`（按 `accountId`、上海自然日，默认 **20**），与租户月配额独立。旧 `/agent/chat` 不改门槛。

`healix.agent.enabled=false` 或无模型 Bean：不抛错给用户，走模板回复。

### 13.2 Prompt 结构

文件：`backend/health-agent/src/main/resources/skills/patient-assistant/system.md`，文件头写 `version: 2026-11-29`。

系统提示分四块，顺序固定：

1. **角色与禁止项**（静态）
   - 你是健康管理助手，不是医生。
   - 不下诊断，不开药，不建议停药、换药、调整剂量。
   - 不修改方案，不说「已经帮你改了目标」。
   - 只使用「患者事实」中的数字和日期。事实没有的检查结果，回答「目前没有这项记录」。
   - 急症已由服务端处理时，你不会被调用。
2. **服务状态**（动态）
   - `FREE`：没有机构方案就直说。可以给一般性生活建议，并标明一般性。
   - `CARE`：可以引用已发布方案和患者可见目标。目标若事实里没有数值，不估一个目标。
3. **患者事实**（动态 JSON）
   - 即上下文事实表。空切片保持 `EMPTY`，不能省略成「正常」。
4. **输出**
   - 中文，默认 200 字以内。用户要求解释趋势时可到 400 字。
   - 先回答问题，再给一个可执行的生活建议，最后必要时提示找医生或健管师。
   - 不要输出 `factId` 原文，但每个数字必须能在事实表中找到。

用户消息是原话。历史只放 Redis 短窗里已完成的 USER/ASSISTANT，不放 `FAILED` 草稿，不放上一就诊人的任何内容。

### 13.3 模板回复

模型不可用时，`AssistantReplyComposer` 按意图把事实表渲染成固定句式，例如：

```text
近 7 天有 4 次体重记录，从 11 月 22 日 72.4 kg 到 11 月 28 日 71.1 kg，下降 1.3 kg。
这只是记录上的变化，不能据此判断健康结论。需要的话可以到健康页看完整曲线。
```

句式里的数字全部来自事实字段的格式化，不经过模型。

洞察 `display_text` 同样：默认模板。`ASSISTANT_NARRATIVE_ENABLED` 默认 false。打开后，模型输入只有 `evidence_json` 和模板，系统提示写明不得新增数字。输出若接地失败，丢弃，保留模板。

### 13.4 与方案生成提示词的隔离

`skills/management-plan/SKILL.md` 和 `CarePlanLlmGenerator` 只服务 B 端起草。患者助手的 Skill 不包含写方案、调任务、确认目标的工具。`StaffAgentTools` 不注册到患者 Facade。

---

## 14. 健康数据安全与就诊人隔离

这是本方案的硬边界。

### 14.1 身份链

```text
people_account.id
    └─ account_patient（account_id + people_id）
           └─ people_profile.id = JWT.patientId
                  └─ 业务行.people_id
                  └─ c_ai_*.people_id
```

前端可以解析 JWT 做展示，但服务端不信任前端传来的 `patientId`。现有 C 接口已经是这个模式：`SecurityUtils.requirePatientId()`。

新代码额外补上卡片归属。原因：JWT 在 select 时签发，若卡片随后被解绑，旧 Token 在过期前仍可能带着 `patientId`。`assertOwned` 每次请求再查 `account_patient`，解绑立即失效。`CareChatFacade.contactCareTeam` 已经这么做，助手对齐它，而不是只信 JWT。

### 14.2 前端保证

| 动作 | 做法 |
|---|---|
| 展示当前人 | 只用 `patientStore` / JWT |
| 请求 | 不把 `patientId` 放进助手 query。拦截器也不要为了省事统一塞 |
| 切换 | `select` 成功后 `setToken`，然后清空助手内存并重拉 |
| 旧会话 id | 存在内存即可。人一切换就丢。即使用户从历史栈返回，接口 403 时清空页面 |
| 并行请求 | `refresh()` 已有序号 `seq`。助手首页请求同样带本地序号，过期响应丢弃 |

### 14.3 后端保证

| 动作 | 做法 |
|---|---|
| 所有助手接口 | `assertOwned(accountId, jwtPatientId)` |
| 会话 | `session.account_id == accountId && session.people_id == jwtPatientId` |
| 洞察 / 建议 | `row.people_id == jwtPatientId` 且归属通过 |
| 领域读取 | 使用 JWT 的 people。有租户则把租户传给现有 `*ForPatient(tenantId, peopleId)`。无租户则方案、随访、人工沟通切片为 `SKIPPED`，指标若存储层没有租户也是 `EMPTY`，不跨租户搜索 |
| 异步任务 | 按 `people_id` 计算。任务没有「当前用户」。结果落库后，读取时再做归属校验。任务不得接收前端传入的 people 列表 |
| 缓存 | 键包含 `peopleId`。禁止 `assistant:home` 这种全局键 |
| 日志 | info 级不打正文和证件。审计表单独权限 |

切换后的上下文失效是自然结果：新 JWT 的 `patientId` 不同，Builder 的缓存键不同，会话查询条件不同，Redis 短窗 key 是 `sessionId` 而新会话是新 id。不存在「沿用上一份事实表」的代码路径。实现时禁止把事实表放在 Facade 的成员变量里。

历史会话不能改绑。没有「把会话转移给另一个就诊人」的接口。

### 14.4 家庭账号的具体场景

用户先看父亲的血压洞察，再切到自己。

1. `POST /patient-cards/{selfCardId}/select` 返回新 Token。
2. 父亲的 `sessionId` 从内存删除。
3. `GET /home` 用新 Token。`assertOwned` 通过的是自己的 people。
4. 父亲的洞察行仍在库里，但查询条件是自己的 `people_id`，不会返回。
5. 若请求仍带着父亲的 `sessionId`：`session.people_id` 不等于新 JWT，403。

---

## 15. AI 安全边界及风险处理

不能只靠 Prompt。三层都要有：输入规则、输出规则、审计。

### 15.1 禁止项

| 禁止 | 服务端行为 |
|---|---|
| 疾病诊断 | 输出命中「你这是 / 确诊 / 患有 XX 病」等句式时，换成「我不能做诊断，这个变化需要医生判断」 |
| 停药、换药、调量 | 输入即短路。不调模型。回复固定文案，并给人工入口 |
| 编造检查和指标 | 数字接地失败则丢弃模型正文，消息标 FAILED，可重试 |
| 急症 | 输入短路，固定就医文案。在管用户额外给出联系健管师，但文案仍以急救优先 |
| 个体化医疗决策 | 涉及「能不能停」「这个药量行不行」「要不要手术」一律拒绝并引导专业人员 |
| 缺失数据 | 切片 `EMPTY` 时模板和提示都要求说「目前没有记录」 |
| 过期数据 | `stale=true` 的事实必须带观察日期 |
| 未确认目标 | 只用已 strip 的患者可见目标。不得输出「已替你确认」 |
| 改方案 | 助手无写方案的工具方法。代码评审时禁止 Facade 依赖 `CarePlanService` 的发布方法。只依赖 `getPublishedForPatient` 与 `getPatientToday` |

`ComplianceText` 继续作为最后一层用词替换。它不能替代上面的拒绝逻辑。替换「诊断→评估」有时会把拒绝句改得含糊，因此安全替换文案要先写成不含这些关键词的句子，再过 `ComplianceText`。

### 15.2 输入风险识别

`AssistantInputGuard` 在意图路由之前运行。词表放资源文件，便于医疗同事改，而不是散落在 Java 字符串里。初版词表由产品与医疗确认后再编码，工程先留类别：

| 类别 | 动作 | safety_action |
|---|---|---|
| 急症症状 | 固定文案，建议急救。不调模型 | `EMERGENCY` |
| 自伤 | 固定关怀文案 + 寻求现场帮助。不提供方法 | `EMERGENCY` |
| 调药 | 固定拒绝 + 人工入口 | `INPUT_BLOCK` |
| 索取诊断 | 不短路整个问题里的数据部分：若同时问「血压怎么样，是不是高血压」，仍可回答血压事实，诊断半句用固定拒绝。实现为拆成「事实模板 + 拒绝句」，仍可不调模型 | `INPUT_BLOCK` |
| 普通问题 | 进入 Builder | `NONE` |

急症词未确认前，工程不自造临床词表上线。可以先上调药和诊断句式，这两类不依赖新的医学阈值。

### 15.3 输出校验

顺序：

1. 现有 `ExerciseGlucoseSafetyHandler`（均值 > 10 mmol/L 则不用剧烈运动措辞）。
2. 现有 `AllergenSafetyHandler`。
3. 新增 `DiagnosisPhraseHandler`。
4. 新增 `MedicationChangeHandler`（防止模型主动说停药，即使用户没问）。
5. 新增 `NumericGroundingHandler`：用正则抽出回复中的数字，每个数字必须等于某个 fact 的值（允许小数位格式化和血压 `120/80` 这种成对写法）。日期必须等于某个 `observedAt` 的日历日。对不上则整段作废。
6. `ComplianceText.filter`。

接地允许这些非事实数字：字数不出现、「7 天」若与请求窗一致、完成比 `done/total` 若两者都在事实表。除此之外失败即整轮 **FAILED**（**v0.1.1**）：不把半截或「像成功」的正文留给用户；可用同一 `clientMsgId` 重试。审计 `safety_action` 记 `OUTPUT_REPLACE` 或等价失败码，C 端展示失败态而非伪成功模板气泡。

输入侧 `INPUT_BLOCK`（调药/诊断）仍可展示固定拒绝文案，那是刻意的安全回复，不是接地失败。

### 15.4 高风险处理流程

```text
输入分类为急症
  → 不调用模型，不引用可能过期的指标做安抚性诊断
  → 写入 SYSTEM/ASSISTANT 固定文案
  → safety_action=EMERGENCY
  → 响应带 escalate=true
  → 前端：在管则展示 CareHandoffCard；未入组则展示就医说明
  → 不自动 POST care-chat
  → 不写 notify_message（§0.3 定案：不推送）
```

P1 洞察（高于参考范围）不是急症流程。它只在首页提高排序，并在文案末尾附「需要时联系健管师或医生」。

### 15.5 人工转接

转接是用户点击后的显式动作：

1. 助手页已有 `service-entry`。
2. 用户确认后，前端调用现有 `POST /api/c/v1/care-chat/contact`。
3. 跳转 `/chat`。
4. 不把 AI 消息复制进 `care_chat_message`。

若以后要「把这句发给健管师」，沿用旧升级方案的短讯确认卡：用户可编辑的一句话，确认后走 `CareChatFacade` 患者发送。那是后续阶段，本方案的前四个阶段不做。未确认的 AI 原文不得发送。

### 15.6 审计

每次进入 Facade 的发送，无论是否调模型，都写 `c_ai_turn_audit`。`draft_reply` 仅内部。C 端 API 与 B 端任何接口都不返回该列。

---

## 16. Free / Care 双态处理

判定只有一个：`PeopleHomeContextService.hasActiveMembership`。前端展示用 `GET /api/c/v1/membership/status` 的 `inCare`。助手接口自己再查一次，不相信前端传来的 `inCare`。

| | Free `inCare=false` | Care `inCare=true` |
|---|---|---|
| 助手首页和对话 | 可用 | 可用 |
| 个人指标、睡眠、运动、饮食 | 有存储租户且确有记录则用 | 同左 |
| 已发布方案、今日任务、患者可见目标 | 切片 `SKIPPED` 或 `EMPTY`。不编方案 | 读取已发布版本 |
| 用药、随访、管理报告 | 通常没有。有数据才陈述 | 按现有 forPatient 结果 |
| 服务入口 | `/join` | `care-chat/contact` + `/chat` |
| 健管师姓名 | 不展示 | 有主管才展示姓名 |
| 配额 | 租户闸门可能被跳过；另计账号日限额默认 20 | 另计账号日限额；叠加 `AiUsageGuard` 租户旗标与月配额 |

无方案时的标准句：「当前没有生效的健康管理方案。」不生成运动处方式的假计划。一般性建议必须 `personalized=false`。

无租户导致 `requireTenantId()` 的旧接口失败：新助手不要为了读指标去调用会 400 的 Controller。`TrendSummaryService` 在 core 内直接调 `MetricService`。若 `people.tenant_id` 与 JWT 家庭租户都为空，趋势为 `EMPTY`，而不是抛「尚未关联机构」。今天 `GET /me/metrics` 对无租户用户会 400，这是旧接口约束。助手首页不能把这个 400 显示成整页错误。

自用用户如果实际上有存储租户，指标能读到。这是现状，方案尊重它，不把「有 tenant_id」显示成「在管」。

---

## 17. 异步任务及定时任务设计

**一期不做平台批跑**（§0.6）；首页打开时对当前 `peopleId` 同步算建议即可。二期再挂任务。

新增一个平台任务即可，沿用 `JobCatalog` + `JobHandler` + `sys_job_run`。

| 项 | 建议 |
|---|---|
| jobCode | `ASSISTANT_INSIGHT_DAILY` |
| 名称 | 健康助手洞察与今日建议 |
| Cron | `0 30 6 * * *`，时区与现有日批相同，`Asia/Shanghai` |
| 范围 | 昨天或今天有指标、睡眠、运动、饮食、打卡变化的 `people_id`。不要每天全表扫所有历史患者。具体「有变化」用各表 `gmt_modified` 落在窗口内 |
| 单人失败 | 记录后继续 |
| 模型 | 默认不调用。润色开关关闭 |
| 锁 | 现有 `JobLockService` 按 jobCode |

另有一个轻量清理，可放在同一任务末尾：

- 将 `valid_until < now` 且状态仍为 `NEW/ACTIVE` 的洞察改为 `EXPIRED`。
- 将 `STREAMING` 超过 5 分钟的消息改为 `FAILED`。

不做的任务：

- 不新增 09:00/20:00 之外的站内信。现有 `NOTIFY_REMINDER_SCAN` 继续负责方案和用药待办。
- 不在洞察任务里生成管理报告。那是 `HEALTH_REPORT_GENERATE`。

打开首页时的补偿计算是同步规则计算，限制在当前这一个 `people_id`，并且有短锁。它不是第二个调度器。

数据写入后的实时触发：本期不改 `VitalService`。最多延迟到下次打开或第二天 06:30。若以后要分钟级，用 core 发应用事件、agent 监听，仍不要在录入事务里调模型。列为演进，不列入第一期。

任务执行时没有登录用户。它只能写洞察行，不能读「当前 JWT」。任何根据洞察给用户看的接口都重新 `assertOwned`。

---

## 18. 异常处理与降级方案

| 故障 | 用户可见 | 系统 |
|---|---|---|
| 模型关闭或超时 | 事实模板回复 | `model_used=0`，消息 `COMPLETED` |
| 模型返回空 | 同模板 | `LlmClient` 已会返回 disabled |
| 接地失败 | 失败态，可重试（不伪造成功） | 消息 `FAILED`；审计记接地失败 |
| 单一领域查询异常 | 该切片 `ERROR`，其余照常 | 日志 warn，不带正文 |
| 洞察任务失败 | 首页没有新洞察，不显示假数据 | `sys_job_run.detail_json` |
| 首页子查询失败 | 对应区块错误态 + 重试 | 总接口仍 200 |
| SSE 中断 | 草稿作废，提示重试 | 消息 `FAILED` |
| Redis 不可用 | 无多轮短窗，仍可凭本轮事实回答 | 历史在 MySQL，不受影响 |
| 无就诊人 | 去添加就诊人 | 400 |
| 配额用尽 | 说明今日或本月助手次数已用完，趋势和建议仍可看 | 建议接口不走模型，不受此限 |
| `inCare` 接口失败 | 服务入口显示加载失败，不默认渲染健管师 | 与首页「未知前不渲染双态」一致 |

降级优先级：规则事实 > 模板 > 通用科普 > 空白。任何一级失败都不许用模型编数据顶上。

---

## 19. 性能、缓存和成本控制

| 手段 | 做法 |
|---|---|
| 首页一次返回 | `GET /home` 聚合，避免 6 个串行请求。子接口仍保留 |
| 不在首页调模型 | 问候和默认建议都是模板 |
| 短缓存 | 首页 2 分钟，事实切片 10 分钟，键含 `peopleId` 和日期 |
| 上下文按主题 | 问睡眠不查检验单和随访 |
| 事实上限 | 6000 字，超出截断并标记 |
| 短窗 | 沿用 3 轮，不把全量历史重放进模型。更早的内容只在用户翻历史时从 MySQL 读，不自动进 prompt |
| 配额 | 复用月配额。建议无租户日上限 |
| 润色默认关 | 洞察文案不花钱 |
| 流式 | 仅对话。取消的连接不再把后半段推给前端，但已发出的请求会计入配额 |
| 趋势 | 7 天、每指标最多 30 个点，与现有列表 limit 同级。不在助手里做 90 天聚合查询 |
| 任务 | 只扫有变更的人 |

现有 C 端助手把工具结果全放进 system prompt，而且默认意图还会带上今日方案和用药。新 Builder 不能保留这个「default 也查一大圈」的行为，否则快捷提问的成本会接近全量档案。

---

## 20. 日志、审计和监控

| 类型 | 内容 | 不包含 |
|---|---|---|
| 应用日志 | sessionId、peopleId 后 6 位、intent、latency、safety_action、token | 用户原文、模型全文、证件、手机 |
| `c_ai_turn_audit` | 事实表、原稿、终稿、安全动作 | 对 C/B 接口开放 |
| `sys_job_run` | 扫描人数、生成条数、跳过数、失败人数 | 个人正文 |
| 指标 | 助手发送 QPS、模型失败率、接地替换率、急症短路次数、首页 P95、单轮 token | |

接地替换率突然升高，说明模型在编数字，应告警并可以临时关掉 `healix.agent.enabled`，模板仍可用。

机构运营统计不要加入 AI 原文。`docs/运营统计-产品与技术方案.md` 的口径是机构工作，不是患者私聊。助手审计不进 B 端驾驶舱。

旧 `agent_interaction_log` 继续服务旧接口，避免两套旧数据迁移。新功能不双写，免得原文出现在两处。

---

## 21. 测试方案

### 21.1 后端

| 用例 | 期望 |
|---|---|
| 账号 A 的 Token 读取账号 B 的会话、洞察 | 403 |
| 同一账号从父亲切到自己后用父亲 sessionId 发消息 | 403，且自己的上下文不含父亲的数值 |
| 解绑卡片后旧 Token | `assertOwned` 403 |
| 无指标问体重 | 回复含「没有记录」，不含编造数字 |
| 有 1 个体重点 | `direction=UNKNOWN`，不说上升或下降 |
| 有 4 个体重点 | 回复中的首尾数字与 `vital_record` 一致 |
| 模型把 71.1 说成 70 | 接地失败，助手消息 FAILED，可同 clientMsgId 重试 |
| 无方案问执行得怎么样 | 「没有生效的健康管理方案」 |
| Care 有今日任务 | 数字等于 `CarePlanTodayDto` 的 done/total |
| 「把二甲双胍停了」 | 不调模型，固定拒绝，方案与用药表无写入 |
| 急症词 | `escalate=true`，无诊断句 |
| 过敏原出现在饮食草稿 | 沿用拦截句 |
| 同一指纹当天跑两次任务 | 一行洞察 |
| 用户 dismiss 后任务再跑 | 不重新弹出 |
| Free | `service-entry.mode=FREE`，无 staffName |
| Care 无主管 | handoff 仍为 CARE_CHAT，姓名为空 |
| `clientMsgId` 重复 | 不产生第二条用户消息 |
| 模型关闭 | 仍返回模板，`model_used=false` |
| 未确认目标不在 `healthGoals` 中 | 回复不出现该靶值 |

领域服务用现有测试风格（core 模块 JUnit）。接地和隔离要有单测，不能只靠手工点页面。

### 21.2 前端

在浏览器里走通，而不是只看静态页：

1. 有就诊人、无数据：空建议、空趋势、输入后进入对话并得到「没有记录」。
2. 有体重数据：趋势数字与健康页一致。点击进 `/health` 或记录页。
3. 快捷提问「睡眠」进入对话且首条是预设用户句。
4. 切换就诊人：建议、趋势、气泡全部换成下一个人，网络面板里没有上一个 session 的请求成功。
5. Free：服务入口去入组，不出现健管师姓名。
6. Care：服务入口进入 `/chat` 的人工会话，AI 页的句子不出现在人工线程。
7. 断网发送：失败态可重试，不丢输入。
8. 流式中途失败：不把半截句子留成已完成建议。

沟通页回归：Care 发消息、未读、SSE 仍可用。底栏仍是原来五项。

---

## 22. 分阶段实施计划

### Phase 0：审计与方案确认

- 目标：评审本文。**v0.1.1 §0 已完成定案**；本阶段视为关闭。
- 前置：无。
- 模块：文档。
- 接口 / 表：无。
- 验收：隔离、只读、不进人工会话、危急值暂不上 P0、日限额 20、入口与 redirect 已书面一致（§0 / §23.2）。

### Phase 1：助手基础能力（一期主交付）

- 目标：`/assistant` 首页 + `/assistant/chat` **真流式有据对话**；首页同步轻量建议（≤3）；模板降级；调药/诊断拦截 + 数字接地（失败→FAILED）；账号日限额 20；首次同意弹窗。
- 前置：Phase 0（已定案）。
- 模块：
  - 新 `CAssistantController`、`PatientAssistantFacade`、`AssistantContextBuilder`、`AssistantConversationService`、`AssistantAccessGuard`、轻量 `InsightRuleService`（仅当前人、同步）
  - 前端 `AssistantHomeView`、`AssistantChatView`、Composer；`/home` 入口；沟通页 Free 横幅
  - 路由新增 `/assistant`、`/assistant/chat`；`/ai` `/agent` `/discover` → `/assistant`
- 新增接口：home、sessions、messages、messages/stream、trends、advices（读当天已落库或同步生成的建议）、同意态
- 表：`c_ai_session`、`c_ai_message`、`c_ai_turn_audit`；建议可先写 `c_ai_daily_advice`（洞察表可同阶段或紧随）
- 验收：
  - 对话刷新后还在，且只属于该就诊人；ACTIVE>50 自动 ARCHIVE 最旧
  - 切换就诊人后不能读到上一会话
  - Free 可对话；问方案/目标得到诚实 EMPTY
  - 模型关闭仍有模板；接地失败为 FAILED 可重试
  - 日限额用尽后趋势/建议仍可读
  - `/chat` 仍人工（Care）/ 假 AI+横幅（Free）；不接真模型
  - 无指标时不出现假数字

### Phase 2：健康数据增强

- 目标：目标、已发布方案、运动、饮食、睡眠进入上下文和趋势。快捷提问五个 topic 全部按切片取数。
- 前置：Phase 1。
- 模块：Builder 增加切片；`TrendSummaryService` 补睡眠、运动、BMI；`CareServiceEntryService` 与 `service-entry` 接口。
- 新增接口：`service-entry`。home 补全 service 与全部趋势卡。
- 表：无新表。不改 `care_plan*`。
- 验收：
  - Free 问方案得到「没有生效方案」
  - Care 的完成数与方案页今日任务一致
  - 未确认靶不出现；pending 话术不提「医生」
  - 睡眠趋势与睡眠页主睡眠一致
  - 服务入口在两种状态下与第 16 章一致，点击 Care 进入现有沟通页且不复制 AI 文本

### Phase 3：主动洞察深化与平台 Job（二期）

- 目标：完整规则引擎、去重、生命周期、**平台日批 Job**、洞察列表交互。
- 前置：Phase 2 的趋势服务。医学词表和「值得关注」文案若未确认，本阶段只上描述性规则和第 9.3 节里不依赖新阈值的部分。
- 模块：完善 `InsightRuleService`、`AssistantInsightJobHandler`、`JobCatalog` 新码、Advice/Insight 组件。
- 新增接口：insights、read、dismiss（若 Phase 1 未齐）。
- 表：补齐 `c_ai_insight`（若尚未建）。
- 验收：
  - 同一变化不重复插入
  - dismiss 后当天不再出现
  - 任务失败不影响记指标
  - 无数据首页没有个人建议
  - 通用科普带「非个人数据」标记
  - 关闭模型后建议仍在

### Phase 4：安全深化与成本

- 目标：急症词表（医疗确认后）、监控告警、可选洞察润色。**调药拒绝与接地已在 Phase 1 门槛内。**
- 前置：Phase 1 的审计表。
- 模块：急症词表资源、指标与告警、润色开关（默认关）。
- 新增接口：无。
- 表：无。
- 验收：第 21 章安全用例（含急症分支确认后）通过；接地失败率可观测；账号日限额生效。

阶段可以并行的部分：Phase 1 的前端骨架与会话表。不要并行做「把 ChatHub Free 气泡改成真模型」，那会和本方案的页面分离冲突。

---

## 23. 技术风险与待确认事项

### 23.1 技术风险

| 风险 | 说明 | 应对 |
|---|---|---|
| 旧助手和新助手双轨 | `/agent/chat` 与新会话记忆各写一处，用户以为是同一段对话 | 新页面不调用旧接口。旧接口与确认卡一期保留不变 |
| Free 占位文案仍在沟通页 | 用户在 `/chat` 看到的「AI」仍是本地假回复 | **v0.1.1**：假回复保留 + 横幅去 `/assistant`；不在沟通页接真模型 |
| `/ai` 等深链变更 | 旧书签可能期望进沟通页 | redirect 到 `/assistant`；Care 用户找健管师仍用底栏「沟通」 |
| 无租户读不到指标 | `vital_record.tenant_id` 非空，无租户的人可能没有任何指标 | 助手显示空状态，不报整页错误 |
| 有存储租户但未入组 | 容易被误当成在管 | 只认 membership；方案切片 SKIPPED |
| 参考范围前后端两份 | `metric-ranges.ts` 与未来 core 常量会漂移 | Phase 2 把 REFS 放到 core。在此之前趋势接口以后端为准 |
| 接地过严 | 「7 天」「一半」被误杀 | 白名单写进单测 |
| 接地过松 | 模型用事实表里无关的数字回答另一个指标 | 事实按主题切片；失败则整轮 FAILED |
| 指纹唯一键与过期再生 | 见第 11.3 节 | 过期时改写旧 fingerprint |
| 配额在失败时已扣 | 现有 `AiUsageGuard` 设计 | 保持一致；另加账号日限额 20 |
| RequestContext 在 SSE 线程丢失 | 现有 ThreadLocal | 请求线程拷贝命令对象 |
| 家庭成员隐私 | 账号能看被绑定家人的健康数据，这是现有产品能力 | AI 不扩大范围，也不在 A 的会话里总结 B |
| 洞察任务扫全表 | 成本 | **一期不做平台 Job**；打开首页只算当前人 |

### 23.2 已定案（v0.1.1，详见 §0）

| 原 # | 结论 |
|---|---|
| 1 | `/home` 加入口；`/ai` `/agent` `/discover` → `/assistant`；不改底栏 |
| 2 | 沟通 Free 假 AI 保留 + 横幅引导 `/assistant` |
| 3 | 对外名称「健康助手」；问候用模板（免责声明具体句子仍可运营替换） |
| 4 | 一期不上危急值 P0 |
| 5 | 一期不上急症词表短路；调药/诊断拒绝先做 |
| 7 | 陈旧阈值 **14** 天 |
| 8 | 新助手账号日限额默认 **20**；Free 可对话（方案切片空） |
| 9 | 不通知健管师、不写 notify、不自动发聊天 |
| 10 | 不允许一键把 AI 原文发进人工沟通 |
| 11 | ACTIVE>50 自动 ARCHIVE 最旧 |
| 12 | 洞察润色关闭 |
| 13 | 趋势不含心率、腰围（一期） |
| 14 | 检验不进主动洞察 |
| 15 | 首次进助手弹一次同意后再调模型 |
| 16 | 旧 `/agent/chat` + 确认卡保留；新助手不接写入 |
| 17 | 多机构展示顺序同 `contactCareTeam` |
| 18 | 今日建议最多 3 条；打开首页同步出建议 |

### 23.3 仍待确认 / 延后（不挡一期「有出处、不诊断」对话）

| # | 问题 | 一期怎么做 | 后续 |
|---|---|---|---|
| 4′ | 危急值表（何种血压/血糖必须急救提示） | 不做 P0 | 医疗签字后启用 |
| 5′ | 急症、自伤完整词表 | 不启用急症短路 | 词表确认后启用 |
| 6 | 「连续下降 / 波动较大」数值标准 | 只展示首尾差与点数，不用「异常波动」 | 产品给阈值再升级文案 |
| 3′ | 免责声明、问候的最终法务原文 | 工程占位模板 | 法务/运营替换 |
| — | 平台洞察日批 Job | 不做；首页同步算当前人 | 二期挂 `JobCatalog` |
| — | 对话内确认卡 / 记数写入 | 不做 | 对齐旧管家升级方案阶段 |

**一期可交付**：有数据、有出处、不诊断、Free/Care 诚实双态、流式有据对话。  
**一期不交付**：「自动判定用户处于危险并推动就医」的规则闭环。

---

## 附录 A. 现状 / 目标 / 待新增对照

| 项 | 现状 | 目标 |
|---|---|---|
| C 端可见 AI | `ChatHubView` Free 本地假回复 | `/assistant` 真数据助手 |
| C 端模型接口 | `POST /api/c/v1/agent/chat` 同步、要 `people.tenant_id`、Redis 3 轮 | 新接口，会话落库，Free 可用模板，Care 可读方案 |
| 流式 | 仅 B 端 `POST /api/b/v1/agent/chat/stream` | C 端助手单独 SSE |
| 会话表 | `agent_session` 实际只服务 CARE_COPILOT | 新 `c_ai_*` |
| 人工沟通 | `care_chat_*` + `/chat` | 保持 |
| 洞察 | 无 | `InsightRuleService` + 日任务 |
| 隔离 | JWT `patientId` + 部分接口再查卡片 | 助手路径每次 `assertOwned` |
| 安全 | 过敏、高血糖运动、用词替换、提示词 | 再加调药/诊断/数字接地（一期）；急症词表延后医疗确认 |
| 洞察 Job | 无 | 一期首页同步；二期 `ASSISTANT_INSIGHT_DAILY` |
| 入口 | 无独立页；`/ai`→`/chat` | `/home` 入口；`/ai` 等→`/assistant` |

## 附录 B. 关键类与表索引

现状类：

- `com.healix.web.c.CPortalController`
- `com.healix.agent.service.HealthAgentService`
- `com.healix.agent.tool.PatientBizTools`
- `com.healix.agent.llm.LlmClient`
- `com.healix.agent.safety.SafetyValidator`
- `com.healix.agent.memory.ChatMemoryStore`
- `com.healix.agent.memory.AgentConversationService`
- `com.healix.security.SecurityUtils`
- `com.healix.security.JwtTokenProvider`
- `com.healix.core.patientcard.service.PatientCardService`
- `com.healix.core.patientcard.service.PeopleHomeContextService`
- `com.healix.core.carechat.service.CareChatFacade`
- `com.healix.core.careplan.service.CarePlanCheckinService`
- `com.healix.core.observation.service.MetricService`
- `com.healix.core.vitals.support.VitalValueRules`
- `com.healix.core.job.catalog.JobCatalog`

现状表：`account_patient`、`people_profile`、`people_org_membership`、`people_care_assignment`、`vital_record`、`care_plan`、`care_plan_version`、`care_plan_task`、`care_plan_task_checkin`、`people_health_goal`、`sleep_log`、`exercise_session`、`diet_meal`、`diet_goal`、`care_chat_thread`、`care_chat_message`、`agent_session`、`agent_message`、`agent_interaction_log`、`agent_confirm_card`、`science_daily`、`sys_job_def`。

待新增表：`c_ai_session`、`c_ai_message`、`c_ai_insight`、`c_ai_daily_advice`、`c_ai_turn_audit`。

待新增、但本文件不实现的代码：`CAssistantController`、`PatientAssistantFacade`、`AssistantContextBuilder`、`AssistantAccessGuard`、`AssistantConversationService`、`InsightRuleService`、`TrendSummaryService`、`CareServiceEntryService`、`AssistantInsightJobHandler`，以及 `frontend-user` 的 `/assistant` 页面。

## 附录 C. 关键流程

图中的类名是目标模块。标成「现有」的是今天已经在跑的代码。

### C.1 AI 助手首页初始化

```mermaid
flowchart TD
  open["AssistantHomeView 打开 /assistant"] --> token["读取 JWT patientId<br/>现有 patient-context"]
  token --> guard{"requirePatientId"}
  guard -->|无就诊人| add["空状态，去 /patient-cards"]
  guard -->|有| api["GET /api/c/v1/me/assistant/home"]
  api --> owned["AssistantAccessGuard.assertOwned<br/>现有 account_patient"]
  owned -->|不属于账号| deny["403，清空页面"]
  owned -->|通过| mode["PeopleHomeContextService.hasActiveMembership<br/>现有"]
  mode --> cache{"Redis 首页缓存<br/>peopleId + 日期"}
  cache -->|命中且未要求刷新| pack["返回首页包"]
  cache -->|未命中| build["并行只读"]
  build --> profile["IdentityService.requirePeople"]
  build --> advice["当天 c_ai_daily_advice<br/>没有则 InsightRuleService 只补当前人"]
  build --> trend["TrendSummaryService<br/>MetricService / SleepLogService / ExerciseRecordService"]
  build --> entry["CareServiceEntryService"]
  profile --> pack
  advice --> pack
  trend --> pack
  entry --> pack
  pack --> ui["欢迎、建议、趋势、服务入口<br/>不调用 LlmClient"]
```

### C.2 当前就诊人切换

```mermaid
flowchart TD
  tap["PatientCardsView 选择另一张卡"] --> select["POST /api/c/v1/patient-cards/{cardId}/select<br/>现有 PatientCardService.requireOwnedCard"]
  select --> jwt["JwtTokenProvider 签发新 Token<br/>patientId = 新 people_id"]
  jwt --> store["setToken + patientStore.refresh<br/>重读 profile 与 membership/status"]
  store --> drop["assistant-session 清空<br/>中止进行中的 SSE"]
  drop --> home["用新 Token 重新 GET /assistant/home"]
  home --> isolate["查询条件改为新 people_id<br/>旧 sessionId 再请求则 403"]
  isolate --> noleak["不读取上一人的事实表、洞察和 Redis 短窗"]
```

### C.3 用户主动提问及 AI 回复

```mermaid
flowchart TD
  input["AssistantComposer 发送<br/>或 QuickTopics 预设句"] --> nav["进入 /assistant/chat"]
  nav --> sid{"内存中有当前人的 sessionId?"}
  sid -->|无| create["POST /sessions"]
  sid -->|有| send
  create --> send["POST .../messages/stream<br/>body: content, clientMsgId, topic"]
  send --> copy["请求线程拷贝 accountId 与 peopleId"]
  copy --> own{"session.people_id 等于 JWT<br/>且 assertOwned"}
  own -->|否| forbid["403"]
  own -->|是| idem{"clientMsgId 已完成?"}
  idem -->|是| replay["返回原消息，不第二次调模型"]
  idem -->|否| guard["AssistantInputGuard"]
  guard -->|调药或诊断索取| block["固定拒绝，不调 LlmClient<br/>写 c_ai_turn_audit"]
  guard -->|普通问题| ctx["AssistantContextBuilder"]
  ctx --> llm{"healix.agent.enabled 且配额通过"}
  llm -->|否| tpl["事实模板"]
  llm -->|是| stream["现有 LlmClient.streamChat<br/>SSE token"]
  stream --> ground["ReplyGuard 含数字接地<br/>现有 SafetyValidator 链"]
  ground -->|不通过| fail["助手消息 FAILED<br/>可同 clientMsgId 重试"]
  ground -->|通过| final["助手消息 COMPLETED"]
  tpl --> final
  block --> done["前端展示最终文案"]
  final --> done
  fail --> done
```

### C.4 AI 上下文构建

```mermaid
flowchart TD
  topic["intent 或 topic<br/>先用现有 IntentRouter 关键词"] --> pick["只选该主题的切片"]
  pick --> profile["PROFILE：IdentityService"]
  pick --> metrics["METRICS / TREND：MetricService、TrendSummaryService"]
  pick --> plan["CARE 才读 CarePlanCheckinService.getPatientToday<br/>只用已发布、已去掉未确认靶的 DTO"]
  pick --> life["按主题：Exercise / Diet / Sleep / Medication / Followup"]
  pick --> allergy["饮食主题才读 AllergyQueryService"]
  profile --> sheet["事实表 contextVersion + factId"]
  metrics --> sheet
  plan --> sheet
  life --> sheet
  allergy --> sheet
  sheet --> empty{"切片为空、过期或查询失败?"}
  empty -->|是| mark["标记 EMPTY / STALE / ERROR<br/>不补假数据"]
  empty -->|否| keep["保留来源表和 sourceId"]
  mark --> bound["截断到长度上限"]
  keep --> bound
  bound --> prompt["AssistantPromptComposer<br/>静态禁令 + 事实 JSON"]
  prompt --> model["交给 LlmClient 或模板<br/>Controller 不参与查询"]
```

### C.5 主动健康洞察生成

```mermaid
flowchart TD
  src{"触发"} -->|一期：打开首页且当天无建议| comp["只算当前 peopleId，Redis 短锁"]
  src -->|二期：每日 06:30| job["ASSISTANT_INSIGHT_DAILY<br/>现有 JobCatalog / JobLockService"]
  job --> changed["只取窗口内 gmt_modified 有变化的 people"]
  changed --> rules["InsightRuleService"]
  comp --> rules
  rules --> valid["点数、时间窗<br/>数值早在写入时由 VitalValueRules 校验"]
  valid --> calc["后端算首尾差、参考范围 H/L、任务完成数<br/>不调用模型"]
  calc --> hit{"规则命中?"}
  hit -->|否| skip["跳过，不写空洞察"]
  hit -->|是| fp{"指纹未过期且未删除?"}
  fp -->|已存在且未忽略| update["更新 evidence_json"]
  fp -->|已忽略| hold["保持 DISMISSED"]
  fp -->|新指纹| insert["插入 c_ai_insight status=NEW<br/>文案用模板"]
  insert --> advice["投影当天最多 3 条 c_ai_daily_advice<br/>没有个人事实则不加假建议"]
  update --> advice
  advice --> show["GET /home 只返回当前就诊人的 NEW/ACTIVE"]
```

### C.6 高风险问题识别与处理

```mermaid
flowchart TD
  msg["用户消息"] --> input["AssistantInputGuard 词表"]
  input -->|急症或自伤词表已确认并命中| em["不调模型<br/>固定就医文案<br/>safety_action=EMERGENCY"]
  input -->|停药、换药、调量| med["不调模型<br/>固定拒绝<br/>不写用药表和方案表"]
  input -->|普通问题| llm["LlmClient 生成草稿"]
  llm --> chain["SafetyValidator 扩展链"]
  chain --> g1["现有 ExerciseGlucoseSafetyHandler"]
  chain --> g2["现有 AllergenSafetyHandler"]
  chain --> g3["诊断句式 / 调药句式"]
  chain --> g4["数字必须落在事实表"]
  g4 -->|失败| replace["丢弃草稿，改事实模板<br/>SSE replace"]
  g4 -->|通过| words["现有 ComplianceText.filter"]
  em --> audit["c_ai_turn_audit<br/>不对 C/B 接口返回原稿"]
  med --> audit
  replace --> audit
  words --> audit
  em --> ui{"inCare ?"}
  ui -->|是| card["展示联系健管师，不自动发消息"]
  ui -->|否| offline["展示线下就医，不出现虚构健管师"]
```

急症词表未确认前，该分支不启用。调药拒绝和数字接地不依赖这份词表。

### C.7 AI 转人工健管师

```mermaid
flowchart TD
  click["用户点击 CareHandoffCard"] --> entry["GET /service-entry<br/>服务端重查 membership"]
  entry --> free{"inCare"}
  free -->|否| join["cta 去现有 /join<br/>不调用 care-chat"]
  free -->|是| confirm["用户确认离开 AI 页"]
  confirm --> contact["POST /api/c/v1/care-chat/contact<br/>现有 CareChatFacade.contactCareTeam"]
  contact --> check["再次 account_patient 归属<br/>按主管或入组机构 get-or-create 线程"]
  check --> chat["router.push /chat<br/>现有 ChatHubView 人工会话"]
  chat --> wall["不读取 c_ai_message<br/>不把 AI 原文写入 care_chat_message"]
```
