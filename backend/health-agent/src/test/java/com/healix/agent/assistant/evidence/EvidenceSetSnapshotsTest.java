package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.healix.core.assistant.dto.EvidenceFact;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvidenceSetSnapshotsTest {

    @Test
    void defensiveCopy_breaksSharedEvidenceFactReference() {
        EvidenceFact original =
                new EvidenceFact("trend.WEIGHT.latest", "体重", "71", "kg", LocalDateTime.now(), "vital_record", "1");
        AuthorizedFact af = new AuthorizedFact(
                original,
                "weight",
                FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                FactIdMappingRules.PERIOD_AS_OF,
                FactDirection.N_A,
                "test",
                true);
        EvidenceSet src = new EvidenceSet(
                new TurnIdentity("a", "p", "t", "e"),
                true,
                EvidenceOverallStatus.AVAILABLE,
                true,
                List.of(af),
                List.of(),
                List.of(),
                List.of());

        EvidenceSet snap = EvidenceSetSnapshots.defensiveCopy(src);
        assertNotNull(snap);
        assertNotSame(src.entries().get(0).fact(), snap.entries().get(0).fact());
        assertEquals(original.value(), snap.entries().get(0).fact().value());
    }

    @Test
    void nullSource_returnsNull() {
        assertNull(EvidenceSetSnapshots.defensiveCopy(null));
    }
}
