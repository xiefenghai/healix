package com.healix.obs.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HourlyBucketTest {

    @Test
    void durationFallsIntoExactlyOneBucket() {
        assertEquals(HourlyBucket.LE_100, HourlyBucket.ofDuration(100));
        assertEquals(HourlyBucket.LE_300, HourlyBucket.ofDuration(101));
        assertEquals(HourlyBucket.LE_1000, HourlyBucket.ofDuration(1000));
        assertEquals(HourlyBucket.LE_3000, HourlyBucket.ofDuration(3000));
        assertEquals(HourlyBucket.LE_10000, HourlyBucket.ofDuration(10000));
        assertEquals(HourlyBucket.LE_30000, HourlyBucket.ofDuration(30000));
        assertEquals(HourlyBucket.LE_60000, HourlyBucket.ofDuration(60000));
        assertEquals(HourlyBucket.GT_60000, HourlyBucket.ofDuration(60001));
    }
}
