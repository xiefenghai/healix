package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** TurnIdentity fail-closed：禁止双方皆空证明同 Turn。 */
class TurnIdentityTest {

    @Test
    void matches_requiresNonBlankCoreFields() {
        TurnIdentity a = new TurnIdentity("acc", "peo", "ten", "e1");
        TurnIdentity b = new TurnIdentity("acc", "peo", "ten", "e2");
        assertTrue(a.matches(b));

        assertFalse(new TurnIdentity("", "peo", "ten", "e1").matches(a));
        assertFalse(new TurnIdentity("acc", "", "ten", "e1").matches(a));
        assertFalse(new TurnIdentity("acc", "peo", "", "e1").matches(a));
        assertFalse(a.matches(null));
        // 双方 accountId 皆空不得视为一致
        assertFalse(new TurnIdentity("", "peo", "ten", "e1").matches(new TurnIdentity("", "peo", "ten", "e1")));
    }

    @Test
    void matchesStrict_bothBlankExecutionId_failClosed() {
        TurnIdentity a = new TurnIdentity("acc", "peo", "ten", "");
        TurnIdentity b = new TurnIdentity("acc", "peo", "ten", "");
        assertTrue(a.matches(b));
        assertFalse(a.matchesStrict(b));
        assertFalse(a.isComplete());
    }

    @Test
    void matchesStrict_oneBlankExecutionId_failClosed() {
        TurnIdentity complete = new TurnIdentity("acc", "peo", "ten", "exec-1");
        TurnIdentity blank = new TurnIdentity("acc", "peo", "ten", "");
        assertFalse(complete.matchesStrict(blank));
        assertFalse(blank.matchesStrict(complete));
    }

    @Test
    void matchesStrict_equalExecutionId_ok() {
        TurnIdentity a = new TurnIdentity("acc", "peo", "ten", "exec-1");
        TurnIdentity b = new TurnIdentity("acc", "peo", "ten", "exec-1");
        assertTrue(a.matchesStrict(b));
        assertTrue(a.isComplete());
    }

    @Test
    void matchesStrict_differentExecutionId_rejected() {
        TurnIdentity a = new TurnIdentity("acc", "peo", "ten", "exec-1");
        TurnIdentity b = new TurnIdentity("acc", "peo", "ten", "exec-2");
        assertFalse(a.matchesStrict(b));
    }

    @Test
    void matchesStrict_nullNormalizedToBlank_failClosed() {
        TurnIdentity a = new TurnIdentity("acc", "peo", "ten", null);
        TurnIdentity b = new TurnIdentity("acc", "peo", "ten", null);
        assertFalse(a.matchesStrict(b));
    }
}
