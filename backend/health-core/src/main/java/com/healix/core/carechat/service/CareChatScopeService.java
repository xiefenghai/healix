package com.healix.core.carechat.service;

import com.healix.core.care.domain.CareTeamMember;
import com.healix.core.care.mapper.CareTeamMemberMapper;
import com.healix.core.carechat.dto.CareChatUnreadRow;
import com.healix.core.carechat.mapper.CareChatThreadMapper;
import com.healix.core.carechat.realtime.CareChatRealtimeEvent;
import com.healix.core.identity.enums.StaffRoleEnum;
import com.healix.core.identity.mapper.StaffRoleBindingMapper;
import com.healix.core.worktask.mapper.TodayTasksMapper;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 员工在患者沟通中的可见范围。
 *
 * <p>管理员看全机构，并兜底有沟通记录的未入组患者；其余员工只看自己所属健管组，
 * 所属组的判定与今日任务的沟通列表共用同一条查询。不依赖请求上下文，SSE 推送时也能使用。
 */
@Service
@RequiredArgsConstructor
public class CareChatScopeService {

    private final StaffRoleBindingMapper staffRoleBindingMapper;
    private final TodayTasksMapper todayTasksMapper;
    private final CareTeamMemberMapper careTeamMemberMapper;
    private final CareChatThreadMapper threadMapper;

    /**
     * @param admin 是否管理员
     * @param teamIds 员工所属的有效健管组
     */
    public record Scope(boolean admin, Set<String> teamIds) {

        /** @param careTeamId 患者所在健管组，未入组传 null */
        public boolean canSee(String careTeamId, boolean hasMessages) {
            if (!StringUtils.hasText(careTeamId)) {
                return admin && hasMessages;
            }
            return admin || teamIds.contains(careTeamId);
        }
    }

    public Scope resolve(String orgId, String staffId) {
        if (!StringUtils.hasText(staffId)) {
            return new Scope(false, Set.of());
        }
        boolean admin = staffRoleBindingMapper.listByStaff(staffId).stream()
                .anyMatch(r -> StaffRoleEnum.TENANT_ADMIN.matches(r.getRoleCode()));
        return new Scope(admin, new HashSet<>(todayTasksMapper.listStaffTeamIds(orgId, staffId)));
    }

    public long unreadTotal(String tenantId, String orgId, String staffId) {
        Scope scope = resolve(orgId, staffId);
        if (!scope.admin() && scope.teamIds().isEmpty()) {
            return 0;
        }
        return sum(scope, threadMapper.listStaffUnreadRows(tenantId, orgId));
    }

    /**
     * 计算一条事件应推送给哪些员工。
     *
     * @return staffId → 该员工可见范围内的未读合计；不在结果里的员工不推送
     */
    public Map<String, Long> audience(CareChatRealtimeEvent event, Collection<String> staffIds) {
        Map<String, Long> out = new HashMap<>();
        if (staffIds.isEmpty()) {
            return out;
        }
        String orgId = event.getOrgId();
        CareTeamMember member = careTeamMemberMapper.findPeopleInOrg(orgId, event.getPeopleId());
        String teamId = member == null ? null : member.getTeamId();
        List<CareChatUnreadRow> rows = null;
        for (String staffId : new HashSet<>(staffIds)) {
            Scope scope = resolve(orgId, staffId);
            if (!scope.canSee(teamId, true)) {
                continue;
            }
            if (rows == null) {
                rows = threadMapper.listStaffUnreadRows(event.getTenantId(), orgId);
            }
            out.put(staffId, sum(scope, rows));
        }
        return out;
    }

    private static long sum(Scope scope, List<CareChatUnreadRow> rows) {
        Set<String> seen = new HashSet<>();
        long total = 0;
        for (CareChatUnreadRow row : rows) {
            if (scope.canSee(row.getCareTeamId(), true) && seen.add(row.getPeopleId())) {
                total += row.getStaffUnreadCount();
            }
        }
        return total;
    }
}
