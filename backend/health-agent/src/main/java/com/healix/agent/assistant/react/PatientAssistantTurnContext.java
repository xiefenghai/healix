package com.healix.agent.assistant.react;

import com.healix.agent.assistant.model.AssistantFactSheet;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.util.StringUtils;

/**
 * C 端助手单轮 ThreadLocal：供 {@code @Tool} 读取身份，并累积事实表 / 工具轨迹供接地与审计。
 */
public final class PatientAssistantTurnContext {

    private static final ThreadLocal<PatientAssistantTurnContext> HOLDER = new ThreadLocal<>();

    private final String accountId;
    private final String peopleId;
    private final String tenantId;
    private final String displayName;
    private final boolean inCare;
    private final String topicHint;
    private final Consumer<String> progressSink;
    private final AssistantFactSheet sheet = new AssistantFactSheet();
    private final List<String> toolTrace = new ArrayList<>();

    private PatientAssistantTurnContext(
            String accountId,
            String peopleId,
            String tenantId,
            String displayName,
            boolean inCare,
            String topicHint,
            Consumer<String> progressSink) {
        this.accountId = accountId;
        this.peopleId = peopleId;
        this.tenantId = tenantId;
        this.displayName = displayName;
        this.inCare = inCare;
        this.topicHint = topicHint;
        this.progressSink = progressSink;
        this.sheet.setPeopleId(peopleId);
        this.sheet.setServiceMode(inCare ? "CARE" : "FREE");
        this.sheet.setContextVersion(com.healix.core.assistant.support.AssistantConstants.CONTEXT_VERSION);
    }

    public static void open(
            String accountId,
            String peopleId,
            String tenantId,
            String displayName,
            boolean inCare,
            String topicHint,
            Consumer<String> progressSink) {
        HOLDER.set(new PatientAssistantTurnContext(
                accountId, peopleId, tenantId, displayName, inCare, topicHint, progressSink));
    }

    public static void close() {
        HOLDER.remove();
    }

    public static PatientAssistantTurnContext require() {
        PatientAssistantTurnContext ctx = HOLDER.get();
        if (ctx == null) {
            throw new IllegalStateException("PatientAssistantTurnContext missing");
        }
        return ctx;
    }

    public static PatientAssistantTurnContext current() {
        return HOLDER.get();
    }

    public String accountId() {
        return accountId;
    }

    public String peopleId() {
        return peopleId;
    }

    public String tenantId() {
        return tenantId;
    }

    public String displayName() {
        return displayName;
    }

    public boolean inCare() {
        return inCare;
    }

    public String topicHint() {
        return topicHint;
    }

    public AssistantFactSheet sheet() {
        return sheet;
    }

    public List<String> toolTrace() {
        return List.copyOf(toolTrace);
    }

    public void trace(String toolName) {
        if (StringUtils.hasText(toolName)) {
            toolTrace.add(toolName.trim());
        }
    }

    /** 推给前端的短暂进度文案（SSE progress）。 */
    public void progress(String text) {
        if (progressSink == null || !StringUtils.hasText(text)) {
            return;
        }
        try {
            progressSink.accept(text.trim());
        } catch (Exception ignored) {
            // 客户端断开
        }
    }

    public void mergeSheet(AssistantFactSheet other) {
        if (other == null || other.getSlices() == null) {
            return;
        }
        for (AssistantFactSheet.Slice s : other.getSlices()) {
            if (s != null) {
                sheet.getSlices().add(s);
            }
        }
        if (other.isTruncated()) {
            sheet.setTruncated(true);
        }
    }

    public Set<String> groundingNumbers() {
        return new LinkedHashSet<>(sheet.groundingNumbers());
    }
}
