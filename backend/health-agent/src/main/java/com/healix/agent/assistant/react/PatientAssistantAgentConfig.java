package com.healix.agent.assistant.react;

import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.service.AiServices;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PatientAssistantAgentConfig {

    @Bean
    @ConditionalOnBean(name = "healixChatModel")
    public PatientAssistantAgent patientAssistantAgent(
            @Qualifier("healixChatModel") ChatLanguageModel chatLanguageModel,
            PatientAssistantTools patientAssistantTools) {
        // 与 StaffCockpitAgentConfig 同构；bean 缺失时 C 端只会走 topic 预取 fallback
        return AiServices.builder(PatientAssistantAgent.class)
                .chatLanguageModel(chatLanguageModel)
                .tools(patientAssistantTools)
                .build();
    }
}
