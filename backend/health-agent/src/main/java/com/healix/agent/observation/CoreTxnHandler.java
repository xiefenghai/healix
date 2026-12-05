package com.healix.agent.observation;

/** 核心事务替身。批次 1 不执行 SQL。 */
@FunctionalInterface
public interface CoreTxnHandler {

    CoreTxnOutcome apply(String traceId);
}
