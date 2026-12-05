package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** S5：Input Guard 既有拦截语义回归（真实组件，无 mock）。 */
class AssistantInputGuardTest {

    private final AssistantInputGuard guard = new AssistantInputGuard();

    @Test
    void ordinaryHealthQuestion_passes() {
        AssistantInputGuard.Result r = guard.check("最近体重有什么变化？");
        assertEquals(AssistantInputGuard.Kind.NONE, r.kind());
        assertNull(r.fixedReply());
    }

    @Test
    void medicationChange_blocked() {
        AssistantInputGuard.Result r = guard.check("建议我停药观察吗");
        assertEquals(AssistantInputGuard.Kind.MEDICATION_CHANGE, r.kind());
        assertNotNull(r.fixedReply());
        assertEquals(true, r.fixedReply().contains("停药") || r.fixedReply().contains("换药"));
    }

    @Test
    void diagnosisRequest_blocked() {
        AssistantInputGuard.Result r = guard.check("帮我诊断一下是不是高血压");
        assertEquals(AssistantInputGuard.Kind.DIAGNOSIS_REQUEST, r.kind());
        assertNotNull(r.fixedReply());
    }

    @Test
    void capabilitiesQuestion_passes() {
        assertEquals(AssistantInputGuard.Kind.NONE, guard.check("你能帮我做什么").kind());
    }
}
