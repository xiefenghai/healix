package com.healix.agent.observation.stageio;

import java.util.concurrent.ConcurrentHashMap;

/** Trace 创建时钉扎 IoCaptureLevel；与 D13 CollectionProfile 钉扎同语义。 */
final class StageIoTracePin {

    private static final ConcurrentHashMap<String, IoCaptureLevel> PINS = new ConcurrentHashMap<>();

    private StageIoTracePin() {}

    static void pinIfAbsent(String traceId, IoCaptureLevel level) {
        if (traceId == null || traceId.isBlank() || level == null) {
            return;
        }
        PINS.putIfAbsent(traceId, level);
    }

    static IoCaptureLevel get(String traceId) {
        if (traceId == null) {
            return null;
        }
        return PINS.get(traceId);
    }

    static void clear(String traceId) {
        if (traceId != null) {
            PINS.remove(traceId);
        }
    }
}
