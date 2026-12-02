package com.healix.agent.harness;

import java.util.Set;

/**
 * 一次执行的工具可见性快照。
 *
 * @param allowedTools 模型可见，供以后的 ToolProvider 使用
 * @param allowedDirect Runner 可直接调用，含芯片方法
 */
public record AgentToolSnapshot(Set<String> allowedTools, Set<String> allowedDirect) {}
