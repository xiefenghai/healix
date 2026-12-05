package com.healix.obs.collection;

import com.healix.obs.AlwaysSampleSuccessDetails;
import com.healix.obs.NeverSampleSuccessDetails;
import com.healix.obs.ObservationProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollectionPolicyTest {

    @Test
    void defaultOffNeverSamplesAndProfileLacksCapability() {
        CollectionPolicy policy = CollectionPolicy.off();
        assertFalse(policy.isD13Enabled());
        assertEquals(CollectionPolicy.D13State.OFF, policy.state());
        assertFalse(policy.sampleSuccessDetail("t1"));
        CollectionProfile profile = policy.snapshotProfile();
        assertEquals(CollectionProfile.VERSION_V1_OFF, profile.version());
        assertFalse(profile.successDetailCollectionCapable());
    }

    @Test
    void onSamplesAndProfileDeclaresCapability() {
        CollectionPolicy policy = CollectionPolicy.boundedFullAttemptOn();
        assertTrue(policy.isD13Enabled());
        assertTrue(policy.sampleSuccessDetail("t1"));
        CollectionProfile profile = policy.snapshotProfile();
        assertEquals(CollectionProfile.VERSION_V1_BOUNDED_FULL_ATTEMPT, profile.version());
        assertTrue(profile.successDetailCollectionCapable());
        assertTrue(profile.modelSuccessDetailCapable());
        assertTrue(profile.toolSuccessDetailCapable());
    }

    @Test
    void fromD13EnabledMapsBooleanIndependentlyOfObsEnabled() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        assertFalse(props.getSuccessDetail().isBoundedFullAttempt());
        CollectionPolicy fromProps = CollectionPolicy.fromD13Enabled(props.getSuccessDetail().isBoundedFullAttempt());
        assertFalse(fromProps.isD13Enabled());

        props.getSuccessDetail().setBoundedFullAttempt(true);
        CollectionPolicy on = CollectionPolicy.fromD13Enabled(props.getSuccessDetail().isBoundedFullAttempt());
        assertTrue(on.isD13Enabled());
        // healix.obs.enabled 与 D13 正交：enabled 关掉也不应改变 D13 映射逻辑本身
        props.setEnabled(false);
        assertTrue(props.getSuccessDetail().isBoundedFullAttempt());
    }

    @Test
    void setD13EnabledFlipsSubsequentSnapshotsOnly() {
        CollectionPolicy policy = CollectionPolicy.off();
        CollectionProfile pinnedOff = policy.snapshotProfile();
        policy.setD13Enabled(true);
        CollectionProfile afterOn = policy.snapshotProfile();
        assertEquals(CollectionProfile.VERSION_V1_OFF, pinnedOff.version());
        assertFalse(pinnedOff.successDetailCollectionCapable());
        assertEquals(CollectionProfile.VERSION_V1_BOUNDED_FULL_ATTEMPT, afterOn.version());
        assertTrue(afterOn.successDetailCollectionCapable());
        // 已钉扎对象不变
        assertFalse(pinnedOff.samplesSuccessDetails());
    }

    @Test
    void strategyForUsesNeverOrAlwaysSingleton() {
        assertSame(
                NeverSampleSuccessDetails.INSTANCE,
                CollectionPolicy.strategyFor(CollectionProfile.offV1()));
        assertSame(
                AlwaysSampleSuccessDetails.INSTANCE,
                CollectionPolicy.strategyFor(CollectionProfile.boundedFullAttemptV1()));
    }
}
