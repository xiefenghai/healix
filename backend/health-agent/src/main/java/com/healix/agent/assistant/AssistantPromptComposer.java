package com.healix.agent.assistant;

import com.healix.agent.assistant.react.PatientAssistantSystemPrompt;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import lombok.Getter;
import org.springframework.stereotype.Component;

/**
 * Patient Agent Prompt 审计辅助（Phase 2-C.1）。
 *
 * <p>运行时注入与审计 Hash 共用 {@link PatientAssistantSystemPrompt}；
 * 不再读取 SKILL.md，也不再把 factsheet JSON 拼进 Hash 输入。
 */
@Component
public class AssistantPromptComposer {

    @Getter
    private final String promptVersion = PatientAssistantSystemPrompt.VERSION;

    @Getter
    private final String promptHashScheme = PatientAssistantSystemPrompt.HASH_SCHEME;

    /** 与 AiServices {@code @SystemMessage} 注入文本同一引用。 */
    public String systemPromptText() {
        return PatientAssistantSystemPrompt.TEXT;
    }

    /** 对实际注入模型的完整 System Prompt 计算 SHA-256（hex）。 */
    public String systemPromptSha256() {
        return sha256(systemPromptText());
    }

    public String sha256(String systemPrompt) {
        if (systemPrompt == null) {
            return null;
        }
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256")
                    .digest(systemPrompt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig);
        } catch (Exception e) {
            return null;
        }
    }
}
