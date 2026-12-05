package com.healix.agent.observation;

/** 收尾时已经知道的标志。中间失败和 Token 缺失只作为输入，不单独决定终态。 */
public final class TerminalStatusFlags {

    private final boolean replyCommitted;
    private final boolean outcomeBlocked;
    private final boolean outcomeDegraded;
    private final boolean finalTechnicalFailure;
    private final boolean abortClientGone;
    private final boolean abortSseTimeout;
    private final boolean abortDeadline;
    private final boolean toolFailedIntermediate;
    private final boolean modelFailedIntermediate;
    private final boolean tokenMissing;

    private TerminalStatusFlags(Builder builder) {
        this.replyCommitted = builder.replyCommitted;
        this.outcomeBlocked = builder.outcomeBlocked;
        this.outcomeDegraded = builder.outcomeDegraded;
        this.finalTechnicalFailure = builder.finalTechnicalFailure;
        this.abortClientGone = builder.abortClientGone;
        this.abortSseTimeout = builder.abortSseTimeout;
        this.abortDeadline = builder.abortDeadline;
        this.toolFailedIntermediate = builder.toolFailedIntermediate;
        this.modelFailedIntermediate = builder.modelFailedIntermediate;
        this.tokenMissing = builder.tokenMissing;
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean replyCommitted() {
        return replyCommitted;
    }

    public boolean outcomeBlocked() {
        return outcomeBlocked;
    }

    public boolean outcomeDegraded() {
        return outcomeDegraded;
    }

    public boolean finalTechnicalFailure() {
        return finalTechnicalFailure;
    }

    public boolean abortClientGone() {
        return abortClientGone;
    }

    public boolean abortSseTimeout() {
        return abortSseTimeout;
    }

    public boolean abortDeadline() {
        return abortDeadline;
    }

    public boolean toolFailedIntermediate() {
        return toolFailedIntermediate;
    }

    public boolean modelFailedIntermediate() {
        return modelFailedIntermediate;
    }

    public boolean tokenMissing() {
        return tokenMissing;
    }

    public static final class Builder {
        private boolean replyCommitted;
        private boolean outcomeBlocked;
        private boolean outcomeDegraded;
        private boolean finalTechnicalFailure;
        private boolean abortClientGone;
        private boolean abortSseTimeout;
        private boolean abortDeadline;
        private boolean toolFailedIntermediate;
        private boolean modelFailedIntermediate;
        private boolean tokenMissing;

        public Builder replyCommitted(boolean value) {
            this.replyCommitted = value;
            return this;
        }

        public Builder outcomeBlocked(boolean value) {
            this.outcomeBlocked = value;
            return this;
        }

        public Builder outcomeDegraded(boolean value) {
            this.outcomeDegraded = value;
            return this;
        }

        public Builder finalTechnicalFailure(boolean value) {
            this.finalTechnicalFailure = value;
            return this;
        }

        public Builder abortClientGone(boolean value) {
            this.abortClientGone = value;
            return this;
        }

        public Builder abortSseTimeout(boolean value) {
            this.abortSseTimeout = value;
            return this;
        }

        public Builder abortDeadline(boolean value) {
            this.abortDeadline = value;
            return this;
        }

        public Builder toolFailedIntermediate(boolean value) {
            this.toolFailedIntermediate = value;
            return this;
        }

        public Builder modelFailedIntermediate(boolean value) {
            this.modelFailedIntermediate = value;
            return this;
        }

        public Builder tokenMissing(boolean value) {
            this.tokenMissing = value;
            return this;
        }

        public TerminalStatusFlags build() {
            return new TerminalStatusFlags(this);
        }
    }
}
