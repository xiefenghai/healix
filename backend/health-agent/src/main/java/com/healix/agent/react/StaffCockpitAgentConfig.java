package com.healix.agent.react;

import com.healix.agent.assistant.react.PatientAssistantAgent;
import com.healix.agent.assistant.react.PatientAssistantTools;
import com.healix.agent.harness.AgentHarnessProperties;
import com.healix.agent.harness.AgentRuntimeToolProvider;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.agent.harness.AgentToolRegistry;
import com.healix.agent.harness.PlannerChatModelGuard;
import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.service.AiServices;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class StaffCockpitAgentConfig {

    @Bean
    @ConditionalOnBean(name = "healixChatModel")
    public StaffCockpitAgent staffCockpitAgent(
            @Qualifier("healixChatModel") ChatLanguageModel chatLanguageModel,
            StaffAgentTools staffAgentTools,
            AgentToolRegistry toolRegistry,
            AgentToolInvoker toolInvoker,
            AgentHarnessProperties harnessProperties) {
        ChatLanguageModel plannerModel = new PlannerChatModelGuard(chatLanguageModel, toolRegistry);
        var builder = AiServices.builder(StaffCockpitAgent.class).chatLanguageModel(plannerModel);
        if (harnessProperties == null || harnessProperties.isToolProvider()) {
            builder.toolProvider(
                    new AgentRuntimeToolProvider(toolRegistry, toolInvoker, AgentTypeEnum.CARE_COPILOT));
        } else {
            builder.tools(staffAgentTools);
        }
        return builder.build();
    }

    /** 与 Staff 同配置类注册，避免 assistant.react 包条件装配漏建。 */
    @Bean
    @ConditionalOnBean(name = "healixChatModel")
    public PatientAssistantAgent patientAssistantAgent(
            @Qualifier("healixChatModel") ChatLanguageModel chatLanguageModel,
            PatientAssistantTools patientAssistantTools,
            AgentToolRegistry toolRegistry,
            AgentToolInvoker toolInvoker,
            AgentHarnessProperties harnessProperties) {
        ChatLanguageModel plannerModel = new PlannerChatModelGuard(chatLanguageModel, toolRegistry);
        var builder = AiServices.builder(PatientAssistantAgent.class).chatLanguageModel(plannerModel);
        if (harnessProperties == null || harnessProperties.isToolProvider()) {
            builder.toolProvider(
                    new AgentRuntimeToolProvider(toolRegistry, toolInvoker, AgentTypeEnum.PATIENT));
        } else {
            builder.tools(patientAssistantTools);
        }
        return builder.build();
    }
}
