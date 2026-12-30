package com.healix.web.carechat;

import com.healix.core.carechat.dto.CareChatMessageDto;
import com.healix.core.carechat.realtime.CareChatRealtimeEvent;
import com.healix.core.carechat.realtime.CareChatRealtimePublisher;
import com.healix.core.carechat.service.CareChatScopeService;
import com.healix.core.media.MediaFileDto;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * CareChat 进程内 SSE Hub：按机构（B）/ 账号（C）扇出事件。
 *
 * <p>单机足够。多实例必须对 {@code /care-chat/events} 做 sticky session（见
 * {@code deploy/nginx-care-chat-sse.example.conf}），否则推送会落到无订阅的实例，只能靠轮询兜底。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CareChatSseHub implements CareChatRealtimePublisher {

    private static final long TIMEOUT_MS = 30L * 60L * 1000L;
    private static final long HEARTBEAT_SEC = 15L;

    private final CareChatScopeService scopeService;

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> orgEmitters =
            new ConcurrentHashMap<>();
    /** B 端连接对应的员工，用于按可见范围推送 */
    private final ConcurrentHashMap<SseEmitter, String> emitterStaff = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> accountEmitters =
            new ConcurrentHashMap<>();
    /** 全量 emitter，供单 ticker 心跳（避免每连接一个 ScheduledFuture） */
    private final ConcurrentHashMap<SseEmitter, Runnable> emitterCleanups = new ConcurrentHashMap<>();
    private final AtomicBoolean heartbeatStarted = new AtomicBoolean(false);
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "care-chat-sse-hb");
                t.setDaemon(true);
                return t;
            });

    public SseEmitter subscribeOrg(String tenantId, String orgId, String staffId) {
        return subscribe(orgEmitters, key(tenantId, orgId), staffId);
    }

    public SseEmitter subscribeAccount(String tenantId, String accountId) {
        return subscribe(accountEmitters, key(tenantId, accountId), null);
    }

    @Override
    public void publish(CareChatRealtimeEvent event) {
        if (event == null) {
            return;
        }
        if (StringUtils.hasText(event.getTenantId()) && StringUtils.hasText(event.getOrgId())) {
            fanOutToStaff(orgEmitters.get(key(event.getTenantId(), event.getOrgId())), forPortal(event, "b"));
        }
        List<String> accounts = event.getPatientAccountIds();
        if (accounts != null && StringUtils.hasText(event.getTenantId())) {
            CareChatRealtimeEvent forPatient = forPortal(event, "c");
            for (String accountId : accounts) {
                if (!StringUtils.hasText(accountId)) {
                    continue;
                }
                fanOut(accountEmitters.get(key(event.getTenantId(), accountId)), forPatient);
            }
        }
    }

    /** 本地存储的读取地址区分 B/C 端，推送前换成接收方的地址。 */
    private static CareChatRealtimeEvent forPortal(CareChatRealtimeEvent event, String portal) {
        CareChatMessageDto msg = event.getMessage();
        if (msg == null || msg.getMedia() == null || !msg.getMedia().isAuthRequired()) {
            return event;
        }
        MediaFileDto media = new MediaFileDto();
        BeanUtils.copyProperties(msg.getMedia(), media);
        media.setUrl("/api/" + portal + "/v1/media/" + media.getFileId() + "/content");
        CareChatMessageDto copy = new CareChatMessageDto();
        BeanUtils.copyProperties(msg, copy);
        copy.setMedia(media);
        return event.toBuilder().message(copy).build();
    }

    private SseEmitter subscribe(
            ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> map, String key, String staffId) {
        ensureHeartbeat();
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        if (staffId != null) {
            emitterStaff.put(emitter, staffId);
        }
        map.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> {
            emitterCleanups.remove(emitter);
            emitterStaff.remove(emitter);
            CopyOnWriteArrayList<SseEmitter> list = map.get(key);
            if (list != null) {
                list.remove(emitter);
                if (list.isEmpty()) {
                    map.remove(key, list);
                }
            }
        };
        emitterCleanups.put(emitter, cleanup);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());

        try {
            emitter.send(SseEmitter.event()
                    .name("ready")
                    .data(Map.of("type", "ready", "ok", true), MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            // 握手即断：安静收尾，勿 completeWithError（会触发 dispatcherServlet ERROR）
            dropEmitter(emitter, e);
        }
        return emitter;
    }

    private void ensureHeartbeat() {
        if (!heartbeatStarted.compareAndSet(false, true)) {
            return;
        }
        scheduler.scheduleAtFixedRate(
                () -> {
                    try {
                        for (SseEmitter emitter : emitterCleanups.keySet()) {
                            try {
                                emitter.send(SseEmitter.event().comment("ping"));
                            } catch (Exception ex) {
                                // 浏览器关页/刷新后连接已断：摘订阅并安静 complete
                                dropEmitter(emitter, ex);
                            }
                        }
                    } catch (Exception ex) {
                        // 保住 ticker：单次异常不能停掉 scheduleAtFixedRate
                        log.debug("care-chat sse heartbeat tick failed: {}", rootMessage(ex));
                    }
                },
                HEARTBEAT_SEC,
                HEARTBEAT_SEC,
                TimeUnit.SECONDS);
    }

    /** 只推给能看到该患者的员工，并带上各自范围内的未读合计。 */
    private void fanOutToStaff(CopyOnWriteArrayList<SseEmitter> list, CareChatRealtimeEvent event) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> staffIds = new HashSet<>();
        for (SseEmitter emitter : list) {
            String staffId = emitterStaff.get(emitter);
            if (staffId != null) {
                staffIds.add(staffId);
            }
        }
        Map<String, Long> audience;
        try {
            audience = scopeService.audience(event, staffIds);
        } catch (RuntimeException e) {
            // 范围算不出来时宁可不推，前端仍有轮询兜底
            log.warn("care-chat sse audience resolve failed orgId={}", event.getOrgId(), e);
            return;
        }
        for (SseEmitter emitter : list) {
            String staffId = emitterStaff.get(emitter);
            Long total = staffId == null ? null : audience.get(staffId);
            if (total != null) {
                send(emitter, event.toBuilder().staffUnreadTotal(total).build());
            }
        }
    }

    private void fanOut(CopyOnWriteArrayList<SseEmitter> list, CareChatRealtimeEvent event) {
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            send(emitter, event);
        }
    }

    private void send(SseEmitter emitter, CareChatRealtimeEvent event) {
        String name = StringUtils.hasText(event.getType()) ? event.getType() : "message";
        try {
            emitter.send(SseEmitter.event().name(name).data(event, MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            dropEmitter(emitter, e);
        }
    }

    /** 断连或发送失败：从索引移除并安静结束，避免 Broken pipe 冒泡到容器日志。 */
    private void dropEmitter(SseEmitter emitter, Exception cause) {
        detachQuietly(emitter);
        safeComplete(emitter);
        if (isClientGone(cause)) {
            log.debug("care-chat sse drop (client gone): {}", rootMessage(cause));
        } else {
            log.debug("care-chat sse drop: {}", rootMessage(cause));
        }
    }

    /** 从索引移除；不触碰已失效的 HTTP 响应。 */
    private void detachQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        Runnable cleanup = emitterCleanups.remove(emitter);
        if (cleanup != null) {
            try {
                cleanup.run();
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    private static void safeComplete(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // response 已不可用时忽略
        }
    }

    private static boolean isClientGone(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof AsyncRequestNotUsableException) {
                return true;
            }
            String name = cur.getClass().getName();
            if (name.contains("ClientAbortException")) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase();
                if (lower.contains("broken pipe")
                        || lower.contains("connection reset")
                        || lower.contains("异步请求")
                        || lower.contains("not usable")) {
                    return true;
                }
            }
            if (cur instanceof IOException && cur == ex) {
                // top-level IOException 在 SSE 场景几乎都是客户端断开
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String rootMessage(Throwable ex) {
        if (ex == null) {
            return "";
        }
        if (isClientGone(ex)) {
            return "client disconnected";
        }
        String msg = ex.getMessage();
        return msg == null ? ex.getClass().getSimpleName() : msg;
    }

    private static String key(String tenantId, String id) {
        return tenantId + ":" + id;
    }
}
