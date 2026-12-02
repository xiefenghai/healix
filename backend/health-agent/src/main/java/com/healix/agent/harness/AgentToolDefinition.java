package com.healix.agent.harness;

import com.healix.core.agent.enums.AgentTypeEnum;
import java.lang.reflect.Method;

/** 注册表中的一条工具定义。A2 只登记，不调用。 */
public record AgentToolDefinition(
        String toolCode,
        AgentTypeEnum agentType,
        boolean modelVisible,
        AgentToolCategory category,
        AgentToolEffect effect,
        AgentToolDedupe dedupe,
        boolean requiresPatient,
        boolean requiresImage,
        boolean careModeOnly,
        String missingPatientMessage,
        String missingImageMessage,
        Method method) {}
