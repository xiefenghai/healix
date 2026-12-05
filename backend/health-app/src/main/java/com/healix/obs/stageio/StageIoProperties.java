package com.healix.obs.stageio;

import com.healix.agent.observation.stageio.IoCaptureLevel;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "healix.obs.stage-io")
public class StageIoProperties {

    /**
     * OFF / METADATA / REDACTED_DETAIL / FULL_DETAIL。
     * 与 D13 独立；Trace 创建时钉扎。
     */
    private String captureLevel = "OFF";

    /** 关闭时不注册 Sink、不写库。 */
    private boolean enabled = true;

    public String getCaptureLevel() {
        return captureLevel;
    }

    public void setCaptureLevel(String captureLevel) {
        this.captureLevel = captureLevel;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public IoCaptureLevel level() {
        return IoCaptureLevel.parse(captureLevel);
    }
}
