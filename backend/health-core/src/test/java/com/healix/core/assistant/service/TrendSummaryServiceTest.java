package com.healix.core.assistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.exercise.service.ExerciseRecordService;
import com.healix.core.patientcard.domain.AccountPatient;
import com.healix.core.observation.dto.MetricViewDto;
import com.healix.core.observation.service.MetricService;
import com.healix.core.sleep.dto.SleepDayDto;
import com.healix.core.sleep.service.SleepLogService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * Phase 2-B Batch 3：TrendSummaryService 直接单测（体重卡）。
 *
 * <p>时间基准使用与生产相同的 {@link AssistantConstants#ZONE}；不改生产时间注入。
 * 趋势窗 7 天与 B2 进度窗 14 天为独立语义（后者由 Selector 负责，本类只断言趋势侧行为）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TrendSummaryServiceTest {

    private static final String ACCOUNT = "acc-1";
    private static final String PEOPLE = "people-1";
    private static final String TENANT = "tenant-1";

    @Mock
    private MetricService metricService;
    @Mock
    private SleepLogService sleepLogService;
    @Mock
    private ExerciseRecordService exerciseRecordService;
    @Mock
    private AssistantAccessGuard accessGuard;

    private TrendSummaryService service;

    @BeforeEach
    void setUp() {
        service = new TrendSummaryService(metricService, sleepLogService, exerciseRecordService, accessGuard);
        when(accessGuard.assertOwned(ACCOUNT, PEOPLE)).thenReturn(mock(AccountPatient.class));
        when(accessGuard.resolveTenantId(PEOPLE)).thenReturn(TENANT);
        when(sleepLogService.day(eq(TENANT), eq(PEOPLE), any(LocalDate.class))).thenReturn(new SleepDayDto());
        when(exerciseRecordService.list(eq(TENANT), eq(PEOPLE), any(), any(), anyBoolean()))
                .thenReturn(List.of());
        // 默认所有指标空列表，避免 series(null) NPE；各用例再覆盖 WEIGHT
        when(metricService.listForPatient(
                        anyString(),
                        anyString(),
                        anyString(),
                        nullable(LocalDateTime.class),
                        nullable(LocalDateTime.class),
                        anyInt()))
                .thenReturn(Collections.emptyList());
    }

    @Test
    void windows_trend7_independentFromProgress14Semantics() {
        assertEquals(7, AssistantConstants.TREND_WINDOW_DAYS);
        assertEquals(14, AssistantConstants.STALE_AFTER_DAYS);
        // B2 进度窗为 14（LatestValidWeightSelector.WINDOW_DAYS）；与趋势计算窗不得合并
        assertTrue(AssistantConstants.STALE_AFTER_DAYS > AssistantConstants.TREND_WINDOW_DAYS);
    }

    @Test
    void summarizeOwned_assertsOwnedThenSummarizes() {
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), any(), any(), eq(30)))
                .thenReturn(List.of());
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), isNull(), isNull(), eq(1)))
                .thenReturn(List.of());

        List<TrendCardDto> cards = service.summarizeOwned(ACCOUNT, PEOPLE, 7);
        verify(accessGuard).assertOwned(ACCOUNT, PEOPLE);
        assertNotNull(findWeight(cards));
    }

    @Test
    void weight_twoPointsIn7DayWindow_computesDelta() {
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        MetricViewDto older = weight("w1", "70.0", now.minusDays(3));
        MetricViewDto newer = weight("w2", "68.5", now.minusDays(1));
        // listForPatient 约定 DESC（新→旧）；service.series 再 reverse 成升序
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), any(), any(), eq(30)))
                .thenReturn(List.of(newer, older));

        TrendCardDto w = findWeight(service.summarize(TENANT, PEOPLE, 7));
        assertEquals(AssistantConstants.STATUS_OK, w.getStatus());
        assertEquals(2, w.getPointCount());
        assertTrue(w.isSufficient());
        assertNotNull(w.getDelta());
        assertEquals(0, w.getDelta().compareTo(new BigDecimal("-1.5")));
        assertEquals(AssistantConstants.DIR_DOWN, w.getDirection());
        assertEquals(0, w.getLatest().compareTo(new BigDecimal("68.5")));
        assertEquals("w2", w.getLatestSourceId());
        assertFalse(w.isStale());
    }

    @Test
    void weight_singlePointInWindow_noDelta() {
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        MetricViewDto only = weight("w-one", "71.0", now.minusDays(2));
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), any(), any(), eq(30)))
                .thenReturn(List.of(only));

        TrendCardDto w = findWeight(service.summarize(TENANT, PEOPLE, 7));
        assertEquals(1, w.getPointCount());
        assertFalse(w.isSufficient());
        assertNull(w.getDelta());
        assertEquals(AssistantConstants.DIR_UNKNOWN, w.getDirection());
        assertEquals(0, w.getLatest().compareTo(new BigDecimal("71.0")));
    }

    @Test
    void weight_noPoints_noOverall_emptyWithoutFabricatedDelta() {
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), any(), any(), eq(30)))
                .thenReturn(List.of());
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), isNull(), isNull(), eq(1)))
                .thenReturn(List.of());

        TrendCardDto w = findWeight(service.summarize(TENANT, PEOPLE, 7));
        assertEquals(AssistantConstants.STATUS_EMPTY, w.getStatus());
        assertEquals(0, w.getPointCount());
        assertNull(w.getDelta());
        assertNull(w.getLatest());
    }

    @Test
    void weight_windowEmpty_fillLatestOverall_setsLatestStale_notDelta() {
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        // 20 天前：超出趋势 7 日窗；亦超出 B2 进度 14 日窗 → 不得被误解为 B2 current
        LocalDateTime overallAt = now.minusDays(20);
        assertTrue(20 > AssistantConstants.TREND_WINDOW_DAYS);
        assertTrue(20 > 14); // B2 LatestValidWeightSelector.WINDOW_DAYS

        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), any(), any(), eq(30)))
                .thenReturn(List.of());
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), isNull(), isNull(), eq(1)))
                .thenReturn(List.of(weight("w-old", "75.0", overallAt)));

        TrendCardDto w = findWeight(service.summarize(TENANT, PEOPLE, 7));
        assertEquals(AssistantConstants.STATUS_OK, w.getStatus());
        assertEquals(0, w.getLatest().compareTo(new BigDecimal("75.0")));
        assertEquals("w-old", w.getLatestSourceId());
        assertTrue(w.isStale());
        assertNull(w.getDelta());
        assertFalse(w.isSufficient());
        // overall latest ≠ B2 progress current：本路径点数仍为空且无 delta，仅回填展示用 latest
        assertTrue(w.getPoints() == null || w.getPoints().isEmpty());
        assertEquals(0, w.getPointCount());
    }

    @Test
    void weight_staleWhenLatestOlderThan14Days_inWindowSeries() {
        // 若窗内末点本身已超过 STALE_AFTER_DAYS（例如用 30 日窗），应标 stale
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        MetricViewDto older = weight("a", "80.0", now.minusDays(20));
        MetricViewDto newer = weight("b", "79.0", now.minusDays(15));
        when(metricService.listForPatient(eq(TENANT), eq(PEOPLE), eq("WEIGHT"), any(), any(), eq(30)))
                .thenReturn(List.of(newer, older));

        TrendCardDto w = findWeight(service.summarize(TENANT, PEOPLE, 30));
        assertNotNull(w.getDelta());
        assertTrue(w.isStale());
    }

    private static TrendCardDto findWeight(List<TrendCardDto> cards) {
        return cards.stream()
                .filter(c -> AssistantConstants.METRIC_WEIGHT.equals(c.getMetric()))
                .findFirst()
                .orElseThrow();
    }

    private static MetricViewDto weight(String id, String value, LocalDateTime at) {
        return new MetricViewDto(
                id,
                PEOPLE,
                null,
                "WEIGHT",
                new BigDecimal(value),
                "kg",
                at,
                "SELF",
                null,
                null,
                null,
                null,
                null);
    }
}
