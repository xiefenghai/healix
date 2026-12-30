package com.healix.core.carechat.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healix.core.care.domain.CareTeamMember;
import com.healix.core.care.mapper.CareTeamMemberMapper;
import com.healix.core.carechat.dto.CareChatUnreadRow;
import com.healix.core.carechat.mapper.CareChatThreadMapper;
import com.healix.core.carechat.realtime.CareChatRealtimeEvent;
import com.healix.core.identity.domain.StaffRoleBinding;
import com.healix.core.identity.mapper.StaffRoleBindingMapper;
import com.healix.core.worktask.mapper.TodayTasksMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CareChatScopeServiceTest {

    @Mock
    private StaffRoleBindingMapper staffRoleBindingMapper;
    @Mock
    private TodayTasksMapper todayTasksMapper;
    @Mock
    private CareTeamMemberMapper careTeamMemberMapper;
    @Mock
    private CareChatThreadMapper threadMapper;
    @InjectMocks
    private CareChatScopeService service;

    @Test
    void member_seesOnlyOwnTeams() {
        CareChatScopeService.Scope scope = new CareChatScopeService.Scope(false, Set.of("A"));
        assertTrue(scope.canSee("A", false));
        assertFalse(scope.canSee("B", true));
        assertFalse(scope.canSee(null, true));
    }

    @Test
    void admin_seesAllTeamsAndUnassignedWithMessages() {
        CareChatScopeService.Scope scope = new CareChatScopeService.Scope(true, Set.of());
        assertTrue(scope.canSee("B", false));
        assertTrue(scope.canSee(null, true));
        assertFalse(scope.canSee(null, false));
    }

    @Test
    void unreadTotal_isScopedByRole() {
        staff("admin", "TENANT_ADMIN");
        staff("doctor", "DOCTOR", "A");
        unreadRows();
        assertEquals(7, service.unreadTotal("t", "o", "admin"));
        assertEquals(1, service.unreadTotal("t", "o", "doctor"));
    }

    @Test
    void unreadTotal_withoutTeam_isZero() {
        staff("nobody", "CARE_MANAGER");
        assertEquals(0, service.unreadTotal("t", "o", "nobody"));
        verifyNoInteractions(threadMapper);
    }

    @Test
    void audience_onlyIncludesStaffWhoCanSeeThePatient() {
        staff("admin", "TENANT_ADMIN");
        staff("a", "CARE_MANAGER", "A");
        staff("b", "CARE_MANAGER", "B");
        unreadRows();
        CareTeamMember member = new CareTeamMember();
        member.setTeamId("A");
        when(careTeamMemberMapper.findPeopleInOrg("o", "p1")).thenReturn(member);

        assertEquals(Map.of("admin", 7L, "a", 1L), service.audience(event("p1"), List.of("admin", "a", "b")));
        assertEquals(Map.of("admin", 7L), service.audience(event("p3"), List.of("admin", "a", "b")));
    }

    private void staff(String id, String role, String... teams) {
        StaffRoleBinding binding = new StaffRoleBinding();
        binding.setRoleCode(role);
        when(staffRoleBindingMapper.listByStaff(id)).thenReturn(List.of(binding));
        when(todayTasksMapper.listStaffTeamIds("o", id)).thenReturn(List.of(teams));
    }

    private void unreadRows() {
        when(threadMapper.listStaffUnreadRows("t", "o"))
                .thenReturn(List.of(row("p1", "A", 1), row("p2", "B", 2), row("p3", null, 4)));
    }

    private static CareChatUnreadRow row(String peopleId, String teamId, int unread) {
        CareChatUnreadRow row = new CareChatUnreadRow();
        row.setPeopleId(peopleId);
        row.setCareTeamId(teamId);
        row.setStaffUnreadCount(unread);
        return row;
    }

    private static CareChatRealtimeEvent event(String peopleId) {
        CareChatRealtimeEvent event = new CareChatRealtimeEvent();
        event.setTenantId("t");
        event.setOrgId("o");
        event.setPeopleId(peopleId);
        return event;
    }
}
