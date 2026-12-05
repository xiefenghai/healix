package com.healix.obs.query;

import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 隐私：Ops 观测 DTO 不得暴露 Prompt / 思维链 / peopleId / accountId / 密钥字段。 */
class ObsOpsPrivacyDtoTest {

    private static final Set<String> FORBIDDEN_SUBSTR = Set.of(
            "prompt", "thinking", "peopleid", "accountid", "apikey", "secret", "password", "stacktrace");

    @Test
    void dtoComponentsExcludeSensitiveNames() {
        Class<?>[] types = ObsOpsDtos.class.getDeclaredClasses();
        assertTrue(types.length > 0);
        for (Class<?> type : types) {
            if (!type.isRecord()) {
                continue;
            }
            for (RecordComponent c : type.getRecordComponents()) {
                String n = c.getName().toLowerCase(Locale.ROOT);
                for (String bad : FORBIDDEN_SUBSTR) {
                    // tokenPrompt / promptTokens 是计数，不是 Prompt 原文；允许含 prompt 但禁止完整 promptText 等
                    if (bad.equals("prompt")) {
                        assertTrue(
                                !n.contains("prompttext")
                                        && !n.equals("prompt")
                                        && !n.contains("systemprompt")
                                        && !n.contains("userprompt"),
                                () -> type.getSimpleName() + "." + c.getName() + " 疑似 Prompt 原文字段");
                        continue;
                    }
                    assertTrue(!n.contains(bad), () -> type.getSimpleName() + "." + c.getName() + " 含敏感名 " + bad);
                }
            }
        }
        Set<String> headerNames = Arrays.stream(ObsOpsDtos.TraceListItem.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());
        assertTrue(headerNames.contains("tokenPrompt"));
        assertTrue(!headerNames.contains("peopleId"));
        assertTrue(!headerNames.contains("accountId"));
    }
}
