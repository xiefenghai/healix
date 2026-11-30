package com.healix.core.assistant.dto;

/** 喂给模型的一轮已完成历史（只含 COMPLETED 的问答，不含失败草稿）。 */
public record HistoryTurn(String user, String assistant) {}
