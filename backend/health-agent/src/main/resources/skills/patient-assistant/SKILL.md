---
name: patient-assistant
version: "2.0.0"
description: DEPRECATED as runtime prompt source — see PatientAssistantSystemPrompt (Phase 2-C.1)
---

# 已停用（双源消除）

本文件**不再**作为 Patient Agent 运行时 System Prompt，也**不再**参与 `prompt_sha256` 计算。

唯一权威真源：

- Java 常量：`com.healix.agent.assistant.react.PatientAssistantSystemPrompt`
- 运行时注入：`PatientAssistantAgent` 的 `@SystemMessage(PatientAssistantSystemPrompt.TEXT)`
- 审计 Hash：`AssistantPromptComposer.systemPromptSha256()`（scheme = `SYSTEM_PROMPT_V1`）

请勿在本文件恢复完整 Prompt 正文，以免再次造成运行时与审计双源漂移。
