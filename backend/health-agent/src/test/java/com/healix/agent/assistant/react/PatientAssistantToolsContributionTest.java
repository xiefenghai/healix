package com.healix.agent.assistant.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.AssistantContextBuilder;
import com.healix.agent.assistant.ToolCallFactContribution;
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

    /** 时效矛盾修复：摘要不得再注入 INSIGHT（过时 METRIC_SPARSE 会污染增减回答）。 */
    @Test
    void getVitalTrends_summaryOmitsInsightSlice() {
        AssistantFactSheet sheet = trendSheet("trend.WEIGHT.delta", "1");
        AssistantFactSheet.Slice insight = new AssistantFactSheet.Slice();
        insight.setCode("INSIGHT");
        insight.setStatus(AssistantConstants.STATUS_OK);
        insight.getFacts()
                .add(new EvidenceFact(
                        "insight.2",
                        "记录一下体重",
                        "近 7 天没有新的体重记录，上一次是 11月25日，记一次就能继续看变化。",
                        null,
                        null,
                        "c_ai_insight",
                        "sparse-id"));
        sheet.getSlices().add(insight);
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class))).thenReturn(sheet);

        String out = tools.getVitalTrends();
        assertTrue(out.contains("TREND") || out.contains("1"));
        org.junit.jupiter.api.Assertions.assertFalse(out.contains("INSIGHT"));
        org.junit.jupiter.api.Assertions.assertFalse(out.contains("11月25日"));
        org.junit.jupiter.api.Assertions.assertFalse(out.contains("没有新的体重记录"));
    }

    @Test
    void buildThrowsBusiness_returnsError_noContribution() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenThrow(new com.healix.common.exception.BusinessException(422, "患者未入组"));

        String out = tools.getVitalTrends();
        assertTrue(out.startsWith("ERROR:"));
        assertTrue(PatientAssistantTurnContext.require().factContributions().isEmpty());
    }

    @Test
    void buildThrowsPermission_propagates_noContribution() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenThrow(new com.healix.common.exception.BusinessException(403, "无权访问该就诊人"));

        com.healix.common.exception.BusinessException ex =
                org.junit.jupiter.api.Assertions.assertThrows(
                        com.healix.common.exception.BusinessException.class, () -> tools.getVitalTrends());
        assertEquals(403, ex.getCode());
        assertTrue(PatientAssistantTurnContext.require().factContributions().isEmpty());
    }

    @Test
    void buildThrowsUnknown_propagates_noContribution() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenThrow(new RuntimeException("db down"));

        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () -> tools.getVitalTrends());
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
        // Phase 2-B：多成功 Tool 事实累加（各贡献独立 factIds）
        assertTrue(contribs.get(0).factIds().contains("trend.WEIGHT.latest"));
        assertTrue(contribs.get(1).factIds().contains("service.inCare"));
        assertTrue(contribs.stream().allMatch(ToolCallFactContribution::success));
    }

    /**
     * Phase 2-B：先成功后失败 —— 失败不登记，且不污染已成功贡献。
     */
    @Test
    void successThenBusinessFailure_keepsOnlySuccessfulContribution() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenReturn(trendSheet("trend.WEIGHT.latest", "70"))
                .thenThrow(new com.healix.common.exception.BusinessException(422, "second call boom"));

        tools.getVitalTrends();
        String err = tools.getServiceMode();
        assertTrue(err.startsWith("ERROR:"));

        var contribs = PatientAssistantTurnContext.require().factContributions();
        assertEquals(1, contribs.size());
        assertEquals("getVitalTrends", contribs.get(0).toolCode());
        assertTrue(contribs.get(0).success());
        assertTrue(contribs.get(0).factIds().contains("trend.WEIGHT.latest"));
    }

    /**
     * Phase 2-B：Tool 无 peopleId 参数；查询身份来自 TurnContext（可信上下文），非模型入参。
     */
    @Test
    void buildUsesTurnContextPeopleId_notToolArguments() {
        when(contextBuilder.build(anyString(), anyString(), any(AssistantIntentEnum.class)))
                .thenReturn(trendSheet("trend.WEIGHT.latest", "70"));
        tools.getVitalTrends();
        verify(contextBuilder, times(1)).build(eq("a"), eq("p"), any(AssistantIntentEnum.class));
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
