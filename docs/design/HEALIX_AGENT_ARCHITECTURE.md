# Healix 两套智能体架构

整理日期：2026-12-02。依据当前代码，不是远期愿望。

本文回答两件事：健管端「健管智能体」和 C 端「健康助手」各自怎么跑；系统提示词、Skill、上下文现在分别放在哪、谁读取、一轮里怎么拼给模型。

## 1. 结论

这是两个产品，共用一个模型通道，不共用一套执行方式。

| | 健管智能体 | C 端健康助手 |
| --- | --- | --- |
| 谁在用 | 机构健管师 | 当前就诊人 |
| 要它干什么 | 办事：建档、抽记录、识单、起草方案和点评 | 说明：用这个人自己的记录回答问题 |
| 模型的位置 | 选工具。结果由工具做成草稿卡片 | 不负责算出健康数字 |
| 数字从哪来 | 工具和业务服务 | 只读查询事先算好的事实 |
| 写入 | 人在卡片上确认后才入库 | 不写任何健康数据 |
| 失败时用户看到 | 缺什么条件，用中文说 | 哪一项记录还没有，或这次没算出来。不出现内部词 |

现在的问题是 C 端被做成了健管端的缩小版：模型自己写一段话，再用正则检查里面每个数字。对不上就把整段回答作废，C 端看到「回答未通过数据核对」。用户问的是目标还差多远，系统回的是一道内部质检没过。

## 2. 现在代码里实际有什么

两边都在 `health-agent`，都用 LangChain4j 的 AiServices 做「模型选工具」。会话、权限、落库分开。

```text
健管师浏览器
  frontend-admin  AgentDrawer / 驾驶舱
        │  BAgentController
        ▼
  StaffAgentGateway          会话、鉴权、用量、交互日志
        ▼
  StaffReActRunner
        ├─ 点了芯片 → 强制一个工具
        └─ 自由输入 → StaffCockpitAgent 自己选工具
              ▼
        StaffAgentTools → 建档 / 抽取 / 识单 / 方案 / 点评
              ▼
        结构化草稿卡片。健管师确认后，业务服务才写入

就诊人 App
  frontend-user  /assistant
        │  CAssistantController
        ▼
  PatientAssistantFacade     会话、额度、输入检查、输出检查
        ▼
  PatientReActRunner
        ├─ 有模型 → 关键词先拉一截数据，再让 PatientAssistantAgent 选工具并写答案
        └─ 没模型 → 同一套关键词回落成能力清单或趋势摘要
              ▼
        PatientAssistantTools → AssistantContextBuilder（只读）
              ▼
        AssistantReplyGuard
              数字不在事实表里 → GROUNDING_FAIL，正文清空
              诊断/改药句式   → 换成安全拒答
              ▼
        气泡。失败时展示「这条回答没有生成成功」
```

对应类：

| 职责 | 健管端 | C 端 |
| --- | --- | --- |
| HTTP | `BAgentController` | `CAssistantController` |
| 编排 | `StaffAgentGateway` | `PatientAssistantFacade` |
| 执行 | `StaffReActRunner` | `PatientReActRunner` |
| 模型接口 | `StaffCockpitAgent` | `PatientAssistantAgent` |
| 工具 | `StaffAgentTools` | `PatientAssistantTools` |
| 一轮上下文 | `StaffAgentTurnContext` | `PatientAssistantTurnContext` |
| 会话 | `AgentConversationService` + `StaffSessionStore` | `AssistantConversationService`（`c_ai_session` / `c_ai_message`） |

健管端工具会产出草稿：`createArchiveDraft`、`extractChatRecords`、`generateCarePlan`、`reviseCarePlan`、`generateReportSummary`、`ocrLab` / `ocrExam` / `ocrMed` / `ocrAutoClassify`。问答类只读：`answerGeneralChat`、`patientContext`、`orgBrief`。

C 端工具只有四件只读的事：`listCapabilities`、`getVitalTrends`、`getPlanAndGoals`、`getServiceMode`。它们把 `AssistantContextBuilder` 的事实表收成一段文字交给模型。

## 3. 提示词、Skill、上下文现在怎么管

没有统一的提示词中心。三样东西分开放，一轮请求里再临时拼到模型上。

### 3.1 系统提示词：两处，互不读取

**选工具的那一句写死在 Java 接口上。** 健管端是 `StaffCockpitAgent` 的 `@SystemMessage`，C 端是 `PatientAssistantAgent` 的 `@SystemMessage`。`StaffCockpitAgentConfig` 只用 `AiServices.builder` 接上模型和 `@Tool`，没有动态替换这段话，也没有挂对话记忆。改角色规则要改这两个接口。

**干活的那一次调用，用 Skill 正文当系统提示词。** 方案、识单、饮食、报告点评、随访各自读自己的 `SKILL.md`，剥掉开头的 YAML，整篇作为 `LlmClient` 的 system。方案修订还会在 `CarePlanLlmGenerator` 里再追加一段「修订模式」规则。健管师自由问答不走 ReAct 那句注解，而走 `GeneralChatHandler`：`skills/general-chat/patient-system.md` 或 `org-system.md`，用占位符把当轮数据填进去。

`@Tool` 上的说明是第三段提示。模型选工具时同时看见系统提示词和这些说明。

### 3.2 Skill：每个调用方自己点名读文件

文件在 `backend/health-agent/src/main/resources/skills/<名称>/SKILL.md`。加载器是 `SkillMarkdown`：去掉 frontmatter，按路径缓存。没有注册表。

| 文件 | 谁读 | 发给模型的位置 |
| --- | --- | --- |
| `management-plan` | `CarePlanLlmGenerator` | 生成 / 修订方案的 system |
| `ocr-lab` / `ocr-exam` / `ocr-med` | `OcrRunner` | 识单的 system |
| `diet-recognize` | `DietRecognitionService` | 饮食识别的 system |
| `report-summary` | `ReportSummaryGenerator` | 报告点评的 system |
| `followup-summary` | `FollowupSummaryGenerator` | 随访摘要的 system |
| `general-chat/patient-system.md`、`org-system.md` | `GeneralChatHandler` | 自由问答的 system。占位符：`{{DISPLAY_NAME}}`、`{{FOCUS_TEXT}}`、`{{PATIENT_SNAPSHOT}}`、`{{ORG_BRIEF}}`、`{{NEXT_STEP_RULE}}`、`{{IDLE_RULE}}` |
| `patient-assistant` | `AssistantPromptComposer` | 启动时读入内存。见下节 |

C 端这份 Skill 现在没有进模型。`AssistantPromptComposer` 在 `@PostConstruct` 自己读 classpath（不走 `SkillMarkdown`），`composeSystem` 把正文和事实表 JSON 拼成一段 system。`PatientAssistantFacade` 只用它取 `promptVersion`（frontmatter 的 `version`，当前 `1.1.0`）和 SHA-256，写入审计。患者实际听到的规则，是 `PatientAssistantAgent` 里那份更短的注解。两份内容大致重复，改 Skill 文件不会改模型行为。

### 3.3 上下文：三层，不要混成一个对象

**一轮的线程口袋。工具自己读，不整包塞进提示词。** 请求结束就 `close()` 清掉。

| | 健管端 `StaffAgentTurnContext` | C 端 `PatientAssistantTurnContext` |
| --- | --- | --- |
| 身份 | 本次命令、会话号、患者称呼 | 账号、就诊人、租户、称呼、是否在管 |
| 给工具用的暂存 | SSE、工具产出的草稿卡片 | 话题芯片、工具轨迹、累积的 `AssistantFactSheet` |

**塞进用户消息的信封。这是 ReAct 模型真正看见的上下文。** 它是拼进一条 user 消息，不是按 user / assistant 角色逐条发给选工具的模型。

健管端 `StaffReActRunner.buildEnvelope`：有没有选中患者、`peopleId`、姓名、有没有图片、最近 4 轮（每条截到 200 字），然后是本句。

C 端 `PatientReActRunner.buildEnvelope`：是否在管、`peopleId`、称呼、话题、已经预取的工具名和事实摘要、最近对话，然后是本句。历史来自 MySQL `AssistantConversationService.recentTurns(sessionId, 当前用户消息, 3)`，只要状态为已完成的问答；失败轮不进这段。信封再用其中最后 4 条，所以实际最多 3 轮。

**业务数据在工具内部现查。**

- C 端 `AssistantContextBuilder` 按问题类型查档案、趋势、方案、入组状态，收成 `AssistantFactSheet`。工具把切片收成文字返回给模型。事实表留在线程里，给 `AssistantReplyGuard` 对数字。带 JSON 的那份 system 只进审计。
- 健管端自由问答把机构摘要或患者快照填进 system（`GeneralChatHandler.buildSystemPrompt` / `buildOrgSystemPrompt`）。方案、识单把患者事实放进 user，Skill 留在 system。草稿卡片通过 `StaffAgentTurnContext.record` 留给前端，不靠模型复述。

### 3.4 会话记忆

| | 健管端 | C 端 |
| --- | --- | --- |
| 界面真相 | `agent_session` / `agent_message`（`AgentConversationService`，类型 `CARE_COPILOT`） | `c_ai_session` / `c_ai_message`（`AssistantConversationService`） |
| 给模型的短窗 | Redis `StaffSessionStore`，LangChain4j 窗口，`DEFAULT_STAFF_AGENT_SESSION_TURNS = 10`（20 条消息） | 无 Redis。短窗就是上面那 3 轮已完成问答 |
| 选工具时用多少 | 信封里最后 4 轮 | 信封里最后 4 条，来源只有 3 轮 |
| 真正按对话角色发送 | 只有自由问答和方案生成的 `LlmClient.chat` / `streamChat`，历史作为 `ChatTurn` | 选工具这条链路没有。历史被写进信封正文 |

### 3.5 一轮里实际拼出来的请求

```text
选工具（StaffCockpitAgent / PatientAssistantAgent）
  system  = Java @SystemMessage
  tools   = @Tool 说明
  user    = 信封（身份标志 + 最近几轮截断文本 + 本句）
  线程口袋 = 工具执行时自己读，模型看不见整包

干活（方案 / 识单 / 饮食 / 点评 / 随访 / 自由问答）
  system  = 对应 Skill 正文（自由问答再填占位符；方案修订再追加规则）
  user    = 本句 + 患者事实或图片
  history = LlmClient 的 ChatTurn（仅这些调用）

C 端审计
  promptVersion + sha256(Skill 正文 + 事实表 JSON)
  这段字符串不发给模型
```

## 4. 架构上错在哪

### 4.1 把「办事」的循环套到了「说明」上

健管端这样是对的：工具做出草稿，模型只负责挑工具和说一句「请核对」。数字在卡片里，不在模型的散文里。

C 端反过来了。工具只提供原材料，模型再写成一段给患者看的话。然后 `AssistantReplyGuard` 用正则抽出回答里的每个数字，必须能在 `AssistantFactSheet.groundingNumbers()` 里找到。找不到，整轮标 `FAILED`，正文清空。

「我的健康目标距离完成还有多远」会踩中这个缝。目标、当前值、完成比如果要在句子里做减法或换一种说法，新数字不在事实表白名单里，整段回答被丢掉。用户看不到进度，只看到质检失败。

白名单里另外写死了 0–10、12、14、24、30、60、90、100。这是在给正则打补丁，不是在回答问题。

### 4.2 C 端有三套路由，互相覆盖

同一句用户话会经过：

1. `topic` 芯片或 `weakIntentFromMessage` 的关键词，`prefetch` 先调一个工具。
2. `PatientAssistantAgent` 再自己选工具、自己写答案。
3. `weakIntentFromTrace` 又根据调用过的工具名，反推一个意图，用来挂底部动作。

三套规则对不齐时，预取的数据和最后写出来的句子不是一回事，接地检查就失败。健管端没有这层：芯片是硬跳转，自由输入才交给模型，二者不叠在同一次回答上。

### 4.3 失败语义是给开发看的

`GROUNDING_FAIL` 的 SSE 文案是「回答未通过数据核对，请重试」。历史回放在 `AssistantChatView` 里对同一个错误码又写了一遍。气泡标题是「这条回答没有生成成功」。

患者无法从这三句知道：是自己没填数据，是目标还没建，还是系统没算出来。截图里同一句问了两次，两次都是这张失败卡。

### 4.4 不该共享的东西已经共享了，该共享的没有收口

不该共享、但现在形状一样的：ReAct 循环、`*ReActRunner` 的「有 Planner 就跑，没有就回落」骨架。C 端注释写明「对齐健管端 StaffReActRunner」。

该共享、现在各写各的：模型客户端是同一套 `LlmClient`，这是对的。输出是否允许出现某个数字、失败时对人说什么，两边没有同一个出口。健管端工具返回 `ERROR:` 时要求用中文说明缺什么；C 端接地失败直接空正文。

提示词也没收口。选工具规则在 Java 注解，办事规则在 Skill 文件，C 端还有一份只进审计的 Skill。改 `patient-assistant/SKILL.md` 不会改变患者听到的话。详见第 3 节。

## 5. 整理后的分工

### 5.1 共用平台

只共用这些：

- 模型通道：`LlmClient` / LangChain4j。超时、额度、调用日志。
- 身份：健管端是职员 + 机构 + 可选焦点患者；C 端是账号 + 当前就诊人。两边的 peopleId 不能混用。
- 技能说明：一个 Skill 文件只被一个调用方读取，两边不互相引用。加载只走 `SkillMarkdown`。
- 短语安全：诊断、改药、停药这类句式两边都禁。禁的是说法，不是把回答整段扔掉。

不共用：工具清单、会话表、是否允许写草稿、回答由谁生成、选工具的系统提示词正文。

### 5.2 健管智能体：办事

保持现在的主路径，不改成 C 端那种「写一段再验收」。

```text
输入
  ├─ 点了芯片（建档 / 整理记录 / 方案 / 点评 / 识单）
  │     → 直接调对应工具，不让模型再猜
  └─ 自由输入
        → 模型只做一件事：选哪个工具
              → 工具返回草稿卡片，或一句说明缺了什么
                    → 健管师在卡片上改、确认
                          → 现有业务服务写入
```

约束：

- 未选患者时，不能抽取、不能生成方案、不能识单。机构会话只做机构待办和操作说明。
- 模型不声称已经入库。
- 工具失败时说明缺的条件（没选患者、没有图片、没有草稿），不编造成功卡片。
- 自由问答可以读 `patientContext` / `orgBrief`，仍然不直接改档案。

健管端可以继续用 ReAct，因为工具的产物是卡片，不是一段需要再被正则审判的患者话。

### 5.3 C 端健康助手：说明

改成「先算事实，再说话」。模型不再负责算出目标还差多少。

```text
用户这句话
  → 归到一个问题类型（目标进度 / 指标趋势 / 今日任务 / 能做什么 / 是否在管）
  → 只读服务按类型取出事实，并算好派生值
        例：目标 68 kg，当前 72 kg，还差 4 kg
        这些数写进事实表，和原始记录一样可引用
  → 有事实：用固定短句或事实卡说出来，最多让模型改写已在表里的句子
  → 没有这项记录：直接说还没有，并给记录入口
  → 问题超出助手范围（诊断、改药）：说边界，并指向健管师或就医
```

约束：

- 工具保持只读，继续强制当前就诊人。
- 派生值（还差多少、完成百分之几、距目标方向）由查询服务计算后放进事实表，不让模型心算。
- 模型如果改写，只能使用事实表里的句子和数字。多出来的数字不要整段作废后给用户看内部错误；改成「这项我还没法根据现有记录说明」。
- 关键词预取和模型选工具二选一。问题类型定了，就只查这一类，不再叠三层路由。
- 患者可见文案不出现「数据核对」「接地」「GROUNDING」。

目标进度这种问题，优先走事实卡，而不是一段自由作文。卡上就是：目标、当前、还差多少、数据日期。没有目标或没有当前值，卡上写缺的是哪一项。

### 5.4 提示词怎么收口

保持第 3 节的三层，改掉「同一条规则写两份」。

- 选工具的系统提示词仍然短：只写何时调用哪个工具、失败时怎么说。办事或说明的细则留在对应 Skill，由那一次 `LlmClient` 调用读取。
- C 端发给模型的系统提示词就是 `patient-assistant/SKILL.md` 的正文。`PatientAssistantAgent` 的 `@SystemMessage` 不再单独维护一份。`AssistantPromptComposer` 拼出来的字符串要真正进入模型请求；审计哈希对的是发出去的那一段。
- 事实表继续由工具查询后放进线程口袋。要给模型看的事实，放进工具返回值或 user 信封，不另做一份只用于哈希的 JSON system。
- 健管端办事 Skill（方案、识单、点评、随访、饮食）维持「Skill 做 system、患者事实做 user」。自由问答维持占位符模板。选工具注解不复制这些文件。

## 6. 同一次提问，两边分别怎么走

用户或健管师都可能问「这个人的目标还差多远」。

健管师问，当前已经选中该患者：

1. 自由输入进入 `StaffCockpitAgent`。
2. 选 `patientContext`（或方案工具，如果他要的是改方案）。
3. 回答附在工作台上下文旁。要改方案必须走草稿和「确认发布」，不能靠一句话改掉方案。

就诊人问：

1. 问题类型定为「目标进度」。
2. `getPlanAndGoals` 的只读结果里带上已算好的差额。未入组则说明没有机构方案。
3. 页面展示目标、当前值、差额。不经过「模型写作文 → 正则整段判失败」。

## 7. 和现有类怎么对应

先不拆新服务，只改 C 端这条链的职责。健管端主路径保持。

| 现有类 | 整理后 |
| --- | --- |
| `StaffReActRunner` / `StaffAgentTools` | 保持。办事智能体的执行层 |
| `StaffAgentGateway` | 保持。职员会话和确认前的草稿 |
| `PatientReActRunner` | 不再做「预取 + 模型写作文 + 按工具名反推意图」。问题类型确定后只调一个只读工具 |
| `PatientAssistantTools` | 保持只读。目标类工具必须返回算好的差额，而不只是原始字段 |
| `AssistantFactSheet` | 原始事实和派生事实都在表内。派生事实带来源（哪两个数相减） |
| `AssistantReplyGuard` | 诊断和改药句式继续拦。数字检查不再把整段回答变成空失败卡 |
| `PatientAssistantFacade` | 对患者的失败文案改成「还缺哪项记录」或「这次没能说明」，不透出错误码 |
| `AssistantChatView` 的 `GROUNDING_FAIL` 文案 | 删除这句患者可见文案，改为同一套人话 |
| `StaffCockpitAgent` / `PatientAssistantAgent` 的 `@SystemMessage` | 只留选工具规则。C 端不再与 Skill 各写一份 |
| `AssistantPromptComposer` | 拼出的 system 发给模型。审计哈希对的是发出去的正文 |
| `SkillMarkdown` | 继续做唯一加载器。C 端不再单独读一遍 classpath |

## 8. 先做和先不做

先做：

1. C 端目标进度改成事实卡：目标、当前、差额都由查询算好。
2. 去掉患者能看见的「数据核对」。
3. C 端一次提问只走一条路由。
4. C 端系统提示词改为 `patient-assistant/SKILL.md` 正文，注解不再单独写一份；审计哈希对发出去的那段。

先不做：

- 不把健管端改成事实卡问答。它的产物是草稿和确认。
- 不让 C 端获得写入、建档、生成方案的工具。
- 不合并两套会话表。
- 不在这次重写模型供应商或驾驶舱界面。
