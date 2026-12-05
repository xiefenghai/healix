package com.healix.obs.collection;

import com.healix.agent.observation.DetailSampleStrategy;
import com.healix.obs.AlwaysSampleSuccessDetails;
import com.healix.obs.NeverSampleSuccessDetails;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * D13 成功明细采集策略门面：替代 Runtime 硬编码 {@link NeverSampleSuccessDetails}。
 *
 * <p>默认 OFF（NeverSample 等价）。{@link #snapshotProfile()} 供 Trace 创建时钉扎；
 * 开关切换只影响之后新建的 Trace。
 *
 * <p>实现 {@link DetailSampleStrategy} 仅表示「当前开关」快照语义；Sidecar 必须使用
 * 钉扎的 {@link CollectionProfile}，不得在明细 offer 时重新读可变开关。
 */
public final class CollectionPolicy implements DetailSampleStrategy {

    public enum D13State {
        OFF,
        ON
    }

    private final AtomicReference<D13State> state;

    private CollectionPolicy(D13State initial) {
        this.state = new AtomicReference<>(Objects.requireNonNull(initial, "initial"));
    }

    /** 生产/默认：D13 OFF。 */
    public static CollectionPolicy off() {
        return new CollectionPolicy(D13State.OFF);
    }

    /** 仅测试或受控验证环境：D13 ON。 */
    public static CollectionPolicy boundedFullAttemptOn() {
        return new CollectionPolicy(D13State.ON);
    }

    /** 由配置构造；{@code d13Enabled=true} 仅允许测试验证，不得作为生产默认。 */
    public static CollectionPolicy fromD13Enabled(boolean d13Enabled) {
        return d13Enabled ? boundedFullAttemptOn() : off();
    }

    public D13State state() {
        return state.get();
    }

    public boolean isD13Enabled() {
        return state.get() == D13State.ON;
    }

    /**
     * 测试用：切换 D13。生产 Runtime 在 bootstrap 后不应调用。
     * 已钉扎 Profile 的在途 Trace 不受影响。
     */
    public void setD13Enabled(boolean enabled) {
        state.set(enabled ? D13State.ON : D13State.OFF);
    }

    /** 当前开关对应的 Profile 快照（供新 Trace 钉扎）。 */
    public CollectionProfile snapshotProfile() {
        return isD13Enabled() ? CollectionProfile.boundedFullAttemptV1() : CollectionProfile.offV1();
    }

    /** 钉扎 Profile 对应的入队策略。 */
    public static DetailSampleStrategy strategyFor(CollectionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return profile.samplesSuccessDetails()
                ? AlwaysSampleSuccessDetails.INSTANCE
                : NeverSampleSuccessDetails.INSTANCE;
    }

    /**
     * 当前开关的采样结果。Sidecar 明细路径应优先使用钉扎 Profile，避免中途切开关。
     */
    @Override
    public boolean sampleSuccessDetail(String traceId) {
        return snapshotProfile().samplesSuccessDetails();
    }
}
