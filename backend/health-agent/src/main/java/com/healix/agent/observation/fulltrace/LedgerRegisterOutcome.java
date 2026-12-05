package com.healix.agent.observation.fulltrace;

/** Expect / Evidence 登记结果（幂等语义）。 */
public enum LedgerRegisterOutcome {
    /** 首次接受。 */
    ACCEPTED,
    /** 同幂等键且内容一致，忽略。 */
    DUPLICATE,
    /** 同幂等键但内容冲突，不覆盖原记录。 */
    CONFLICT
}
