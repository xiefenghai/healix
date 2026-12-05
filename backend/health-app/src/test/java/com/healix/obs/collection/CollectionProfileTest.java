package com.healix.obs.collection;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollectionProfileTest {

    @Test
    void offDeclaresNoSuccessDetailCapability() {
        CollectionProfile off = CollectionProfile.offV1();
        assertEquals(CollectionProfile.VERSION_V1_OFF, off.version());
        assertEquals(CollectionProfile.STRATEGY_NEVER_SAMPLE, off.strategyCode());
        assertFalse(off.successDetailCollectionCapable());
        assertFalse(off.modelSuccessDetailCapable());
        assertFalse(off.toolSuccessDetailCapable());
        assertFalse(off.samplesSuccessDetails());
    }

    @Test
    void boundedFullAttemptDeclaresModelAndToolCapability() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        assertEquals(CollectionProfile.VERSION_V1_BOUNDED_FULL_ATTEMPT, on.version());
        assertEquals(CollectionProfile.STRATEGY_BOUNDED_FULL_ATTEMPT, on.strategyCode());
        assertTrue(on.successDetailCollectionCapable());
        assertTrue(on.modelSuccessDetailCapable());
        assertTrue(on.toolSuccessDetailCapable());
        assertTrue(on.samplesSuccessDetails());
    }

    @Test
    void offAndOnHaveDistinctFixedVersions() {
        assertNotEquals(
                CollectionProfile.offV1().version(),
                CollectionProfile.boundedFullAttemptV1().version());
    }
}
