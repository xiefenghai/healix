package com.healix.core.assistant.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AssistantNumbersSignedTest {

    @Test
    void plainSigned_keepsDirection() {
        assertEquals("+1", AssistantNumbers.plainSigned(new BigDecimal("1")));
        assertEquals("+1.2", AssistantNumbers.plainSigned(new BigDecimal("1.20")));
        assertEquals("-1", AssistantNumbers.plainSigned(new BigDecimal("-1")));
        assertEquals("0", AssistantNumbers.plainSigned(BigDecimal.ZERO));
        assertEquals("1", AssistantNumbers.plain(new BigDecimal("1")));
    }
}
