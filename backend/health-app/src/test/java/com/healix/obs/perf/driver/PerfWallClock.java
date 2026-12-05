package com.healix.obs.perf.driver;

import com.healix.agent.observation.ObservationClock;

/** 墙钟：供 Mode-M 驱动并发 tick/批刷；不访问外部系统。 */
public final class PerfWallClock implements ObservationClock {

    @Override
    public long epochMilli() {
        return System.currentTimeMillis();
    }
}
