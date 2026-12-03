package com.healix.agent.assistant.react;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

/**
 * C 端健康助手 ReAct：模型按需选择只读工具；数字必须来自工具返回。
 *
 * <p>System Prompt 唯一真源：{@link PatientAssistantSystemPrompt#TEXT}（Phase 2-C.1）。
 */
public interface PatientAssistantAgent {

    @SystemMessage(PatientAssistantSystemPrompt.TEXT)
    Result<String> handle(@MemoryId String executionId, @UserMessage String userEnvelope);
}
