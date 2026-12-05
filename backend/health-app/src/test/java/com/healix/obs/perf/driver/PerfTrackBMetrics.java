package com.healix.obs.perf.driver;

import java.util.concurrent.atomic.AtomicLong;

/**
 * B 轨：CompletenessLedger + 模拟 L2 Gate。
 *
 * <p>{@link #SIMULATED_LABEL} 必须原样出现在结果中；不得与 A 轨混算，不得称为生产 L2。
 */
public final class PerfTrackBMetrics {

    public static final String SIMULATED_LABEL = "SIMULATED_L2_NOT_PRODUCTION";
    public static final boolean SIMULATED = true;

    public final AtomicLong tracesOpened = new AtomicLong();
    public final AtomicLong simulatedL2Complete = new AtomicLong();
    public final AtomicLong simulatedL2Partial = new AtomicLong();
    public final AtomicLong simulatedL2Unknown = new AtomicLong();
    public final AtomicLong simulatedQueueDropMarked = new AtomicLong();

    public double simulatedL2CompleteRate() {
        long n = tracesOpened.get();
        return n == 0 ? 0.0 : (double) simulatedL2Complete.get() / n;
    }
}
