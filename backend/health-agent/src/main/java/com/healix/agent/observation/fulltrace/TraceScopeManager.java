package com.healix.agent.observation.fulltrace;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Full Trace 进程内 Scope：显式父子、Snapshot 跨线程恢复。
 *
 * <p>不依赖全局静态 current Trace。线程绑定仅为「当前 restore/open 栈帧」便捷访问，
 * 并行子任务必须各自 {@link #restoreContext(TraceSnapshot)}，不得共用单一 ThreadLocal Span 指针。
 *
 * <p>不修改 {@code AgentExecutionContext}；不写库；不接 Sidecar。
 */
public final class TraceScopeManager {

    private final ThreadLocal<Frame> current = new ThreadLocal<>();
    /** 可选：按 traceId 登记仍 OPEN 的根/活跃句柄，便于测试查询；非跨线程权威栈。 */
    private final ConcurrentMap<String, Boolean> knownTraces = new ConcurrentHashMap<>();

    /**
     * 在当前线程打开一个 Trace 绑定（空栈）。返回的 Scope 必须在 finally 中关闭以清理线程状态。
     */
    public Scope open(TraceContext context) {
        Objects.requireNonNull(context, "context");
        Frame previous = current.get();
        Frame frame = new Frame(context, null, previous);
        current.set(frame);
        knownTraces.put(context.traceId(), Boolean.TRUE);
        return new Scope(this, frame);
    }

    public Scope open(String traceId) {
        return open(TraceContext.of(traceId));
    }

    public SpanHandle startSpan(String spanType, String spanName) {
        Frame frame = requireFrame();
        String parent = frame.currentSpanId();
        SpanHandle handle = SpanHandle.open(frame.context.traceId(), parent, spanType, spanName, System.currentTimeMillis());
        frame.stack.push(handle);
        return handle;
    }

    public void endSpan(SpanHandle handle) {
        Objects.requireNonNull(handle, "handle");
        Frame frame = requireFrame();
        assertSameTrace(frame, handle);
        SpanHandle.CloseOutcome outcome = handle.closeNormal();
        if (outcome == SpanHandle.CloseOutcome.CLOSED_NOW) {
            popIfPresent(frame, handle);
        } else if (outcome == SpanHandle.CloseOutcome.CONFLICT) {
            throw new IllegalStateException("span already finished in another state: " + handle.spanId());
        }
        // ALREADY_CLOSED：幂等，不重复弹栈逻辑以外的副作用
        else {
            popIfPresent(frame, handle);
        }
    }

    public void failSpan(SpanHandle handle, String errorCode) {
        Objects.requireNonNull(handle, "handle");
        Frame frame = requireFrame();
        assertSameTrace(frame, handle);
        SpanHandle.CloseOutcome outcome = handle.closeFailed(errorCode);
        if (outcome == SpanHandle.CloseOutcome.CONFLICT) {
            throw new IllegalStateException("span already finished in another state: " + handle.spanId());
        }
        popIfPresent(frame, handle);
    }

    public String currentSpanId() {
        Frame frame = current.get();
        return frame == null ? null : frame.currentSpanId();
    }

    public String currentTraceId() {
        Frame frame = current.get();
        return frame == null ? null : frame.context.traceId();
    }

    public TraceContext currentTraceContext() {
        Frame frame = current.get();
        return frame == null ? null : frame.context;
    }

    /**
     * 捕获当前 Trace 与当前 Span，供并行子任务 restore。
     * Snapshot 缺失（无绑定）时抛错，调用方不得伪造父子。
     */
    public TraceSnapshot captureContext() {
        Frame frame = requireFrame();
        String cur = frame.currentSpanId();
        return TraceSnapshot.of(frame.context.traceId(), cur, cur);
    }

    /**
     * 在当前线程恢复快照：新 Span 的 parent 固定为快照的 parentSpanId（栈空时）。
     * 返回 Scope，必须 finally close 以恢复进入前的线程绑定。
     */
    public Scope restoreContext(TraceSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.traceId() == null || snapshot.traceId().isBlank()) {
            throw new IllegalArgumentException("snapshot.traceId required");
        }
        Frame previous = current.get();
        TraceContext ctx = TraceContext.of(snapshot.traceId());
        Frame frame = new Frame(ctx, snapshot.parentSpanId(), previous);
        current.set(frame);
        knownTraces.put(ctx.traceId(), Boolean.TRUE);
        return new Scope(this, frame);
    }

    private Frame requireFrame() {
        Frame frame = current.get();
        if (frame == null) {
            throw new IllegalStateException("no active Trace scope on this thread");
        }
        return frame;
    }

    private static void assertSameTrace(Frame frame, SpanHandle handle) {
        if (!frame.context.traceId().equals(handle.traceId())) {
            throw new IllegalArgumentException(
                    "span traceId mismatch: scope=" + frame.context.traceId() + " span=" + handle.traceId());
        }
    }

    private static void popIfPresent(Frame frame, SpanHandle handle) {
        if (!frame.stack.isEmpty() && frame.stack.peek() == handle) {
            frame.stack.pop();
            return;
        }
        // 允许非严格栈顶关闭（例如测试先 fail 再 end）：移除首次匹配
        frame.stack.removeFirstOccurrence(handle);
    }

    void clearFrame(Frame frame) {
        Frame cur = current.get();
        if (cur == frame) {
            if (frame.previous == null) {
                current.remove();
            } else {
                current.set(frame.previous);
            }
        }
    }

    /**
     * 可关闭的线程绑定。关闭后恢复进入前的 Frame（若有）。
     */
    public static final class Scope implements AutoCloseable {
        private final TraceScopeManager manager;
        private final Frame frame;
        private boolean closed;

        private Scope(TraceScopeManager manager, Frame frame) {
            this.manager = manager;
            this.frame = frame;
        }

        public TraceContext context() {
            return frame.context;
        }

        public boolean isActive() {
            return !closed && manager.current.get() == frame;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            // 未闭合的本地栈 Span：强制 fail，避免静默泄漏（调用方仍应显式 end/fail）
            while (!frame.stack.isEmpty()) {
                SpanHandle h = frame.stack.peek();
                if (h.isOpen()) {
                    h.closeFailed("SCOPE_CLOSED");
                }
                frame.stack.pop();
            }
            manager.clearFrame(frame);
        }
    }

    private static final class Frame {
        private final TraceContext context;
        /** 栈空时 startSpan 使用的固定父（来自 Snapshot）；根 open 时为 null。 */
        private final String attachParentSpanId;
        private final Deque<SpanHandle> stack = new ArrayDeque<>();
        private final Frame previous;

        private Frame(TraceContext context, String attachParentSpanId, Frame previous) {
            this.context = context;
            this.attachParentSpanId = attachParentSpanId;
            this.previous = previous;
        }

        private String currentSpanId() {
            if (!stack.isEmpty()) {
                return stack.peek().spanId();
            }
            return attachParentSpanId;
        }
    }
}
