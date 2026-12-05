package com.healix.agent.observation;

import java.util.List;

/** v0.2.1 §7.2 的测试夹具。不是生产规则。 */
final class V021IndependentNullFixture {

    private V021IndependentNullFixture() {}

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
            if (call.prompt != null) {
                prompt += call.prompt;
                anyPrompt = true;
            }
            if (call.completion != null) {
                completion += call.completion;
                anyCompletion = true;
            }
            if (call.total != null) {
                total += call.total;
                anyTotal = true;
            }
            if (call.prompt == null || call.completion == null || call.total == null) {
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
