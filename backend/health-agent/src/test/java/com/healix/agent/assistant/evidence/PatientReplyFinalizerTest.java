package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.AssistantReplyGuard;
import com.healix.agent.assistant.react.PatientReActRunner;
import com.healix.core.assistant.enums.AiMessageStatusEnum;
import java.util.List;
import org.junit.jupiter.api.Test;

class PatientReplyFinalizerTest {

    private final PatientReplyFinalizer finalizer =
            new PatientReplyFinalizer(new EvidenceValidator(), new FallbackAnswerBuilder());

    @Test
    void phraseBlock_shortCircuitsValidator() {
        PatientReActRunner.RunResult run = run(true, DraftOrigin.MODEL, null, true);
        AssistantReplyGuard.Result guarded = new AssistantReplyGuard.Result(
                AssistantReplyGuard.Outcome.PHRASE_BLOCK, "安全拒答", "PHRASE_BLOCK");
        PatientReplyFinalizer.FinalReply fr = finalizer.finalizePatientReply(
                run, new TurnIdentity("a", "p", "t", "e"), guarded, false, null);
        assertEquals(AiMessageStatusEnum.BLOCKED, fr.status());
        assertEquals("安全拒答", fr.text());
        assertEquals(EvidenceValidationOutcome.SKIPPED, fr.evidenceOutcome());
        assertTrue(fr.degradedFromModel());
    }

    @Test
    void missingSet_failUsesFallbackNotModelDraft() {
        PatientReActRunner.RunResult run =
                run(true, DraftOrigin.MODEL, null, true);
        AssistantReplyGuard.Result guarded =
                new AssistantReplyGuard.Result(AssistantReplyGuard.Outcome.OK, "目前体重是 71kg", "NONE");
        PatientReplyFinalizer.FinalReply fr = finalizer.finalizePatientReply(
                run, new TurnIdentity("a", "p", "t", "e"), guarded, false, null);
        assertEquals(AiMessageStatusEnum.COMPLETED, fr.status());
        assertEquals(EvidenceValidationOutcome.FAIL, fr.evidenceOutcome());
        assertTrue(fr.evidenceFailureCodes().contains(EvidenceFailureCode.EVIDENCE_SET_UNAVAILABLE));
        assertFalse(fr.text().contains("71"));
        assertTrue(fr.degradedFromModel());
    }

    private static PatientReActRunner.RunResult run(
            boolean gate, DraftOrigin origin, EvidenceSet set, boolean modelUsed) {
        return new PatientReActRunner.RunResult(
                "目前体重是 71kg",
                null,
                set,
                gate,
                origin,
                modelUsed,
                List.of(),
                null,
                List.of(),
                List.of(),
                null);
    }
}
