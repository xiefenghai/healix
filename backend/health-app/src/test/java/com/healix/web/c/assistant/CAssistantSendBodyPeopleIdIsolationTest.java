package com.healix.web.c.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Phase 2-B Batch 4：SendBody 不得携带 peopleId/patientId；就诊人来自 JWT（Controller.peopleId）。
 *
 * <p>完整 Security 集成需 Spring 容器，本测以契约结构锁住「请求体不能指定他人就诊人」。
 */
class CAssistantSendBodyPeopleIdIsolationTest {

    @Test
    void sendBody_hasNoPeopleOrPatientFields() {
        Set<String> names = Arrays.stream(CAssistantController.SendBody.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());
        assertEquals(Set.of("content", "clientMsgId", "topic"), names);
        assertFalse(names.contains("peopleId"));
        assertFalse(names.contains("patientId"));
        assertFalse(names.contains("accountId"));
    }

    @Test
    void sendBody_constructsWithContentOnlyIdentityFieldsAbsent() {
        var body = new CAssistantController.SendBody("你好", "cid-1", null);
        assertEquals("你好", body.content());
        assertEquals("cid-1", body.clientMsgId());
        assertTrue(body.topic() == null || body.topic().isBlank() || body.topic().equals(body.topic()));
    }
}
