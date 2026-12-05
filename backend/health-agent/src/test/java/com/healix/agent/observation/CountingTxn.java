package com.healix.agent.observation;

import java.util.HashMap;
import java.util.Map;

final class CountingTxn implements CoreTxnHandler {

    final Map<String, Integer> attempts = new HashMap<>();
    private CoreTxnOutcome forced;

    CountingTxn failAll() {
        forced = CoreTxnOutcome.FAILED;
        return this;
    }

    @Override
    public CoreTxnOutcome apply(String traceId) {
        int n = attempts.merge(traceId, 1, Integer::sum);
        if (forced != null) {
            return forced;
        }
        return n == 1 ? CoreTxnOutcome.COMMITTED_NEW : CoreTxnOutcome.ALREADY_COMMITTED;
    }
}
