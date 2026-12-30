package com.healix.web.b.carechat;

import com.healix.agent.carechat.CareChatExtractService;
import com.healix.agent.carechat.CareChatExtractService.ExtractPreview;
import com.healix.agent.carechat.ChatReplySuggestionGenerator;
import com.healix.agent.carechat.ChatReplySuggestionGenerator.ReplySuggestions;
import com.healix.common.result.ApiResult;
import com.healix.core.carechat.dto.CareChatInboxDto;
import com.healix.core.carechat.dto.CareChatMessageDto;
import com.healix.core.carechat.dto.CareChatSendRequest;
import com.healix.core.carechat.dto.CareChatSessionDto;
import com.healix.core.carechat.service.CareChatFacade;
import com.healix.security.SecurityUtils;
import com.healix.web.carechat.CareChatSseHub;
import com.healix.web.support.AgentSseSupport;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** B 端：患者沟通（CareChat）。 */
@Validated
@RestController
@RequestMapping("/api/b/v1")
@RequiredArgsConstructor
public class BCareChatController {

    private final CareChatFacade careChatFacade;
    private final CareChatSseHub careChatSseHub;
    private final ChatReplySuggestionGenerator replySuggestionGenerator;
    private final CareChatExtractService careChatExtractService;

    @GetMapping("/patients/{peopleId}/care-chat")
    public ApiResult<CareChatSessionDto> open(@PathVariable String peopleId) {
        return ApiResult.ok(careChatFacade.openForStaff(
                SecurityUtils.requireTenantId(), SecurityUtils.requireCurrentOrgId(), peopleId));
    }

    @GetMapping("/patients/{peopleId}/care-chat/messages")
    public ApiResult<List<CareChatMessageDto>> messages(
            @PathVariable String peopleId,
            @RequestParam(required = false) String before,
            @RequestParam(required = false) String after,
            @RequestParam(defaultValue = "30") int limit) {
        String tenantId = SecurityUtils.requireTenantId();
        String orgId = SecurityUtils.requireCurrentOrgId();
        if (after != null && !after.isBlank()) {
            return ApiResult.ok(careChatFacade.listAfterForStaff(tenantId, orgId, peopleId, after, limit));
        }
        return ApiResult.ok(careChatFacade.listHistoryForStaff(tenantId, orgId, peopleId, before, limit));
    }

    @PostMapping("/patients/{peopleId}/care-chat/messages")
    public ApiResult<CareChatMessageDto> send(
            @PathVariable String peopleId, @Valid @RequestBody CareChatSendRequest body) {
        return ApiResult.ok(careChatFacade.sendFromStaff(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                peopleId,
                SecurityUtils.requireStaffId(),
                SecurityUtils.requireContext().getAccountId(),
                body.getContent(),
                body.getClientMsgId(),
                body.getMediaFileId()));
    }

    public record AiSuggestionsRequest(Boolean forceRefresh) {}

    /** AI 建议回复与风险提示：只返回草稿，不发送消息。 */
    @PostMapping("/patients/{peopleId}/care-chat/ai-suggestions")
    public ApiResult<ReplySuggestions> aiSuggestions(
            @PathVariable String peopleId, @RequestBody(required = false) AiSuggestionsRequest body) {
        return ApiResult.ok(replySuggestionGenerator.generate(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                peopleId,
                SecurityUtils.requireStaffId(),
                body != null && Boolean.TRUE.equals(body.forceRefresh())));
    }

    public record ExtractRequest(List<String> messageIds, Integer recentCount) {}

    /** 从患者消息提取入档草稿；确认写入走 /cockpit/patients/{peopleId}/chat-extract/confirm。 */
    @PostMapping("/patients/{peopleId}/care-chat/extract")
    public ApiResult<ExtractPreview> extract(
            @PathVariable String peopleId, @RequestBody(required = false) ExtractRequest body) {
        return ApiResult.ok(careChatExtractService.extract(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                peopleId,
                SecurityUtils.requireStaffId(),
                body == null ? null : body.messageIds(),
                body == null ? null : body.recentCount()));
    }

    @PostMapping("/patients/{peopleId}/care-chat/read")
    public ApiResult<Map<String, Boolean>> read(@PathVariable String peopleId) {
        careChatFacade.markStaffRead(
                SecurityUtils.requireTenantId(), SecurityUtils.requireCurrentOrgId(), peopleId);
        return ApiResult.ok(Map.of("ok", true));
    }

    /** 单患者：健管侧未读条数（患者发来未读）。 */
    @GetMapping("/patients/{peopleId}/care-chat/unread")
    public ApiResult<Map<String, Integer>> unreadForPeople(@PathVariable String peopleId) {
        int count = careChatFacade.staffUnreadForPeople(
                SecurityUtils.requireTenantId(), SecurityUtils.requireCurrentOrgId(), peopleId);
        return ApiResult.ok(Map.of("count", count));
    }

    @GetMapping("/care-chat/unread-count")
    public ApiResult<Map<String, Long>> unreadCount() {
        long count = careChatFacade.staffUnreadTotal(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                SecurityUtils.requireStaffId());
        return ApiResult.ok(Map.of("count", count));
    }

    @GetMapping("/care-chat/inbox")
    public ApiResult<CareChatInboxDto> inbox() {
        return ApiResult.ok(careChatFacade.inboxForStaff(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                SecurityUtils.requireStaffId()));
    }

    /** 机构沟通 SSE：只推送当前员工可见范围内的未读 / 新消息（B 侧栏与沟通页订阅）。 */
    @GetMapping(value = "/care-chat/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(HttpServletResponse response) {
        AgentSseSupport.prepareSseResponse(response);
        SseEmitter emitter = careChatSseHub.subscribeOrg(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                SecurityUtils.requireStaffId());
        AgentSseSupport.openStream(emitter, response);
        return emitter;
    }
}
