package com.healix.obs;

import com.healix.agent.observation.ObservationClock;

/** 生产时钟：系统毫秒。 */
public final class SystemObservationClock implements ObservationClock {

    public static final SystemObservationClock INSTANCE = new SystemObservationClock();

    private SystemObservationClock() {}

    @Override
    public long epochMilli() {
        return System.currentTimeMillis();
    }
}
