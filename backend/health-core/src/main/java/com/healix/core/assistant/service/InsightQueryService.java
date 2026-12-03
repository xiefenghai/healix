package com.healix.core.assistant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.assistant.domain.AiDailyAdvice;
import com.healix.core.assistant.domain.AiInsight;
import com.healix.core.assistant.dto.AdviceDto;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.dto.InsightDto;
import com.healix.core.assistant.enums.InsightStatusEnum;
import com.healix.core.assistant.mapper.AiDailyAdviceMapper;
import com.healix.core.assistant.mapper.AiInsightMapper;
import com.healix.core.assistant.support.AssistantConstants;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * C 端读洞察 / 建议，并处理已读、忽略。写路径仍走 {@link InsightRuleService}。
 */
@Service
@RequiredArgsConstructor
public class InsightQueryService {

    private final AssistantAccessGuard accessGuard;
    private final AiInsightMapper insightMapper;
    private final AiDailyAdviceMapper adviceMapper;
    private final InsightRuleService insightRuleService;

    public List<AdviceDto> listAdvices(String accountId, String peopleId, LocalDate date) {
        accessGuard.assertOwned(accountId, peopleId);
        LocalDate today = LocalDate.now(AssistantConstants.ZONE);
        LocalDate biz = date == null ? today : date;
        if (biz.isAfter(today)) {
            throw new BusinessException(400, "不能查询未来日期的建议");
        }
        List<AdviceDto> out = new ArrayList<>();
        for (AiDailyAdvice row : adviceMapper.listByDate(peopleId, biz)) {
            if ("ACTIVE".equals(row.getStatus()) || "READ".equals(row.getStatus())) {
                out.add(toAdvice(row));
            }
        }
        return out;
    }

    public List<InsightDto> listInsights(String accountId, String peopleId, String statusCsv, int limit) {
        accessGuard.assertOwned(accountId, peopleId);
        int lim = limit <= 0 ? 20 : Math.min(limit, 50);
        List<String> statuses = parseStatuses(statusCsv);
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        insightMapper.expireDue(peopleId, now);
        // 点数已足够时作废过时 METRIC_SPARSE，避免 Agent/首页仍读到「近7天没有新记录」
        insightRuleService.expireSupersededSparse(accountId, peopleId);
        List<AiInsight> rows = insightMapper.listFeed(peopleId, statuses, now, lim);
        List<String> exposeIds = new ArrayList<>();
        List<InsightDto> out = new ArrayList<>();
        for (AiInsight row : rows) {
            if (row.getExposedAt() == null) {
                exposeIds.add(row.getId());
            }
            out.add(toInsight(row));
        }
        if (!exposeIds.isEmpty()) {
            insightMapper.markExposed(exposeIds, now);
        }
        return out;
    }

    public InsightDto markRead(String accountId, String peopleId, String insightId) {
        AiInsight row = requireOwnedInsight(accountId, peopleId, insightId);
        if (InsightStatusEnum.DISMISSED.matches(row.getStatus())
                || InsightStatusEnum.EXPIRED.matches(row.getStatus())) {
            return toInsight(row);
        }
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        if (!InsightStatusEnum.READ.matches(row.getStatus())) {
            insightMapper.updateStatus(row.getId(), InsightStatusEnum.READ.name(), now, null);
            adviceMapper.readByInsight(peopleId, row.getId());
            row = insightMapper.findById(row.getId());
        }
        return toInsight(row);
    }

    public InsightDto dismiss(String accountId, String peopleId, String insightId) {
        AiInsight row = requireOwnedInsight(accountId, peopleId, insightId);
        if (InsightStatusEnum.DISMISSED.matches(row.getStatus())
                || InsightStatusEnum.EXPIRED.matches(row.getStatus())) {
            return toInsight(row);
        }
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        insightMapper.updateStatus(row.getId(), InsightStatusEnum.DISMISSED.name(), null, now);
        adviceMapper.dismissByInsight(peopleId, row.getId());
        return toInsight(insightMapper.findById(row.getId()));
    }

    public static AdviceDto toAdvice(AiDailyAdvice row) {
        return new AdviceDto(
                row.getId(),
                row.getCategory(),
                row.getPriority(),
                row.getOrigin(),
                row.getPersonalized() != null && row.getPersonalized() == 1,
                row.getTitle(),
                row.getBody(),
                row.getSourceLabel(),
                row.getInsightId(),
                row.getStatus());
    }

    public static InsightDto toInsight(AiInsight row) {
        return new InsightDto(
                row.getId(),
                row.getRuleCode(),
                row.getPriority(),
                row.getStatus(),
                row.getTitle(),
                row.getDisplayText(),
                parseEvidence(row.getEvidenceJson()),
                row.getValidUntil(),
                true);
    }

    private AiInsight requireOwnedInsight(String accountId, String peopleId, String insightId) {
        accessGuard.assertOwned(accountId, peopleId);
        if (!StringUtils.hasText(insightId)) {
            throw new BusinessException(404, "洞察不存在");
        }
        AiInsight row = insightMapper.findById(insightId.trim());
        if (row == null || !peopleId.equals(row.getPeopleId())) {
            throw new BusinessException(404, "洞察不存在");
        }
        return row;
    }

    private static List<String> parseStatuses(String statusCsv) {
        if (!StringUtils.hasText(statusCsv)) {
            return List.of(InsightStatusEnum.NEW.name(), InsightStatusEnum.ACTIVE.name());
        }
        return Arrays.stream(statusCsv.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .map(String::toUpperCase)
                .collect(Collectors.toList());
    }

    private static List<EvidenceFact> parseEvidence(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<EvidenceFact> list = JsonUtils.fromJson(json, new TypeReference<List<EvidenceFact>>() {});
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }
}
