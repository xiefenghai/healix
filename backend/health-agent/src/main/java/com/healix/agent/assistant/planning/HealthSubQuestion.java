package com.healix.agent.assistant.planning;

/**
 * 拆解后的子问题（最多 3 个）。
 *
 * @param id 稳定编号，如 q1
 * @param topic 主题
 * @param facet 语义面
 */
public record HealthSubQuestion(String id, HealthTopic topic, HealthFacet facet) {}
