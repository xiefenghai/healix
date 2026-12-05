package com.healix.agent.assistant.react;

import com.healix.agent.assistant.ToolCallFactContribution;
import com.healix.agent.assistant.evidence.EvidenceSet;
import com.healix.agent.assistant.evidence.TurnIdentity;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.agent.assistant.planning.HealthUnderstanding;
import com.healix.agent.harness.AgentExecutionContext;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

/**
 * C 端助手单轮 ThreadLocal：供 {@code @Tool} 读取身份，并累积事实表 / 工具轨迹 / B3 调用级贡献供接地与审计。
 *
 * <p>P0：可挂载本轮 {@link EvidenceSet}；随 {@link #close()} 销毁，禁止跨 Turn 复用。
 */
@Slf4j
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
    private final List<ToolCallFactContribution> factContributions = new ArrayList<>();
    private int callSeq = 0;
    /** Phase 2-C.3：本轮规划结果（仅供 Envelope 摘要；不是事实）。 */
    private HealthDataRequirementPlan requirementPlan;
    /** 本轮唯一模型理解结果（Planner 与 ARR 共享）。 */
    private HealthUnderstanding understanding;
    /** P0：本轮授权事实视图；仅当前 Turn 有效。 */
    private EvidenceSet evidenceSet;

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
        PatientAssistantTurnContext ctx = HOLDER.get();
        if (ctx != null) {
            ctx.evidenceSet = null;
        }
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

    public HealthDataRequirementPlan requirementPlan() {
        return requirementPlan;
    }

    public void setRequirementPlan(HealthDataRequirementPlan requirementPlan) {
        this.requirementPlan = requirementPlan;
    }

    public HealthUnderstanding understanding() {
        return understanding;
    }

    public void setUnderstanding(HealthUnderstanding understanding) {
        this.understanding = understanding;
    }

    /**
     * 当前 Turn 身份（供 EvidenceSet 构建与使用前再比对）。
     *
     * <p>executionId 取自已打开的 {@link AgentExecutionContext}；缺失时为空串，matchesStrict 将 fail closed。
     */
    public TurnIdentity turnIdentity() {
        String execId = "";
        AgentExecutionContext exec = AgentExecutionContext.current();
        if (exec != null && StringUtils.hasText(exec.executionId())) {
            execId = exec.executionId();
        }
        return new TurnIdentity(accountId, peopleId, tenantId, execId);
    }

    public TurnIdentity turnIdentity(String executionId) {
        return new TurnIdentity(accountId, peopleId, tenantId, executionId);
    }

    /**
     * 挂载本轮 EvidenceSet。身份必须与当前 Turn 严格一致，否则拒绝并清空。
     *
     * @return 是否挂载成功
     */
    public boolean attachEvidenceSet(EvidenceSet set) {
        if (set == null) {
            this.evidenceSet = null;
            return false;
        }
        TurnIdentity current = turnIdentity();
        if (!current.isComplete() || !set.matchesTurn(current)) {
            log.warn(
                    "EvidenceSet rejected reason=IDENTITY_MISMATCH peopleId={} setPeopleId={} currentComplete={}",
                    peopleId,
                    set.identity() == null ? null : set.identity().peopleId(),
                    current.isComplete());
            this.evidenceSet = null;
            return false;
        }
        this.evidenceSet = set;
        return true;
    }

    public EvidenceSet evidenceSet() {
        return evidenceSet;
    }

    /** 读取前再确认身份；不一致则返回 null 并清除残留。 */
    public EvidenceSet requireEvidenceSetMatchingTurn() {
        if (evidenceSet == null) {
            return null;
        }
        TurnIdentity current = turnIdentity();
        if (!current.isComplete() || !evidenceSet.matchesTurn(current)) {
            log.warn("EvidenceSet cleared reason=IDENTITY_MISMATCH_ON_READ peopleId={}", peopleId);
            evidenceSet = null;
            return null;
        }
        return evidenceSet;
    }

    public void clearEvidenceSet() {
        this.evidenceSet = null;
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

    /** 单次 turn 内唯一 callId（每次实际进入工具方法体时分配）。 */
    public String nextCallId() {
        callSeq++;
        return "c" + callSeq;
    }

    public List<ToolCallFactContribution> factContributions() {
        return List.copyOf(factContributions);
    }

    /**
     * 登记调用级贡献。入口强制 I1–I5；任一破坏则整条不入表（禁止部分登记）。
     *
     * <p>I1 size 一致；I2 同序 id 相等；I3 无重复 factId；I4 无孤儿 id/快照；I5 快照来自贡献自身（不回扫 sheet）。
     */
    public boolean registerFactContribution(ToolCallFactContribution contribution) {
        if (contribution == null || !contribution.success()) {
            return false;
        }
        if (!StringUtils.hasText(contribution.callId()) || !StringUtils.hasText(contribution.toolCode())) {
            log.warn("B3 contribution rejected reason=missingCallOrTool");
            return false;
        }
        try {
            List<String> ids = contribution.factIds();
            List<com.healix.core.assistant.dto.EvidenceFact> facts = contribution.contributedFacts();
            if (ids == null || facts == null || ids.size() != facts.size()) {
                log.warn(
                        "B3 contribution rejected callId={} tool={} reason=I1_sizeMismatch",
                        contribution.callId(),
                        contribution.toolCode());
                return false;
            }
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < ids.size(); i++) {
                String id = ids.get(i);
                com.healix.core.assistant.dto.EvidenceFact f = facts.get(i);
                if (!StringUtils.hasText(id) || f == null || !StringUtils.hasText(f.factId())) {
                    log.warn(
                            "B3 contribution rejected callId={} tool={} reason=I4_orphan",
                            contribution.callId(),
                            contribution.toolCode());
                    return false;
                }
                if (!id.equals(f.factId())) {
                    log.warn(
                            "B3 contribution rejected callId={} tool={} reason=I2_orderMismatch",
                            contribution.callId(),
                            contribution.toolCode());
                    return false;
                }
                if (!seen.add(id)) {
                    log.warn(
                            "B3 contribution rejected callId={} tool={} reason=I3_duplicateFactId",
                            contribution.callId(),
                            contribution.toolCode());
                    return false;
                }
            }
            // 同一 callId 不得重复登记（避免重复贡献）
            for (ToolCallFactContribution existing : factContributions) {
                if (existing != null && contribution.callId().equals(existing.callId())) {
                    log.warn(
                            "B3 contribution rejected callId={} tool={} reason=duplicateCallId",
                            contribution.callId(),
                            contribution.toolCode());
                    return false;
                }
            }
            factContributions.add(contribution);
            return true;
        } catch (Exception e) {
            log.warn(
                    "B3 contribution register failed callId={} tool={}: {}",
                    contribution.callId(),
                    contribution.toolCode(),
                    e.toString());
            return false;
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
