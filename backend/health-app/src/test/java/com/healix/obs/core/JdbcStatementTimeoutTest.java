package com.healix.obs.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JdbcStatementTimeoutTest {

    @Test
    void statementTimeoutMsRoundedUpToAtLeastOneSecond() throws Exception {
        JdbcObsCoreStore store = new JdbcObsCoreStore(1000);
        Field field = JdbcObsCoreStore.class.getDeclaredField("statementTimeoutSeconds");
        field.setAccessible(true);
        assertEquals(1, field.getInt(store));

        JdbcObsCoreStore subSecond = new JdbcObsCoreStore(1);
        assertEquals(1, field.getInt(subSecond));

        JdbcObsCoreStore over = new JdbcObsCoreStore(1001);
        assertEquals(2, field.getInt(over));
    }
}
