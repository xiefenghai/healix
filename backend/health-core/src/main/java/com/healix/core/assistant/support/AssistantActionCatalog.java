package com.healix.core.assistant.support;

import com.healix.core.assistant.dto.ActionDto;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import java.util.ArrayList;
import java.util.List;

/**
 * 意图 → 跳转按钮。最多 3 个，只指向已有 C 端路由，不新增写接口按钮。
 * 转人工沟通走 /chat（前端先调 care-chat/contact），不附带 AI 原文。
 */
public final class AssistantActionCatalog {

    public static final int MAX_ACTIONS = 3;

    private AssistantActionCatalog() {}

    public static List<ActionDto> forIntent(String intent, boolean inCare) {
        AssistantIntentEnum e = AssistantIntentEnum.ofOrNull(intent);
        List<ActionDto> out = new ArrayList<>();
        if (e == null) {
            return out;
        }
        switch (e) {
            case STATUS -> {
                out.add(new ActionDto("查看健康数据", "/health"));
                out.add(new ActionDto("去记录", "/record-hub"));
            }
            case GOAL -> {
                if (inCare) {
                    out.add(new ActionDto("查看健康方案", "/care-plan"));
                } else {
                    out.add(new ActionDto("了解健管服务", "/join"));
                }
                out.add(new ActionDto("查看健康数据", "/health"));
            }
            case EXERCISE -> {
                out.add(new ActionDto("记录运动", "/exercise"));
                if (inCare) {
                    out.add(new ActionDto("查看健康方案", "/care-plan"));
                }
            }
            case DIET -> out.add(new ActionDto("记录饮食", "/diet"));
            case SLEEP -> out.add(new ActionDto("记录睡眠", "/sleep"));
            case PLAN -> {
                if (inCare) {
                    out.add(new ActionDto("查看健康方案", "/care-plan"));
                } else {
                    out.add(new ActionDto("了解健管服务", "/join"));
                }
            }
            case MEDICATION -> out.add(new ActionDto("查看用药", "/medications"));
            case SERVICE -> out.add(inCare ? new ActionDto("联系健管师", "/chat") : new ActionDto("了解健管服务", "/join"));
            case CAPABILITY -> {
                out.add(new ActionDto("查看健康数据", "/health"));
                out.add(new ActionDto("去记录", "/record-hub"));
                if (inCare) {
                    out.add(new ActionDto("查看健康方案", "/care-plan"));
                }
            }
            case BLOCKED -> {
                if (inCare) {
                    out.add(new ActionDto("联系健管师", "/chat"));
                }
            }
            default -> {
                // CHITCHAT 不挂按钮
            }
        }
        return out.size() > MAX_ACTIONS ? out.subList(0, MAX_ACTIONS) : out;
    }
}
