package com.healix.obs.tenantusage;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 隐私 DTO + SQL 源码级隔离证据（非 Java 层二次过滤）。 */
class TenantAiUsagePrivacyAndSqlTest {

    private static final Set<String> FORBIDDEN = Set.of(
            "traceid",
            "peopleid",
            "accountid",
            "prompttext",
            "systemprompt",
            "userprompt",
            "thinking",
            "apikey",
            "secret",
            "password",
            "stacktrace",
            "spantree");

    private static final String[] DETAIL_TABLES = {
        "obs_agent_trace",
        "obs_agent_span",
        "obs_model_call",
        "obs_tool_call",
        "obs_agent_event",
        "obs_agent_error",
        "obs_trace_lookup"
    };

    @Test
    void dtoExcludesSensitiveFields() {
        for (Class<?> type : TenantAiUsageDtos.class.getDeclaredClasses()) {
            if (!type.isRecord()) {
                continue;
            }
            for (RecordComponent c : type.getRecordComponents()) {
                String n = c.getName().toLowerCase(Locale.ROOT);
                for (String bad : FORBIDDEN) {
                    assertFalse(n.contains(bad), type.getSimpleName() + "." + c.getName());
                }
                assertFalse(n.equals("prompt"), "禁止裸 prompt 字段");
            }
        }
        Set<String> summary = Arrays.stream(TenantAiUsageDtos.SummaryResponse.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());
        assertFalse(summary.contains("traceId"));
        assertFalse(summary.contains("peopleId"));
        assertTrue(summary.contains("tokenPromptKnown"));
    }

    @Test
    void repositorySqlAlwaysBindsTenantIdInWhere() throws Exception {
        Path src = Path.of("src/main/java/com/healix/obs/tenantusage/JdbcTenantAiUsageRepository.java");
        if (!Files.exists(src)) {
            src = Path.of("health-app/src/main/java/com/healix/obs/tenantusage/JdbcTenantAiUsageRepository.java");
        }
        String text = Files.readString(src, StandardCharsets.UTF_8);
        assertTrue(text.contains("FROM obs_trace_hourly"));
        assertTrue(text.contains("AND tenant_id = ?"));
        for (String table : DETAIL_TABLES) {
            assertFalse(text.contains(table), "不得访问 " + table);
        }
        for (String name : List.of("sum", "agentBuckets", "hourlyTrend")) {
            Method m = JdbcTenantAiUsageRepository.class.getMethod(
                    name, String.class, LocalDateTime.class, LocalDateTime.class);
            assertEquals(String.class, m.getParameterTypes()[0], name + " 首参须为 tenantId");
        }
        int binds = text.split("AND tenant_id = \\?", -1).length - 1;
        assertTrue(binds >= 3, "sum/agent/trend 均须带 tenant_id 条件，实际=" + binds);
    }
}
