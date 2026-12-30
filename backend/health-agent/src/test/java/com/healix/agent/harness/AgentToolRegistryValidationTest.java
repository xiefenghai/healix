package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import java.util.List;
import org.junit.jupiter.api.Test;

/** H1：V1～V12 各有违反用例；生产清单必须是 20 条且无违反。 */
class AgentToolRegistryValidationTest {

    @Test
    void productionRegistryHasTwentyValidTools() {
        AgentToolRegistry.ScanResult result = AgentToolRegistry.scan(List.of(
                new AgentToolRegistry.ScanTarget(
                        com.healix.agent.react.StaffAgentTools.class, AgentTypeEnum.CARE_COPILOT),
                new AgentToolRegistry.ScanTarget(
                        com.healix.agent.assistant.react.PatientAssistantTools.class, AgentTypeEnum.PATIENT)));
        assertEquals(List.of(), result.errors(), result.errors().toString());
        assertEquals(20, result.definitions().size());
        assertEquals(18, result.definitions().stream().filter(AgentToolDefinition::modelVisible).count());
        assertEquals(AgentToolDedupe.SAME_TURN, find(result, "askUserClarify").dedupe());

        AgentToolDefinition chip = find(result, "carePlanFromChip");
        assertEquals(false, chip.modelVisible());
        assertEquals(AgentToolEffect.DRAFT_WRITE, chip.effect());
        assertEquals("ERROR: 未选患者，不能修订方案。", chip.missingPatientMessage());

        AgentToolDefinition ocr = find(result, "ocrLab");
        assertEquals(true, ocr.requiresImage());
        assertEquals("ERROR: 当前消息没有图片。请让用户上传后再识别。", ocr.missingImageMessage());
        AgentToolDefinition auto = find(result, "ocrAutoClassify");
        assertEquals("ERROR: 当前消息没有图片。", auto.missingImageMessage());
        assertEquals("当前是机构会话，没有焦点患者。", find(result, "patientContext").missingPatientMessage());
        assertEquals(AgentToolDedupe.NONE, find(result, "extractChatRecords").dedupe());
        assertEquals(AgentToolDedupe.SAME_TURN, find(result, "orgBrief").dedupe());
        assertEquals(false, find(result, "getPlanAndGoals").careModeOnly());
    }

    @Test
    void registryValidateFalseKeepsDefinitionsAndDoesNotThrow() {
        AgentHarnessProperties properties = new AgentHarnessProperties();
        properties.setRegistryValidate(false);
        List<AgentToolDefinition> loaded = AgentToolRegistry.load(
                properties, List.of(new AgentToolRegistry.ScanTarget(MissingMeta.class, AgentTypeEnum.CARE_COPILOT)));
        assertTrue(loaded.isEmpty());
    }

    @Test
    void registryValidateTrueFailsStartup() {
        AgentHarnessProperties properties = new AgentHarnessProperties();
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> AgentToolRegistry.load(
                        properties,
                        List.of(new AgentToolRegistry.ScanTarget(MissingMeta.class, AgentTypeEnum.CARE_COPILOT))));
        assertTrue(ex.getMessage().contains("V1"));
    }

    @Test
    void v1_toolWithoutMeta() {
        assertContains(MissingMeta.class, "V1");
    }

    @Test
    void v2_modelVisibleMustMatchToolAnnotation() {
        assertContains(VisibleWithoutTool.class, "V2");
        assertContains(HiddenWithTool.class, "V2");
    }

    @Test
    void v3_toolCodeMustEqualMethodName() {
        assertContains(CodeMismatch.class, "V3");
    }

    @Test
    void v4_specificationNameMustEqualToolCode() {
        assertContains(RenamedTool.class, "V4");
    }

    @Test
    void v5_agentTypeMustMatchBean() {
        assertContains(WrongAgent.class, "V5");
    }

    @Test
    void v6_patientMessagePaired() {
        assertContains(PatientWithoutMessage.class, "V6");
    }

    @Test
    void v7_imageMessagePairedAndImpliesPatient() {
        assertContains(ImageWithoutMessage.class, "V7");
        assertContains(ImageWithoutPatient.class, "V7");
    }

    @Test
    void v8_nonReadDedupeMustBeNone() {
        assertContains(DedupeOnLlm.class, "V8");
    }

    @Test
    void v9_businessWriteAndIdempotentDisabled() {
        assertContains(BusinessWrite.class, "V9");
        assertContains(Idempotent.class, "V9");
    }

    @Test
    void v10_signatureViolationsNameTheMethod() {
        assertV10(Args.class, "withArg");
        assertV10(NonString.class, "notString");
        assertV10(StaticTool.class, "staticOne");
    }

    @Test
    void v11_careModeOnlyOnlyForPatient() {
        assertContains(CareOnStaff.class, "V11");
    }

    @Test
    void v12_publicStringMethodMustBeAnnotated() {
        assertContains(ExtraPublic.class, "V12");
    }

    private static void assertContains(Class<?> type, String rule) {
        AgentToolRegistry.ScanResult result = scan(type);
        assertTrue(
                result.errors().stream().anyMatch(error -> error.startsWith(rule + " ")),
                result.errors().toString());
    }

    private static void assertV10(Class<?> type, String method) {
        AgentToolRegistry.ScanResult result = scan(type);
        String fullName = type.getName() + "#" + method;
        assertTrue(
                result.errors().stream().anyMatch(error -> error.startsWith("V10 ") && error.contains(fullName)),
                result.errors().toString());
    }

    private static AgentToolRegistry.ScanResult scan(Class<?> type) {
        return AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(type, AgentTypeEnum.CARE_COPILOT)));
    }

    private static AgentToolDefinition find(AgentToolRegistry.ScanResult result, String code) {
        return result.definitions().stream()
                .filter(definition -> code.equals(definition.toolCode()))
                .findFirst()
                .orElseThrow();
    }

    static class MissingMeta {
        @Tool("orphan")
        public String orphan() {
            return "";
        }
    }

    static class VisibleWithoutTool {
        @AgentToolMeta(
                toolCode = "chip",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = true,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String chip() {
            return "";
        }
    }

    static class HiddenWithTool {
        @AgentToolMeta(
                toolCode = "hidden",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @Tool("hidden")
        public String hidden() {
            return "";
        }
    }

    static class CodeMismatch {
        @AgentToolMeta(
                toolCode = "other",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String actual() {
            return "";
        }
    }

    static class RenamedTool {
        @AgentToolMeta(
                toolCode = "real",
                agentType = AgentTypeEnum.CARE_COPILOT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @Tool(name = "alias", value = "real")
        public String real() {
            return "";
        }
    }

    static class WrongAgent {
        @AgentToolMeta(
                toolCode = "wrongAgent",
                agentType = AgentTypeEnum.PATIENT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String wrongAgent() {
            return "";
        }
    }

    static class PatientWithoutMessage {
        @AgentToolMeta(
                toolCode = "patientWithoutMessage",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresPatient = true)
        public String patientWithoutMessage() {
            return "";
        }
    }

    static class ImageWithoutMessage {
        @AgentToolMeta(
                toolCode = "imageWithoutMessage",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresPatient = true,
                requiresImage = true,
                missingPatientMessage = "need patient")
        public String imageWithoutMessage() {
            return "";
        }
    }

    static class ImageWithoutPatient {
        @AgentToolMeta(
                toolCode = "imageWithoutPatient",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresImage = true,
                missingImageMessage = "need image")
        public String imageWithoutPatient() {
            return "";
        }
    }

    static class DedupeOnLlm {
        @AgentToolMeta(
                toolCode = "dedupeOnLlm",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.LLM_TEXT,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.SAME_TURN)
        public String dedupeOnLlm() {
            return "";
        }
    }

    static class BusinessWrite {
        @AgentToolMeta(
                toolCode = "businessWrite",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.BUSINESS_WRITE)
        public String businessWrite() {
            return "";
        }
    }

    static class Idempotent {
        @AgentToolMeta(
                toolCode = "idempotent",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.IDEMPOTENT)
        public String idempotent() {
            return "";
        }
    }

    static class Args {
        @AgentToolMeta(
                toolCode = "withArg",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String withArg(String value) {
            return value;
        }
    }

    static class NonString {
        @AgentToolMeta(
                toolCode = "notString",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public int notString() {
            return 0;
        }
    }

    static class StaticTool {
        @AgentToolMeta(
                toolCode = "staticOne",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public static String staticOne() {
            return "";
        }
    }

    static class CareOnStaff {
        @AgentToolMeta(
                toolCode = "careOnStaff",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                careModeOnly = true)
        public String careOnStaff() {
            return "";
        }
    }

    static class ExtraPublic {
        @AgentToolMeta(
                toolCode = "kept",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String kept() {
            return "";
        }

        public String extra() {
            return "";
        }
    }
}
