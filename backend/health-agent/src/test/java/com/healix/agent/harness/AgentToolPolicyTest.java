package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** H2：机构会话、选患者、有图无图、C 在管/自用、角色表默认全开与自定义收敛。 */
class AgentToolPolicyTest {

    private static List<AgentToolDefinition> definitions;
    private static List<AgentToolDefinition> withCareProbe;

    private static final Set<String> ORG_TOOLS =
            Set.of("createArchiveDraft", "answerGeneralChat", "askUserClarify", "orgBrief");
    private static final Set<String> PATIENT_NO_IMAGE = Set.of(
            "createArchiveDraft",
            "extractChatRecords",
            "generateCarePlan",
            "reviseCarePlan",
            "generateReportSummary",
            "reviseReportSummary",
            "answerGeneralChat",
            "askUserClarify",
            "patientContext",
            "orgBrief");
    private static final Set<String> OCR = Set.of("ocrLab", "ocrExam", "ocrMed", "ocrAutoClassify");
    private static final Set<String> CHIPS = Set.of("carePlanFromChip", "reportSummaryFromChip");
    private static final Set<String> C_TOOLS =
            Set.of("listCapabilities", "getVitalTrends", "getPlanAndGoals", "getServiceMode");

    @BeforeAll
    static void load() {
        AgentToolRegistry registry = new AgentToolRegistry(new AgentHarnessProperties());
        definitions = registry.definitions();
        AgentToolRegistry.ScanResult probe = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(CareOnlyProbe.class, AgentTypeEnum.PATIENT)));
        assertEquals(List.of(), probe.errors(), probe.errors().toString());
        withCareProbe = new ArrayList<>(definitions);
        withCareProbe.addAll(probe.definitions());
    }

    @Test
    void staffOrgSessionHidesPatientTools() {
        AgentToolSnapshot snapshot = staff(null, false, Set.of(), Map.of());
        assertEquals(ORG_TOOLS, snapshot.allowedTools());
        assertEquals(ORG_TOOLS, snapshot.allowedDirect());
        assertEquals("NO_PATIENT", AgentToolPolicy.directDeny(find("generateCarePlan"), "CARE_COPILOT", null, false, Set.of(), Map.of()));
    }

    @Test
    void staffWithPatientAndNoImageKeepsOcrForDirectCallsOnly() {
        AgentToolSnapshot snapshot = staff("p1", false, Set.of(), Map.of());
        assertEquals(PATIENT_NO_IMAGE, snapshot.allowedTools());
        assertEquals(union(PATIENT_NO_IMAGE, OCR, CHIPS), snapshot.allowedDirect());
        assertEquals("NO_IMAGE", AgentToolPolicy.modelDeny(find("ocrLab"), false));
        assertEquals("HIDDEN", AgentToolPolicy.modelDeny(find("carePlanFromChip"), true));
    }

    @Test
    void staffWithPatientAndImageExposesOcrToTheModel() {
        AgentToolSnapshot snapshot = staff("p1", true, Set.of(), Map.of());
        assertEquals(union(PATIENT_NO_IMAGE, OCR), snapshot.allowedTools());
        assertEquals(union(PATIENT_NO_IMAGE, OCR, CHIPS), snapshot.allowedDirect());
        assertFalse(snapshot.allowedTools().contains("carePlanFromChip"));
    }

    @Test
    void patientInCareAndSelfUseSeeTheSameFourTools() {
        AgentToolSnapshot inCare = patient(true, Set.of());
        AgentToolSnapshot self = patient(false, Set.of());
        assertEquals(C_TOOLS, inCare.allowedTools());
        assertEquals(C_TOOLS, inCare.allowedDirect());
        assertEquals(C_TOOLS, self.allowedTools());
        assertEquals(C_TOOLS, self.allowedDirect());
        assertFalse(self.allowedTools().contains("orgBrief"));
    }

    @Test
    void careModeOnlyToolIsHiddenUntilInCare() {
        AgentToolSnapshot self = AgentToolPolicy.resolve("PATIENT", "p1", false, false, Set.of(), withCareProbe, Map.of());
        AgentToolSnapshot inCare = AgentToolPolicy.resolve("PATIENT", "p1", false, true, Set.of(), withCareProbe, Map.of());
        assertFalse(self.allowedDirect().contains("careOnlyProbe"));
        assertTrue(inCare.allowedTools().contains("careOnlyProbe"));
        assertTrue(inCare.allowedDirect().contains("careOnlyProbe"));
        assertTrue(self.allowedTools().contains("getPlanAndGoals"));
        assertEquals(
                "NOT_IN_CARE",
                AgentToolPolicy.directDeny(findProbe(), "PATIENT", "p1", false, Set.of(), Map.of()));
    }

    @Test
    void defaultRoleTableLeavesEveryRoleOpen() {
        AgentToolSnapshot snapshot = staff("p1", true, Set.of("DOCTOR"), Map.of());
        assertEquals(union(PATIENT_NO_IMAGE, OCR), snapshot.allowedTools());
    }

    @Test
    void customRoleTableRestrictsListedRolesAndLeavesUnlistedRolesOpen() {
        Map<String, Set<String>> table = Map.of("DOCTOR", Set.of("orgBrief", "ocrLab"));
        AgentToolSnapshot doctorNoImage = staff("p1", false, Set.of("DOCTOR"), table);
        assertEquals(Set.of("orgBrief"), doctorNoImage.allowedTools());
        assertEquals(Set.of("orgBrief", "ocrLab"), doctorNoImage.allowedDirect());

        AgentToolSnapshot nutritionist = staff("p1", true, Set.of("NUTRITIONIST"), table);
        assertEquals(union(PATIENT_NO_IMAGE, OCR), nutritionist.allowedTools());

        AgentToolSnapshot both = staff("p1", false, Set.of("DOCTOR", "NUTRITIONIST"), table);
        assertEquals(PATIENT_NO_IMAGE, both.allowedTools());

        AgentToolSnapshot missingRoles = staff("p1", true, Set.of(), table);
        assertEquals(union(PATIENT_NO_IMAGE, OCR), missingRoles.allowedTools());
        assertEquals("ROLE", AgentToolPolicy.directDeny(find("patientContext"), "CARE_COPILOT", "p1", false, Set.of("DOCTOR"), table));
    }

    private static AgentToolSnapshot staff(String peopleId, boolean hasImage, Set<String> roles, Map<String, Set<String>> rolesTable) {
        return AgentToolPolicy.resolve("CARE_COPILOT", peopleId, hasImage, false, roles, definitions, rolesTable);
    }

    private static AgentToolSnapshot patient(boolean inCare, Set<String> roles) {
        return AgentToolPolicy.resolve("PATIENT", "p1", false, inCare, roles, definitions, Map.of());
    }

    private static AgentToolDefinition find(String code) {
        return definitions.stream().filter(definition -> code.equals(definition.toolCode())).findFirst().orElseThrow();
    }

    private static AgentToolDefinition findProbe() {
        return withCareProbe.stream()
                .filter(definition -> "careOnlyProbe".equals(definition.toolCode()))
                .findFirst()
                .orElseThrow();
    }

    @SafeVarargs
    private static Set<String> union(Set<String>... parts) {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        for (Set<String> part : parts) {
            all.addAll(part);
        }
        return Set.copyOf(all);
    }

    static class CareOnlyProbe {
        @AgentToolMeta(
                toolCode = "careOnlyProbe",
                agentType = AgentTypeEnum.PATIENT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.SAME_TURN,
                careModeOnly = true)
        @Tool("仅在管")
        public String careOnlyProbe() {
            return "";
        }
    }
}
