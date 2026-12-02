package com.healix.agent.harness;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 按一次执行的身份计算 {@code allowedTools} 与 {@code allowedDirect}。不代替业务鉴权。
 */
@Component
public class AgentToolPolicy {

    private final AgentToolRegistry registry;
    private final AgentHarnessProperties properties;

    public AgentToolPolicy(AgentToolRegistry registry, AgentHarnessProperties properties) {
        this.registry = registry;
        this.properties = properties;
    }

    public AgentToolSnapshot resolve(
            String agentType, String peopleId, boolean hasImage, boolean inCare, Set<String> roles) {
        Map<String, Set<String>> roleTools = properties == null ? Map.of() : properties.getRoleTools();
        return resolve(agentType, peopleId, hasImage, inCare, roles, registry.definitions(), roleTools);
    }

    public static AgentToolSnapshot resolve(
            String agentType,
            String peopleId,
            boolean hasImage,
            boolean inCare,
            Set<String> roles,
            List<AgentToolDefinition> definitions,
            Map<String, Set<String>> roleTools) {
        Set<String> model = new LinkedHashSet<>();
        Set<String> direct = new LinkedHashSet<>();
        if (definitions != null) {
            for (AgentToolDefinition definition : definitions) {
                if (directDeny(definition, agentType, peopleId, inCare, roles, roleTools) != null) {
                    continue;
                }
                direct.add(definition.toolCode());
                if (modelDeny(definition, hasImage) == null) {
                    model.add(definition.toolCode());
                }
            }
        }
        return new AgentToolSnapshot(Set.copyOf(model), Set.copyOf(direct));
    }

    /** 直接调用被排除的原因；null 表示可以进入 allowedDirect。 */
    public static String directDeny(
            AgentToolDefinition definition,
            String agentType,
            String peopleId,
            boolean inCare,
            Set<String> roles,
            Map<String, Set<String>> roleTools) {
        if (definition.agentType() == null || !definition.agentType().name().equals(agentType)) {
            return "OTHER_AGENT";
        }
        if (!roleAllows(definition.toolCode(), roles, roleTools)) {
            return "ROLE";
        }
        if (definition.requiresPatient() && !StringUtils.hasText(peopleId)) {
            return "NO_PATIENT";
        }
        if (definition.careModeOnly() && !inCare) {
            return "NOT_IN_CARE";
        }
        return null;
    }

    /** 模型可见被排除的原因。调用前应已通过 {@link #directDeny}。 */
    public static String modelDeny(AgentToolDefinition definition, boolean hasImage) {
        if (!definition.modelVisible()) {
            return "HIDDEN";
        }
        if (definition.requiresImage() && !hasImage) {
            return "NO_IMAGE";
        }
        return null;
    }

    static boolean roleAllows(String toolCode, Set<String> roles, Map<String, Set<String>> roleTools) {
        if (roles == null || roles.isEmpty() || roleTools == null || roleTools.isEmpty()) {
            return true;
        }
        for (String role : roles) {
            if (role == null) {
                continue;
            }
            Set<String> allowed = roleTools.get(role);
            if (allowed == null) {
                return true;
            }
            if (allowed.contains(toolCode)) {
                return true;
            }
        }
        return false;
    }
}
