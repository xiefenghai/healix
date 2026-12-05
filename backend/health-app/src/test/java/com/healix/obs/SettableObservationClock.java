package com.healix.obs;

import com.healix.agent.observation.ObservationClock;

public final class SettableObservationClock implements ObservationClock {

    private long now;

    public SettableObservationClock(long start) {
        this.now = start;
    }

    @Override
    public long epochMilli() {
        return now;
    }

    public void advance(long millis) {
        now += millis;
    }

    public void set(long epochMilli) {
        this.now = epochMilli;
    }
}
