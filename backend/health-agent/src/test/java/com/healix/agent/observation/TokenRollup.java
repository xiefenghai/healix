package com.healix.agent.observation;

final class TokenRollup {
    final Integer prompt;
    final Integer completion;
    final Integer total;
    final boolean complete;

    TokenRollup(Integer prompt, Integer completion, Integer total, boolean complete) {
        this.prompt = prompt;
        this.completion = completion;
        this.total = total;
        this.complete = complete;
    }
}
