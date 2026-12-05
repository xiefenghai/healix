package com.healix.agent.assistant.react;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.evidence.FallbackAnswerBuilder;
import com.healix.agent.assistant.planning.HealthUnderstandingFixtures;
import com.healix.agent.assistant.planning.HealthUnderstandingService;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.service.Result;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** D4：evidence-set.enabled=false 时不阻断 insufficient，且不注入 authorizedFacts。 */
class PatientReActRunnerD4FlagTest {

    @AfterEach
    void cleanup() {
        if (PatientAssistantTurnContext.current() != null) {
            PatientAssistantTurnContext.close();
        }
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
    }

    @Test
    void disabled_allowsHandleWhenInsufficient() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("getVitalTrends")).thenReturn("ok");
        PatientAssistantAgent agent = mock(PatientAssistantAgent.class);
        when(agent.handle(anyString(), anyString()))
                .thenReturn(Result.<String>builder().content("你好，请先补记录。").build());
        PatientReActRunner runner = newRunner(invoker, agent, false);

        AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("p1")
                .hasImage(false)
                .sessionId("S-d4"));

        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        verify(agent, times(1)).handle(anyString(), anyString());
        assertTrue(result.modelUsed());
        assertTrue(result.healthFactGateRequired());
        ArgumentCaptor<String> env = ArgumentCaptor.forClass(String.class);
        verify(agent).handle(anyString(), env.capture());
        assertFalse(env.getValue().contains("authorizedFacts:"));
    }

    @SuppressWarnings("unchecked")
    private static PatientReActRunner newRunner(
            AgentToolInvoker invoker, PatientAssistantAgent agent, boolean enabled) {
        ObjectProvider<PatientAssistantAgent> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(agent);
        HealthUnderstandingService understandingService = mock(HealthUnderstandingService.class);
        when(understandingService.understand(
                        anyString(),
                        org.mockito.ArgumentMatchers.nullable(String.class),
                        org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> HealthUnderstandingFixtures.forMessage(inv.getArgument(0)));
        return new PatientReActRunner(
                invoker, provider, understandingService, new FallbackAnswerBuilder(), enabled);
    }
}
