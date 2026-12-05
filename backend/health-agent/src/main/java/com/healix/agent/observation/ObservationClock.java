package com.healix.agent.observation;

/**
 * 观测内核使用的时钟。测试传入可推进的实现，生产侧以后再接系统时钟。
 */
public interface ObservationClock {

    long epochMilli();
}
