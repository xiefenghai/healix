package com.healix.agent.observation;

/** 入队结果。队满时必须带上队列种类，不能把原因吞掉。 */
public final class QueueOfferResult {

    private final QueueKind kind;
    private final QueueOfferStatus status;

    private QueueOfferResult(QueueKind kind, QueueOfferStatus status) {
        this.kind = kind;
        this.status = status;
    }

    public static QueueOfferResult accepted(QueueKind kind) {
        return new QueueOfferResult(kind, QueueOfferStatus.ACCEPTED);
    }

    public static QueueOfferResult full(QueueKind kind) {
        return new QueueOfferResult(kind, QueueOfferStatus.REJECTED_FULL);
    }

    public static QueueOfferResult notSampled() {
        return new QueueOfferResult(QueueKind.DETAIL_SAMPLE, QueueOfferStatus.NOT_SAMPLED);
    }

    public static QueueOfferResult shutdown(QueueKind kind) {
        return new QueueOfferResult(kind, QueueOfferStatus.REJECTED_SHUTDOWN);
    }

    public QueueKind kind() {
        return kind;
    }

    public QueueOfferStatus status() {
        return status;
    }

    public boolean accepted() {
        return status == QueueOfferStatus.ACCEPTED;
    }
}
