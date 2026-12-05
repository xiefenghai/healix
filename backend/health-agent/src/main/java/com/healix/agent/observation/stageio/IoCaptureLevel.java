package com.healix.agent.observation.stageio;

/**
 * Stage I/O 采集等级。与 Full Trace {@code CollectionProfile} 正交：不改变其完备性契约。
 *
 * <p>Trace 创建时钉扎；切换配置只影响之后的新 Trace。
 */
public enum IoCaptureLevel {
    /** 不采集节点 I/O；不得伪造完整载荷。 */
    OFF,
    /** 仅节点元数据与状态；载荷标记 NOT_CAPTURED。 */
    METADATA,
    /** 采集脱敏后的真实 Input/Output。 */
    REDACTED_DETAIL,
    /** 受控环境：更完整的原始诊断内容（仍禁止密钥）。 */
    FULL_DETAIL;

    public boolean capturesMetadata() {
        return this != OFF;
    }

    public boolean capturesPayloadBody() {
        return this == REDACTED_DETAIL || this == FULL_DETAIL;
    }

    public boolean fullRawAllowed() {
        return this == FULL_DETAIL;
    }

    public static IoCaptureLevel parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return OFF;
        }
        try {
            return IoCaptureLevel.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return OFF;
        }
    }
}
