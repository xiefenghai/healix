package com.healix.agent.assistant.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.AssistantContextBuilder;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.support.AssistantConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PatientAssistantToolsContributionTest {

    @Mock
    private AssistantContextBuilder contextBuilder;

    private PatientAssistantTools tools;

    @BeforeEach
    void setUp() {
        tools = new PatientAssistantTools(contextBuilder);
        PatientAssistantTurnContext.open("a", "p", "t", "名", true, null, null);
    }

    @AfterEach
    void tearDown() {
        PatientAssistantTurnContext.close();
    }

    @Test
    void success_registersContribution() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenReturn(trendSheet("trend.WEIGHT.latest", "70"));

        String out = tools.getVitalTrends();
        assertTrue(out.contains("70") || out.contains("体重") || out.contains("TREND"));
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        assertEquals(1, turn.factContributions().size());
        assertEquals("c1", turn.factContributions().get(0).callId());
        assertEquals("getVitalTrends", turn.factContributions().get(0).toolCode());
    }

    @Test
    void buildThrows_noContribution() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenThrow(new RuntimeException("db down"));

        String out = tools.getVitalTrends();
        assertTrue(out.startsWith("ERROR:") || out.contains("取数据") || out.contains("暂时"));
        assertTrue(PatientAssistantTurnContext.require().factContributions().isEmpty());
    }

    @Test
    void twoSuccessfulCalls_distinctCallIds() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenReturn(trendSheet("trend.WEIGHT.latest", "70"))
                .thenReturn(serviceSheet());

        tools.getVitalTrends();
        tools.getServiceMode();
        var contribs = PatientAssistantTurnContext.require().factContributions();
        assertEquals(2, contribs.size());
        assertEquals("c1", contribs.get(0).callId());
        assertEquals("c2", contribs.get(1).callId());
    }

    @Test
    void notInCare_planEarlyReturn_noContribution() {
        PatientAssistantTurnContext.close();
        PatientAssistantTurnContext.open("a", "p", "t", "名", false, null, null);
        String out = tools.getPlanAndGoals();
        assertTrue(out.contains("未入组"));
        assertTrue(PatientAssistantTurnContext.require().factContributions().isEmpty());
    }

    /**
     * DEDUPED：Invoker 命中 SAME_TURN 时不进入 Tools 方法体 → 无新 callId/登记。
     * 本单测验证「方法体每进入一次才登记一次」；重复进入会有新 callId（去重关闭场景）。
     * 真实 DEDUPED 由 A5 Invoker 保证不二次进入，此处不重复造 Invoker 生命周期。
     */
    @Test
    void eachMethodEntry_registersAtMostOncePerCall() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenReturn(trendSheet("trend.WEIGHT.latest", "71"));
        tools.getVitalTrends();
        assertEquals(1, PatientAssistantTurnContext.require().factContributions().size());
    }

    private static AssistantFactSheet trendSheet(String factId, String value) {
        AssistantFactSheet sheet = new AssistantFactSheet();
        AssistantFactSheet.Slice trend = new AssistantFactSheet.Slice();
        trend.setCode("TREND");
        trend.setStatus(AssistantConstants.STATUS_OK);
        trend.getFacts().add(new EvidenceFact(factId, "体重", value, "kg", null, null, null));
        sheet.getSlices().add(trend);
        return sheet;
    }

    private static AssistantFactSheet serviceSheet() {
        AssistantFactSheet sheet = new AssistantFactSheet();
        AssistantFactSheet.Slice s = new AssistantFactSheet.Slice();
        s.setCode("SERVICE");
        s.setStatus(AssistantConstants.STATUS_OK);
        s.getFacts().add(new EvidenceFact("service.inCare", "在管", "true", null, null, null, null));
        sheet.getSlices().add(s);
        return sheet;
    }
}
