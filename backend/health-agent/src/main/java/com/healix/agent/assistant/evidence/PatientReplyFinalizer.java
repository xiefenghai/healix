package com.healix.agent.assistant.evidence;

import com.healix.agent.assistant.planning.HealthTimeRange;
import com.healix.agent.assistant.react.PatientReActRunner.RunResult;
import com.healix.agent.observation.stageio.AgentStage;
import com.healix.agent.observation.stageio.AgentStageIo;
import com.healix.agent.observation.stageio.StageIoPayloads;
import com.healix.agent.observation.stageio.StageIoStatus;
import com.healix.core.assistant.enums.AiMessageStatusEnum;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.agent.assistant.AssistantReplyGuard;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * P1-c：Guard →（适用时）Validator → 统一 FinalReply；同步与 SSE 共用。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PatientReplyFinalizer {

    private final EvidenceValidator evidenceValidator;
    private final FallbackAnswerBuilder fallbackAnswerBuilder;

    @Value("${healix.agent.patient.evidence-set.enabled:true}")
    private boolean evidenceSetEnabled = true;

    public record FinalReply(
            String text,
            AiMessageStatusEnum status,
            boolean modelUsed,
            DraftOrigin draftOrigin,
            boolean degradedFromModel,
            String safetyAction,
            EvidenceValidationOutcome evidenceOutcome,
            List<EvidenceFailureCode> evidenceFailureCodes) {}

    public FinalReply finalizePatientReply(
            RunResult runResult,
            TurnIdentity currentIdentity,
            AssistantReplyGuard.Result guarded,
            boolean capabilityPhraseOverride,
            String capabilityFallbackText) {

        long t0 = System.currentTimeMillis();
        boolean modelUsed = runResult != null && runResult.modelUsed();
        DraftOrigin draftOrigin =
                runResult == null || runResult.draftOrigin() == null
                        ? DraftOrigin.DETERMINISTIC
                        : runResult.draftOrigin();
        String safetyAction =
                guarded == null || guarded.safetyAction() == null
                        ? AssistantConstants.SAFETY_NONE
                        : guarded.safetyAction();

        // Guard 节点：记录真实决策；未发生独立决策不另造事件
        if (guarded != null) {
            captureGuard(guarded, capabilityPhraseOverride, t0);
        }

        // Guard PHRASE_BLOCK：短路 Validator
        if (guarded != null && guarded.outcome() == AssistantReplyGuard.Outcome.PHRASE_BLOCK) {
            captureValidatorSkipped("GUARD_PHRASE_BLOCK", t0);
            if (capabilityPhraseOverride) {
                FinalReply fr = new FinalReply(
                        capabilityFallbackText == null ? "" : capabilityFallbackText,
                        AiMessageStatusEnum.COMPLETED,
                        modelUsed,
                        draftOrigin,
                        false,
                        AssistantConstants.SAFETY_NONE,
                        EvidenceValidationOutcome.SKIPPED,
                        List.of());
                captureFinalizer(fr, "CAPABILITY_OVERRIDE", t0);
                captureFallbackSkipped("CAPABILITY_OVERRIDE", t0);
                return fr;
            }
            FinalReply fr = new FinalReply(
                    guarded.text() == null ? "" : guarded.text(),
                    AiMessageStatusEnum.BLOCKED,
                    modelUsed,
                    draftOrigin,
                    draftOrigin == DraftOrigin.MODEL,
                    safetyAction,
                    EvidenceValidationOutcome.SKIPPED,
                    List.of());
            captureFinalizer(fr, "PHRASE_BLOCK", t0);
            captureFallbackSkipped("PHRASE_BLOCK", t0);
            return fr;
        }

        String guardedText = guarded == null || guarded.text() == null ? "" : guarded.text();
        if (runResult == null) {
            captureValidatorSkipped("NULL_RUN_RESULT", t0);
            FinalReply fr = new FinalReply(
                    guardedText,
                    AiMessageStatusEnum.COMPLETED,
                    false,
                    DraftOrigin.DETERMINISTIC,
                    false,
                    safetyAction,
                    EvidenceValidationOutcome.PASS,
                    List.of());
            captureFinalizer(fr, "NULL_RUN_RESULT", t0);
            captureFallbackSkipped("NULL_RUN_RESULT", t0);
            return fr;
        }

        if (!shouldGate(runResult)) {
            captureValidatorSkipped(
                    evidenceSetEnabled ? "GATE_NOT_REQUIRED" : "D4_EVIDENCE_SET_OFF", t0);
            FinalReply fr = new FinalReply(
                    guardedText,
                    AiMessageStatusEnum.COMPLETED,
                    modelUsed,
                    draftOrigin,
                    false,
                    safetyAction,
                    EvidenceValidationOutcome.SKIPPED,
                    List.of());
            captureFinalizer(fr, "GATE_SKIPPED", t0);
            captureFallbackSkipped("GATE_SKIPPED", t0);
            return fr;
        }

        EvidenceSet set = runResult.evidenceSet();
        if (set == null || !isUsable(set)) {
            String text = fallbackAnswerBuilder.buildForFail(null, List.of(EvidenceFailureCode.EVIDENCE_SET_UNAVAILABLE));
            captureValidator(
                    StageIoPayloads.mapOf("evidenceSetUsable", false),
                    StageIoPayloads.mapOf(
                            "outcome", "FAIL",
                            "failureCodes", List.of(EvidenceFailureCode.EVIDENCE_SET_UNAVAILABLE.name())),
                    StageIoStatus.FAIL,
                    EvidenceFailureCode.EVIDENCE_SET_UNAVAILABLE.name(),
                    t0);
            FinalReply fr = new FinalReply(
                    text,
                    AiMessageStatusEnum.COMPLETED,
                    modelUsed,
                    draftOrigin,
                    draftOrigin == DraftOrigin.MODEL,
                    safetyAction,
                    EvidenceValidationOutcome.FAIL,
                    List.of(EvidenceFailureCode.EVIDENCE_SET_UNAVAILABLE));
            captureFinalizer(fr, "EVIDENCE_SET_UNAVAILABLE", t0);
            captureFallbackTriggered(set, text, "EVIDENCE_SET_UNAVAILABLE", t0);
            return fr;
        }

        HealthTimeRange questionTime =
                runResult.understanding() == null ? null : runResult.understanding().timeRange();
        EvidenceValidationResult vr;
        try {
            vr = evidenceValidator.validate(set, currentIdentity, guardedText, questionTime);
        } catch (RuntimeException ex) {
            log.warn("EvidenceValidator threw: {}", ex.toString());
            vr = EvidenceValidationResult.error(ex.getClass().getSimpleName());
        }
        if (vr == null) {
            vr = EvidenceValidationResult.error("null result");
        }

        captureValidator(
                StageIoPayloads.mapOf(
                        "draftText", guardedText,
                        "questionTimeRange", questionTime == null ? null : questionTime.name(),
                        "evidenceSet", StageIoPayloads.evidenceSet(set),
                        "identity",
                        currentIdentity == null
                                ? null
                                : StageIoPayloads.mapOf(
                                        "accountId", currentIdentity.accountId(),
                                        "peopleId", currentIdentity.peopleId(),
                                        "tenantId", currentIdentity.tenantId(),
                                        "executionId", currentIdentity.executionId())),
                StageIoPayloads.mapOf(
                        "outcome", vr.outcome().name(),
                        "failureCodes",
                        vr.failureCodes().stream().map(Enum::name).toList(),
                        "claimDetails", vr.details()),
                switch (vr.outcome()) {
                    case PASS, SKIPPED -> StageIoStatus.OK;
                    case FAIL -> StageIoStatus.FAIL;
                    case ERROR -> StageIoStatus.ERROR;
                },
                vr.outcome().name(),
                t0);

        return switch (vr.outcome()) {
            case PASS -> {
                FinalReply fr = new FinalReply(
                        guardedText,
                        AiMessageStatusEnum.COMPLETED,
                        modelUsed,
                        draftOrigin,
                        false,
                        safetyAction,
                        EvidenceValidationOutcome.PASS,
                        List.of());
                captureFinalizer(fr, "VALIDATOR_PASS", t0);
                captureFallbackSkipped("VALIDATOR_PASS", t0);
                yield fr;
            }
            case FAIL -> {
                String fb = fallbackAnswerBuilder.buildForFail(set, vr.failureCodes());
                FinalReply fr = new FinalReply(
                        fb,
                        AiMessageStatusEnum.COMPLETED,
                        modelUsed,
                        draftOrigin,
                        draftOrigin == DraftOrigin.MODEL,
                        safetyAction,
                        EvidenceValidationOutcome.FAIL,
                        vr.failureCodes());
                captureFinalizer(fr, "VALIDATOR_FAIL", t0);
                captureFallbackTriggered(set, fb, "VALIDATOR_FAIL", t0);
                yield fr;
            }
            case ERROR -> {
                String fb = fallbackAnswerBuilder.buildForError();
                FinalReply fr = new FinalReply(
                        fb,
                        AiMessageStatusEnum.COMPLETED,
                        modelUsed,
                        draftOrigin,
                        draftOrigin == DraftOrigin.MODEL,
                        safetyAction,
                        EvidenceValidationOutcome.ERROR,
                        vr.failureCodes());
                captureFinalizer(fr, "VALIDATOR_ERROR", t0);
                captureFallbackTriggered(set, fb, "VALIDATOR_ERROR", t0);
                yield fr;
            }
            case SKIPPED -> {
                FinalReply fr = new FinalReply(
                        guardedText,
                        AiMessageStatusEnum.COMPLETED,
                        modelUsed,
                        draftOrigin,
                        false,
                        safetyAction,
                        EvidenceValidationOutcome.SKIPPED,
                        List.of());
                captureFinalizer(fr, "VALIDATOR_SKIPPED", t0);
                captureFallbackSkipped("VALIDATOR_SKIPPED", t0);
                yield fr;
            }
        };
    }

    private static void captureGuard(
            AssistantReplyGuard.Result guarded, boolean capabilityOverride, long startedAtMs) {
        AgentStageIo.record(
                AgentStage.GUARD,
                StageIoPayloads.mapOf("draftLen", guarded.text() == null ? 0 : guarded.text().length()),
                StageIoPayloads.mapOf(
                        "outcome", guarded.outcome() == null ? null : guarded.outcome().name(),
                        "safetyAction", guarded.safetyAction(),
                        "capabilityPhraseOverride", capabilityOverride,
                        "text", guarded.text()),
                guarded.outcome() == AssistantReplyGuard.Outcome.PHRASE_BLOCK
                        ? StageIoStatus.BLOCKED
                        : StageIoStatus.OK,
                guarded.outcome() == null ? null : guarded.outcome().name(),
                startedAtMs,
                null,
                Map.of());
    }

    private static void captureValidatorSkipped(String reason, long startedAtMs) {
        AgentStageIo.record(
                AgentStage.VALIDATOR,
                StageIoPayloads.mapOf("skipped", true, "reason", reason),
                StageIoPayloads.mapOf("outcome", "SKIPPED", "reason", reason),
                StageIoStatus.SKIPPED,
                reason,
                startedAtMs,
                null,
                Map.of());
    }

    private static void captureValidator(
            Object input, Object output, StageIoStatus status, String reason, long startedAtMs) {
        AgentStageIo.record(
                AgentStage.VALIDATOR, input, output, status, reason, startedAtMs, null, Map.of());
    }

    private static void captureFinalizer(FinalReply fr, String reason, long startedAtMs) {
        AgentStageIo.record(
                AgentStage.FINALIZER,
                StageIoPayloads.mapOf("reason", reason),
                StageIoPayloads.mapOf(
                        "status", fr.status() == null ? null : fr.status().name(),
                        "draftOrigin", fr.draftOrigin() == null ? null : fr.draftOrigin().name(),
                        "degradedFromModel", fr.degradedFromModel(),
                        "evidenceOutcome",
                        fr.evidenceOutcome() == null ? null : fr.evidenceOutcome().name(),
                        "evidenceFailureCodes",
                        fr.evidenceFailureCodes() == null
                                ? List.of()
                                : fr.evidenceFailureCodes().stream().map(Enum::name).toList(),
                        "safetyAction", fr.safetyAction(),
                        "modelUsed", fr.modelUsed(),
                        "finalReply", fr.text()),
                fr.status() == AiMessageStatusEnum.BLOCKED ? StageIoStatus.BLOCKED : StageIoStatus.OK,
                reason,
                startedAtMs,
                null,
                Map.of());
    }

    private static void captureFallbackSkipped(String reason, long startedAtMs) {
        AgentStageIo.record(
                AgentStage.FALLBACK,
                StageIoPayloads.mapOf("triggered", false, "reason", reason),
                StageIoPayloads.mapOf("status", "SKIPPED", "reason", reason),
                StageIoStatus.SKIPPED,
                reason,
                startedAtMs,
                null,
                Map.of());
    }

    private static void captureFallbackTriggered(
            EvidenceSet set, String text, String reason, long startedAtMs) {
        AgentStageIo.record(
                AgentStage.FALLBACK,
                StageIoPayloads.mapOf(
                        "triggered", true,
                        "reason", reason,
                        "authorizedFacts", StageIoPayloads.evidenceSet(set)),
                StageIoPayloads.mapOf("fallbackText", text, "reason", reason),
                StageIoStatus.DEGRADED,
                reason,
                startedAtMs,
                null,
                Map.of());
    }

    public boolean shouldGate(RunResult runResult) {
        return evidenceSetEnabled && runResult != null && runResult.healthFactGateRequired();
    }

    /** usable：结构可用；不含身份匹配、不表示足以回答。 */
    public static boolean isUsable(EvidenceSet set) {
        if (set == null) {
            return false;
        }
        try {
            set.entries();
            set.missingRequired();
            set.queryFailures();
            set.authorizedFactIds();
            set.requiresHealthFactGate();
            set.sufficientForAnswer();
            return set.identity() != null;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public void setEvidenceSetEnabledForTest(boolean enabled) {
        this.evidenceSetEnabled = enabled;
    }
}
