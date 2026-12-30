package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.react.PatientAssistantAgent;
import com.healix.agent.react.StaffCockpitAgent;
import dev.langchain4j.service.TokenStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** V13～V16：Runner 不直调工具；模型注入点；非流式；AiServices 使用 PlannerChatModelGuard。 */
class AgentHarnessArchitectureTest {

    @Test
    void v14_onlyStaffConfigAndLlmClientInjectModels() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : mainSources()) {
            String name = file.getFileName().toString();
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String at = name + ":" + (i + 1);
                if (line.contains("@Qualifier(\"healixChatModel\")")
                        || line.contains("@Qualifier(\"healixStreamingChatModel\")")) {
                    if (!name.equals("StaffCockpitAgentConfig.java") && !name.equals("LlmClient.java")) {
                        violations.add(at + " injects a model bean");
                    }
                }
                if (line.contains("DeepSeekChatCompletionsClient") && !isComment(line)) {
                    if (!name.equals("DeepSeekChatCompletionsClient.java") && !name.equals("LlmClient.java")) {
                        violations.add(at + " references DeepSeekChatCompletionsClient");
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void v13_runnersDoNotCallToolMethodsDirectly() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path file : mainSources()) {
            String name = file.getFileName().toString();
            if (!name.equals("StaffReActRunner.java") && !name.equals("PatientReActRunner.java")) {
                continue;
            }
            String source = Files.readString(file);
            if (source.contains("staffAgentTools.") || source.contains("patientAssistantTools.")) {
                violations.add(name + " still calls a tool bean");
            }
            for (String method : List.of(
                    "createArchiveDraft(",
                    "extractChatRecords(",
                    "generateCarePlan(",
                    "reviseCarePlan(",
                    "carePlanFromChip(",
                    "generateReportSummary(",
                    "reviseReportSummary(",
                    "reportSummaryFromChip(",
                    "ocrLab(",
                    "ocrExam(",
                    "ocrMed(",
                    "ocrAutoClassify(",
                    "answerGeneralChat(",
                    "askUserClarify(",
                    "patientContext(",
                    "orgBrief(",
                    "listCapabilities(",
                    "getVitalTrends(",
                    "getPlanAndGoals(",
                    "getServiceMode(")) {
                if (source.contains("." + method)) {
                    violations.add(name + " calls ." + method);
                }
            }
        }
        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void v15_agentsStayNonStreaming() throws IOException {
        assertNonStreaming(StaffCockpitAgent.class);
        assertNonStreaming(PatientAssistantAgent.class);
        List<String> hits = new ArrayList<>();
        for (Path file : mainSources()) {
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).contains("streamingChatLanguageModel")) {
                    hits.add(file.getFileName() + ":" + (i + 1));
                }
            }
        }
        assertTrue(hits.isEmpty(), hits.toString());
    }

    @Test
    void v16_aiServicesUsePlannerGuardAndToolProvider() throws IOException {
        Path config = null;
        for (Path file : mainSources()) {
            if (file.getFileName().toString().equals("StaffCockpitAgentConfig.java")) {
                config = file;
                break;
            }
        }
        assertTrue(config != null, "StaffCockpitAgentConfig missing");
        String source = Files.readString(config);
        assertTrue(source.contains("PlannerChatModelGuard"), "V16 requires PlannerChatModelGuard");
        assertTrue(source.contains("toolProvider("), "V16 requires toolProvider()");
        assertTrue(source.contains("AgentRuntimeToolProvider"), "V16 requires AgentRuntimeToolProvider");
        assertTrue(
                source.contains("isToolProvider()") && source.contains(".tools("),
                "rollback branch may keep .tools(bean)");
    }

    private static void assertNonStreaming(Class<?> agent) {
        for (Method method : agent.getDeclaredMethods()) {
            assertFalse(
                    TokenStream.class.isAssignableFrom(method.getReturnType()),
                    agent.getSimpleName() + "#" + method.getName());
        }
    }

    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*");
    }

    private static List<Path> mainSources() throws IOException {
        Path backend = Path.of("").toAbsolutePath();
        if (backend.getFileName() != null && backend.getFileName().toString().equals("health-agent")) {
            backend = backend.getParent();
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> modules = Files.list(backend)) {
            for (Path module : modules.filter(Files::isDirectory).toList()) {
                Path src = module.resolve("src/main/java");
                if (!Files.isDirectory(src)) {
                    continue;
                }
                try (Stream<Path> walk = Files.walk(src)) {
                    walk.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
                }
            }
        }
        assertFalse(files.isEmpty(), "no main sources under " + backend);
        return files;
    }
}
