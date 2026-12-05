package com.healix.agent.assistant;

import com.healix.agent.assistant.evidence.DraftOrigin;
import com.healix.agent.assistant.evidence.PatientReplyFinalizer;
import com.healix.agent.assistant.evidence.TurnIdentity;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.react.PatientReActRunner;
import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionAbortedException;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentHarnessProperties;
import com.healix.agent.harness.AgentToolPolicy;
import com.healix.agent.harness.AgentToolSnapshot;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.observation.stageio.AgentStage;
import com.healix.agent.observation.stageio.AgentStageIo;
import com.healix.agent.observation.stageio.StageIoPayloads;
import com.healix.agent.observation.stageio.StageIoStatus;
import com.healix.agent.support.AiUsageGuard;
import com.healix.common.exception.BusinessException;
import com.healix.core.agent.enums.AgentTypeEnum;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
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
    private final AssistantPromptComposer promptComposer;
    private final AssistantInputGuard inputGuard;
    private final AssistantReplyGuard replyGuard;
    private final PatientAssistantDailyCap dailyCap;
    private final LlmClient llmClient;
    private final AiUsageGuard aiUsageGuard;
    private final PatientReActRunner patientReActRunner;
    private final PatientReplyFinalizer patientReplyFinalizer;
    private final AgentToolPolicy toolPolicy;
    private final AgentHarnessProperties harnessProperties;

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
        return send(cmd, sse, null, null, null);
    }

    /**
     * A7：可选 SSE 生命周期信号。{@code onExecutionOpened} 用于通道 bindExecution。
     */
    public Map<String, Object> send(
            AssistantSendCommand cmd,
            Consumer<Map<String, Object>> sse,
            BooleanSupplier clientGone,
            Supplier<String> closeReason,
            Consumer<String> onExecutionOpened) {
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
        boolean enforce = harnessProperties != null && harnessProperties.isEnforce();
        boolean clientGoneGuard = harnessProperties == null || harnessProperties.isClientGoneGuard();
        AgentExecutionContext.Builder execBuilder = AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient(enforce))
                .clientGoneGuard(clientGoneGuard)
                .tenantId(cmd.tenantId())
                .accountId(cmd.accountId())
                .peopleId(cmd.peopleId())
                .sessionId(session.getId())
                .inCare(inCare)
                .topic(cmd.topic())
                .startedAtMs(started);
        if (clientGone != null) {
            execBuilder.clientGoneSignal(clientGone);
        }
        if (closeReason != null) {
            execBuilder.clientCloseReason(closeReason);
        }
        AgentExecutionContext exec = AgentExecutionContext.open(execBuilder);
        AgentStageIo.pinLevelForCurrentTrace();
        List<Map<String, Object>> sseEvents = new ArrayList<>();
        if (onExecutionOpened != null) {
            try {
                onExecutionOpened.accept(exec.executionId());
            } catch (Exception ignored) {
                // bind 失败不阻断
            }
        }
        if (sse != null) {
            exec.attachProgressEmitter(text -> emit(sse, "progress", Map.of("text", text == null ? "" : text), sseEvents));
        }
        AgentStageIo.record(
                AgentStage.INPUT,
                StageIoPayloads.mapOf(
                        "userContent", content,
                        "sessionId", session.getId(),
                        "accountId", cmd.accountId(),
                        "peopleId", cmd.peopleId(),
                        "tenantId", cmd.tenantId(),
                        "inCare", inCare,
                        "topic", cmd.topic(),
                        "channel", sse == null ? "SYNC" : "SSE",
                        "traceId", exec.traceId(),
                        "executionId", exec.executionId()),
                StageIoPayloads.mapOf("accepted", true),
                StageIoStatus.OK,
                null,
                started,
                null,
                Map.of());
        // open 之后任何出口都 close，避免公共线程池复用时 ThreadLocal / 登记表残留
        try {
            AgentToolSnapshot snapshot = toolPolicy.resolve(
                    exec.agentType(), exec.peopleId(), false, exec.inCare(), exec.roles());
            exec.replaceAllowedTools(snapshot.allowedTools(), snapshot.allowedDirect());
            AssistantInputGuard.Result blocked = inputGuard.check(content);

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
                        AssistantIntentEnum.BLOCKED,
                        null,
                        null,
                        blocked.fixedReply(),
                        AssistantConstants.SAFETY_INPUT_BLOCK,
                        null,
                        null,
                        null,
                        (int) (System.currentTimeMillis() - started));
                MessageDto asst = conversationService.toMessageDto(finished, inCare);
                emit(sse, "replace", Map.of("text", blocked.fixedReply()), sseEvents);
                emitDone(sse, asst, sseEvents);
                captureOutput(asst, sse == null ? "SYNC" : "SSE", sseEvents, started, "INPUT_BLOCK");
                closePatientExecution(exec, AgentAbortReason.EARLY_RETURN, blocked.kind().name());
                return Map.of(
                        "userMessage", conversationService.toMessageDto(turn.userMessage(), inCare),
                        "assistantMessage", asst);
            }

            String displayName = "家人";
            try {
                PeopleProfile p = identityService.requirePeople(cmd.peopleId());
                if (StringUtils.hasText(p.getDisplayName())) {
                    displayName = p.getDisplayName().trim();
                }
            } catch (Exception ignored) {
                // 称呼降级
            }

            List<HistoryTurn> history = conversationService.recentTurns(session.getId(), turn.userMessage().getId(), 3);
            List<LlmClient.ChatTurn> llmHistory = new ArrayList<>();
            for (HistoryTurn h : history) {
                llmHistory.add(new LlmClient.ChatTurn(h.user(), h.assistant()));
            }

            String draft = null;
            boolean modelUsed = false;
            Integer tokenIn = null;
            Integer tokenOut = null;
            String safetyAction = AssistantConstants.SAFETY_NONE;
            AiMessageStatusEnum status;
            String finalText;
            String errorCode = null;
            AssistantFactSheet sheet = null;
            AssistantIntentEnum intent = AssistantIntentEnum.CHITCHAT;
            List<String> toolTrace = List.of();
            // 同步 send（sse==null）：统一收尾后再抛，恢复 GlobalExceptionHandler HTTP 契约；流式禁止 throw
            BusinessException syncBusinessRethrow = null;

            try {
                conversationService.markStreaming(turn.assistantMessage().getId());
                if (patientReActRunner.plannerReady() || llmClient.isEnabled()) {
                    dailyCap.assertWithinCap(cmd.accountId());
                    aiUsageGuard.check(cmd.tenantId(), FeatureFlagKeyEnum.AI_PATIENT_AGENT, QuotaKeyEnum.AI_CALL_MONTHLY);
                }

                PatientReActRunner.RunResult react = patientReActRunner.run(
                        cmd.accountId(),
                        cmd.peopleId(),
                        cmd.tenantId(),
                        displayName,
                        inCare,
                        content,
                        cmd.topic(),
                        llmHistory,
                        text -> emit(sse, "progress", Map.of("text", text == null ? "" : text), sseEvents));
                draft = react.draft();
                sheet = react.sheet();
                modelUsed = react.modelUsed();
                intent = react.weakIntent() == null ? AssistantIntentEnum.CHITCHAT : react.weakIntent();
                toolTrace = react.toolTrace() == null ? List.of() : react.toolTrace();

                // Guard →（适用时）Validator → 同一 FinalReply（同步 = SSE）
                AssistantReplyGuard.Result guarded =
                        replyGuard.validate(cmd.tenantId(), cmd.peopleId(), draft, sheet);
                boolean capabilityOverride = guarded.outcome() == AssistantReplyGuard.Outcome.PHRASE_BLOCK
                        && (intent == AssistantIntentEnum.CAPABILITY
                                || toolTrace.contains("listCapabilities"));
                if (capabilityOverride) {
                    intent = AssistantIntentEnum.CAPABILITY;
                }
                TurnIdentity currentIdentity = new TurnIdentity(
                        cmd.accountId(),
                        cmd.peopleId(),
                        cmd.tenantId(),
                        AgentExecutionContext.current() == null
                                ? ""
                                : AgentExecutionContext.current().executionId());
                PatientReplyFinalizer.FinalReply finalized = patientReplyFinalizer.finalizePatientReply(
                        react,
                        currentIdentity,
                        guarded,
                        capabilityOverride,
                        capabilityFallback(inCare));
                status = finalized.status();
                finalText = finalized.text() == null ? "" : finalized.text();
                safetyAction = finalized.safetyAction();
                modelUsed = finalized.modelUsed();
                emit(sse, "replace", Map.of("text", finalText), sseEvents);
                log.info(
                        "patient-assistant finalize session={} evidenceOutcome={} draftOrigin={} degradedFromModel={}",
                        session.getId(),
                        finalized.evidenceOutcome(),
                        finalized.draftOrigin() == null ? DraftOrigin.DETERMINISTIC : finalized.draftOrigin(),
                        finalized.degradedFromModel());
                if (!toolTrace.isEmpty()) {
                    log.info(
                            "patient-assistant tools session={} peopleId={} tools={}",
                            session.getId(),
                            cmd.peopleId(),
                            toolTrace);
                }
            } catch (AgentExecutionAbortedException abort) {
                status = AiMessageStatusEnum.FAILED;
                finalText = "";
                errorCode = abort.reason() == AgentAbortReason.CONTEXT_MISSING
                                || abort.reason() == AgentAbortReason.CONTEXT_MISMATCH
                        ? "CONTEXT_ERROR"
                        : abort.reason() == null ? "ABORTED" : abort.reason().name();
                emit(sse, "error", Map.of(
                        "code",
                        errorCode,
                        "message",
                        AgentErrors.abortUserTextPatient(abort.reason())), sseEvents);
                draft = null;
            } catch (BusinessException ex) {
                // 统一设 FAILED 并进入下方收尾；流式发一次安全 error 且不 throw；同步收尾后再 throw
                status = AiMessageStatusEnum.FAILED;
                finalText = "";
                errorCode = String.valueOf(ex.getCode());
                draft = null;
                if (sse != null) {
                    emit(sse, "error", Map.of("code", errorCode, "message", AgentErrors.userText(ex, "助手")), sseEvents);
                } else {
                    syncBusinessRethrow = ex;
                }
            } catch (Exception ex) {
                log.warn(
                        "assistant send failed session={} errClass={} err={}",
                        session.getId(),
                        ex.getClass().getSimpleName(),
                        AgentErrors.sanitizeLogMessage(ex.getMessage()));
                AgentExecutionLog.diag(
                        "PATIENT_SEND_FAILED",
                        Map.of(
                                "sessionId",
                                session.getId(),
                                "exceptionClass",
                                ex.getClass().getSimpleName()),
                        ex);
                status = AiMessageStatusEnum.FAILED;
                finalText = "";
                errorCode = "LLM_ERROR";
                emit(sse, "error", Map.of("code", "LLM_ERROR", "message", AgentErrors.PATIENT_UNAVAILABLE), sseEvents);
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
            conversationService.touchSession(
                    session.getId(),
                    sheet != null ? sheet.getContextVersion() : AssistantConstants.CONTEXT_VERSION);
            saveAudit(
                    cmd,
                    turn,
                    intent,
                    sheet,
                    draft,
                    StringUtils.hasText(finalText) ? finalText : null,
                    safetyAction,
                    modelUsed ? "patient-assistant-react" : "patient-assistant-fallback",
                    tokenIn,
                    tokenOut,
                    (int) (System.currentTimeMillis() - started));

            MessageDto asst = conversationService.toMessageDto(finished, inCare);
            if (status != AiMessageStatusEnum.FAILED) {
                emitDone(sse, asst, sseEvents);
            }
            captureOutput(asst, sse == null ? "SYNC" : "SSE", sseEvents, started, errorCode);
            closePatientExecution(
                    exec,
                    status == AiMessageStatusEnum.FAILED ? AgentAbortReason.FAILED : AgentAbortReason.COMPLETED,
                    errorCode);
            if (syncBusinessRethrow != null) {
                throw syncBusinessRethrow;
            }
            return Map.of(
                    "userMessage", conversationService.toMessageDto(turn.userMessage(), inCare),
                    "assistantMessage", asst);
        } catch (RuntimeException ex) {
            closePatientExecution(exec, AgentAbortReason.FAILED, ex.getClass().getSimpleName());
            throw ex;
        } finally {
            if (!exec.isClosed()) {
                closePatientExecution(exec, AgentAbortReason.FAILED, null);
            }
            AgentStageIo.clearPin(exec.traceId());
        }
    }

    private static void closePatientExecution(AgentExecutionContext exec, AgentAbortReason reason, String detail) {
        if (exec == null || exec.isClosed()) {
            return;
        }
        if (exec.isClientGone()) {
            String cr = exec.clientCloseReasonValue();
            exec.close("SSE_TIMEOUT".equals(cr) ? AgentAbortReason.SSE_TIMEOUT : AgentAbortReason.CLIENT_GONE, detail);
            return;
        }
        if (exec.isPastDeadline() && reason == AgentAbortReason.COMPLETED) {
            exec.close(AgentAbortReason.DEADLINE, detail);
            return;
        }
        exec.close(reason, detail);
    }

    // ------------------------------------------------------------------ helpers

    private static String capabilityFallback(boolean inCare) {
        StringBuilder sb = new StringBuilder();
        sb.append("可以。我能结合你本人的健康记录，帮你看这些内容：\n");
        sb.append("· 身体指标：体重、血压、血糖及近期趋势\n");
        sb.append("· 生活行为：饮食、饮水、睡眠、运动、心情\n");
        sb.append("· 用药打卡进度说明（只读，不做改药建议）\n");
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
        // Phase 2-C.1：prompt_sha256 = SYSTEM_PROMPT_V1（仅实际注入的 System Prompt），不含 sheet/envelope
        audit.setPromptSha256(promptComposer.systemPromptSha256());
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
        emit(sse, event, data, null);
    }

    private static void emit(
            Consumer<Map<String, Object>> sse,
            String event,
            Map<String, Object> data,
            List<Map<String, Object>> sseEvents) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("event", event);
        envelope.put("data", data);
        if (sseEvents != null) {
            sseEvents.add(Map.copyOf(envelope));
        }
        if (sse == null) {
            return;
        }
        try {
            sse.accept(envelope);
        } catch (Exception ignored) {
            // 客户端断开
        }
    }

    private static void emitDone(Consumer<Map<String, Object>> sse, MessageDto asst) {
        emitDone(sse, asst, null);
    }

    private static void emitDone(
            Consumer<Map<String, Object>> sse, MessageDto asst, List<Map<String, Object>> sseEvents) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("content", asst.content());
        payload.put("status", asst.status());
        payload.put("intent", asst.intent());
        payload.put("actions", asst.actions() == null ? List.of() : asst.actions());
        emit(sse, "done", payload, sseEvents);
    }

    private static void captureOutput(
            MessageDto asst,
            String channel,
            List<Map<String, Object>> sseEvents,
            long startedAtMs,
            String reasonCode) {
        AgentStageIo.record(
                AgentStage.OUTPUT,
                StageIoPayloads.mapOf("channel", channel, "sseEventCount", sseEvents == null ? 0 : sseEvents.size()),
                StageIoPayloads.mapOf(
                        "finalUserVisibleText", asst == null ? null : asst.content(),
                        "status", asst == null ? null : asst.status(),
                        "intent", asst == null ? null : asst.intent(),
                        "httpResponseShape",
                        StageIoPayloads.mapOf(
                                "assistantMessage.content", asst == null ? null : asst.content(),
                                "assistantMessage.status", asst == null ? null : asst.status()),
                        "sseEvents", sseEvents == null ? List.of() : List.copyOf(sseEvents)),
                StageIoStatus.OK,
                reasonCode,
                startedAtMs,
                null,
                Map.of());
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
