package com.healix.agent.observation;

import java.util.HashMap;
import java.util.Map;

/** 测试用时钟。生产代码里没有默认系统时钟实现。 */
final class SettableClock implements ObservationClock {

    private long now;

    @Override
    public long epochMilli() {
        return now;
    }

    void advance(long millis) {
        now += millis;
    }

    void set(long epochMilli) {
        now = epochMilli;
    }
}
