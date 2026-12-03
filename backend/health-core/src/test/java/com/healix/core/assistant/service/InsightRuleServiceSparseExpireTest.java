package com.healix.core.assistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.core.assistant.domain.AiInsight;
import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.core.assistant.enums.InsightStatusEnum;
import com.healix.core.assistant.mapper.AiDailyAdviceMapper;
import com.healix.core.assistant.mapper.AiInsightMapper;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.careplan.service.CarePlanCheckinService;
import com.healix.core.observation.service.MetricService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

@ExtendWith(MockitoExtension.class)
class InsightRuleServiceSparseExpireTest {

    @Mock
    private TrendSummaryService trendSummaryService;

    @Mock
    private MetricService metricService;

    @Mock
    private CarePlanCheckinService checkinService;

    @Mock
    private AssistantAccessGuard accessGuard;

    @Mock
    private AiInsightMapper insightMapper;

    @Mock
    private AiDailyAdviceMapper adviceMapper;

    @Mock
    private ObjectProvider<org.springframework.data.redis.core.StringRedisTemplate> redisProvider;

    private InsightRuleService service;

    @BeforeEach
    void setUp() {
        service = new InsightRuleService(
                trendSummaryService,
                metricService,
                checkinService,
                accessGuard,
                insightMapper,
                adviceMapper,
                redisProvider);
    }

    @Test
    void sparseSubjectMetric_fromEvidenceFactId() {
        assertEquals(
                "WEIGHT",
                InsightRuleService.sparseSubjectMetric(
                        "[{\"factId\":\"weight.count\",\"label\":\"体重记录次数\",\"value\":\"0\"}]"));
        assertEquals(
                "BLOOD_PRESSURE",
                InsightRuleService.sparseSubjectMetric(
                        "[{\"factId\":\"blood_pressure.count\",\"label\":\"血压记录次数\",\"value\":\"0\"}]"));
        assertNull(InsightRuleService.sparseSubjectMetric(null));
        assertNull(InsightRuleService.sparseSubjectMetric("[]"));
    }

    @Test
    void expireSupersededSparse_expiresWeightSparseWhenPointsGt1() {
        when(accessGuard.resolveTenantId("p")).thenReturn("t");
        TrendCardDto weight = new TrendCardDto();
        weight.setMetric(AssistantConstants.METRIC_WEIGHT);
        weight.setStatus(AssistantConstants.STATUS_OK);
        weight.setPointCount(2);
        weight.setLatest(new BigDecimal("66"));
        when(trendSummaryService.summarize(eq("t"), eq("p"), anyInt())).thenReturn(List.of(weight));

        AiInsight sparse = new AiInsight();
        sparse.setId("sparse-w");
        sparse.setRuleCode(AssistantConstants.RULE_METRIC_SPARSE);
        sparse.setStatus(InsightStatusEnum.ACTIVE.name());
        sparse.setEvidenceJson(
                "[{\"factId\":\"weight.count\",\"label\":\"体重记录次数\",\"value\":\"0\",\"unit\":\"次\"}]");
        AiInsight bpSparse = new AiInsight();
        bpSparse.setId("sparse-bp");
        bpSparse.setRuleCode(AssistantConstants.RULE_METRIC_SPARSE);
        bpSparse.setStatus(InsightStatusEnum.ACTIVE.name());
        bpSparse.setEvidenceJson(
                "[{\"factId\":\"blood_pressure.count\",\"label\":\"血压记录次数\",\"value\":\"0\",\"unit\":\"次\"}]");
        when(insightMapper.listByStatuses(eq("p"), any()))
                .thenReturn(List.of(sparse, bpSparse));

        service.expireSupersededSparse("a", "p");

        verify(accessGuard).assertOwned("a", "p");
        verify(insightMapper)
                .updateStatus(eq("sparse-w"), eq(InsightStatusEnum.EXPIRED.name()), isNull(), isNull());
        verify(insightMapper, never())
                .updateStatus(eq("sparse-bp"), anyString(), any(), any());
    }
}
