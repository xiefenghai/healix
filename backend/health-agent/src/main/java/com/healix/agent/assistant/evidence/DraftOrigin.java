package com.healix.agent.assistant.evidence;

/**
 * 最终交给 Facade 校验的草稿来源（与 {@code modelUsed} 统计语义正交）。
 *
 * <p>P1-a：空模型输出后走确定性 fallback 时标为 {@link #DETERMINISTIC}，即使本轮曾调用过回答模型。
 */
public enum DraftOrigin {
    /** 正文来自回答模型 handle 的非空输出。 */
    MODEL,
    /** 正文来自确定性回落 / fallback（门闩不足、空模型、runFallback 等）。 */
    DETERMINISTIC
}
