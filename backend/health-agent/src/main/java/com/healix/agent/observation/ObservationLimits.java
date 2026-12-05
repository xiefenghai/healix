package com.healix.agent.observation;

/** v0.2.1 队列容量与 v0.2.2 §2.4 内存上限。 */
public final class ObservationLimits {

    public static final int SAMPLE_QUEUE_CAPACITY = 3072;
    public static final int CORE_QUEUE_CAPACITY = 768;
    public static final int KEEP_QUEUE_CAPACITY = 256;

    public static final int STAGING_CAPACITY = 4096;
    public static final int STATE_CAPACITY = 16384;
    public static final int REJECTION_CAPACITY = 16384;
    public static final int PENDING_REJECTION_CAPACITY = 4096;
    public static final int EXPIRY_MARK_CAPACITY = 16384;

    public static final long WINDOW_MILLIS = 300_000L;

    public static final int RAW_RETENTION_DAYS = 30;
    public static final int HOURLY_RETENTION_DAYS = 180;

    private ObservationLimits() {}
}
