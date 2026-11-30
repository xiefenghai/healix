package com.healix.core.assistant.dto;

/** 助手回复附带的跳转按钮，只指向已有的 C 端路由，不指向写接口。 */
public record ActionDto(String label, String path) {}
