package com.healix.core.worktask.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.healix.core.worktask.dto.today.TodayTasksDto;
import com.healix.core.worktask.dto.today.TodayTasksRows;
import com.healix.core.worktask.support.TodayActivityText;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TodayTasksServiceTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 12, 29, 9, 0);

    private static TodayTasksService.Entry chat(String id, String peopleId, int minute) {
        TodayTasksRows.ChatMessage m = new TodayTasksRows.ChatMessage();
        m.setId(id);
        m.setPeopleId(peopleId);
        m.setContent("消息" + id);
        m.setGmtCreated(BASE.plusMinutes(minute));
        return new TodayTasksService.Entry(m.getGmtCreated(), null, m);
    }

    private static TodayTasksService.Entry task(String id, int minute) {
        return TodayTasksService.Entry.of(new TodayTasksDto.Activity(
                "TASK:" + id, "TASK", "p1", "李二", null, "FOLLOW_UP", "定期随访", "fu",
                "已处理", null, BASE.plusMinutes(minute), id, null, null, 0));
    }

    @Test
    void mergesOnlyConsecutiveMessagesToSamePatient() {
        List<TodayTasksDto.Activity> out = TodayTasksService.mergeTimeline(
                List.of(chat("1", "p1", 0), chat("2", "p1", 1), task("t", 2), chat("3", "p1", 3), chat("4", "p2", 4)),
                Map.of("p1", "李二"),
                Map.of());

        assertThat(out).extracting(TodayTasksDto.Activity::id)
                .containsExactly("CHAT:4", "CHAT:3", "TASK:t", "CHAT:2");
        TodayTasksDto.Activity merged = out.get(3);
        assertThat(merged.messageCount()).isEqualTo(2);
        assertThat(merged.summary()).isEqualTo("发送 2 条消息：消息1 消息2");
        assertThat(out.get(0).peopleName()).isEqualTo("未知患者");
    }

    @Test
    void rebuildsBacklogBackwardsFromCurrentOpen() {
        LocalDate first = LocalDate.of(2026, 12, 23);
        LocalDate last = first.plusDays(6);
        List<TodayTasksDto.TrendDay> days = TodayTasksService.buildTrend(
                first, Map.of(last, 4), Map.of(last, 3), Map.of(last, 5), 10);

        assertThat(days).hasSize(7);
        assertThat(days.get(6)).isEqualTo(new TodayTasksDto.TrendDay(last, 3, 4, 10));
        assertThat(days.get(5).backlog()).isEqualTo(12);
    }

    @Test
    void describesCheckinFollowupResult() {
        var content = TodayActivityText.json(
                "{\"followupType\":\"PLAN_ADHERENCE\",\"guidance\":null,"
                        + "\"section\":{\"selfRatePct\":40,\"mainBlocker\":\"NO_TIME\",\"planChange\":\"缩短运动\"}}");
        assertThat(TodayActivityText.followupResult("PERIODIC", "CHECKIN_MISS", content, "x"))
                .isEqualTo("自评执行 40%，主因没时间，拟调整：缩短运动");
        assertThat(TodayActivityText.followupLabel("PERIODIC", "CHECKIN_MISS", content)).isEqualTo("打卡跟进");
    }
}
