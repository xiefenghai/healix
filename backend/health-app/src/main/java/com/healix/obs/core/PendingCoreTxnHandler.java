package com.healix.obs.core;

import com.healix.agent.observation.CoreTxnHandler;
import com.healix.agent.observation.CoreTxnOutcome;
import com.healix.obs.attribution.TenantAttributionService;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 批次 1 {@link CoreTxnHandler} 适配器。
 *
 * <p>待归属请求在 {@link #apply}（写入线程）中先做 Tenant Attribution，再提交核心事务。
 * 已归属请求可直接 {@link #register(ObsCoreWriteRequest)}（单测回归）。
 */
public final class PendingCoreTxnHandler implements CoreTxnHandler {

    private final ObsCoreTxnWriter writer;
    private final TenantAttributionService attribution;
    private final ConcurrentMap<String, ObsCorePendingRequest> pendingAttribution = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, ObsCoreWriteRequest> pendingAttributed = new ConcurrentHashMap<>();
    private final AtomicInteger coreCommits = new AtomicInteger();
    private volatile Consumer<String> beforeCommitHook;

    public PendingCoreTxnHandler(ObsCoreTxnWriter writer, TenantAttributionService attribution) {
        this.writer = Objects.requireNonNull(writer, "writer");
        this.attribution = Objects.requireNonNull(attribution, "attribution");
    }

    public PendingCoreTxnHandler(ObsCoreTxnWriter writer) {
        this(writer, TenantAttributionService.withoutMembershipLookup());
    }

    /** 请求侧登记：尚未归属。不得在此调用 Membership。 */
    public void registerPending(ObsCorePendingRequest request) {
        Objects.requireNonNull(request, "request");
        pendingAttribution.put(request.traceId(), request);
        pendingAttributed.remove(request.traceId());
    }

    /** 已完成归属的载荷（批次 3/4 回归或测试）。 */
    public void register(ObsCoreWriteRequest request) {
        Objects.requireNonNull(request, "request");
        pendingAttributed.put(request.traceId(), request);
        pendingAttribution.remove(request.traceId());
    }

    public void clear(String traceId) {
        pendingAttribution.remove(traceId);
        pendingAttributed.remove(traceId);
    }

    /** 测试钩子：核心 commit 前调用（用于断言归属已完成）。 */
    public void setBeforeCommitHook(Consumer<String> hook) {
        this.beforeCommitHook = hook;
    }

    public TenantAttributionService attribution() {
        return attribution;
    }

    public int coreCommitCount() {
        return coreCommits.get();
    }

    @Override
    public CoreTxnOutcome apply(String traceId) {
        ObsCoreWriteRequest attributed = pendingAttributed.remove(traceId);
        if (attributed != null) {
            return commit(attributed);
        }
        ObsCorePendingRequest pending = pendingAttribution.remove(traceId);
        if (pending == null) {
            return CoreTxnOutcome.FAILED;
        }
        // 写入线程：先归属，再核心事务
        String tenantId = attribution.resolve(pending);
        return commit(pending.toWriteRequest(tenantId));
    }

    private CoreTxnOutcome commit(ObsCoreWriteRequest request) {
        Consumer<String> hook = beforeCommitHook;
        if (hook != null) {
            hook.accept(request.tenantId());
        }
        coreCommits.incrementAndGet();
        return writer.commit(request);
    }
}
