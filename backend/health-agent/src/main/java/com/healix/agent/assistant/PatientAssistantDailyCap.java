package com.healix.agent.assistant;

import com.healix.common.exception.BusinessException;
import com.healix.core.assistant.service.AssistantConversationService;
import com.healix.core.assistant.support.AssistantConstants;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 新助手账号日限额（与租户月配额独立）。按 accountId、上海自然日计数模型回合。
 */
@Component
@RequiredArgsConstructor
public class PatientAssistantDailyCap {

    private final AssistantConversationService conversationService;

    @Value("${healix.agent.patient-daily-cap:20}")
    private int dailyCap;

    public void assertWithinCap(String accountId) {
        if (dailyCap <= 0) {
            return;
        }
        LocalDate today = LocalDate.now(AssistantConstants.ZONE);
        LocalDateTime since = today.atStartOfDay();
        int used = conversationService.countModelTurnsSince(accountId, since);
        if (used >= dailyCap) {
            throw new BusinessException(429, "今日健康助手次数已用完，趋势与建议仍可查看");
        }
    }

    public int remaining(String accountId) {
        if (dailyCap <= 0) {
            return Integer.MAX_VALUE;
        }
        LocalDate today = LocalDate.now(AssistantConstants.ZONE);
        int used = conversationService.countModelTurnsSince(accountId, today.atStartOfDay());
        return Math.max(0, dailyCap - used);
    }
}
