package com.healix.agent.assistant.evidence;

/** 需求有、结果无（或未授权）。 */
public record MissingFact(String requiredFactKey, String reason, boolean required) {

    public MissingFact {
        requiredFactKey = requiredFactKey == null ? "" : requiredFactKey;
        reason = reason == null ? "" : reason;
    }
}
