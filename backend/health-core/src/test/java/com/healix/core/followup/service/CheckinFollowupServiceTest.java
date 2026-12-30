package com.healix.core.followup.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.core.adherence.service.AdherenceQueryService;
import com.healix.core.adherence.service.AdherenceQueryService.PlanMissStreak;
import com.healix.core.followup.domain.FollowupRecord;
import com.healix.core.followup.mapper.FollowupRecordMapper;
import com.healix.core.patient.domain.PatientCareAssignment;
import com.healix.core.patient.mapper.PatientCareAssignmentMapper;
import com.healix.core.worktask.catalog.WorkspaceTaskType;
import com.healix.core.worktask.domain.WorkspaceTask;
import com.healix.core.worktask.mapper.WorkspaceTaskMapper;
import com.healix.core.worktask.support.WorkspaceTaskLabels;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CheckinFollowupServiceTest {

    private static final LocalDate SCAN = LocalDate.of(2026, 12, 29);
    private static final LocalDate YESTERDAY = SCAN.minusDays(1);
    private static final LocalDate PLAN_START = LocalDate.of(2026, 12, 1);

    @Mock private AdherenceQueryService adherence;
    @Mock private FollowupRecordMapper followups;
    @Mock private WorkspaceTaskMapper tasks;
    @Mock private PatientCareAssignmentMapper assignments;

    private CheckinFollowupService service;

    @BeforeEach
    void setUp() {
        service = new CheckinFollowupService(adherence, followups, tasks, assignments);
    }

    private void streak(int days) {
        when(adherence.lookupPlanMissStreak("t", "p", YESTERDAY))
                .thenReturn(new PlanMissStreak(true, days, PLAN_START));
    }

    private boolean sync() {
        return service.syncForScan("t", "o", "p", SCAN);
    }

    @Test
    void skipsBelowThreeDays() {
        streak(2);
        assertFalse(sync());
        verify(tasks, never()).insert(any());
    }

    @Test
    void opensCheckinFollowupAtThreeDays() {
        streak(3);
        when(followups.listPlanAdherenceByPeople("o", "p", 1)).thenReturn(List.of());
        when(tasks.listOpenByPeople("o", "p")).thenReturn(List.of());
        PatientCareAssignment a = new PatientCareAssignment();
        a.setPrimaryCareManagerStaffId("s1");
        when(assignments.find("t", "p")).thenReturn(a);

        assertTrue(sync());

        ArgumentCaptor<FollowupRecord> f = ArgumentCaptor.forClass(FollowupRecord.class);
        ArgumentCaptor<WorkspaceTask> t = ArgumentCaptor.forClass(WorkspaceTask.class);
        verify(followups).insert(f.capture());
        verify(tasks).insert(t.capture());
        assertEquals(t.getValue().getId(), f.getValue().getWorkspaceTaskId());
        assertEquals("s1", t.getValue().getAssigneeStaffId());
        assertEquals("FOLLOW_UP", t.getValue().getTaskType());
        assertEquals("打卡跟进", WorkspaceTaskLabels.of(WorkspaceTaskType.FOLLOW_UP, t.getValue().getPayloadJson()));
        assertEquals("PLAN_ADHERENCE", WorkspaceTaskLabels.followupTypeFromPayload(t.getValue().getPayloadJson()));
    }

    @Test
    void refreshesOpenTaskInsteadOfDuplicating() {
        streak(4);
        FollowupRecord open = new FollowupRecord();
        open.setStatus("OPEN");
        open.setSource("CHECKIN_MISS");
        open.setWorkspaceTaskId("task1");
        when(followups.listPlanAdherenceByPeople("o", "p", 1)).thenReturn(List.of(open));
        WorkspaceTask task = new WorkspaceTask();
        task.setId("task1");
        task.setStatus("OPEN");
        task.setPayloadJson("{\"followupType\":\"PLAN_ADHERENCE\",\"checkinFollowup\":true,\"missedCheckinDays\":3}");
        when(tasks.findById("task1")).thenReturn(task);

        assertFalse(sync());
        verify(tasks).updatePayload(anyString(), anyString(), anyString());
        verify(tasks, never()).insert(any());
    }

    @Test
    void doesNotReopenInSameStreak() {
        streak(8);
        FollowupRecord done = new FollowupRecord();
        done.setStatus("DONE");
        done.setCompletedAt(LocalDate.of(2026, 12, 25).atTime(10, 0));
        when(followups.listPlanAdherenceByPeople(anyString(), anyString(), anyInt())).thenReturn(List.of(done));
        when(tasks.listOpenByPeople("o", "p")).thenReturn(List.of());
        when(adherence.hasCompletedDueDayBetween("t", "p", LocalDate.of(2026, 12, 25), YESTERDAY))
                .thenReturn(false);

        assertFalse(sync());
        verify(tasks, never()).insert(any());
    }

    @Test
    void reopensAfterRecovery() {
        streak(3);
        FollowupRecord done = new FollowupRecord();
        done.setStatus("DONE");
        done.setCompletedAt(LocalDate.of(2026, 12, 20).atTime(10, 0));
        when(followups.listPlanAdherenceByPeople("o", "p", 1)).thenReturn(List.of(done));
        when(tasks.listOpenByPeople("o", "p")).thenReturn(List.of());
        when(adherence.hasCompletedDueDayBetween("t", "p", LocalDate.of(2026, 12, 20), YESTERDAY))
                .thenReturn(true);

        assertTrue(sync());
        verify(tasks).insert(any());
    }
}
