package com.healix.obs.core;

/**
 * v0.2 §7.3 直方图桶：100、300、1000、3000、10000、30000、60000、以及以上。
 * 每个请求进入恰好一个桶。
 */
public enum HourlyBucket {
    LE_100,
    LE_300,
    LE_1000,
    LE_3000,
    LE_10000,
    LE_30000,
    LE_60000,
    GT_60000;

    public static HourlyBucket ofDuration(long durationMs) {
        if (durationMs <= 100L) {
            return LE_100;
        }
        if (durationMs <= 300L) {
            return LE_300;
        }
        if (durationMs <= 1000L) {
            return LE_1000;
        }
        if (durationMs <= 3000L) {
            return LE_3000;
        }
        if (durationMs <= 10000L) {
            return LE_10000;
        }
        if (durationMs <= 30000L) {
            return LE_30000;
        }
        if (durationMs <= 60000L) {
            return LE_60000;
        }
        return GT_60000;
    }
}
