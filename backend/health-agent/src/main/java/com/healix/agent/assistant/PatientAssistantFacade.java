package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.support.AiUsageGuard;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.assistant.domain.AiDailyAdvice;
import com.healix.core.assistant.domain.AiMessage;
import com.healix.core.assistant.domain.AiSession;
import com.healix.core.assistant.domain.AiTurnAudit;
import com.healix.core.assistant.dto.AdviceDto;
import com.healix.core.assistant.dto.ConsentStatusDto;
import com.healix.core.assistant.dto.HistoryTurn;
import com.healix.core.assistant.dto.InsightDto;
import com.healix.core.assistant.dto.MessageDto;
import com.healix.core.assistant.dto.PreparedTurn;
import com.healix.core.assistant.dto.ServiceEntryDto;
import com.healix.core.assistant.dto.SessionDto;
import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.core.assistant.enums.AiMessageStatusEnum;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.service.AssistantAccessGuard;
import com.healix.core.assistant.service.AssistantConsentService;
import com.healix.core.assistant.service.AssistantConversationService;
import com.healix.core.assistant.service.CareServiceEntryService;
import com.healix.core.assistant.service.InsightQueryService;
import com.healix.core.assistant.service.InsightRuleService;
import com.healix.core.assistant.service.TrendSummaryService;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.govern.enums.FeatureFlagKeyEnum;
import com.healix.core.govern.enums.QuotaKeyEnum;
import com.healix.core.identity.service.IdentityService;
import com.healix.core.people.domain.PeopleProfile;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * C 端健康助手编排：首页聚合、会话、同步/流式发送。不写 SQL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PatientAssistantFacade {

    private final AssistantAccessGuard accessGuard;
    private final AssistantConsentService consentService;
    private final AssistantConversationService conversationService;
    private final InsightRuleService insightRuleService;
    private final InsightQueryService insightQueryService;
    private final TrendSummaryService trendSummaryService;
    private final CareServiceEntryService careServiceEntryService;
    private final IdentityService identityService;
    private final AssistantContextBuilder contextBuilder;
    private final AssistantPromptComposer promptComposer;
    private final AssistantInputGuard inputGuard;
    private final AssistantReplyGuard replyGuard;
    private final PatientAssistantDailyCap dailyCap;
    private final LlmClient llmClient;
    private final AiUsageGuard aiUsageGuard;

    @Value("${healix.agent.patient-enabled:true}")
    private boolean patientEnabled;

    // ------------------------------------------------------------------ 首页

    public Map<String, Object> home(String accountId, String peopleId, boolean refresh) {
        accessGuard.assertOwned(accountId, peopleId);
        boolean inCare = accessGuard.isInCare(peopleId);
        String displayName = "家人";
        try {
            PeopleProfile p = identityService.requirePeople(peopleId);
            if (StringUtils.hasText(p.getDisplayName())) {
                displayName = p.getDisplayName().trim();
            }
        } catch (Exception ignored) {
            // 欢迎区降级
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("patient", Map.of("peopleId", peopleId, "displayName", displayName, "inCare", inCare));
        data.put(
                "welcome",
                Map.of(
                        "title",
                        "健康助手",
                        "greeting",
                        buildGreeting(displayName, inCare),
                        "generatedBy",
                        "TEMPLATE"));
        data.put("consent", consentService.status(accountId, peopleId));

        data.put("advices", blockList(() -> {
            List<AiDailyAdvice> rows = insightRuleService.ensureTodayAdvices(accountId, peopleId, refresh);
            List<AdviceDto> items = new ArrayList<>();
            for (AiDailyAdvice r : rows) {
                items.add(InsightQueryService.toAdvice(r));
            }
            return items;
        }));
        data.put("insights", blockList(() -> insightQueryService.listInsights(accountId, peopleId, "NEW,ACTIVE", 5)));
        data.put(
                "trends",
                blockList(() -> trendSummaryService.summarizeOwned(
                        accountId, peopleId, AssistantConstants.TREND_WINDOW_DAYS)));
        data.put("service", blockOne(() -> careServiceEntryService.resolve(accountId, peopleId)));
        return data;
    }

    public List<AdviceDto> advices(String accountId, String peopleId, LocalDate date) {
        insightRuleService.ensureTodayAdvices(accountId, peopleId, false);
        return insightQueryService.listAdvices(accountId, peopleId, date);
    }

    public List<InsightDto> insights(String accountId, String peopleId, String status, int limit) {
        return insightQueryService.listInsights(accountId, peopleId, status, limit);
    }

    public List<TrendCardDto> trends(String accountId, String peopleId, int windowDays) {
        return trendSummaryService.summarizeOwned(accountId, peopleId, windowDays);
    }

    public ServiceEntryDto serviceEntry(String accountId, String peopleId) {
        return careServiceEntryService.resolve(accountId, peopleId);
    }

    public ConsentStatusDto consentStatus(String accountId, String peopleId) {
        return consentService.status(accountId, peopleId);
    }

    public ConsentStatusDto grantConsent(String accountId, String peopleId, String policyVersion) {
        return consentService.grant(accountId, peopleId, policyVersion);
    }

    // ------------------------------------------------------------------ 会话

    public SessionDto createSession(String accountId, String peopleId, String title) {
        return conversationService.createSession(accountId, peopleId, accessGuard.resolveTenantId(peopleId), title);
    }

    public SessionDto openLatestOrCreate(String accountId, String peopleId) {
        return conversationService.openLatestOrCreate(accountId, peopleId, accessGuard.resolveTenantId(peopleId));
    }

    public List<SessionDto> listSessions(String accountId, String peopleId, int limit) {
        return conversationService.listSessions(accountId, peopleId, limit);
    }

    public List<MessageDto> listMessages(
            String accountId, String peopleId, String sessionId, String before, int limit) {
        return conversationService.listMessages(accountId, peopleId, sessionId, before, limit);
    }

    public InsightDto markInsightRead(String accountId, String peopleId, String id) {
        return insightQueryService.markRead(accountId, peopleId, id);
    }

    public InsightDto dismissInsight(String accountId, String peopleId, String id) {
        return insightQueryService.dismiss(accountId, peopleId, id);
    }

    // ------------------------------------------------------------------ 发送

    /**
     * 同步发送：内部与流式同一路径；sink 为 null 时不推 SSE。
     *
     * @return userMessage + assistantMessage
     */
    public Map<String, Object> send(AssistantSendCommand cmd, Consumer<Map<String, Object>> sse) {
        if (!patientEnabled) {
            throw new BusinessException(403, "健康助手暂未开放");
        }
        if (!StringUtils.hasText(cmd.content()) || cmd.content().isBlank()) {
            throw new BusinessException(400, "消息不能为空");
        }
        String content = cmd.content().trim();
        if (content.length() > AssistantConstants.MESSAGE_MAX_LEN) {
            throw new BusinessException(400, "消息过长");
        }
        if (!StringUtils.hasText(cmd.clientMsgId()) || cmd.clientMsgId().length() > AssistantConstants.CLIENT_MSG_ID_MAX_LEN) {
            throw new BusinessException(400, "clientMsgId 无效");
        }
        if (!consentService.hasConsented(cmd.accountId(), cmd.peopleId())) {
            throw new BusinessException(403, "请先确认将使用你的健康数据作答");
        }

        AiSession session = conversationService.requireOwnedSession(cmd.accountId(), cmd.peopleId(), cmd.sessionId());
        PreparedTurn turn = conversationService.prepareTurn(session, content, cmd.clientMsgId().trim());
        boolean inCare = accessGuard.isInCare(cmd.peopleId());

        emit(sse, "ack", Map.of(
                "userMessageId", turn.userMessage().getId(),
                "assistantMessageId", turn.assistantMessage().getId()));

        if (turn.replay()) {
            MessageDto asst = conversationService.toMessageDto(turn.assistantMessage(), inCare);
            emitDone(sse, asst);
            return Map.of(
                    "userMessage", conversationService.toMessageDto(turn.userMessage(), inCare),
                    "assistantMessage", asst);
        }

        long started = System.currentTimeMillis();
        AssistantInputGuard.Result blocked = inputGuard.check(content);
        AssistantIntentEnum intent = resolveIntent(cmd.topic(), content, blocked);

        if (blocked.kind() != AssistantInputGuard.Kind.NONE) {
            AiMessage finished = conversationService.finishAssistant(
                    turn.assistantMessage().getId(),
                    AiMessageStatusEnum.BLOCKED,
                    blocked.fixedReply(),
                    AssistantIntentEnum.BLOCKED.name(),
                    false,
                    null,
                    null,
                    blocked.kind().name());
            conversationService.touchSession(session.getId(), AssistantConstants.CONTEXT_VERSION);
            saveAudit(
                    cmd,
                    turn,
                    intent,
                    null,
                    null,
                    blocked.fixedReply(),
                    AssistantConstants.SAFETY_INPUT_BLOCK,
                    null,
                    null,
                    null,
                    (int) (System.currentTimeMillis() - started));
            MessageDto asst = conversationService.toMessageDto(finished, inCare);
            emit(sse, "replace", Map.of("text", blocked.fixedReply()));
            emitDone(sse, asst);
            return Map.of(
                    "userMessage", conversationService.toMessageDto(turn.userMessage(), inCare),
                    "assistantMessage", asst);
        }

        AssistantFactSheet sheet = contextBuilder.build(cmd.accountId(), cmd.peopleId(), intent);
        String system = promptComposer.composeSystem(sheet);
        List<HistoryTurn> history = conversationService.recentTurns(session.getId(), turn.userMessage().getId(), 3);
        List<LlmClient.ChatTurn> llmHistory = new ArrayList<>();
        for (HistoryTurn h : history) {
            llmHistory.add(new LlmClient.ChatTurn(h.user(), h.assistant()));
        }

        String draft;
        boolean modelUsed = false;
        Integer tokenIn = null;
        Integer tokenOut = null;
        String safetyAction = AssistantConstants.SAFETY_NONE;
        AiMessageStatusEnum status;
        String finalText;
        String errorCode = null;

        try {
            conversationService.markStreaming(turn.assistantMessage().getId());
            // 能力说明走确定性模板，避免模型过度拒答后触发安全误拦
            boolean preferTemplate = intent == AssistantIntentEnum.CAPABILITY;
            boolean canCallModel = !preferTemplate && llmClient.isEnabled();
            if (canCallModel) {
                dailyCap.assertWithinCap(cmd.accountId());
                aiUsageGuard.check(cmd.tenantId(), FeatureFlagKeyEnum.AI_PATIENT_AGENT, QuotaKeyEnum.AI_CALL_MONTHLY);
                // 先缓冲模型输出，通过接地/安全校验后再下发，避免「先出全文再变失败」
                StringBuilder buf = new StringBuilder();
                var llm = llmClient.streamChat(
                        "patient-assistant",
                        system,
                        content,
                        llmHistory,
                        token -> {
                            if (token != null) {
                                buf.append(token);
                            }
                        });
                if (llm.fromLlm() && StringUtils.hasText(llm.content())) {
                    draft = llm.content();
                    modelUsed = true;
                    tokenIn = llm.promptTokens();
                    tokenOut = llm.completionTokens();
                } else if (StringUtils.hasText(buf)) {
                    draft = buf.toString();
                    modelUsed = true;
                } else {
                    draft = templateReply(sheet, intent);
                    modelUsed = false;
                }
            } else {
                draft = templateReply(sheet, intent);
            }

            AssistantReplyGuard.Result guarded = replyGuard.validate(cmd.tenantId(), cmd.peopleId(), draft, sheet);
            safetyAction = guarded.safetyAction();
            if (guarded.outcome() == AssistantReplyGuard.Outcome.GROUNDING_FAIL) {
                status = AiMessageStatusEnum.FAILED;
                finalText = "";
                errorCode = "GROUNDING_FAIL";
                emit(sse, "error", Map.of("code", "GROUNDING_FAIL", "message", "回答未通过数据核对，请重试"));
            } else if (guarded.outcome() == AssistantReplyGuard.Outcome.PHRASE_BLOCK) {
                status = AiMessageStatusEnum.BLOCKED;
                finalText = guarded.text();
                emit(sse, "replace", Map.of("text", finalText));
            } else {
                status = AiMessageStatusEnum.COMPLETED;
                finalText = guarded.text();
                // 校验通过后再一次性推送（流式体验用 replace，避免半截失败）
                emit(sse, "replace", Map.of("text", finalText));
            }
        } catch (BusinessException ex) {
            status = AiMessageStatusEnum.FAILED;
            finalText = "";
            errorCode = String.valueOf(ex.getCode());
            emit(sse, "error", Map.of("code", errorCode, "message", ex.getMessage()));
            AiMessage finished = conversationService.finishAssistant(
                    turn.assistantMessage().getId(),
                    status,
                    finalText,
                    intent.name(),
                    false,
                    null,
                    null,
                    errorCode);
            saveAudit(
                    cmd,
                    turn,
                    intent,
                    sheet,
                    null,
                    null,
                    safetyAction,
                    null,
                    null,
                    null,
                    (int) (System.currentTimeMillis() - started));
            throw ex;
        } catch (Exception ex) {
            log.warn("assistant send failed session={} err={}", session.getId(), ex.getMessage());
            status = AiMessageStatusEnum.FAILED;
            finalText = "";
            errorCode = "LLM_ERROR";
            emit(sse, "error", Map.of("code", "LLM_ERROR", "message", "助手暂时无法回答，请稍后重试"));
            draft = null;
        }

        AiMessage finished = conversationService.finishAssistant(
                turn.assistantMessage().getId(),
                status,
                finalText,
                intent.name(),
                modelUsed,
                tokenIn,
                tokenOut,
                errorCode);
        conversationService.touchSession(session.getId(), sheet.getContextVersion());
        saveAudit(
                cmd,
                turn,
                intent,
                sheet,
                draft,
                StringUtils.hasText(finalText) ? finalText : null,
                safetyAction,
                modelUsed ? "patient-assistant" : null,
                tokenIn,
                tokenOut,
                (int) (System.currentTimeMillis() - started));

        MessageDto asst = conversationService.toMessageDto(finished, inCare);
        if (status != AiMessageStatusEnum.FAILED) {
            emitDone(sse, asst);
        }
        return Map.of(
                "userMessage", conversationService.toMessageDto(turn.userMessage(), inCare),
                "assistantMessage", asst);
    }

    // ------------------------------------------------------------------ helpers

    private AssistantIntentEnum resolveIntent(
            String topic, String content, AssistantInputGuard.Result blocked) {
        if (blocked.kind() != AssistantInputGuard.Kind.NONE) {
            return AssistantIntentEnum.BLOCKED;
        }
        AssistantIntentEnum fromTopic = AssistantIntentEnum.ofOrNull(topic);
        if (fromTopic != null && fromTopic != AssistantIntentEnum.BLOCKED) {
            return fromTopic;
        }
        String msg = content == null ? "" : content;
        if (isCapabilityQuestion(msg)) {
            return AssistantIntentEnum.CAPABILITY;
        }
        if (containsAny(msg, "目标", "进度", "完成还有")) {
            return AssistantIntentEnum.GOAL;
        }
        if (containsAny(msg, "运动", "锻炼", "健身")) {
            return AssistantIntentEnum.EXERCISE;
        }
        if (containsAny(msg, "饮食", "吃", "晚餐", "午餐", "早餐")) {
            return AssistantIntentEnum.DIET;
        }
        if (containsAny(msg, "睡眠", "失眠", "睡不好")) {
            return AssistantIntentEnum.SLEEP;
        }
        if (containsAny(msg, "方案", "打卡", "今日任务")) {
            return AssistantIntentEnum.PLAN;
        }
        if (containsAny(msg, "吃药", "用药", "服药")) {
            return AssistantIntentEnum.MEDICATION;
        }
        if (containsAny(msg, "健管师", "联系", "人工", "沟通")) {
            return AssistantIntentEnum.SERVICE;
        }
        if (containsAny(msg, "状况", "怎么样", "指标", "血压", "血糖", "体重")) {
            return AssistantIntentEnum.STATUS;
        }
        return AssistantIntentEnum.CHITCHAT;
    }

    /** 「能帮我看什么记录 / 你能做什么」等能力询问 */
    private static boolean isCapabilityQuestion(String msg) {
        if (!StringUtils.hasText(msg)) {
            return false;
        }
        boolean asksWhat = containsAny(msg, "什么记录", "哪些记录", "什么数据", "哪些数据", "看什么", "做什么", "帮什么", "能做什么", "可以做什么");
        boolean asksHelp = containsAny(msg, "能帮", "可以帮", "你会", "你能", "你可以", "支持什么", "有什么功能");
        return asksWhat || (asksHelp && containsAny(msg, "记录", "数据", "功能", "什么"));
    }

    private static boolean containsAny(String msg, String... kws) {
        for (String kw : kws) {
            if (msg.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private String templateReply(AssistantFactSheet sheet, AssistantIntentEnum intent) {
        if (intent == AssistantIntentEnum.CAPABILITY) {
            return capabilityReply(sheet);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("根据你目前的记录：\n");
        int n = 0;
        if (sheet != null) {
            for (AssistantFactSheet.Slice slice : sheet.getSlices()) {
                if (!AssistantConstants.STATUS_OK.equals(slice.getStatus())) {
                    continue;
                }
                for (var f : slice.getFacts()) {
                    if (f == null || !StringUtils.hasText(f.value())) {
                        continue;
                    }
                    if (++n > 6) {
                        break;
                    }
                    sb.append("· ")
                            .append(f.label() == null ? "记录" : f.label())
                            .append("：")
                            .append(f.value());
                    if (StringUtils.hasText(f.unit())) {
                        sb.append(f.unit());
                    }
                    sb.append('\n');
                }
            }
        }
        if (n == 0) {
            if (intent == AssistantIntentEnum.GOAL || intent == AssistantIntentEnum.PLAN) {
                return "当前没有生效的健康管理方案或可见目标。你可以先去记录健康数据，或了解机构健管服务。";
            }
            return "还没有足够的个人记录供我参考。去「记录」补几条后，我就能结合你的数据来说明。";
        }
        sb.append("\n以上数字来自你的健康记录。若要更细的趋势，可打开健康页查看。");
        return sb.toString().trim();
    }

    private String capabilityReply(AssistantFactSheet sheet) {
        boolean inCare = sheet != null && "CARE".equalsIgnoreCase(sheet.getServiceMode());
        StringBuilder sb = new StringBuilder();
        sb.append("可以。我能结合你本人的健康记录，帮你看这些内容：\n");
        sb.append("· 身体指标：体重、血压、血糖及近期趋势\n");
        sb.append("· 生活行为：饮食、饮水、睡眠、运动、心情\n");
        sb.append("· 用药打卡进度（不做停药、换药或调剂量建议）\n");
        if (inCare) {
            sb.append("· 今日方案任务与目标进度\n");
        }
        sb.append("\n你可以直接问「最近血压怎么样」「今天任务完成了吗」，或点下方去查看 / 补记。");
        return sb.toString();
    }

    private String buildGreeting(String displayName, boolean inCare) {
        int hour = LocalDateTime.now(AssistantConstants.ZONE).getHour();
        String period;
        if (hour < 5) {
            period = "凌晨好";
        } else if (hour < 11) {
            period = "早上好";
        } else if (hour < 14) {
            period = "中午好";
        } else if (hour < 18) {
            period = "下午好";
        } else {
            period = "晚上好";
        }
        String base = period + "，" + displayName + "。我是健康助手，可以结合你的记录回答问题。";
        if (inCare) {
            base += "你正在接受在管服务，需要人工时可通过下方入口联系团队。";
        }
        return base;
    }

    private void saveAudit(
            AssistantSendCommand cmd,
            PreparedTurn turn,
            AssistantIntentEnum intent,
            AssistantFactSheet sheet,
            String draft,
            String finalReply,
            String safetyAction,
            String modelName,
            Integer tokenIn,
            Integer tokenOut,
            int latencyMs) {
        AiTurnAudit audit = new AiTurnAudit();
        audit.setAccountId(cmd.accountId());
        audit.setPeopleId(cmd.peopleId());
        audit.setTenantId(cmd.tenantId());
        audit.setSessionId(cmd.sessionId());
        audit.setUserMessageId(turn.userMessage().getId());
        audit.setAssistantMessageId(turn.assistantMessage().getId());
        audit.setIntent(intent == null ? null : intent.name());
        audit.setPromptVersion(promptComposer.getPromptVersion());
        audit.setContextVersion(sheet == null ? AssistantConstants.CONTEXT_VERSION : sheet.getContextVersion());
        if (sheet != null) {
            audit.setContextJson(JsonUtils.toJson(sheet));
        }
        audit.setPromptSha256(sheet == null ? null : promptComposer.sha256(promptComposer.composeSystem(sheet)));
        audit.setDraftReply(draft);
        audit.setFinalReply(finalReply);
        audit.setSafetyAction(safetyAction == null ? AssistantConstants.SAFETY_NONE : safetyAction);
        audit.setModelName(modelName);
        audit.setLatencyMs(latencyMs);
        audit.setTokenIn(tokenIn);
        audit.setTokenOut(tokenOut);
        conversationService.saveAudit(audit);
    }

    private static void emit(Consumer<Map<String, Object>> sse, String event, Map<String, Object> data) {
        if (sse == null) {
            return;
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("event", event);
        envelope.put("data", data);
        try {
            sse.accept(envelope);
        } catch (Exception ignored) {
            // 客户端断开
        }
    }

    private static void emitDone(Consumer<Map<String, Object>> sse, MessageDto asst) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("content", asst.content());
        payload.put("status", asst.status());
        payload.put("intent", asst.intent());
        payload.put("actions", asst.actions() == null ? List.of() : asst.actions());
        emit(sse, "done", payload);
    }

    private interface SupplierEx<T> {
        T get() throws Exception;
    }

    private static Map<String, Object> blockList(SupplierEx<?> supplier) {
        try {
            Object data = supplier.get();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "OK");
            m.put("items", data);
            return m;
        } catch (Exception e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "ERROR");
            m.put("items", List.of());
            return m;
        }
    }

    private static Map<String, Object> blockOne(SupplierEx<?> supplier) {
        try {
            Object data = supplier.get();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "OK");
            if (data instanceof ServiceEntryDto s) {
                m.putAll(serviceMap(s));
            } else {
                m.put("data", data);
            }
            return m;
        } catch (Exception e) {
            return Map.of("status", "ERROR");
        }
    }

    private static Map<String, Object> serviceMap(ServiceEntryDto s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inCare", s.isInCare());
        m.put("mode", s.getMode());
        m.put("orgId", s.getOrgId());
        m.put("orgName", s.getOrgName());
        m.put("staffId", s.getStaffId());
        m.put("staffName", s.getStaffName());
        m.put("staffTitle", s.getStaffTitle());
        m.put("unreadCount", s.getUnreadCount());
        m.put("handoff", s.getHandoff());
        m.put("ctaLabel", s.getCtaLabel());
        return m;
    }
}
