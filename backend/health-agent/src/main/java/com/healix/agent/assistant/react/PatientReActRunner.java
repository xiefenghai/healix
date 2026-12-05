package com.healix.agent.assistant.react;

import com.healix.agent.assistant.ToolCallFactContribution;
import com.healix.agent.assistant.evidence.AuthorizedFact;
import com.healix.agent.assistant.evidence.DraftOrigin;
import com.healix.agent.assistant.evidence.EvidenceSet;
import com.healix.agent.assistant.evidence.EvidenceSetBuilder;
import com.healix.agent.assistant.evidence.EvidenceSetSnapshots;
import com.healix.agent.assistant.evidence.FactIdMappingRules;
import com.healix.agent.assistant.evidence.FallbackAnswerBuilder;
import com.healix.agent.assistant.evidence.QueryFailure;
import com.healix.agent.assistant.evidence.TurnIdentity;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.agent.assistant.planning.HealthDataRequirementPlanner;
import com.healix.agent.assistant.planning.HealthIntentKind;
import com.healix.agent.assistant.planning.HealthIntentResult;
import com.healix.agent.assistant.planning.HealthUnderstanding;
import com.healix.agent.assistant.planning.HealthUnderstandingService;
import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionAbortedException;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.agent.observation.stageio.AgentStage;
import com.healix.agent.observation.stageio.AgentStageIo;
import com.healix.agent.observation.stageio.StageIoPayloads;
import com.healix.agent.observation.stageio.StageIoStatus;
import com.healix.agent.llm.LlmClient.ChatTurn;
import com.healix.agent.support.AgentReplyPlainText;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.support.AssistantActionCatalog;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.assistant.dto.ActionDto;
import com.healix.core.assistant.dto.EvidenceFact;
import dev.langchain4j.service.Result;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * C 端健康助手执行入口：对齐健管端 {@code StaffReActRunner}。
 * A6：中断类不吞为普通失败串；上下文类上抛由 Facade 映射；其他中断走确定性回落。
 */
@Slf4j
@Service
public class PatientReActRunner {

    private final AgentToolInvoker toolInvoker;
    private final ObjectProvider<PatientAssistantAgent> patientAssistantAgent;
    private final HealthUnderstandingService understandingService;
    private final FallbackAnswerBuilder fallbackAnswerBuilder;
    /** D4：EvidenceSet 门闩 + authorizedFacts；默认 true 与 P0 常开兼容。 */
    private final boolean evidenceSetEnabled;

    public PatientReActRunner(
            AgentToolInvoker toolInvoker,
            ObjectProvider<PatientAssistantAgent> patientAssistantAgent,
            HealthUnderstandingService understandingService,
            FallbackAnswerBuilder fallbackAnswerBuilder,
            @Value("${healix.agent.patient.evidence-set.enabled:true}") boolean evidenceSetEnabled) {
        this.toolInvoker = toolInvoker;
        this.patientAssistantAgent = patientAssistantAgent;
        this.understandingService = understandingService;
        this.fallbackAnswerBuilder =
                fallbackAnswerBuilder == null ? new FallbackAnswerBuilder() : fallbackAnswerBuilder;
        this.evidenceSetEnabled = evidenceSetEnabled;
    }

    public boolean plannerReady() {
        return patientAssistantAgent.getIfAvailable() != null;
    }

    /** D4 开关当前值（进程配置；重启后对新请求生效）。 */
    public boolean evidenceSetEnabled() {
        return evidenceSetEnabled;
    }

    private PatientAssistantAgent agent() {
        return patientAssistantAgent.getIfAvailable();
    }

    public record RunResult(
            String draft,
            AssistantFactSheet sheet,
            EvidenceSet evidenceSet,
            boolean healthFactGateRequired,
            DraftOrigin draftOrigin,
            boolean modelUsed,
            List<String> toolTrace,
            AssistantIntentEnum weakIntent,
            List<ActionDto> actions,
            List<ToolCallFactContribution> factContributions,
            HealthUnderstanding understanding) {}

    public RunResult run(
            String accountId,
            String peopleId,
            String tenantId,
            String displayName,
            boolean inCare,
            String userMessage,
            String topicHint,
            List<ChatTurn> history,
            Consumer<String> progressSink) {
        String topic = StringUtils.hasText(topicHint) ? topicHint.trim() : null;
        PatientAssistantTurnContext.open(
                accountId, peopleId, tenantId, displayName, inCare, topic, progressSink);
        try {
            if (progressSink != null) {
                progressSink.accept("正在思考并查看你的记录…");
            }
            if (agent() != null) {
                return runPlanner(userMessage, history, inCare);
            }
            log.warn("[patient-react] planner unavailable, fallback topic={} msg={}", topic, trim(userMessage, 40));
            return runFallback(topic, userMessage, inCare);
        } finally {
            PatientAssistantTurnContext.close();
        }
    }

    private RunResult runPlanner(String userMessage, List<ChatTurn> history, boolean inCare) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        try {
            // Phase 2-C.3：意图理解 → 数据需求规划 → 串行预拉
            List<QueryFailure> queryFailures = planAndPrefetch(userMessage);
            // S4：prefetch 完成后、回答模型调用前构建/挂载 EvidenceSet 并门闩
            if (!mountEvidenceAndAllowHandle(turn, queryFailures)) {
                captureEvidenceGateBlock(turn);
                return degradeWithoutModel(turn, inCare);
            }
            captureEvidenceSet(turn);
            String envelope = buildEnvelope(turn, userMessage, history, evidenceSetEnabled);
            // 注入前再确认：身份漂移则拒绝继续注入并走确定性回落
            if (!recheckEvidenceBeforeHandle(turn)) {
                captureEvidenceGateBlock(turn);
                return degradeWithoutModel(turn, inCare);
            }
            String executionId = AgentExecutionContext.require().executionId();
            long modelStart = System.currentTimeMillis();
            AgentStageIo.record(
                    AgentStage.MODEL_INPUT,
                    StageIoPayloads.mapOf(
                            "executionId", executionId,
                            "envelopeSent", true,
                            "envelope", envelope,
                            "historyTurns", history == null ? 0 : history.size()),
                    StageIoPayloads.mapOf("note", "payload actually sent to model handle()"),
                    StageIoStatus.OK,
                    null,
                    modelStart,
                    null,
                    Map.of());
            Result<String> result = agent().handle(executionId, envelope);
            String content = result == null ? null : result.content();
            DraftOrigin draftOrigin;
            String draft;
            if (StringUtils.hasText(content)) {
                draft = AgentReplyPlainText.sanitize(content);
                draftOrigin = DraftOrigin.MODEL;
            } else {
                draft = fallbackText(turn);
                draftOrigin = DraftOrigin.DETERMINISTIC;
            }
            AgentStageIo.record(
                    AgentStage.MODEL_OUTPUT,
                    StageIoPayloads.mapOf("rawModelResponse", content, "modelCalled", true),
                    StageIoPayloads.mapOf(
                            "parsedDraft", draft,
                            "draftOrigin", draftOrigin.name(),
                            "modelUsed", draftOrigin == DraftOrigin.MODEL),
                    StageIoStatus.OK,
                    draftOrigin.name(),
                    modelStart,
                    null,
                    Map.of());
            AssistantIntentEnum weak = weakIntentFromTrace(turn.toolTrace(), turn.topicHint());
            return toRunResult(draft, turn, true, draftOrigin, weak, inCare);
        } catch (AgentExecutionAbortedException abort) {
            logAbort(abort);
            if (abort.reason() == AgentAbortReason.CONTEXT_MISSING
                    || abort.reason() == AgentAbortReason.CONTEXT_MISMATCH) {
                throw abort;
            }
            // DEADLINE / 预算 / 工具拒绝等：确定性回落，不回落另一路模型问答
            return runFallback(turn.topicHint(), userMessage, inCare);
        } catch (RuntimeException ex) {
            // A6 PERMISSION / UNKNOWN：上抛至 Facade 既有安全错误处理，不得回落或进 ReAct
            AgentErrors.Kind kind = AgentErrors.classify(ex).kind();
            if (kind == AgentErrors.Kind.PERMISSION || kind == AgentErrors.Kind.UNKNOWN) {
                throw ex;
            }
            Map<String, Object> fields = new LinkedHashMap<>();
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx != null) {
                fields.putAll(AgentExecutionLog.base(ctx));
            }
            fields.put("exceptionClass", ex.getClass().getSimpleName());
            fields.put("a6Kind", kind.name());
            fields.put("errorMessage", AgentErrors.sanitizeLogMessage(ex.getMessage()));
            AgentExecutionLog.warn("PATIENT_PLANNER_FAILED", fields);
            AgentExecutionLog.diag("PATIENT_PLANNER_FAILED", fields, ex);
            return runFallback(turn.topicHint(), userMessage, inCare);
        } catch (Exception e) {
            Map<String, Object> fields = new LinkedHashMap<>();
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx != null) {
                fields.putAll(AgentExecutionLog.base(ctx));
            }
            fields.put("exceptionClass", e.getClass().getSimpleName());
            fields.put("errorMessage", AgentErrors.sanitizeLogMessage(e.getMessage()));
            AgentExecutionLog.warn("PATIENT_PLANNER_FAILED", fields);
            AgentExecutionLog.diag("PATIENT_PLANNER_FAILED", fields, e);
            return runFallback(turn.topicHint(), userMessage, inCare);
        }
    }

    /**
     * S4 门闩：构建并挂载 EvidenceSet；健康事实闸门且不足时禁止调用回答模型。
     *
     * <p>D4 {@code evidence-set.enabled=false}：跳过构建/挂载与阻断，允许 handle。
     *
     * @return true 允许继续 handle；false 须走确定性回落且不得调用 handle
     */
    boolean mountEvidenceAndAllowHandle(PatientAssistantTurnContext turn, List<QueryFailure> queryFailures) {
        HealthDataRequirementPlan plan = turn.requirementPlan();
        List<String> requiredFacts =
                plan == null || plan.requiredFacts() == null ? List.of() : plan.requiredFacts();
        boolean needsGate = FactIdMappingRules.requiresHealthFactGate(requiredFacts);

        // D4 off：无强制门闩、不挂载 EvidenceSet
        if (!evidenceSetEnabled) {
            turn.clearEvidenceSet();
            return true;
        }

        TurnIdentity identity = turn.turnIdentity();
        if (!identity.isComplete()) {
            turn.clearEvidenceSet();
            if (needsGate) {
                AgentExecutionLog.warn(
                        "EVIDENCE_GATE_BLOCK",
                        Map.of(
                                "reason",
                                "TURN_IDENTITY_INCOMPLETE",
                                "peopleId",
                                turn.peopleId() == null ? "" : turn.peopleId()));
                return false;
            }
            return true;
        }

        EvidenceSet built = EvidenceSetBuilder.build(
                plan, turn.sheet(), identity, turn.inCare(), queryFailures == null ? List.of() : queryFailures);
        if (!turn.attachEvidenceSet(built)) {
            // 身份不一致：拒绝使用，不得继续注入
            if (needsGate || built.requiresHealthFactGate()) {
                AgentExecutionLog.warn(
                        "EVIDENCE_GATE_BLOCK",
                        Map.of("reason", "IDENTITY_MISMATCH_ON_ATTACH", "peopleId", turn.peopleId()));
                return false;
            }
            return true;
        }

        EvidenceSet mounted = turn.requireEvidenceSetMatchingTurn();
        if (mounted == null) {
            if (needsGate) {
                AgentExecutionLog.warn(
                        "EVIDENCE_GATE_BLOCK",
                        Map.of("reason", "IDENTITY_MISMATCH_ON_READ", "peopleId", turn.peopleId()));
                return false;
            }
            return true;
        }

        if (mounted.requiresHealthFactGate() && !mounted.sufficientForAnswer()) {
            AgentExecutionLog.warn(
                    "EVIDENCE_GATE_BLOCK",
                    Map.of(
                            "reason",
                            "INSUFFICIENT",
                            "status",
                            mounted.overallStatus().name(),
                            "peopleId",
                            turn.peopleId() == null ? "" : turn.peopleId()));
            return false;
        }
        return true;
    }

    /** handle 前再确认：闸门场景下身份漂移或证据丢失 → 阻断。D4 off 时跳过。 */
    private boolean recheckEvidenceBeforeHandle(PatientAssistantTurnContext turn) {
        if (!evidenceSetEnabled) {
            return true;
        }
        HealthDataRequirementPlan plan = turn.requirementPlan();
        List<String> requiredFacts =
                plan == null || plan.requiredFacts() == null ? List.of() : plan.requiredFacts();
        if (!FactIdMappingRules.requiresHealthFactGate(requiredFacts)) {
            return true;
        }
        EvidenceSet set = turn.requireEvidenceSetMatchingTurn();
        return set != null && set.sufficientForAnswer();
    }

    /**
     * 健康事实不足时的确定性回落：复用 fallbackText，不调用回答模型，不走另一路 LLM。
     */
    private RunResult degradeWithoutModel(PatientAssistantTurnContext turn, boolean inCare) {
        long t0 = System.currentTimeMillis();
        String draft = fallbackText(turn);
        AgentStageIo.record(
                AgentStage.MODEL_INPUT,
                StageIoPayloads.mapOf("envelopeSent", false, "reason", "EVIDENCE_GATE_BLOCK"),
                StageIoPayloads.mapOf("note", "model handle() not called"),
                StageIoStatus.SKIPPED,
                "EVIDENCE_GATE_BLOCK",
                t0,
                null,
                Map.of());
        AgentStageIo.record(
                AgentStage.MODEL_OUTPUT,
                StageIoPayloads.mapOf("modelCalled", false),
                StageIoPayloads.mapOf(
                        "parsedDraft", draft,
                        "draftOrigin", DraftOrigin.DETERMINISTIC.name(),
                        "modelUsed", false),
                StageIoStatus.SKIPPED,
                "EVIDENCE_GATE_BLOCK",
                t0,
                null,
                Map.of());
        AgentStageIo.record(
                AgentStage.FALLBACK,
                StageIoPayloads.mapOf(
                        "triggered", true,
                        "reason", "EVIDENCE_GATE_BLOCK",
                        "evidenceSet", StageIoPayloads.evidenceSet(turn.evidenceSet())),
                StageIoPayloads.mapOf("fallbackText", draft),
                StageIoStatus.DEGRADED,
                "EVIDENCE_GATE_BLOCK",
                t0,
                null,
                Map.of());
        AssistantIntentEnum weak = weakIntentFromTrace(turn.toolTrace(), turn.topicHint());
        return toRunResult(draft, turn, false, DraftOrigin.DETERMINISTIC, weak, inCare);
    }

    private static void captureEvidenceSet(PatientAssistantTurnContext turn) {
        long t0 = System.currentTimeMillis();
        EvidenceSet set = turn.evidenceSet();
        AgentStageIo.record(
                AgentStage.EVIDENCE_SET,
                StageIoPayloads.mapOf(
                        "plan", StageIoPayloads.plan(turn.requirementPlan()),
                        "evidenceSetEnabled", true),
                StageIoPayloads.evidenceSet(set),
                set != null && set.sufficientForAnswer() ? StageIoStatus.OK : StageIoStatus.DEGRADED,
                set == null || set.overallStatus() == null ? null : set.overallStatus().name(),
                t0,
                null,
                Map.of());
    }

    private static void captureEvidenceGateBlock(PatientAssistantTurnContext turn) {
        long t0 = System.currentTimeMillis();
        EvidenceSet set = turn.evidenceSet();
        AgentStageIo.record(
                AgentStage.EVIDENCE_SET,
                StageIoPayloads.mapOf("plan", StageIoPayloads.plan(turn.requirementPlan())),
                StageIoPayloads.mapOf(
                        "blocked", true,
                        "evidenceSet", StageIoPayloads.evidenceSet(set)),
                StageIoStatus.BLOCKED,
                "EVIDENCE_GATE_BLOCK",
                t0,
                null,
                Map.of());
    }

    private RunResult runFallback(String topic, String userMessage, boolean inCare) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        try {
            // 回落路径：仅当本轮尚未规划时补一次；已走过 plan 预拉则不再 legacy 重拉（避免 Free 跳过被绕过）
            // 不调用回答模型（agent.handle）；listCapabilities 为 DIRECT 工具，非回答 LLM
            if (turn.requirementPlan() == null) {
                planAndPrefetch(userMessage);
            }
        } catch (AgentExecutionAbortedException abort) {
            logAbort(abort);
            // 回落预取也被中断：尽量用已有事实；CONTEXT 类仍上抛由外层处理
            if (abort.reason() == AgentAbortReason.CONTEXT_MISSING
                    || abort.reason() == AgentAbortReason.CONTEXT_MISMATCH) {
                throw abort;
            }
        } catch (RuntimeException ex) {
            AgentErrors.Kind kind = AgentErrors.classify(ex).kind();
            if (kind == AgentErrors.Kind.PERMISSION || kind == AgentErrors.Kind.UNKNOWN) {
                throw ex;
            }
        }
        String draft;
        EvidenceSet authorized = turn.requireEvidenceSetMatchingTurn();
        if (authorized != null && !authorized.entries().isEmpty()) {
            draft = fallbackText(turn);
        } else if (hasOkFacts(turn.sheet()) && !evidenceSetEnabled) {
            // D4 off：无 EvidenceSet 时保留中性缺数文案，仍不扫 sheet 拼数字
            draft = fallbackAnswerBuilder.buildFromAuthorizedOnly(null);
        } else {
            try {
                draft = toolInvoker.invokeDirect("listCapabilities");
            } catch (AgentExecutionAbortedException abort) {
                logAbort(abort);
                draft = AgentErrors.PATIENT_UNAVAILABLE;
            }
        }
        AssistantIntentEnum weak = weakIntentFromTrace(turn.toolTrace(), topic);
        return toRunResult(draft, turn, false, DraftOrigin.DETERMINISTIC, weak, inCare);
    }

    private RunResult toRunResult(
            String draft,
            PatientAssistantTurnContext turn,
            boolean modelUsed,
            DraftOrigin draftOrigin,
            AssistantIntentEnum weak,
            boolean inCare) {
        HealthDataRequirementPlan plan = turn.requirementPlan();
        List<String> requiredFacts =
                plan == null || plan.requiredFacts() == null ? List.of() : plan.requiredFacts();
        boolean healthFactGateRequired = FactIdMappingRules.requiresHealthFactGate(requiredFacts);
        EvidenceSet snap = null;
        if (evidenceSetEnabled) {
            EvidenceSet live = turn.requireEvidenceSetMatchingTurn();
            if (live == null) {
                // 身份不匹配时仍尽量带上未校验挂载集供审计？禁止：错配 set 不得作为授权视图。
                // 不足门闩路径：set 应仍匹配并可快照。
                live = null;
            }
            snap = EvidenceSetSnapshots.defensiveCopy(live);
        }
        return new RunResult(
                draft,
                turn.sheet(),
                snap,
                healthFactGateRequired,
                draftOrigin == null ? DraftOrigin.DETERMINISTIC : draftOrigin,
                modelUsed,
                turn.toolTrace(),
                weak,
                AssistantActionCatalog.forIntent(weak.name(), inCare),
                turn.factContributions(),
                turn.understanding());
    }

    /**
     * Phase 2-C.3：统一模型理解 → Planner → 串行预拉。
     * inCare 仅取自可信 TurnContext；规划摘要不是事实。
     *
     * @return 预拉过程中的查询失败摘要（供 EvidenceSetBuilder；不含已上抛的 PERMISSION/UNKNOWN/ABORT）
     */
    List<QueryFailure> planAndPrefetch(String userMessage) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        long planStart = System.currentTimeMillis();
        HealthUnderstanding understanding =
                understandingService.understand(userMessage, turn.topicHint(), List.of());
        turn.setUnderstanding(understanding);
        // 可信 inCare：TurnContext，禁止用用户自称覆盖
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(understanding, turn.inCare());
        turn.setRequirementPlan(plan);
        AgentStageIo.record(
                AgentStage.PLANNER,
                StageIoPayloads.mapOf(
                        "userMessage", userMessage,
                        "topicHint", turn.topicHint(),
                        "inCare", turn.inCare()),
                StageIoPayloads.mapOf(
                        "understanding", StageIoPayloads.understanding(understanding),
                        "plan", StageIoPayloads.plan(plan)),
                StageIoStatus.OK,
                understanding.intentKind() == null ? null : understanding.intentKind().name(),
                planStart,
                null,
                Map.of());
        long prefetchStart = System.currentTimeMillis();
        List<QueryFailure> failures;
        if (!plan.prefetchTools().isEmpty()) {
            failures = prefetchByPlan(plan);
        } else if (understanding.intentKind() == HealthIntentKind.UNKNOWN
                && StringUtils.hasText(turn.topicHint())) {
            // 仅当意图 UNKNOWN 且存在 topic 芯片时，保留旧单工具预拉（兼容芯片；不覆盖 Free 跳过计划）
            prefetchLegacy(turn.topicHint(), userMessage);
            failures = List.of();
        } else {
            failures = List.of();
        }
        List<Map<String, Object>> failureMaps = new ArrayList<>();
        for (QueryFailure qf : failures) {
            failureMaps.add(StageIoPayloads.mapOf(
                    "toolCode", qf.toolCode(),
                    "a6Kind", qf.a6Kind(),
                    "messageSanitized", qf.messageSanitized(),
                    "blocking", qf.blocking()));
        }
        AgentStageIo.record(
                AgentStage.PREFETCH,
                StageIoPayloads.mapOf(
                        "prefetchTools", plan.prefetchTools(),
                        "requiredTools", plan.requiredTools()),
                StageIoPayloads.mapOf(
                        "queryFailures", failureMaps,
                        "toolTrace", turn.toolTrace(),
                        "factContributionCount",
                        turn.factContributions() == null ? 0 : turn.factContributions().size()),
                failures.isEmpty() ? StageIoStatus.OK : StageIoStatus.DEGRADED,
                failures.isEmpty() ? "OK" : "HAS_QUERY_FAILURE",
                prefetchStart,
                null,
                Map.of());
        return failures;
    }

    /**
     * 按 Planner 稳定顺序串行 DIRECT 预拉；失败按 A6 {@link AgentErrors#classify} 决策：
     *
     * <ul>
     *   <li>ABORT → 上抛，终止预拉与本轮后续执行
     *   <li>BUSINESS → 记录日志与 QueryFailure，继续后续独立 Tool
     *   <li>PERMISSION → 上抛，进入 Facade 既有安全错误处理
     *   <li>UNKNOWN → 上抛，终止预拉与本轮后续执行（不进 ReAct / 不用部分事实作答）
     * </ul>
     *
     * <p>失败侧不登记成功 Contribution（由 Tool 成功路径自行 register）。
     */
    List<QueryFailure> prefetchByPlan(HealthDataRequirementPlan plan) {
        if (plan == null || plan.prefetchTools().isEmpty()) {
            return List.of();
        }
        List<QueryFailure> failures = new ArrayList<>();
        for (String toolCode : plan.prefetchTools()) {
            if (!StringUtils.hasText(toolCode)) {
                continue;
            }
            try {
                toolInvoker.invokeDirect(toolCode.trim());
            } catch (AgentExecutionAbortedException abort) {
                throw abort;
            } catch (RuntimeException ex) {
                AgentErrors.Classified classified = AgentErrors.classify(ex);
                Map<String, Object> fields = new LinkedHashMap<>();
                AgentExecutionContext ctx = AgentExecutionContext.current();
                if (ctx != null) {
                    fields.putAll(AgentExecutionLog.base(ctx));
                }
                fields.put("toolCode", toolCode);
                fields.put("a6Kind", classified.kind().name());
                fields.put("exceptionClass", ex.getClass().getSimpleName());
                fields.put("errorMessage", AgentErrors.sanitizeLogMessage(ex.getMessage()));
                AgentExecutionLog.warn("PATIENT_PREFETCH_TOOL_FAILED", fields);
                switch (classified.kind()) {
                    case BUSINESS -> {
                        // 允许当前 Tool 失败，继续后续独立 Tool；记 blocking QueryFailure 供门闩
                        failures.add(new QueryFailure(
                                toolCode.trim(),
                                classified.kind().name(),
                                AgentErrors.sanitizeLogMessage(ex.getMessage()),
                                true));
                    }
                    case PERMISSION, UNKNOWN -> throw ex;
                    case ABORT -> {
                        if (classified.root() instanceof AgentExecutionAbortedException abort) {
                            throw abort;
                        }
                        throw ex;
                    }
                }
            }
        }
        return List.copyOf(failures);
    }

    private static void logAbort(AgentExecutionAbortedException abort) {
        Map<String, Object> fields = new LinkedHashMap<>();
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null) {
            fields.putAll(AgentExecutionLog.base(ctx));
        }
        fields.put("abortReason", abort.reason() == null ? "" : abort.reason().name());
        fields.put("exceptionClass", abort.getClass().getSimpleName());
        AgentExecutionLog.warn("EXECUTION_ABORTED", fields);
    }

    /** 旧单工具预拉：仅作 UNKNOWN+topic 芯片兼容，不覆盖 Planner 的 Free 跳过决策。 */
    private void prefetchLegacy(String topic, String userMessage) {
        AssistantIntentEnum e = AssistantIntentEnum.ofOrNull(topic);
        if (e == null) {
            e = weakIntentFromMessage(userMessage);
        }
        if (e == null) {
            return;
        }
        switch (e) {
            case STATUS, EXERCISE, DIET, SLEEP, MEDICATION -> toolInvoker.invokeDirect("getVitalTrends");
            case GOAL, PLAN -> toolInvoker.invokeDirect("getPlanAndGoals");
            case CAPABILITY, CHITCHAT -> toolInvoker.invokeDirect("listCapabilities");
            case SERVICE -> toolInvoker.invokeDirect("getServiceMode");
            default -> {
                // BLOCKED 等不在此预取
            }
        }
    }

    static AssistantIntentEnum weakIntentFromMessage(String userMessage) {
        if (!StringUtils.hasText(userMessage)) {
            return null;
        }
        String msg = userMessage.trim();
        if (containsAny(msg, "能看什么", "能做什么", "你可以做什么", "支持哪些", "看什么记录", "有哪些能力")) {
            return AssistantIntentEnum.CAPABILITY;
        }
        if (containsAny(msg, "目标", "方案", "今日任务", "打卡进度", "任务完成")) {
            return AssistantIntentEnum.PLAN;
        }
        if (containsAny(msg, "在管", "入组", "健管师", "服务模式")) {
            return AssistantIntentEnum.SERVICE;
        }
        if (containsAny(msg, "血压", "血糖", "体重", "体征", "指标", "趋势", "健康状况", "身体状况", "用药")) {
            return AssistantIntentEnum.STATUS;
        }
        return null;
    }

    private static boolean containsAny(String msg, String... keys) {
        for (String k : keys) {
            if (msg.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOkFacts(AssistantFactSheet sheet) {
        if (sheet == null || sheet.getSlices() == null) {
            return false;
        }
        for (AssistantFactSheet.Slice slice : sheet.getSlices()) {
            if (slice == null || !"OK".equals(slice.getStatus()) || slice.getFacts() == null) {
                continue;
            }
            for (var f : slice.getFacts()) {
                if (f != null && StringUtils.hasText(f.value())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * P2：确定性回落只读本轮 EvidenceSet 授权条目，禁止扫整张 AssistantFactSheet。
     */
    private String fallbackText(PatientAssistantTurnContext turn) {
        EvidenceSet set = turn.requireEvidenceSetMatchingTurn();
        return fallbackAnswerBuilder.buildFromAuthorizedOnly(set);
    }

    static String buildEnvelope(PatientAssistantTurnContext turn, String userMessage, List<ChatTurn> history) {
        return buildEnvelope(turn, userMessage, history, true);
    }

    static String buildEnvelope(
            PatientAssistantTurnContext turn, String userMessage, List<ChatTurn> history, boolean evidenceSetEnabled) {
        StringBuilder sb = new StringBuilder();
        sb.append("inCare=").append(turn.inCare() ? "yes" : "no").append('\n');
        // Phase 2-C.3：不向模型暴露 peopleId / accountId / 预算等内部标识
        sb.append("patientName=")
                .append(StringUtils.hasText(turn.displayName()) ? turn.displayName() : "家人")
                .append('\n');
        if (StringUtils.hasText(turn.topicHint())) {
            sb.append("topicHint=").append(turn.topicHint()).append('\n');
        }
        // 规划摘要与授权事实分节；规划摘要 ≠ 已授权数据
        appendPlanningSummary(sb, turn.requirementPlan());
        appendAuthorizedFacts(sb, turn.requireEvidenceSetMatchingTurn(), evidenceSetEnabled);
        if (!turn.toolTrace().isEmpty()) {
            sb.append("prefetchedTools=").append(String.join(",", turn.toolTrace())).append('\n');
            sb.append("prefetchedFacts:\n");
            sb.append(summarizeSheetBrief(turn.sheet())).append('\n');
        }
        if (history != null && !history.isEmpty()) {
            sb.append("recentHistory:\n");
            int from = Math.max(0, history.size() - 4);
            for (int i = from; i < history.size(); i++) {
                ChatTurn t = history.get(i);
                if (StringUtils.hasText(t.user())) {
                    sb.append("- user: ").append(trim(t.user(), 200)).append('\n');
                }
                if (StringUtils.hasText(t.assistant())) {
                    sb.append("- assistant: ").append(trim(t.assistant(), 200)).append('\n');
                }
            }
        }
        sb.append("---\n");
        sb.append(userMessage == null ? "" : userMessage.trim());
        return sb.toString();
    }

    /**
     * S4：仅注入 EvidenceSet.authorizedFacts（entries），不注入完整 Sheet。
     * 身份不一致或无授权集时跳过；字段取自 AuthorizedFact / EvidenceFact 真实可用值，不臆造。
     */
    static void appendAuthorizedFacts(StringBuilder sb, EvidenceSet set) {
        appendAuthorizedFacts(sb, set, true);
    }

    /** D4：{@code enabled=false} 时跳过授权块注入。 */
    static void appendAuthorizedFacts(StringBuilder sb, EvidenceSet set, boolean evidenceSetEnabled) {
        if (!evidenceSetEnabled) {
            return;
        }
        if (set == null || !set.requiresHealthFactGate() || set.entries().isEmpty()) {
            return;
        }
        sb.append("authorizedFacts:\n");
        for (AuthorizedFact af : set.entries()) {
            if (af == null || af.fact() == null) {
                continue;
            }
            EvidenceFact f = af.fact();
            sb.append("- factId=")
                    .append(nullToEmpty(f.factId()))
                    .append(" metric=")
                    .append(nullToEmpty(af.metric()))
                    .append(" factSemantic=")
                    .append(nullToEmpty(af.factSemantic()))
                    .append(" period=")
                    .append(nullToEmpty(af.period()))
                    .append(" value=")
                    .append(nullToEmpty(f.value()))
                    .append(" unit=")
                    .append(nullToEmpty(f.unit()))
                    .append(" direction=")
                    .append(af.direction() == null ? "" : af.direction().name())
                    .append(" status=")
                    .append(AssistantConstants.STATUS_OK)
                    .append('\n');
        }
        sb.append("- note=以上为当前问题授权数字事实；禁止使用未列出的 sheet/BMI/insight 数字。\n");
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 规划摘要 ≠ 已查询数据；不含权限/预算/peopleId。 */
    static void appendPlanningSummary(StringBuilder sb, HealthDataRequirementPlan plan) {
        if (plan == null || plan.intent() == null) {
            return;
        }
        HealthIntentResult intent = plan.intent();
        sb.append("planningSummary:\n");
        sb.append("- intentKind=").append(intent.intentKind()).append('\n');
        if (!intent.topics().isEmpty()) {
            sb.append("- topics=")
                    .append(intent.topics().stream().map(Enum::name).reduce((a, b) -> a + "," + b).orElse(""))
                    .append('\n');
        }
        if (!plan.requiredFacts().isEmpty()) {
            sb.append("- requiredFacts=").append(String.join(",", plan.requiredFacts())).append('\n');
        }
        if (!plan.requiredTools().isEmpty()) {
            sb.append("- plannedTools=").append(String.join(",", plan.requiredTools())).append('\n');
        }
        if (!plan.unsupportedRequirements().isEmpty()) {
            sb.append("- unsupported=")
                    .append(String.join(",", plan.unsupportedRequirements()))
                    .append('\n');
        }
        if (!plan.freeCareHints().isEmpty()) {
            sb.append("- freeCareHints=").append(String.join(",", plan.freeCareHints())).append('\n');
        }
        if (plan.clarificationRequired() || intent.clarificationRequired()) {
            sb.append("- clarificationRequired=true\n");
        }
        sb.append("- note=以上为规划摘要，不是已查询到的健康数据；须依据工具有效事实回答。\n");
    }

    private static String summarizeSheetBrief(AssistantFactSheet sheet) {
        if (sheet == null || sheet.getSlices() == null) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        for (AssistantFactSheet.Slice s : sheet.getSlices()) {
            if (s == null) {
                continue;
            }
            sb.append('[').append(s.getCode()).append(' ').append(s.getStatus()).append("] ");
            int c = s.getFacts() == null ? 0 : s.getFacts().size();
            sb.append(c).append(" facts; ");
        }
        return sb.toString().trim();
    }

    static AssistantIntentEnum weakIntentFromTrace(List<String> trace, String topic) {
        AssistantIntentEnum fromTopic = AssistantIntentEnum.ofOrNull(topic);
        if (fromTopic != null && fromTopic != AssistantIntentEnum.BLOCKED) {
            return fromTopic;
        }
        if (trace == null || trace.isEmpty()) {
            return AssistantIntentEnum.CHITCHAT;
        }
        // 以最后一次工具为准
        String last = trace.get(trace.size() - 1);
        return switch (last) {
            case "listCapabilities" -> AssistantIntentEnum.CAPABILITY;
            case "getVitalTrends" -> AssistantIntentEnum.STATUS;
            case "getPlanAndGoals" -> AssistantIntentEnum.PLAN;
            case "getServiceMode" -> AssistantIntentEnum.SERVICE;
            default -> AssistantIntentEnum.CHITCHAT;
        };
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
