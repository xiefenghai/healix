package com.healix.core.worktask.mapper;

import com.healix.core.worktask.dto.today.TodayTasksRows;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TodayTasksMapper {

    List<TodayTasksRows.Task> listMineOpen(
            @Param("orgId") String orgId, @Param("staffId") String staffId, @Param("limit") int limit);

    List<TodayTasksRows.Task> listPublicOpen(
            @Param("orgId") String orgId,
            @Param("excludeTaskTypes") List<String> excludeTaskTypes,
            @Param("limit") int limit);

    List<TodayTasksRows.Task> listDoneBy(
            @Param("orgId") String orgId,
            @Param("staffId") String staffId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("limit") int limit);

    List<TodayTasksRows.Followup> listFollowupsBy(
            @Param("orgId") String orgId,
            @Param("staffId") String staffId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("limit") int limit);

    List<TodayTasksRows.Followup> listDoneFollowupsByTasks(@Param("taskIds") Collection<String> taskIds);

    List<TodayTasksRows.ChatMessage> listChatBy(
            @Param("tenantId") String tenantId,
            @Param("orgId") String orgId,
            @Param("staffId") String staffId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("limit") int limit);

    List<String> listStaffTeamIds(@Param("orgId") String orgId, @Param("staffId") String staffId);

    List<TodayTasksRows.ChatThread> listUnreadChats(
            @Param("tenantId") String tenantId,
            @Param("orgId") String orgId,
            @Param("teamIds") Collection<String> teamIds,
            @Param("limit") int limit);

    List<TodayTasksRows.Person> listPeople(@Param("peopleIds") Collection<String> peopleIds);

    List<TodayTasksRows.Team> listTeams(
            @Param("orgId") String orgId, @Param("peopleIds") Collection<String> peopleIds);

    List<TodayTasksRows.Disease> listDiseases(
            @Param("tenantId") String tenantId, @Param("peopleIds") Collection<String> peopleIds);

    List<TodayTasksRows.Text> listMedicationReplies(@Param("ids") Collection<String> ids);

    List<TodayTasksRows.DayCount> countDoneByDay(
            @Param("orgId") String orgId,
            @Param("staffId") String staffId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    /** 归属本人的任务中，窗口内开单或仍未关闭的任务按开单日计数。 */
    List<TodayTasksRows.DayCount> countOwnedOpenedByDay(
            @Param("orgId") String orgId,
            @Param("staffId") String staffId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    /** 归属本人的任务按关单日计数（含取消、过期）。 */
    List<TodayTasksRows.DayCount> countOwnedClosedByDay(
            @Param("orgId") String orgId,
            @Param("staffId") String staffId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);
}
