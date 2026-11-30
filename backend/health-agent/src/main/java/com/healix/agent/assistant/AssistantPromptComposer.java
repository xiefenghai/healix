package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.common.util.JsonUtils;
import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 读 Skill 文件，把事实表 JSON 与静态禁令拼进 system prompt。 */
@Slf4j
@Component
public class AssistantPromptComposer {

    private static final String SKILL_PATH = "skills/patient-assistant/SKILL.md";

    @Getter
    private String promptVersion = "1.0.0";

    private String skillBody = "";

    @PostConstruct
    void load() {
        try (InputStream in = new ClassPathResource(SKILL_PATH).getInputStream()) {
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            promptVersion = extractVersion(raw);
            skillBody = stripFrontMatter(raw);
        } catch (Exception e) {
            log.warn("patient-assistant skill load failed: {}", e.getMessage());
            skillBody = "你是健康助手。只能引用事实表，禁止诊断与调药。";
            promptVersion = "fallback";
        }
    }

    public String composeSystem(AssistantFactSheet sheet) {
        String facts = JsonUtils.toJson(sheet);
        return skillBody
                + "\n\n# 本轮事实表（JSON，只读）\n```json\n"
                + facts
                + "\n```\n";
    }

    public String sha256(String systemPrompt) {
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256").digest(systemPrompt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig);
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractVersion(String raw) {
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.startsWith("version:")) {
                return t.substring("version:".length()).trim().replace("\"", "");
            }
        }
        return "1.0.0";
    }

    private static String stripFrontMatter(String raw) {
        if (!raw.startsWith("---")) {
            return raw.trim();
        }
        int end = raw.indexOf("\n---", 3);
        if (end < 0) {
            return raw.trim();
        }
        return raw.substring(end + 4).trim();
    }
}
