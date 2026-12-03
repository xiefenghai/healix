package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** A8：配置默认值与 v1.2 回滚开关对齐（代码层；生产部署另标未验证）。 */
class AgentPhaseA8ConfigDefaultsTest {

    @Test
    void harnessJavaDefaultsMatchV12() {
        AgentHarnessProperties p = new AgentHarnessProperties();
        assertFalse(p.isEnforce(), "enforce 默认 false");
        assertTrue(p.isToolProvider(), "tool-provider 默认 true");
        assertTrue(p.isClientGoneGuard(), "client-gone-guard 默认 true");
        assertTrue(p.isStaffReplyRule(), "staff-reply-rule 默认 true");
        assertTrue(p.isRegistryValidate(), "registry-validate 默认 true");
    }

    @Test
    void applicationYmlDocumentsEnforceFalseAndClientGoneTrue() throws Exception {
        Path yml = Path.of("../health-app/src/main/resources/application.yml");
        if (!Files.exists(yml)) {
            yml = Path.of("health-app/src/main/resources/application.yml");
        }
        if (!Files.exists(yml)) {
            // 从 health-agent 模块相对路径
            yml = Path.of("/Users/mac/healix/backend/health-app/src/main/resources/application.yml");
        }
        String text = Files.readString(yml);
        assertTrue(text.contains("enforce: ${AGENT_HARNESS_ENFORCE:false}"));
        assertTrue(text.contains("client-gone-guard: ${AGENT_HARNESS_CLIENT_GONE_GUARD:true}"));
        assertTrue(text.contains("log-request: ${AGENT_LLM_LOG_REQUEST:false}"));
    }

    @Test
    void applicationDevYmlKeepsLogRequestFalse() throws Exception {
        Path yml = Path.of("/Users/mac/healix/backend/health-app/src/main/resources/application-dev.yml");
        String text = Files.readString(yml);
        assertTrue(text.contains("log-request: ${AGENT_LLM_LOG_REQUEST:false}"));
        assertTrue(text.contains("log-payload: ${AGENT_LLM_LOG_PAYLOAD:true}"));
    }
}
