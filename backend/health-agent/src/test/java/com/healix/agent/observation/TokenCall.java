package com.healix.agent.observation;

final class TokenCall {
    final Integer prompt;
    final Integer completion;
    final Integer total;

    TokenCall(Integer prompt, Integer completion, Integer total) {
        this.prompt = prompt;
        this.completion = completion;
        this.total = total;
    }
}
