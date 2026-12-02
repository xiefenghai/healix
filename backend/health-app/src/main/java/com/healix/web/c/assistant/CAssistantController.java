package com.healix.web.c.assistant;

import com.healix.agent.assistant.AssistantSendCommand;
import com.healix.agent.assistant.PatientAssistantFacade;
import com.healix.agent.harness.AgentErrors;
import com.healix.common.result.ApiResult;
import com.healix.common.util.JsonUtils;
import com.healix.core.assistant.dto.AdviceDto;
import com.healix.core.assistant.dto.ConsentStatusDto;
import com.healix.core.assistant.dto.InsightDto;
import com.healix.core.assistant.dto.MessageDto;
import com.healix.core.assistant.dto.ServiceEntryDto;
import com.healix.core.assistant.dto.SessionDto;
import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.security.JwtAuthenticationFilter;
import com.healix.security.SecurityUtils;
import com.healix.web.support.AgentSseSupport;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * C 端健康助手 HTTP。就诊人一律来自 JWT，禁止用 body/query 指定他人 patientId。
 */
@Validated
@RestController
@RequestMapping("/api/c/v1/me/assistant")
@RequiredArgsConstructor
public class CAssistantController {

    private static final long SSE_TIMEOUT_MS = 180_000L;

    private final PatientAssistantFacade facade;

    @GetMapping("/home")
    public ApiResult<Map<String, Object>> home(@RequestParam(required = false) String refresh) {
        boolean force = "1".equals(refresh) || "true".equalsIgnoreCase(refresh);
        return ApiResult.ok(facade.home(accountId(), peopleId(), force));
    }

    @GetMapping("/advices")
    public ApiResult<Map<String, Object>> advices(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        List<AdviceDto> items = facade.advices(accountId(), peopleId(), date);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("bizDate", date == null ? LocalDate.now(com.healix.core.assistant.support.AssistantConstants.ZONE) : date);
        data.put("items", items);
        return ApiResult.ok(data);
    }

    @GetMapping("/insights")
    public ApiResult<List<InsightDto>> insights(
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "20") int limit) {
        return ApiResult.ok(facade.insights(accountId(), peopleId(), status, limit));
    }

    @GetMapping("/trends")
    public ApiResult<List<TrendCardDto>> trends(@RequestParam(defaultValue = "7") int windowDays) {
        return ApiResult.ok(facade.trends(accountId(), peopleId(), windowDays));
    }

    @GetMapping("/service-entry")
    public ApiResult<ServiceEntryDto> serviceEntry() {
        return ApiResult.ok(facade.serviceEntry(accountId(), peopleId()));
    }

    @GetMapping("/consent")
    public ApiResult<ConsentStatusDto> consentStatus() {
        return ApiResult.ok(facade.consentStatus(accountId(), peopleId()));
    }

    @PostMapping("/consent")
    public ApiResult<ConsentStatusDto> grantConsent(@RequestBody(required = false) ConsentBody body) {
        String ver = body == null ? null : body.policyVersion();
        return ApiResult.ok(facade.grantConsent(accountId(), peopleId(), ver));
    }

    @PostMapping("/sessions")
    public ApiResult<SessionDto> createSession(@RequestBody(required = false) NewSessionBody body) {
        String title = body == null ? null : body.title();
        // newSession=true 强制新开；默认复用最近 ACTIVE（v0.1.1）
        boolean forceNew = body != null && Boolean.TRUE.equals(body.newSession());
        if (forceNew) {
            return ApiResult.ok(facade.createSession(accountId(), peopleId(), title));
        }
        return ApiResult.ok(facade.openLatestOrCreate(accountId(), peopleId()));
    }

    @GetMapping("/sessions")
    public ApiResult<Map<String, Object>> listSessions(@RequestParam(defaultValue = "20") int limit) {
        List<SessionDto> items = facade.listSessions(accountId(), peopleId(), limit);
        return ApiResult.ok(Map.of("items", items));
    }

    @GetMapping("/sessions/{sessionId}/messages")
    public ApiResult<List<MessageDto>> messages(
            @PathVariable String sessionId,
            @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "30") int limit) {
        return ApiResult.ok(facade.listMessages(accountId(), peopleId(), sessionId, before, limit));
    }

    @PostMapping("/sessions/{sessionId}/messages")
    public ApiResult<Map<String, Object>> send(
            @PathVariable String sessionId, @RequestBody @Validated SendBody body) {
        return ApiResult.ok(facade.send(toCommand(sessionId, body), null));
    }

    @PostMapping(value = "/sessions/{sessionId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendStream(
            @PathVariable String sessionId,
            @RequestBody @Validated SendBody body,
            HttpServletResponse response) {
        AssistantSendCommand cmd = toCommand(sessionId, body);
        // prepareSseResponse 内已锁定 text/event-stream（须在 openStream flush 之前）
        AgentSseSupport.prepareSseResponse(response);
        SseEmitter emitter = AgentSseSupport.createEmitter(SSE_TIMEOUT_MS);
        AgentSseSupport.openStream(emitter, response);
        AgentSseSupport.SseLifecycle life = AgentSseSupport.SseChannel.lifecycleOnly(emitter);

        Consumer<Map<String, Object>> sink = envelope -> {
            if (life.isClosed() || envelope == null) {
                return;
            }
            String event = String.valueOf(envelope.getOrDefault("event", "message"));
            Object data = envelope.get("data");
            try {
                // 与 B 端一致用 TEXT_PLAIN 推 JSON 行，勿用 APPLICATION_JSON（部分环境会改写 Content-Type）
                emitter.send(SseEmitter.event()
                        .name(event)
                        .data(data == null ? "{}" : JsonUtils.toJson(data), MediaType.TEXT_PLAIN));
                response.flushBuffer();
            } catch (Exception e) {
                life.markSendFailed();
            }
        };

        CompletableFuture.runAsync(JwtAuthenticationFilter.wrapAsync(() -> {
            try {
                facade.send(
                        cmd,
                        sink,
                        life.abortiveClosed(),
                        life.closeReason(),
                        life::bindExecution);
                life.markServerCompleted();
            } catch (Exception ex) {
                // 兜底：仅 Facade 未处理的异常到达此处；禁止原始 getMessage 下发（A6）
                if (!life.isClosed()) {
                    try {
                        emitter.send(SseEmitter.event()
                                .name("error")
                                .data(JsonUtils.toJson(streamCatchErrorData(ex)), MediaType.TEXT_PLAIN));
                    } catch (Exception ignored) {
                        // client gone
                    }
                }
            } finally {
                life.markServerCompleted();
                AgentSseSupport.completeQuietly(emitter);
            }
        }));
        return emitter;
    }

    @PostMapping("/insights/{id}/read")
    public ApiResult<InsightDto> readInsight(@PathVariable String id) {
        return ApiResult.ok(facade.markInsightRead(accountId(), peopleId(), id));
    }

    @PostMapping("/insights/{id}/dismiss")
    public ApiResult<InsightDto> dismissInsight(@PathVariable String id) {
        return ApiResult.ok(facade.dismissInsight(accountId(), peopleId(), id));
    }

    private AssistantSendCommand toCommand(String sessionId, SendBody body) {
        // 家庭租户可空：未入组仍可对话；配额跳过租户闸门，走账号日限额
        var ctx = SecurityUtils.requireContext();
        String tenantId = StringUtils.hasText(ctx.getHomeTenantId())
                ? ctx.getHomeTenantId()
                : ctx.getTenantId();
        return new AssistantSendCommand(
                accountId(),
                peopleId(),
                StringUtils.hasText(tenantId) ? tenantId : null,
                sessionId,
                body.content(),
                body.clientMsgId(),
                body.topic());
    }

    private static String accountId() {
        return SecurityUtils.requireAccountId();
    }

    private static String peopleId() {
        return SecurityUtils.requirePatientId();
    }

    /**
     * 流式外层 catch 的用户可见 error 载荷（A6：经 {@link AgentErrors#userText}，禁止原始 getMessage）。
     * package 可见供单测。
     */
    static Map<String, Object> streamCatchErrorData(Throwable ex) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", "ERROR");
        err.put("message", AgentErrors.userText(ex, "助手"));
        return err;
    }

    public record NewSessionBody(String title, Boolean newSession) {}

    public record ConsentBody(String policyVersion) {}

    public record SendBody(
            @NotBlank @Size(max = 2000) String content,
            @NotBlank @Size(max = 64) String clientMsgId,
            @Size(max = 32) String topic) {}
}
