package com.healix.core.careplan.support;

/** 健康目标写入通道：决定 source 赋值策略，禁止跨通道「无 source→STAFF」。 */
public enum CarePlanHealthGoalsWriteChannel {
    /** AI 生成 / 显式改目标的修订 ingest */
    LLM,
    /** 健管师 PUT draft */
    STAFF,
    /** Resolver 兜底补洞 */
    RESOLVER
}
