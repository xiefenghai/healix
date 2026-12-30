package com.healix.core.worktask.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.context.RequestContext;
import com.healix.common.context.RequestContextHolder;
import com.healix.common.exception.BusinessException;
import com.healix.core.job.support.JobCronSupport;
import com.healix.core.people.support.DiseaseCodeLabels;
import com.healix.core.workspace.service.OrgWorkspaceService;
import com.healix.core.worktask.catalog.WorkspaceTaskType;
import com.healix.core.worktask.dto.today.TodayTasksDto;
import com.healix.core.worktask.dto.today.TodayTasksRows;
import com.healix.core.worktask.mapper.TodayTasksMapper;
import com.healix.core.worktask.mapper.WorkspaceTaskMapper;
import com.healix.core.worktask.support.TodayActivityText;
import com.healix.core.worktask.support.WorkspaceTaskLabels;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 今日任务执行台：批量装配本人待办、今日记录、所在健管组未读和近 7 天趋势。
 * 所有查询均按来源一次性取数，患者姓名、病种、健管组批量回填。
 */
@Service
@RequiredArgsConstructor
public class TodayTasksService {

    private static final int OPEN_LIMIT = 500;
    private static final int PUBLIC_LIMIT = 50;
    private static final int DONE_LIMIT = 300;
    private static final int CHAT_MESSAGE_LIMIT = 600;
    private static final int CHAT_THREAD_LIMIT = 50;
    private static final int TREND_DAYS = 7;

    private final OrgWorkspaceService orgWorkspaceService;
    private final WorkspaceTaskService workspaceTaskService;
    private final WorkspaceTaskMapper taskMapper;
    private final TodayTasksMapper mapper;

    public TodayTasksDto.Board board(String orgId) {
        Scope s = scope(orgId);
        List<TodayTasksRows.Task> rows = mapper.listMineOpen(orgId, s.staffId(), OPEN_LIMIT);
        long openCount = rows.size() < OPEN_LIMIT ? rows.size() : taskMapper.countOpenMine(orgId, s.staffId());
        long publicCount = taskMapper.countOpenPublic(orgId, excludeTypes());
        LocalDate first = s.today().minusDays(TREND_DAYS - 1);
        Map<LocalDate, Integer> done = byDay(mapper.countDoneByDay(
                orgId, s.staffId(), first.atStartOfDay(), s.tomorrow()));
        List<Integer> week = new ArrayList<>(TREND_DAYS);
        for (int i = 0; i < TREND_DAYS; i++) {
            week.add(done.getOrDefault(first.plusDays(i), 0));
        }
        return new TodayTasksDto.Board(s.today(), openCount, publicCount, week, toItems(s, rows));
    }

    public TodayTasksDto.PublicPool publicPool(String orgId) {
        Scope s = scope(orgId);
        List<String> exclude = excludeTypes();
        List<TodayTasksRows.Task> rows = mapper.listPublicOpen(orgId, exclude, PUBLIC_LIMIT);
        long total = rows.size() < PUBLIC_LIMIT ? rows.size() : taskMapper.countOpenPublic(orgId, exclude);
        return new TodayTasksDto.PublicPool(total, toItems(s, rows));
    }

    public List<TodayTasksDto.Activity> activities(String orgId) {
        Scope s = scope(orgId);
        List<TodayTasksRows.Task> tasks = mapper.listDoneBy(orgId, s.staffId(), s.from(), s.tomorrow(), DONE_LIMIT);
        List<TodayTasksRows.Followup> followups =
                mapper.listFollowupsBy(orgId, s.staffId(), s.from(), s.tomorrow(), DONE_LIMIT);
        List<TodayTasksRows.ChatMessage> chats =
                mapper.listChatBy(s.tenantId(), orgId, s.staffId(), s.from(), s.tomorrow(), CHAT_MESSAGE_LIMIT);

        Map<String, TodayTasksRows.Followup> followupByTask = new HashMap<>();
        for (TodayTasksRows.Followup f : followups) {
            if (StringUtils.hasText(f.getWorkspaceTaskId())) {
                followupByTask.putIfAbsent(f.getWorkspaceTaskId(), f);
            }
        }
        List<String> missing = new ArrayList<>();
        List<String> feedbackIds = new ArrayList<>();
        Set<String> taskIds = new LinkedHashSet<>();
        for (TodayTasksRows.Task t : tasks) {
            taskIds.add(t.getId());
            WorkspaceTaskType type = typeOf(t.getTaskType());
            if (type == null) {
                continue;
            }
            if (type.requiresFormToClose() && !followupByTask.containsKey(t.getId())) {
                missing.add(t.getId());
            }
            if (type == WorkspaceTaskType.MED_FEEDBACK && StringUtils.hasText(t.getBizKey())) {
                feedbackIds.add(t.getBizKey());
            }
        }
        // 仅在随访完成人与办结人不一致或被截断时补查
        if (!missing.isEmpty()) {
            for (TodayTasksRows.Followup f : mapper.listDoneFollowupsByTasks(missing)) {
                followupByTask.putIfAbsent(f.getWorkspaceTaskId(), f);
            }
        }
        Map<String, String> replies = new HashMap<>();
        if (!feedbackIds.isEmpty()) {
            for (TodayTasksRows.Text r : mapper.listMedicationReplies(feedbackIds)) {
                if (StringUtils.hasText(r.getContent())) {
                    replies.put(r.getId(), r.getContent());
                }
            }
        }

        Set<String> peopleIds = new LinkedHashSet<>();
        collect(peopleIds, tasks, TodayTasksRows.Task::getPeopleId);
        collect(peopleIds, followups, TodayTasksRows.Followup::getPeopleId);
        collect(peopleIds, chats, TodayTasksRows.ChatMessage::getPeopleId);
        Map<String, String> names = names(peopleIds);
        Map<String, TodayTasksRows.Team> teams = teams(orgId, peopleIds);

        List<Entry> entries = new ArrayList<>();
        for (TodayTasksRows.Task t : tasks) {
            WorkspaceTaskType type = typeOf(t.getTaskType());
            if (type == null) {
                continue;
            }
            String label = WorkspaceTaskLabels.of(type, t.getPayloadJson());
            JsonNode payload = TodayActivityText.json(t.getPayloadJson());
            boolean intakeReview = TodayActivityText.flag(payload, "patientIntakeReview");
            String teamName = teamName(teams, t.getPeopleId());
            String original = TodayActivityText.taskSummary(t.getSummary(), t.getTitle(), label, intakeReview);
            TodayTasksRows.Followup f = followupByTask.get(t.getId());
            String summary = f != null
                    ? TodayActivityText.followupResult(
                            f.getRecordType(), f.getSource(), TodayActivityText.json(f.getContentJson()), original)
                    : TodayActivityText.taskResult(type, intakeReview, teamName, replies.get(t.getBizKey()));
            entries.add(Entry.of(new TodayTasksDto.Activity(
                    "TASK:" + t.getId(),
                    "TASK",
                    t.getPeopleId(),
                    name(names, t.getPeopleId()),
                    teamName,
                    type.name(),
                    label,
                    TodayActivityText.category(type),
                    summary,
                    original,
                    t.getDoneAt(),
                    t.getId(),
                    f == null ? null : f.getId(),
                    reportId(type, payload, t.getBizKey()),
                    0)));
        }
        for (TodayTasksRows.Followup f : followups) {
            if (StringUtils.hasText(f.getWorkspaceTaskId()) && taskIds.contains(f.getWorkspaceTaskId())) {
                continue;
            }
            JsonNode content = TodayActivityText.json(f.getContentJson());
            entries.add(Entry.of(new TodayTasksDto.Activity(
                    "FOLLOWUP:" + f.getId(),
                    "FOLLOWUP",
                    f.getPeopleId(),
                    name(names, f.getPeopleId()),
                    teamName(teams, f.getPeopleId()),
                    null,
                    TodayActivityText.followupLabel(f.getRecordType(), f.getSource(), content),
                    TodayActivityText.followupCategory(f.getRecordType()),
                    TodayActivityText.followupResult(f.getRecordType(), f.getSource(), content, f.getSummary()),
                    TodayActivityText.clip(f.getTitle(), 120),
                    f.getCompletedAt(),
                    null,
                    f.getId(),
                    null,
                    0)));
        }
        for (TodayTasksRows.ChatMessage c : chats) {
            entries.add(new Entry(c.getGmtCreated(), null, c));
        }
        return mergeTimeline(entries, names, teams);
    }

    public TodayTasksDto.ChatList chats(String orgId) {
        Scope s = scope(orgId);
        List<String> teamIds = mapper.listStaffTeamIds(orgId, s.staffId());
        if (teamIds.isEmpty()) {
            return new TodayTasksDto.ChatList(false, 0, List.of());
        }
        Map<String, TodayTasksRows.ChatThread> threads = new LinkedHashMap<>();
        for (TodayTasksRows.ChatThread t : mapper.listUnreadChats(s.tenantId(), orgId, teamIds, CHAT_THREAD_LIMIT)) {
            threads.putIfAbsent(t.getPeopleId(), t);
        }
        Map<String, String> names = names(threads.keySet());
        Map<String, List<String>> diseases = diseases(s.tenantId(), threads.keySet());
        List<TodayTasksDto.ChatItem> items = new ArrayList<>();
        int total = 0;
        for (TodayTasksRows.ChatThread t : threads.values()) {
            total += t.getStaffUnreadCount();
            items.add(new TodayTasksDto.ChatItem(
                    t.getPeopleId(),
                    name(names, t.getPeopleId()),
                    diseases.getOrDefault(t.getPeopleId(), List.of()),
                    t.getCareTeamName(),
                    t.getStaffUnreadCount(),
                    t.getLastMessagePreview(),
                    t.getLastMessageAt()));
        }
        return new TodayTasksDto.ChatList(true, total, items);
    }

    /**
     * 近 7 天趋势。新进与积压按任务当前归属人回推；完成按办结人统计，与今日进度同口径。
     */
    public List<TodayTasksDto.TrendDay> trend(String orgId) {
        Scope s = scope(orgId);
        LocalDate first = s.today().minusDays(TREND_DAYS - 1);
        LocalDateTime from = first.atStartOfDay();
        Map<LocalDate, Integer> done = byDay(mapper.countDoneByDay(orgId, s.staffId(), from, s.tomorrow()));
        Map<LocalDate, Integer> opened = byDay(mapper.countOwnedOpenedByDay(orgId, s.staffId(), from, s.tomorrow()));
        Map<LocalDate, Integer> closed = byDay(mapper.countOwnedClosedByDay(orgId, s.staffId(), from, s.tomorrow()));
        int backlog = (int) taskMapper.countOpenMine(orgId, s.staffId());
        return buildTrend(first, done, opened, closed, backlog);
    }

    static List<TodayTasksDto.TrendDay> buildTrend(
            LocalDate first,
            Map<LocalDate, Integer> done,
            Map<LocalDate, Integer> opened,
            Map<LocalDate, Integer> closed,
            int openNow) {
        TodayTasksDto.TrendDay[] days = new TodayTasksDto.TrendDay[TREND_DAYS];
        int backlog = openNow;
        for (int i = TREND_DAYS - 1; i >= 0; i--) {
            LocalDate d = first.plusDays(i);
            int in = opened.getOrDefault(d, 0);
            days[i] = new TodayTasksDto.TrendDay(d, in, done.getOrDefault(d, 0), Math.max(0, backlog));
            backlog = backlog - in + closed.getOrDefault(d, 0);
        }
        return List.of(days);
    }

    /** 按时间倒序合并；连续发给同一患者的消息合成一条。 */
    static List<TodayTasksDto.Activity> mergeTimeline(
            List<Entry> input, Map<String, String> names, Map<String, TodayTasksRows.Team> teams) {
        List<Entry> sorted = new ArrayList<>(input);
        sorted.sort(Comparator.comparing(Entry::at).reversed());
        List<TodayTasksDto.Activity> out = new ArrayList<>();
        int i = 0;
        while (i < sorted.size()) {
            Entry e = sorted.get(i);
            if (e.activity() != null) {
                out.add(e.activity());
                i++;
                continue;
            }
            String peopleId = e.chat().getPeopleId();
            List<String> contents = new ArrayList<>();
            int j = i;
            while (j < sorted.size()
                    && sorted.get(j).chat() != null
                    && peopleId.equals(sorted.get(j).chat().getPeopleId())) {
                contents.add(TodayActivityText.clip(sorted.get(j).chat().getContent(), 300));
                j++;
            }
            java.util.Collections.reverse(contents);
            out.add(new TodayTasksDto.Activity(
                    "CHAT:" + e.chat().getId(),
                    "CHAT",
                    peopleId,
                    name(names, peopleId),
                    teamName(teams, peopleId),
                    null,
                    "患者沟通",
                    "chat",
                    TodayActivityText.chatResult(contents.size(), contents),
                    null,
                    e.at(),
                    null,
                    null,
                    null,
                    contents.size()));
            i = j;
        }
        return out;
    }

    record Entry(LocalDateTime at, TodayTasksDto.Activity activity, TodayTasksRows.ChatMessage chat) {
        static Entry of(TodayTasksDto.Activity a) {
            return new Entry(a.at(), a, null);
        }
    }

    private List<TodayTasksDto.TaskItem> toItems(Scope s, List<TodayTasksRows.Task> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<String> peopleIds = new LinkedHashSet<>();
        collect(peopleIds, rows, TodayTasksRows.Task::getPeopleId);
        Map<String, String> names = names(peopleIds);
        Map<String, TodayTasksRows.Team> teams = teams(s.orgId(), peopleIds);
        Map<String, List<String>> diseases = diseases(s.tenantId(), peopleIds);
        List<TodayTasksDto.TaskItem> items = new ArrayList<>(rows.size());
        for (TodayTasksRows.Task t : rows) {
            WorkspaceTaskType type = typeOf(t.getTaskType());
            if (type == null) {
                continue;
            }
            String label = WorkspaceTaskLabels.of(type, t.getPayloadJson());
            JsonNode payload = TodayActivityText.json(t.getPayloadJson());
            boolean intakeReview = TodayActivityText.flag(payload, "patientIntakeReview");
            TodayTasksRows.Team team = teams.get(t.getPeopleId());
            boolean followup = type == WorkspaceTaskType.FOLLOW_UP;
            String priority = StringUtils.hasText(t.getPriority()) ? t.getPriority() : type.defaultPriority().name();
            items.add(new TodayTasksDto.TaskItem(
                    t.getId(),
                    t.getPeopleId(),
                    name(names, t.getPeopleId()),
                    diseases.getOrDefault(t.getPeopleId(), List.of()),
                    team == null ? null : team.getTeamId(),
                    team == null ? null : team.getTeamName(),
                    type.name(),
                    label,
                    TodayActivityText.category(type),
                    TodayActivityText.taskSummary(t.getSummary(), t.getTitle(), label, intakeReview),
                    priority,
                    t.getDueAt(),
                    t.getOpenedAt(),
                    followup ? blankToNull(TodayActivityText.text(payload, "followupType")) : null,
                    type.requiresFormToClose() ? blankToNull(TodayActivityText.text(payload, "followupId")) : null,
                    followup && TodayActivityText.flag(payload, "checkinFollowup"),
                    intakeReview,
                    reportId(type, payload, t.getBizKey())));
        }
        return items;
    }

    private static String reportId(WorkspaceTaskType type, JsonNode payload, String bizKey) {
        if (type != WorkspaceTaskType.REPORT_REVIEW) {
            return null;
        }
        String id = TodayActivityText.text(payload, "healthReportId");
        return id.isEmpty() ? bizKey : id;
    }

    private Map<String, String> names(Collection<String> peopleIds) {
        Map<String, String> out = new HashMap<>();
        if (!peopleIds.isEmpty()) {
            for (TodayTasksRows.Person p : mapper.listPeople(peopleIds)) {
                out.put(p.getPeopleId(), p.getDisplayName());
            }
        }
        return out;
    }

    private Map<String, TodayTasksRows.Team> teams(String orgId, Collection<String> peopleIds) {
        Map<String, TodayTasksRows.Team> out = new HashMap<>();
        if (!peopleIds.isEmpty()) {
            for (TodayTasksRows.Team t : mapper.listTeams(orgId, peopleIds)) {
                out.putIfAbsent(t.getPeopleId(), t);
            }
        }
        return out;
    }

    private Map<String, List<String>> diseases(String tenantId, Collection<String> peopleIds) {
        Map<String, List<String>> out = new HashMap<>();
        if (!peopleIds.isEmpty()) {
            for (TodayTasksRows.Disease d : mapper.listDiseases(tenantId, peopleIds)) {
                String label = DiseaseCodeLabels.label(d.getDiseaseCode());
                if (StringUtils.hasText(label)) {
                    List<String> list = out.computeIfAbsent(d.getPeopleId(), k -> new ArrayList<>());
                    if (!list.contains(label)) {
                        list.add(label);
                    }
                }
            }
        }
        return out;
    }

    private List<String> excludeTypes() {
        List<String> exclude = workspaceTaskService.doctorPublicExclude();
        return exclude.isEmpty() ? null : exclude;
    }

    private static Scope scopeOf(String orgId) {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getStaffId() == null) {
            throw new BusinessException(401, "缺少员工上下文");
        }
        LocalDate today = LocalDate.now(JobCronSupport.ZONE);
        return new Scope(ctx.getTenantId(), orgId, ctx.getStaffId(), today, today.atStartOfDay(),
                today.plusDays(1).atStartOfDay());
    }

    private Scope scope(String orgId) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        return scopeOf(orgId);
    }

    private record Scope(
            String tenantId, String orgId, String staffId, LocalDate today, LocalDateTime from, LocalDateTime tomorrow) {}

    private static Map<LocalDate, Integer> byDay(List<TodayTasksRows.DayCount> rows) {
        Map<LocalDate, Integer> out = new HashMap<>();
        for (TodayTasksRows.DayCount r : rows) {
            out.put(r.getDay(), r.getCnt());
        }
        return out;
    }

    private static <T> void collect(Set<String> into, List<T> rows, Function<T, String> key) {
        for (T row : rows) {
            String id = key.apply(row);
            if (StringUtils.hasText(id)) {
                into.add(id);
            }
        }
    }

    private static WorkspaceTaskType typeOf(String value) {
        for (WorkspaceTaskType t : WorkspaceTaskType.values()) {
            if (t.matches(value)) {
                return t;
            }
        }
        return null;
    }

    private static String name(Map<String, String> names, String peopleId) {
        String n = names.get(peopleId);
        return StringUtils.hasText(n) ? n : "未知患者";
    }

    private static String teamName(Map<String, TodayTasksRows.Team> teams, String peopleId) {
        TodayTasksRows.Team t = teams.get(peopleId);
        return t == null ? null : t.getTeamName();
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s : null;
    }
}
