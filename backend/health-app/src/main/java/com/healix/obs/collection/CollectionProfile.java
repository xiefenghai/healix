package com.healix.obs.collection;

import java.util.Objects;

/**
 * 采集能力声明（D15）：描述本 Trace 适用的采集策略与能力，不是完整性结论。
 *
 * <p>Trace 创建时钉扎；执行中不受后续 D13 开关切换影响。
 */
public final class CollectionProfile {

    /** OFF：成功明细不具备 Bounded Full Attempt 能力（现网 NeverSample 等价）。 */
    public static final String VERSION_V1_OFF = "ft-collection/v1/off";

    /** ON：成功明细 Bounded Full Attempt（D12）；须单独授权，默认不用于生产。 */
    public static final String VERSION_V1_BOUNDED_FULL_ATTEMPT = "ft-collection/v1/bounded-full-attempt";

    public static final String STRATEGY_NEVER_SAMPLE = "NEVER_SAMPLE";
    public static final String STRATEGY_BOUNDED_FULL_ATTEMPT = "BOUNDED_FULL_ATTEMPT";

    private final String version;
    private final String strategyCode;
    private final boolean successDetailCollectionCapable;
    private final boolean modelSuccessDetailCapable;
    private final boolean toolSuccessDetailCapable;

    private CollectionProfile(
            String version,
            String strategyCode,
            boolean successDetailCollectionCapable,
            boolean modelSuccessDetailCapable,
            boolean toolSuccessDetailCapable) {
        this.version = Objects.requireNonNull(version, "version");
        this.strategyCode = Objects.requireNonNull(strategyCode, "strategyCode");
        this.successDetailCollectionCapable = successDetailCollectionCapable;
        this.modelSuccessDetailCapable = modelSuccessDetailCapable;
        this.toolSuccessDetailCapable = toolSuccessDetailCapable;
    }

    /** D13 OFF：明确声明不具备成功明细采集能力。 */
    public static CollectionProfile offV1() {
        return new CollectionProfile(
                VERSION_V1_OFF,
                STRATEGY_NEVER_SAMPLE,
                false,
                false,
                false);
    }

    /** D13 ON：声明具备成功 Model/Tool 明细 Bounded Full Attempt 能力。 */
    public static CollectionProfile boundedFullAttemptV1() {
        return new CollectionProfile(
                VERSION_V1_BOUNDED_FULL_ATTEMPT,
                STRATEGY_BOUNDED_FULL_ATTEMPT,
                true,
                true,
                true);
    }

    public String version() {
        return version;
    }

    public String strategyCode() {
        return strategyCode;
    }

    /** 是否具备成功明细采集能力（OFF 必须为 false）。 */
    public boolean successDetailCollectionCapable() {
        return successDetailCollectionCapable;
    }

    public boolean modelSuccessDetailCapable() {
        return modelSuccessDetailCapable;
    }

    public boolean toolSuccessDetailCapable() {
        return toolSuccessDetailCapable;
    }

    /** 是否对成功明细执行 sample 入队尝试。 */
    public boolean samplesSuccessDetails() {
        return successDetailCollectionCapable;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CollectionProfile that)) {
            return false;
        }
        return successDetailCollectionCapable == that.successDetailCollectionCapable
                && modelSuccessDetailCapable == that.modelSuccessDetailCapable
                && toolSuccessDetailCapable == that.toolSuccessDetailCapable
                && version.equals(that.version)
                && strategyCode.equals(that.strategyCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                version,
                strategyCode,
                successDetailCollectionCapable,
                modelSuccessDetailCapable,
                toolSuccessDetailCapable);
    }

    @Override
    public String toString() {
        return "CollectionProfile{version="
                + version
                + ", strategy="
                + strategyCode
                + ", successCapable="
                + successDetailCollectionCapable
                + '}';
    }
}
