package com.healix.agent.observation;

import java.util.List;

/** v0.2 §9.4 的测试夹具。不是生产规则。 */
final class V02TotalFillFixture {

    private V02TotalFillFixture() {}

    static TokenRollup rollup(List<TokenCall> calls) {
        long prompt = 0;
        long completion = 0;
        long total = 0;
        boolean anyPrompt = false;
        boolean anyCompletion = false;
        boolean anyTotal = false;
        boolean complete = true;
        if (calls.isEmpty()) {
            return new TokenRollup(null, null, null, true);
        }
        for (TokenCall call : calls) {
            Integer callTotal = call.total;
            if (call.prompt != null && call.completion != null && callTotal == null) {
                callTotal = call.prompt + call.completion;
            }
            if (call.prompt != null) {
                prompt += call.prompt;
                anyPrompt = true;
            }
            if (call.completion != null) {
                completion += call.completion;
                anyCompletion = true;
            }
            if (callTotal != null) {
                total += callTotal;
                anyTotal = true;
            } else {
                complete = false;
            }
        }
        return new TokenRollup(
                anyPrompt ? Math.toIntExact(prompt) : null,
                anyCompletion ? Math.toIntExact(completion) : null,
                anyTotal ? Math.toIntExact(total) : null,
                complete);
    }
}
