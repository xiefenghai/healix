package com.healix.web.support;

import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.stream.AgentStreamEvent;
import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent SSE 通道：区分 SSE_TIMEOUT / CLIENT_GONE / 正常 COMPLETED，并与 execution 生命周期联动（A7）。
 */
public final class AgentSseSupport {

    private AgentSseSupport() {}

    public static SseEmitter createEmitter(long timeoutMs) {
        return new SseEmitter(timeoutMs);
    }

    public static void prepareSseResponse(HttpServletResponse response) {
        // 必须在任何 write/flush 之前锁定；openStream 若过早 flush，Spring produces 来不及写头
        response.setHeader(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate");
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader(HttpHeaders.CONNECTION, "keep-alive");
    }

    public static void openStream(SseEmitter emitter, HttpServletResponse response) {
        try {
            // 再写一次，防止过滤器/包装响应冲掉类型
            if (response.getContentType() == null
                    || !response.getContentType().startsWith(MediaType.TEXT_EVENT_STREAM_VALUE)) {
                response.setHeader(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE);
            }
            emitter.send(SseEmitter.event().comment("open"));
            response.flushBuffer();
        } catch (Exception ignored) {
            // best effort
        }
    }

    /**
     * 兼容旧调用：仅返回 sink；关闭原因不区分。新代码请用 {@link #sseChannel}。
     */
    public static Consumer<AgentStreamEvent> sseSink(SseEmitter emitter, HttpServletResponse response) {
        return sseChannel(emitter, response).sink();
    }

    /**
     * A7：带 closeReason 的 SSE 通道。
     *
     * <ul>
     *   <li>{@code onTimeout} → SSE_TIMEOUT
     *   <li>{@code onError} / 发送失败 → CLIENT_GONE
     *   <li>{@code onCompletion}：若已 {@link SseChannel#markServerCompleted()} → COMPLETED（不触发 clientGone）；
     *       否则 → CLIENT_GONE
     *   <li>重复回调幂等；首次原因胜出（SSE_TIMEOUT 不会被后续 onCompletion 覆盖）
     * </ul>
     */
    public static SseChannel sseChannel(SseEmitter emitter, HttpServletResponse response) {
        return SseChannel.attach(emitter, response);
    }

    /** 安全结束 SSE，避免重复 complete 再抛 IllegalStateException。 */
    public static void completeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // already completed / timeout
        }
    }

    /**
     * SSE 生命周期句柄：sink + abortive closed 信号 + closeReason + execution 绑定。
     */
    public static final class SseChannel {
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean serverCompleted = new AtomicBoolean(false);
        private final AtomicReference<String> closeReason = new AtomicReference<>();
        private final AtomicReference<String> executionId = new AtomicReference<>();
        private final Consumer<AgentStreamEvent> sink;

        private SseChannel(SseEmitter emitter, HttpServletResponse response) {
            this.sink = event -> {
                if (closed.get() || event == null) {
                    return;
                }
                try {
                    emitter.send(SseEmitter.event()
                            .name(event.type())
                            .data(event.toJsonLine(), MediaType.TEXT_PLAIN));
                    response.flushBuffer();
                } catch (Exception e) {
                    markClosed("CLIENT_GONE");
                }
            };
            emitter.onTimeout(() -> {
                markClosed("SSE_TIMEOUT");
                completeQuietly(emitter);
            });
            emitter.onError(e -> markClosed("CLIENT_GONE"));
            emitter.onCompletion(() -> {
                if (serverCompleted.get()) {
                    markClosed("COMPLETED");
                } else {
                    markClosed("CLIENT_GONE");
                }
            });
        }

        static SseChannel attach(SseEmitter emitter, HttpServletResponse response) {
            return new SseChannel(emitter, response);
        }

        /** C 端 Map 信封通道：共用同一套关闭语义。 */
        public static SseLifecycle lifecycleOnly(SseEmitter emitter) {
            return SseLifecycle.attach(emitter);
        }

        public Consumer<AgentStreamEvent> sink() {
            return sink;
        }

        public BooleanSupplier abortiveClosed() {
            return this::isAbortiveClosed;
        }

        public Supplier<String> closeReason() {
            return this::closeReasonValue;
        }

        public boolean isAbortiveClosed() {
            return closed.get() && AgentExecutionContext.isAbortiveCloseReason(closeReason.get());
        }

        public boolean isClosed() {
            return closed.get();
        }

        public String closeReasonValue() {
            return closeReason.get();
        }

        /** 服务端业务正常结束后、调用 {@link AgentSseSupport#completeQuietly} 之前置位。 */
        public void markServerCompleted() {
            serverCompleted.set(true);
        }

        /** 将关闭事件推送到对应 execution（与信号拉取双通道）。 */
        public void bindExecution(String executionId) {
            if (executionId == null || executionId.isBlank()) {
                return;
            }
            this.executionId.set(executionId);
            if (isAbortiveClosed()) {
                pushToContext(closeReason.get());
            }
        }

        boolean markClosed(String reason) {
            String normalized = normalize(reason);
            if (!closed.compareAndSet(false, true)) {
                return false;
            }
            closeReason.set(normalized);
            if (AgentExecutionContext.isAbortiveCloseReason(normalized)) {
                pushToContext(normalized);
            }
            return true;
        }

        private void pushToContext(String reason) {
            String id = executionId.get();
            if (id == null) {
                return;
            }
            AgentExecutionContext ctx = AgentExecutionContext.find(id);
            if (ctx != null) {
                ctx.markClientGone(reason);
            }
        }

        private static String normalize(String reason) {
            if ("SSE_TIMEOUT".equals(reason)) {
                return "SSE_TIMEOUT";
            }
            if ("COMPLETED".equals(reason)) {
                return "COMPLETED";
            }
            return "CLIENT_GONE";
        }
    }

    /**
     * 与 {@link SseChannel} 相同的关闭状态机，供 C 端自定义 sink 复用。
     */
    public static final class SseLifecycle {
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean serverCompleted = new AtomicBoolean(false);
        private final AtomicReference<String> closeReason = new AtomicReference<>();
        private final AtomicReference<String> executionId = new AtomicReference<>();

        private SseLifecycle() {}

        static SseLifecycle attach(SseEmitter emitter) {
            SseLifecycle life = new SseLifecycle();
            emitter.onTimeout(() -> {
                life.markClosed("SSE_TIMEOUT");
                completeQuietly(emitter);
            });
            emitter.onError(e -> life.markClosed("CLIENT_GONE"));
            emitter.onCompletion(() -> {
                if (life.serverCompleted.get()) {
                    life.markClosed("COMPLETED");
                } else {
                    life.markClosed("CLIENT_GONE");
                }
            });
            return life;
        }

        public BooleanSupplier abortiveClosed() {
            return this::isAbortiveClosed;
        }

        public Supplier<String> closeReason() {
            return this::closeReasonValue;
        }

        public boolean isAbortiveClosed() {
            return closed.get() && AgentExecutionContext.isAbortiveCloseReason(closeReason.get());
        }

        public boolean isClosed() {
            return closed.get();
        }

        public String closeReasonValue() {
            return closeReason.get();
        }

        public void markServerCompleted() {
            serverCompleted.set(true);
        }

        public void bindExecution(String executionId) {
            if (executionId == null || executionId.isBlank()) {
                return;
            }
            this.executionId.set(executionId);
            if (isAbortiveClosed()) {
                pushToContext(closeReason.get());
            }
        }

        /** 发送失败时由外层 sink 调用。 */
        public void markSendFailed() {
            markClosed("CLIENT_GONE");
        }

        boolean markClosed(String reason) {
            String normalized;
            if ("SSE_TIMEOUT".equals(reason)) {
                normalized = "SSE_TIMEOUT";
            } else if ("COMPLETED".equals(reason)) {
                normalized = "COMPLETED";
            } else {
                normalized = "CLIENT_GONE";
            }
            if (!closed.compareAndSet(false, true)) {
                return false;
            }
            closeReason.set(normalized);
            if (AgentExecutionContext.isAbortiveCloseReason(normalized)) {
                pushToContext(normalized);
            }
            return true;
        }

        private void pushToContext(String reason) {
            String id = executionId.get();
            if (id == null) {
                return;
            }
            AgentExecutionContext ctx = AgentExecutionContext.find(id);
            if (ctx != null) {
                ctx.markClientGone(reason);
            }
        }
    }
}
