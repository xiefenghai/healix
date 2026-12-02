package com.healix.agent.harness;

import com.healix.agent.assistant.react.PatientAssistantTools;
import com.healix.agent.react.StaffAgentTools;
import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 扫描 {@link StaffAgentTools} 与 {@link PatientAssistantTools}，执行 V1～V12。
 * A2 不把注册表接到 Runner 或 AiServices。
 */
@Component
public class AgentToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(AgentToolRegistry.class);

    public record ScanTarget(Class<?> type, AgentTypeEnum agentType) {}

    public record ScanResult(List<AgentToolDefinition> definitions, List<String> errors) {}

    private static final List<ScanTarget> PRODUCTION_TARGETS = List.of(
            new ScanTarget(StaffAgentTools.class, AgentTypeEnum.CARE_COPILOT),
            new ScanTarget(PatientAssistantTools.class, AgentTypeEnum.PATIENT));

    private final List<AgentToolDefinition> definitions;
    private final Map<String, AgentToolDefinition> byCode;

    @Autowired
    public AgentToolRegistry(AgentHarnessProperties properties) {
        this(load(properties, PRODUCTION_TARGETS));
    }

    /** 测试或调用方传入已经过滤过的有效定义。 */
    public static AgentToolRegistry of(List<AgentToolDefinition> definitions) {
        return new AgentToolRegistry(definitions == null ? List.of() : definitions);
    }

    private AgentToolRegistry(List<AgentToolDefinition> definitions) {
        this.definitions = List.copyOf(definitions);
        Map<String, AgentToolDefinition> index = new LinkedHashMap<>();
        for (AgentToolDefinition definition : this.definitions) {
            index.putIfAbsent(definition.toolCode(), definition);
        }
        this.byCode = Map.copyOf(index);
    }

    public List<AgentToolDefinition> definitions() {
        return definitions;
    }

    public AgentToolDefinition find(String toolCode) {
        if (toolCode == null) {
            return null;
        }
        return byCode.get(toolCode);
    }

    public int size() {
        return definitions.size();
    }

    /** 校验失败且 {@code registry-validate=true} 时抛出；为 false 时只记录并返回能读到的定义。 */
    public static List<AgentToolDefinition> load(AgentHarnessProperties properties, List<ScanTarget> targets) {
        ScanResult result = scan(targets);
        if (!result.errors().isEmpty()) {
            for (String error : result.errors()) {
                log.warn("agent tool registry {}", error);
            }
            if (properties == null || properties.isRegistryValidate()) {
                throw new IllegalStateException("agent tool registry validation failed: " + result.errors());
            }
        }
        Map<String, AgentToolDefinition> indexed = new LinkedHashMap<>();
        for (AgentToolDefinition definition : result.definitions()) {
            indexed.putIfAbsent(definition.toolCode(), definition);
        }
        log.info("agent tool registry entries={}", indexed.size());
        return List.copyOf(indexed.values());
    }

    public static ScanResult scan(List<ScanTarget> targets) {
        List<AgentToolDefinition> definitions = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Map<String, String> seenCodes = new LinkedHashMap<>();
        if (targets != null) {
            for (ScanTarget target : targets) {
                scanType(target, definitions, errors, seenCodes);
            }
        }
        java.util.Set<String> duplicated = new java.util.HashSet<>();
        for (String error : errors) {
            int marker = error.indexOf("duplicate toolCode=");
            if (marker < 0) {
                continue;
            }
            String code = error.substring(marker + "duplicate toolCode=".length());
            int space = code.indexOf(' ');
            duplicated.add(space < 0 ? code : code.substring(0, space));
        }
        if (!duplicated.isEmpty()) {
            definitions.removeIf(definition -> duplicated.contains(definition.toolCode()));
        }
        return new ScanResult(List.copyOf(definitions), List.copyOf(errors));
    }

    private static void scanType(
            ScanTarget target,
            List<AgentToolDefinition> definitions,
            List<String> errors,
            Map<String, String> seenCodes) {
        for (Method method : target.type().getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) {
                continue;
            }
            boolean hasTool = method.isAnnotationPresent(Tool.class);
            boolean hasMeta = method.isAnnotationPresent(AgentToolMeta.class);
            boolean signatureShape = isZeroArgPublicString(method);
            if (!hasTool && !hasMeta && !signatureShape) {
                continue;
            }
            String name = target.type().getName() + "#" + method.getName();
            if (hasTool && !hasMeta) {
                errors.add("V1 " + name + " missing @AgentToolMeta");
            }
            if (signatureShape && !hasMeta) {
                errors.add("V12 " + name + " scanned method has no @AgentToolMeta");
            }
            if (hasMeta && !signatureShape) {
                errors.add("V12 " + name + " annotated method is outside the scanned set");
            }
            if (!hasMeta) {
                continue;
            }
            AgentToolMeta meta = method.getAnnotation(AgentToolMeta.class);
            int before = errors.size();
            if (!isZeroArgPublicString(method)) {
                errors.add("V10 " + name + " signature must be public non-static String with no parameters");
            }
            if (meta.modelVisible() != hasTool) {
                errors.add("V2 " + name + " modelVisible=" + meta.modelVisible() + " @Tool=" + hasTool);
            }
            if (!method.getName().equals(meta.toolCode())) {
                errors.add("V3 " + name + " toolCode=" + meta.toolCode() + " must equal method name");
            }
            String previous = seenCodes.putIfAbsent(meta.toolCode(), name);
            if (previous != null) {
                errors.add("V3 " + name + " duplicate toolCode=" + meta.toolCode() + " also at " + previous);
            }
            if (meta.agentType() != target.agentType()) {
                errors.add("V5 " + name + " agentType=" + meta.agentType() + " bean=" + target.agentType());
            }
            if (meta.requiresPatient() != StringUtils.hasText(meta.missingPatientMessage())) {
                errors.add("V6 " + name + " requiresPatient and missingPatientMessage must both be set or both be empty");
            }
            if (meta.requiresImage() != StringUtils.hasText(meta.missingImageMessage())) {
                errors.add("V7 " + name + " requiresImage and missingImageMessage must both be set or both be empty");
            }
            if (meta.requiresImage() && !meta.requiresPatient()) {
                errors.add("V7 " + name + " requiresImage implies requiresPatient");
            }
            if (dedupeMustBeNone(meta) && meta.dedupe() != AgentToolDedupe.NONE) {
                errors.add("V8 " + name + " dedupe must be NONE for effect=" + meta.effect() + " category=" + meta.category());
            }
            if (meta.effect() == AgentToolEffect.BUSINESS_WRITE || meta.dedupe() == AgentToolDedupe.IDEMPOTENT) {
                errors.add("V9 " + name + " BUSINESS_WRITE and IDEMPOTENT are disabled");
            }
            if (meta.careModeOnly() && meta.agentType() != AgentTypeEnum.PATIENT) {
                errors.add("V11 " + name + " careModeOnly is only valid for PATIENT");
            }
            if (hasTool) {
                ToolSpecification spec = ToolSpecifications.toolSpecificationFrom(method);
                if (!meta.toolCode().equals(spec.name())) {
                    errors.add("V4 " + name + " ToolSpecification.name=" + spec.name() + " toolCode=" + meta.toolCode());
                }
            }
            if (errors.size() == before && isZeroArgPublicString(method)) {
                definitions.add(toDefinition(meta, method));
            }
        }
    }

    private static boolean dedupeMustBeNone(AgentToolMeta meta) {
        return meta.effect() != AgentToolEffect.READ_ONLY
                || meta.category() == AgentToolCategory.LLM_TEXT
                || meta.category() == AgentToolCategory.LLM_VISION;
    }

    private static boolean isZeroArgPublicString(Method method) {
        return Modifier.isPublic(method.getModifiers())
                && !Modifier.isStatic(method.getModifiers())
                && method.getReturnType() == String.class
                && method.getParameterCount() == 0;
    }

    private static AgentToolDefinition toDefinition(AgentToolMeta meta, Method method) {
        return new AgentToolDefinition(
                meta.toolCode(),
                meta.agentType(),
                meta.modelVisible(),
                meta.category(),
                meta.effect(),
                meta.dedupe(),
                meta.requiresPatient(),
                meta.requiresImage(),
                meta.careModeOnly(),
                meta.missingPatientMessage(),
                meta.missingImageMessage(),
                method);
    }
}
