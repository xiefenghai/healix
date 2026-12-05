package com.healix.obs.attribution;

import com.healix.obs.core.ObsCorePendingRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 异步写入侧归属判定。同一 traceId 只判定一次；Patient 才访问 Membership。
 */
public final class TenantAttributionService {

    private static final Logger log = LoggerFactory.getLogger(TenantAttributionService.class);

    private final MembershipTenantLookup membershipLookup;
    private final ConcurrentMap<String, String> resolvedByTraceId = new ConcurrentHashMap<>();
    private final AtomicInteger membershipLookupCalls = new AtomicInteger();
    private final AtomicInteger resolveCalls = new AtomicInteger();

    public TenantAttributionService(MembershipTenantLookup membershipLookup) {
        this.membershipLookup = membershipLookup;
    }

    /** Care Copilot 无需 Membership 时可传无 lookup。Patient 路径会降级 UNAFFILIATED。 */
    public static TenantAttributionService withoutMembershipLookup() {
        return new TenantAttributionService(peopleId -> {
            throw new IllegalStateException("Membership lookup not configured");
        });
    }

    /**
     * 在核心事务之前调用。结果写入缓存，后续同 traceId 直接返回，不重复查库。
     */
    public String resolve(ObsCorePendingRequest pending) {
        Objects.requireNonNull(pending, "pending");
        resolveCalls.incrementAndGet();
        String cached = resolvedByTraceId.get(pending.traceId());
        if (cached != null) {
            return cached;
        }
        String resolved = resolveUncached(pending);
        String raced = resolvedByTraceId.putIfAbsent(pending.traceId(), resolved);
        return raced != null ? raced : resolved;
    }

    public boolean hasResolved(String traceId) {
        return resolvedByTraceId.containsKey(traceId);
    }

    public int cacheSize() {
        return resolvedByTraceId.size();
    }

    public int membershipLookupCalls() {
        return membershipLookupCalls.get();
    }

    public int resolveCalls() {
        return resolveCalls.get();
    }

    /** 测试用：清空缓存与计数。 */
    public void clearCache() {
        resolvedByTraceId.clear();
        membershipLookupCalls.set(0);
        resolveCalls.set(0);
    }

    private String resolveUncached(ObsCorePendingRequest pending) {
        String agentType = pending.agentType();
        if (TenantAttributionRules.AGENT_CARE_COPILOT.equals(agentType)) {
            return TenantAttributionRules.resolveCareCopilot(pending.sessionTenantId());
        }
        if (TenantAttributionRules.AGENT_PATIENT.equals(agentType)) {
            return resolvePatient(pending);
        }
        log.warn("obs attribution unknown agentType={} traceId={}", agentType, pending.traceId());
        return ObsTenantIds.UNAFFILIATED;
    }

    private String resolvePatient(ObsCorePendingRequest pending) {
        String peopleId = pending.peopleId();
        if (peopleId == null || peopleId.isBlank()) {
            return ObsTenantIds.UNAFFILIATED;
        }
        if (membershipLookup == null) {
            return ObsTenantIds.UNAFFILIATED;
        }
        try {
            membershipLookupCalls.incrementAndGet();
            List<String> tenantIds = membershipLookup.listActiveTenantIdsByPeople(peopleId);
            return TenantAttributionRules.resolvePatient(tenantIds);
        } catch (RuntimeException ex) {
            log.warn("obs attribution membership lookup failed peopleId={} traceId={}",
                    peopleId, pending.traceId(), ex);
            return ObsTenantIds.UNAFFILIATED;
        }
    }
}
