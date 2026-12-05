package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 同一组调用在两套口径下结果不同。两边都只是夹具，内核没有 Token 合成器。
 */
class TokenConflictFixtureTest {

    @Test
    void sameCallsDivergeUntilTheConflictIsDecided() {
        List<TokenCall> calls = List.of(
                new TokenCall(3, 4, null),
                new TokenCall(null, 5, null),
                new TokenCall(1, 1, 2));
        TokenRollup v02 = V02TotalFillFixture.rollup(calls);
        TokenRollup v021 = V021IndependentNullFixture.rollup(calls);
        assertEquals(9, v02.total);
        assertEquals(2, v021.total);
        assertEquals(4, v02.prompt);
        assertEquals(4, v021.prompt);
        assertEquals(10, v02.completion);
        assertEquals(10, v021.completion);
        assertFalse(v02.complete);
        assertFalse(v021.complete);
    }

    @Test
    void completeFlagUsesDifferentDefinitions() {
        List<TokenCall> calls = List.of(new TokenCall(1, 1, null));
        assertTrue(V02TotalFillFixture.rollup(calls).complete);
        assertEquals(2, V02TotalFillFixture.rollup(calls).total);
        assertFalse(V021IndependentNullFixture.rollup(calls).complete);
        assertNull(V021IndependentNullFixture.rollup(calls).total);
        assertTrue(V02TotalFillFixture.rollup(List.of()).complete);
        assertTrue(V021IndependentNullFixture.rollup(List.of()).complete);
    }
}
