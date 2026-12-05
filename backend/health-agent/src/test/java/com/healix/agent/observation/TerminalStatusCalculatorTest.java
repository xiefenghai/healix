package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TerminalStatusCalculatorTest {

    private final TerminalStatusCalculator calculator = new TerminalStatusCalculator();

    @Test
    void decisionTable() {
        expect(TerminalStatus.SUCCESS, TerminalStatusFlags.builder().replyCommitted(true).build());
        expect(TerminalStatus.BLOCKED, TerminalStatusFlags.builder()
                .replyCommitted(true).outcomeBlocked(true).build());
        expect(TerminalStatus.BLOCKED, TerminalStatusFlags.builder()
                .replyCommitted(true).outcomeBlocked(true).outcomeDegraded(true).build());
        expect(TerminalStatus.DEGRADED, TerminalStatusFlags.builder()
                .replyCommitted(true).outcomeDegraded(true).modelFailedIntermediate(true).build());
        expect(TerminalStatus.DEGRADED, TerminalStatusFlags.builder()
                .replyCommitted(true).outcomeDegraded(true).build());
        expect(TerminalStatus.SUCCESS, TerminalStatusFlags.builder()
                .replyCommitted(true).toolFailedIntermediate(true).build());
        expect(TerminalStatus.FAILED, TerminalStatusFlags.builder().finalTechnicalFailure(true).build());
        expect(TerminalStatus.ABORTED, TerminalStatusFlags.builder().abortClientGone(true).build());
        expect(TerminalStatus.ABORTED, TerminalStatusFlags.builder().abortSseTimeout(true).build());
        expect(TerminalStatus.ABORTED, TerminalStatusFlags.builder().abortDeadline(true).build());
        expect(TerminalStatus.SUCCESS, TerminalStatusFlags.builder()
                .replyCommitted(true).abortClientGone(true).build());
        expect(TerminalStatus.FAILED, TerminalStatusFlags.builder()
                .finalTechnicalFailure(true).toolFailedIntermediate(true).build());
        expect(TerminalStatus.ABORTED, TerminalStatusFlags.builder()
                .abortDeadline(true).finalTechnicalFailure(true).outcomeBlocked(true).build());
        expect(TerminalStatus.BLOCKED, TerminalStatusFlags.builder().outcomeBlocked(true).build());
        expect(TerminalStatus.DEGRADED, TerminalStatusFlags.builder().outcomeDegraded(true).build());
        expect(TerminalStatus.SUCCESS, TerminalStatusFlags.builder().build());
        expect(TerminalStatus.SUCCESS, TerminalStatusFlags.builder()
                .replyCommitted(true).tokenMissing(true).build());
        expect(TerminalStatus.FAILED, TerminalStatusFlags.builder()
                .finalTechnicalFailure(true).tokenMissing(true).modelFailedIntermediate(true).build());
    }

    private void expect(TerminalStatus status, TerminalStatusFlags flags) {
        assertEquals(status, calculator.decide(flags));
    }
}
