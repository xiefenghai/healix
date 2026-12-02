package com.healix.agent.harness;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Harness 开关。{@code registry-validate=false} 时启动校验只记录，不阻止启动。
 * {@code role-tools} 未列出的角色视为全部工具开放。
 * {@code enforce=false}（A3 默认）时预算只观测；{@code true} 时强制拒绝（A5）。
 * CLIENT_GONE / SSE_TIMEOUT 生命周期控制不由本开关关闭。
 */
@Component
@ConfigurationProperties(prefix = "healix.agent.harness")
public class AgentHarnessProperties {

    private boolean registryValidate = true;

    /** A3/A4 默认 false：预算只观测。A5 再打开强制。 */
    private boolean enforce = false;

    /** A4：true 时用 ToolProvider；false 回滚为 .tools(bean)。 */
    private boolean toolProvider = true;

    /**
     * A6：B 端自由文本 {@code StaffReplyStatusRule}。
     * 默认 true；设为 false 可回滚关闭状态约束（设计回退开关）。
     */
    private boolean staffReplyRule = true;

    /**
     * A7：SSE 断开后拒绝新 Tool / Planner。
     * 默认 true；设为 false 可回滚（仍可观测 closeReason，但不拦截启动）。
     */
    private boolean clientGoneGuard = true;

    private Map<String, Set<String>> roleTools = new LinkedHashMap<>();

    public boolean isRegistryValidate() {
        return registryValidate;
    }

    public void setRegistryValidate(boolean registryValidate) {
        this.registryValidate = registryValidate;
    }

    public boolean isEnforce() {
        return enforce;
    }

    public void setEnforce(boolean enforce) {
        this.enforce = enforce;
    }

    public boolean isToolProvider() {
        return toolProvider;
    }

    public void setToolProvider(boolean toolProvider) {
        this.toolProvider = toolProvider;
    }

    public boolean isStaffReplyRule() {
        return staffReplyRule;
    }

    public void setStaffReplyRule(boolean staffReplyRule) {
        this.staffReplyRule = staffReplyRule;
    }

    public boolean isClientGoneGuard() {
        return clientGoneGuard;
    }

    public void setClientGoneGuard(boolean clientGoneGuard) {
        this.clientGoneGuard = clientGoneGuard;
    }

    public Map<String, Set<String>> getRoleTools() {
        return roleTools;
    }

    public void setRoleTools(Map<String, Set<String>> roleTools) {
        this.roleTools = roleTools == null ? new LinkedHashMap<>() : roleTools;
    }
}
