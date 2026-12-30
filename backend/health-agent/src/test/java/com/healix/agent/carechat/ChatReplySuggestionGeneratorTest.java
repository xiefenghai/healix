package com.healix.agent.carechat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.agent.carechat.ChatReplySuggestionGenerator.ReplySuggestions;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.llm.LlmResponse;
import com.healix.agent.log.AgentInteractionLog;
import com.healix.agent.log.AgentInteractionLogMapper;
import com.healix.agent.support.AiUsageGuard;
import com.healix.agent.support.SkillMarkdown;
import com.healix.agent.tool.StaffBizTools;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.carechat.dto.CareChatMessageDto;
import com.healix.core.carechat.service.CareChatFacade;
import com.healix.core.careplan.guideline.GuidelineMatch;
import com.healix.core.careplan.support.CarePlanContextService;
import com.healix.core.careplan.support.CarePlanContextService.CarePlanContext;
import com.healix.core.cockpit.dto.CockpitFocusDto;
import com.healix.core.govern.enums.FeatureFlagKeyEnum;
import com.healix.core.govern.enums.QuotaKeyEnum;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChatReplySuggestionGeneratorTest {

    private static final String OK =
            "{\"riskAlert\":\"血压明显升高，建议引导及时就医并同步主责医生\",\"suggestions\":["
                    + "{\"label\":\"安抚并复测\",\"text\":\"您先别着急\"},{\"label\":\"引导及时就医\",\"text\":\"建议您尽快就医\"}]}";

    private final LlmClient llm = mock(LlmClient.class);
    private final CareChatFacade chat = mock(CareChatFacade.class);
    private final ArchiveAccessService access = mock(ArchiveAccessService.class);
    private final CarePlanContextService context = mock(CarePlanContextService.class);
    private final StaffBizTools tools = mock(StaffBizTools.class);
    private final AiUsageGuard guard = mock(AiUsageGuard.class);
    private final AgentInteractionLogMapper logs = mock(AgentInteractionLogMapper.class);
    private final ChatReplySuggestionGenerator gen =
            new ChatReplySuggestionGenerator(llm, chat, access, context, tools, guard, logs);

    @BeforeEach
    void setUp() {
        when(llm.isEnabled()).thenReturn(true);
        when(llm.chatWithoutThinking(anyString(), anyString(), anyString())).thenReturn(new LlmResponse(OK, true, 100, 50));
        history(msg("m2", "PATIENT", "血压 185/115"), msg("m1", "STAFF", "今天测血压了吗"));
        CockpitFocusDto focus = new CockpitFocusDto();
        focus.setDisplayName("王建国");
        focus.setGender("MALE");
        focus.setBirthday("1970-01-01");
        focus.setBloodPressure("185/115 mmHg");
        when(tools.loadFocusContext("t", "o", "p"))
                .thenReturn(new StaffBizTools.FocusBundle(focus, "患者：王建国；病种：高血压"));
        ObjectNode snap = JsonUtils.emptyObject();
        snap.putArray("diseaseLabels").add("高血压");
        snap.putObject("guideline");
        when(context.load("t", "p")).thenReturn(new CarePlanContext(
                List.of(), List.of(), null, List.of(), List.of(), List.of(), false, false, snap, GuidelineMatch.DISABLED));
    }

    private void history(CareChatMessageDto... desc) {
        when(chat.listHistoryForStaff(eq("t"), eq("o"), eq("p"), isNull(), anyInt())).thenReturn(List.of(desc));
    }

    private static CareChatMessageDto msg(String id, String type, String content) {
        CareChatMessageDto m = new CareChatMessageDto();
        m.setId(id);
        m.setThreadId("th");
        m.setSenderType(type);
        m.setContent(content);
        return m;
    }

    private ReplySuggestions run(boolean force) {
        return gen.generate("t", "o", "p", "s", force);
    }

    @Test
    void skillPromptCarriesRedLines() {
        String prompt = SkillMarkdown.loadClasspath(ChatReplySuggestionGenerator.SKILL_PATH, "");
        assertTrue(prompt.contains("严禁出具医疗诊断"));
        assertTrue(prompt.contains("严禁开具处方"));
        assertTrue(prompt.contains("同步主责医生"));
    }

    @Test
    void buildsInputAndWritesLog() {
        ReplySuggestions r = run(false);
        assertEquals("m2", r.lastMessageId());
        assertEquals(2, r.suggestions().size());
        assertFalse(r.cached());

        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(llm).chatWithoutThinking(eq(ChatReplySuggestionGenerator.SCENE), anyString(), input.capture());
        JsonNode in = JsonUtils.readTree(input.getValue());
        assertEquals("今天测血压了吗", in.path("messages").get(0).path("content").asText());
        assertEquals("最近血压：185/115 mmHg", in.path("focus").asText());
        assertEquals("男", in.path("patient").path("gender").asText());
        assertTrue(in.path("archive").has("diseaseLabels"));
        assertFalse(in.path("archive").has("guideline"));

        ArgumentCaptor<AgentInteractionLog> row = ArgumentCaptor.forClass(AgentInteractionLog.class);
        verify(logs).insert(row.capture());
        assertEquals(100, row.getValue().getPromptTokens());
        assertEquals("s", row.getValue().getStaffId());
        assertTrue(row.getValue().getLlmElapsedMs() >= 0);
        assertTrue(row.getValue().getElapsedMs() >= row.getValue().getLlmElapsedMs());
        assertTrue(row.getValue().getPromptSnapshot().endsWith(";thinking=false"));
        verify(llm, never()).chat(anyString(), anyString(), anyString(), any());
    }

    @Test
    void thinkingSwitchUsesDefaultChat() {
        gen.thinking = true;
        when(llm.chat(anyString(), anyString(), anyString(), any())).thenReturn(LlmResponse.of(OK));
        assertEquals(2, run(false).suggestions().size());
        verify(llm, never()).chatWithoutThinking(anyString(), anyString(), anyString());
    }

    @Test
    void cachesUntilForcedOrNewMessage() {
        run(false);
        assertTrue(run(false).cached());
        verify(guard, times(1)).check("t", FeatureFlagKeyEnum.AI_STAFF_COPILOT, QuotaKeyEnum.AI_CALL_MONTHLY);

        assertFalse(run(true).cached());
        history(msg("m3", "PATIENT", "还是头晕"));
        assertFalse(run(false).cached());
        verify(llm, times(3)).chatWithoutThinking(anyString(), anyString(), anyString());
    }

    @Test
    void disabledOrEmptySkipsModel() {
        history();
        ReplySuggestions r = run(false);
        assertTrue(r.enabled());
        assertNull(r.lastMessageId());
        assertTrue(r.suggestions().isEmpty());

        when(llm.isEnabled()).thenReturn(false);
        assertFalse(run(false).enabled());
        verify(guard, never()).check(any(), any(), any());
    }

    @Test
    void missingThreadIsEmptyButAccessErrorsPropagate() {
        when(chat.listHistoryForStaff(eq("t"), eq("o"), eq("p"), isNull(), anyInt()))
                .thenThrow(new BusinessException(404, "沟通会话不存在"));
        assertTrue(run(false).suggestions().isEmpty());
        doThrow(new BusinessException(404, "患者不存在")).when(access).assertStaffCanAccessPeople("t", "o", "p");
        assertThrows(BusinessException.class, () -> run(false));
    }

    @Test
    void quotaAndModelFailuresDegrade() {
        when(llm.chatWithoutThinking(anyString(), anyString(), anyString())).thenReturn(LlmResponse.disabled());
        ReplySuggestions r = run(false);
        assertTrue(r.enabled());
        assertTrue(r.suggestions().isEmpty());

        doThrow(new BusinessException("配额已用完")).when(guard).check(any(), any(), any());
        assertFalse(run(false).enabled());
    }

    @Test
    void parsesNoisyOutput() {
        var fenced = ChatReplySuggestionGenerator.parse(
                "```json\n{\"riskAlert\":\"无\",\"suggestions\":[{\"label\":\"a\",\"text\":\"1\"},{\"label\":\"b\",\"text\":\"1\"},"
                        + "{\"label\":\"\",\"text\":\"2\"},{\"label\":\"c\",\"text\":\"3\"},{\"label\":\"d\",\"text\":\"4\"}]}\n```");
        assertNull(fenced.riskAlert());
        assertEquals(3, fenced.suggestions().size());
        assertEquals("建议回复", fenced.suggestions().get(1).label());

        var cut = ChatReplySuggestionGenerator.parse(
                "{\"riskAlert\":\"注意胸痛\",\"suggestions\":[{\"label\":\"引导就医\",\"text\":\"请尽快就医\"},{\"label\":\"x\",\"te");
        assertEquals("注意胸痛", cut.riskAlert());
        assertEquals(1, cut.suggestions().size());

        assertTrue(ChatReplySuggestionGenerator.parse("抱歉，无法回答").suggestions().isEmpty());
    }
}
