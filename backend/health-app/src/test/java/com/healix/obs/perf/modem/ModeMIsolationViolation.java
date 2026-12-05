package com.healix.obs.perf.modem;

/** Mode-M 隔离边界被突破时抛出；启动必须失败。 */
public final class ModeMIsolationViolation extends IllegalStateException {

    public ModeMIsolationViolation(String message) {
        super(message);
    }
}
