package com.healix.core.assistant.service;

import com.healix.common.domain.EntityMeta;
import com.healix.common.exception.BusinessException;
import com.healix.core.assistant.domain.AiMessage;
import com.healix.core.assistant.domain.AiSession;
import com.healix.core.assistant.domain.AiTurnAudit;
import com.healix.core.assistant.dto.HistoryTurn;
import com.healix.core.assistant.dto.MessageDto;
import com.healix.core.assistant.dto.PreparedTurn;
import com.healix.core.assistant.dto.SessionDto;
import com.healix.core.assistant.enums.AiMessageRoleEnum;
import com.healix.core.assistant.enums.AiMessageStatusEnum;
import com.healix.core.assistant.enums.AiSessionStatusEnum;
import com.healix.core.assistant.mapper.AiMessageMapper;
import com.healix.core.assistant.mapper.AiSessionMapper;
import com.healix.core.assistant.mapper.AiTurnAuditMapper;
import com.healix.core.assistant.support.AssistantActionCatalog;
import com.healix.core.assistant.support.AssistantConstants;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * AI 会话与消息：创建 / 列表 / 历史 / 幂等发送落库 / 审计。
 *
 * <p>只做持久化与归属校验，不碰模型（core 不能依赖 agent）。会话固定绑定创建时的账号与就诊人，
 * 读写都再核对 session.account_id 与 session.people_id，切换就诊人后旧 sessionId 一律 403。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantConversationService {

    private static final int PREVIEW_LEN = 60;
    private static final int TITLE_LEN = 40;
    private static final int DEFAULT_LIMIT = 30;
    private static final int MAX_LIMIT = 100;
    private static final int LIST_DEFAULT_LIMIT = 20;
    private static final int LIST_MAX_LIMIT = 50;

    private final AiSessionMapper sessionMapper;
    private final AiMessageMapper messageMapper;
    private final AiTurnAuditMapper auditMapper;
    private final AssistantAccessGuard accessGuard;

    // ------------------------------------------------------------------ 会话

    /**
     * 新建会话。同一账号在该就诊人下 ACTIVE 达到上限时，自动归档最旧的，不报错（v0.1.1 定案）。
     */
    @Transactional
    public SessionDto createSession(String accountId, String peopleId, String tenantId, String title) {
        accessGuard.assertOwned(accountId, peopleId);
        return toSessionDto(createSessionInternal(accountId, peopleId, tenantId, title), null);
    }

    /** 默认复用最近 ACTIVE 会话；没有才新建（快捷提问 newSession=false 走这里）。 */
    @Transactional
    public SessionDto openLatestOrCreate(String accountId, String peopleId, String tenantId) {
        accessGuard.assertOwned(accountId, peopleId);
        AiSession latest = sessionMapper.findLatestActive(accountId, peopleId);
        if (latest != null) {
            return toSessionDto(latest, previewOf(latest.getId()));
        }
        return toSessionDto(createSessionInternal(accountId, peopleId, tenantId, null), null);
    }

    /** 读写会话前的统一校验：账号归属 + 会话必须属于当前账号且绑定当前就诊人。 */
    public AiSession requireOwnedSession(String accountId, String peopleId, String sessionId) {
        accessGuard.assertOwned(accountId, peopleId);
        if (!StringUtils.hasText(sessionId)) {
            throw new BusinessException(404, "会话不存在");
        }
        AiSession session = sessionMapper.findById(sessionId.trim());
        if (session == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!accountId.equals(session.getAccountId()) || !peopleId.equals(session.getPeopleId())) {
            throw new BusinessException(403, "无权访问该会话");
        }
        return session;
    }

    public List<SessionDto> listSessions(String accountId, String peopleId, int limit) {
        accessGuard.assertOwned(accountId, peopleId);
        int lim = limit <= 0 ? LIST_DEFAULT_LIMIT : Math.min(limit, LIST_MAX_LIMIT);
        List<SessionDto> out = new ArrayList<>();
        for (AiSession s : sessionMapper.listByOwner(accountId, peopleId, lim)) {
            out.add(toSessionDto(s, previewOf(s.getId())));
        }
        return out;
    }

    private AiSession createSessionInternal(String accountId, String peopleId, String tenantId, String title) {
        int active = sessionMapper.countActive(accountId, peopleId);
        int excess = active - (AssistantConstants.SESSION_ACTIVE_LIMIT - 1);
        if (excess > 0) {
            for (AiSession old : sessionMapper.listOldestActive(accountId, peopleId, excess)) {
                sessionMapper.updateStatus(old.getId(), AiSessionStatusEnum.ARCHIVED.name());
            }
        }
        AiSession row = new AiSession();
        row.setAccountId(accountId);
        row.setPeopleId(peopleId);
        row.setTenantId(StringUtils.hasText(tenantId) ? tenantId : null);
        row.setTitle(truncate(title, TITLE_LEN));
        row.setStatus(AiSessionStatusEnum.ACTIVE.name());
        row.setContextVersion(AssistantConstants.CONTEXT_VERSION);
        EntityMeta.onCreate(row);
        sessionMapper.insert(row);
        return row;
    }

    // ------------------------------------------------------------------ 消息读取

    /**
     * 历史消息，按时间正序返回一页。
     *
     * @param beforeId 翻页锚点（消息 id），取比它更早的一页；为空取最新一页
     */
    public List<MessageDto> listMessages(
            String accountId, String peopleId, String sessionId, String beforeId, int limit) {
        AiSession session = requireOwnedSession(accountId, peopleId, sessionId);
        int lim = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        Long beforePk = null;
        if (StringUtils.hasText(beforeId)) {
            AiMessage anchor = messageMapper.findById(beforeId.trim());
            if (anchor == null || !session.getId().equals(anchor.getSessionId())) {
                return List.of();
            }
            beforePk = anchor.getPkId();
        }
        List<AiMessage> rows = new ArrayList<>(messageMapper.listHistory(session.getId(), beforePk, lim));
        Collections.reverse(rows);
        boolean inCare = accessGuard.isInCare(peopleId);
        List<MessageDto> out = new ArrayList<>();
        for (AiMessage m : rows) {
            out.add(toMessageDto(m, inCare));
        }
        return out;
    }

    /** 单条消息的 C 端视图（发送接口返回用）。 */
    public MessageDto toMessageDto(AiMessage m, boolean inCare) {
        AiMessage view = m;
        if (isStaleInFlight(m)) {
            // 流中断 / 服务重启留下的悬挂消息：对外一律按失败展示，并顺手落成 FAILED
            messageMapper.updateStatus(m.getId(), AiMessageStatusEnum.FAILED.name());
            view = new AiMessage();
            view.setId(m.getId());
            view.setRole(m.getRole());
            view.setStatus(AiMessageStatusEnum.FAILED.name());
            view.setContent("");
            view.setIntent(m.getIntent());
            view.setErrorCode("STREAM_INTERRUPTED");
            view.setGmtCreated(m.getGmtCreated());
        }
        boolean visibleFinal = AiMessageRoleEnum.ASSISTANT.matches(view.getRole())
                && (AiMessageStatusEnum.COMPLETED.matches(view.getStatus())
                        || AiMessageStatusEnum.BLOCKED.matches(view.getStatus()));
        String content = AiMessageStatusEnum.FAILED.matches(view.getStatus())
                        && AiMessageRoleEnum.ASSISTANT.matches(view.getRole())
                ? ""
                : view.getContent() == null ? "" : view.getContent();
        return new MessageDto(
                view.getId(),
                view.getRole(),
                view.getStatus(),
                content,
                view.getIntent(),
                view.getErrorCode(),
                view.getGmtCreated(),
                visibleFinal ? AssistantActionCatalog.forIntent(view.getIntent(), inCare) : List.of());
    }

    /** 最近若干轮已完成的问答，供模型短窗使用（历史真相在 MySQL，不依赖 Redis TTL）。 */
    public List<HistoryTurn> recentTurns(String sessionId, String excludeUserMessageId, int maxTurns) {
        List<AiMessage> rows = new ArrayList<>(messageMapper.listHistory(sessionId, null, 40));
        Collections.reverse(rows);
        Map<String, AiMessage> replyByUser = new HashMap<>();
        for (AiMessage m : rows) {
            if (AiMessageRoleEnum.ASSISTANT.matches(m.getRole())
                    && AiMessageStatusEnum.COMPLETED.matches(m.getStatus())
                    && StringUtils.hasText(m.getReplyToMessageId())) {
                replyByUser.put(m.getReplyToMessageId(), m);
            }
        }
        List<HistoryTurn> turns = new ArrayList<>();
        for (AiMessage m : rows) {
            if (!AiMessageRoleEnum.USER.matches(m.getRole()) || m.getId().equals(excludeUserMessageId)) {
                continue;
            }
            AiMessage reply = replyByUser.get(m.getId());
            if (reply != null) {
                turns.add(new HistoryTurn(m.getContent(), reply.getContent()));
            }
        }
        int from = Math.max(0, turns.size() - Math.max(1, maxTurns));
        return new ArrayList<>(turns.subList(from, turns.size()));
    }

    // ------------------------------------------------------------------ 发送落库

    /**
     * 幂等落库：同一 (session, clientMsgId) 只产生一条用户消息。
     *
     * <ul>
     *   <li>助手消息已 COMPLETED / BLOCKED：replay=true，直接返回原消息。</li>
     *   <li>助手消息 FAILED（或悬挂超时）：复位同一条助手消息，重新跑。</li>
     *   <li>助手消息仍在处理中：409，避免同一句话并发跑两次。</li>
     * </ul>
     */
    @Transactional
    public PreparedTurn prepareTurn(AiSession session, String content, String clientMsgId) {
        AiMessage user = messageMapper.findByClientMsgId(session.getId(), clientMsgId);
        if (user == null) {
            user = new AiMessage();
            user.setSessionId(session.getId());
            user.setPeopleId(session.getPeopleId());
            user.setRole(AiMessageRoleEnum.USER.name());
            user.setStatus(AiMessageStatusEnum.COMPLETED.name());
            user.setContent(content);
            user.setClientMsgId(clientMsgId);
            user.setModelUsed(0);
            EntityMeta.onCreate(user);
            try {
                messageMapper.insert(user);
            } catch (DuplicateKeyException e) {
                // 并发重复提交：另一个请求已写入，沿用它
                user = messageMapper.findByClientMsgId(session.getId(), clientMsgId);
                if (user == null) {
                    throw e;
                }
            }
        }
        AiMessage assistant = messageMapper.findReplyTo(session.getId(), user.getId());
        if (assistant == null) {
            assistant = new AiMessage();
            assistant.setSessionId(session.getId());
            assistant.setPeopleId(session.getPeopleId());
            assistant.setRole(AiMessageRoleEnum.ASSISTANT.name());
            assistant.setStatus(AiMessageStatusEnum.PENDING.name());
            assistant.setContent("");
            assistant.setReplyToMessageId(user.getId());
            assistant.setModelUsed(0);
            EntityMeta.onCreate(assistant);
            messageMapper.insert(assistant);
        } else if (AiMessageStatusEnum.COMPLETED.matches(assistant.getStatus())
                || AiMessageStatusEnum.BLOCKED.matches(assistant.getStatus())) {
            return new PreparedTurn(session, user, assistant, true);
        } else if (AiMessageStatusEnum.FAILED.matches(assistant.getStatus()) || isStaleInFlight(assistant)) {
            int n = messageMapper.resetForRetry(assistant.getId(), assistant.getStatus());
            if (n == 0) {
                throw new BusinessException(409, "上一条消息正在处理中，请稍候");
            }
            assistant = messageMapper.findById(assistant.getId());
        } else {
            throw new BusinessException(409, "上一条消息正在处理中，请稍候");
        }
        sessionMapper.touch(
                session.getId(),
                truncate(user.getContent(), TITLE_LEN),
                LocalDateTime.now(AssistantConstants.ZONE),
                null);
        return new PreparedTurn(session, user, assistant, false);
    }

    public void markStreaming(String assistantMessageId) {
        messageMapper.updateStatus(assistantMessageId, AiMessageStatusEnum.STREAMING.name());
    }

    /** 写入助手消息终态。FAILED 时正文强制置空，不留半截内容。 */
    public AiMessage finishAssistant(
            String assistantMessageId,
            AiMessageStatusEnum status,
            String content,
            String intent,
            boolean modelUsed,
            Integer tokenIn,
            Integer tokenOut,
            String errorCode) {
        String text = status == AiMessageStatusEnum.FAILED || content == null ? "" : content;
        messageMapper.updateAssistantResult(
                assistantMessageId, status.name(), text, intent, modelUsed ? 1 : 0, tokenIn, tokenOut, errorCode);
        return messageMapper.findById(assistantMessageId);
    }

    public void touchSession(String sessionId, Integer contextVersion) {
        sessionMapper.touch(sessionId, null, LocalDateTime.now(AssistantConstants.ZONE), contextVersion);
    }

    // ------------------------------------------------------------------ 审计

    /** 写回合审计。审计失败只记日志，不拖垮用户这一轮。 */
    public void saveAudit(AiTurnAudit audit) {
        try {
            EntityMeta.onCreate(audit);
            auditMapper.insert(audit);
        } catch (Exception e) {
            log.error("c_ai_turn_audit insert failed session={} err={}", audit.getSessionId(), e.getMessage());
        }
    }

    public int countModelTurnsSince(String accountId, LocalDateTime since) {
        return auditMapper.countModelTurnsSince(accountId, since);
    }

    // ------------------------------------------------------------------ 内部

    private String previewOf(String sessionId) {
        AiMessage last = messageMapper.findLastVisible(sessionId);
        return last == null ? null : truncate(last.getContent(), PREVIEW_LEN);
    }

    private static SessionDto toSessionDto(AiSession s, String preview) {
        return new SessionDto(s.getId(), s.getPeopleId(), s.getStatus(), s.getTitle(), s.getLastMessageAt(), preview);
    }

    private static boolean isStaleInFlight(AiMessage m) {
        if (!AiMessageRoleEnum.ASSISTANT.matches(m.getRole())) {
            return false;
        }
        boolean inFlight = AiMessageStatusEnum.PENDING.matches(m.getStatus())
                || AiMessageStatusEnum.STREAMING.matches(m.getStatus());
        if (!inFlight || m.getGmtModified() == null) {
            return false;
        }
        return Duration.between(m.getGmtModified(), LocalDateTime.now())
                        .compareTo(Duration.ofMinutes(AssistantConstants.STREAMING_STALE_MINUTES))
                > 0;
    }

    private static String truncate(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
